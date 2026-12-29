package com.ultimate.messaging.pdu

import android.provider.Telephony
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val MAX_DELIVERY_RECORDS = 500

data class DeliveryReportRecord(
    val id: Long,
    val destination: String,
    val messageBody: String,
    val timestampMs: Long,
    val rawPduHex: String? = null,
    val statusCode: Int? = null,
    val statusBadge: String = "PENDING"
)

object DeliveryReportStore {
    private val lock = Any()
    private val _reports = MutableStateFlow<List<DeliveryReportRecord>>(emptyList())
    val reports: StateFlow<List<DeliveryReportRecord>> = _reports.asStateFlow()

    fun recordPending(
        destination: String,
        messageBody: String,
        id: Long = System.currentTimeMillis()
    ) {
        synchronized(lock) {
            val item = DeliveryReportRecord(
                id = id,
                destination = destination,
                messageBody = messageBody,
                timestampMs = System.currentTimeMillis(),
                rawPduHex = null,
                statusCode = null,
                statusBadge = "PENDING"
            )
            val next = (listOf(item) + _reports.value).take(MAX_DELIVERY_RECORDS)
            _reports.value = next
            DeliveryLabPersistence.saveReports(next)
        }
    }

    fun recordDeliveryPdu(
        destination: String,
        messageBody: String,
        rawPduHex: String
    ) {
        synchronized(lock) {
            val cleanHex = rawPduHex.trim().uppercase()
            val decoded = StatusReportDecoder.decodeHex(cleanHex)
            val badge = "0x%02X".format(decoded.statusCode and 0xFF)
            val current = _reports.value.toMutableList()
            val pendingIdx = current.indexOfFirst {
                it.rawPduHex.isNullOrBlank() && samePhone(it.destination, destination)
            }
            val updated = DeliveryReportRecord(
                id = if (pendingIdx >= 0) current[pendingIdx].id else System.currentTimeMillis(),
                destination = destination.ifBlank {
                    if (pendingIdx >= 0) current[pendingIdx].destination else "UNKNOWN"
                },
                messageBody = messageBody.ifBlank {
                    if (pendingIdx >= 0) current[pendingIdx].messageBody else ""
                },
                timestampMs = System.currentTimeMillis(),
                rawPduHex = cleanHex,
                statusCode = decoded.statusCode,
                statusBadge = badge
            )
            if (pendingIdx >= 0) current[pendingIdx] = updated else current.add(0, updated)
            val next = current.take(MAX_DELIVERY_RECORDS)
            _reports.value = next
            DeliveryLabPersistence.saveReports(next)
        }
    }

    fun recordProviderStatus(
        destination: String,
        messageBody: String,
        providerStatus: Int
    ) {
        synchronized(lock) {
            val mappedCode = when (providerStatus) {
                Telephony.Sms.STATUS_COMPLETE -> 0x00
                Telephony.Sms.STATUS_PENDING -> 0x20
                Telephony.Sms.STATUS_FAILED -> 0x40
                else -> providerStatus
            }
            val badge = if (mappedCode == 0x00) {
                "ACK_NO_PDU"
            } else {
                "PROV:0x%02X".format(mappedCode and 0xFF)
            }
            val current = _reports.value.toMutableList()
            val idx = current.indexOfFirst { samePhone(it.destination, destination) && it.rawPduHex == null }
            val record = DeliveryReportRecord(
                id = if (idx >= 0) current[idx].id else System.currentTimeMillis(),
                destination = destination.ifBlank { "PROVIDER" },
                messageBody = messageBody.ifBlank {
                    if (idx >= 0) current[idx].messageBody else ""
                },
                timestampMs = System.currentTimeMillis(),
                rawPduHex = null,
                statusCode = mappedCode,
                statusBadge = badge
            )
            if (idx >= 0) current[idx] = record else current.add(0, record)
            val next = current.take(MAX_DELIVERY_RECORDS)
            _reports.value = next
            DeliveryLabPersistence.saveReports(next)
        }
    }

    fun recordSentPending(
        requestId: Long = System.currentTimeMillis(),
        destination: String,
        messageBody: String
    ) {
        recordPending(
            destination = destination,
            messageBody = messageBody,
            id = requestId
        )
    }

    fun recordSentResult(
        requestId: Long = 0L,
        destination: String = "",
        resultCode: Int,
        note: String = "",
        errorCode: Int? = null
    ) {
        val statusToReport = errorCode ?: resultCode
        recordProviderStatus(
            destination = destination,
            messageBody = note,
            providerStatus = statusToReport
        )
    }

    fun recordDeliveryCallback(
        requestId: Long = 0L,
        destination: String = "",
        resultCode: Int = 0,
        rawPduHex: String? = null,
        note: String = ""
    ) {
        if (!rawPduHex.isNullOrBlank()) {
            recordDeliveryPdu(
                destination = destination,
                messageBody = note,
                rawPduHex = rawPduHex
            )
        } else {
            recordProviderStatus(
                destination = destination,
                messageBody = note,
                providerStatus = resultCode
            )
        }
    }

    fun delete(id: Long) {
        synchronized(lock) {
            val next = _reports.value.filterNot { it.id == id }
            _reports.value = next
            DeliveryLabPersistence.saveReports(next)
        }
    }

    internal fun restore(items: List<DeliveryReportRecord>) {
        synchronized(lock) {
            _reports.value = items.take(MAX_DELIVERY_RECORDS)
        }
    }

    fun clearAll() {
        synchronized(lock) {
            _reports.value = emptyList()
            DeliveryLabPersistence.saveReports(emptyList())
        }
    }

    private fun samePhone(a: String, b: String): Boolean {
        val da = a.filter { it.isDigit() }.takeLast(10)
        val db = b.filter { it.isDigit() }.takeLast(10)
        return da.isNotEmpty() && da == db
    }
}