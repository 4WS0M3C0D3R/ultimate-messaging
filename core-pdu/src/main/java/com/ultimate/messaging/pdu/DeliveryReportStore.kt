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
        rawPduHex: String,
        requestId: Long? = null
    ) {
        synchronized(lock) {
            val cleanHex = rawPduHex.trim().uppercase()
            val decoded = StatusReportDecoder.decodeHex(cleanHex)
            val badge = "0x%02X".format(decoded.statusCode and 0xFF)
            val current = _reports.value.toMutableList()
            val matchIdx = findRecordIndex(
                list = current,
                requestId = requestId,
                destination = destination,
                requirePending = true
            )
            val updated = DeliveryReportRecord(
                id = if (matchIdx >= 0) current[matchIdx].id else (requestId ?: System.currentTimeMillis()),
                destination = destination.ifBlank {
                    if (matchIdx >= 0) current[matchIdx].destination else "UNKNOWN"
                },
                messageBody = messageBody.ifBlank {
                    if (matchIdx >= 0) current[matchIdx].messageBody else ""
                },
                timestampMs = System.currentTimeMillis(),
                rawPduHex = cleanHex,
                statusCode = decoded.statusCode,
                statusBadge = badge
            )
            if (matchIdx >= 0) current[matchIdx] = updated else current.add(0, updated)
            val next = current.take(MAX_DELIVERY_RECORDS)
            _reports.value = next
            DeliveryLabPersistence.saveReports(next)
        }
    }

    fun recordProviderStatus(
        destination: String,
        messageBody: String,
        providerStatus: Int,
        requestId: Long? = null
    ) {
        synchronized(lock) {
            val isSentinelOk = providerStatus == -1 && messageBody.isBlank()
            val mappedCode: Int? = when (providerStatus) {
                Telephony.Sms.STATUS_COMPLETE -> 0x00
                Telephony.Sms.STATUS_PENDING -> 0x20
                Telephony.Sms.STATUS_FAILED -> 0x40
                -1 -> null
                else -> providerStatus
            }
            val badge = when {
                mappedCode == 0x00 -> "ACK_NO_PDU"
                providerStatus == -1 -> "ACK_NO_PDU_0xFF"
                mappedCode != null -> "PROV:0x%02X".format(mappedCode and 0xFF)
                else -> "NO_PDU"
            }
            val current = _reports.value.toMutableList()
            val matchIdx = findRecordIndex(
                list = current,
                requestId = requestId,
                destination = destination,
                requirePending = true
            )
            val record = DeliveryReportRecord(
                id = if (matchIdx >= 0) current[matchIdx].id else (requestId ?: System.currentTimeMillis()),
                destination = destination.ifBlank {
                    if (matchIdx >= 0) current[matchIdx].destination else "PROVIDER"
                },
                messageBody = messageBody.ifBlank {
                    if (matchIdx >= 0) current[matchIdx].messageBody else ""
                },
                timestampMs = System.currentTimeMillis(),
                rawPduHex = null,
                statusCode = if (isSentinelOk) null else mappedCode,
                statusBadge = badge
            )
            if (matchIdx >= 0) current[matchIdx] = record else current.add(0, record)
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

    fun recordSentOutcome(
        requestId: Long = 0L,
        destination: String = "",
        resultCode: Int,
        errorCode: Int? = null,
        note: String = ""
    ) {
        synchronized(lock) {
            val current = _reports.value.toMutableList()
            val matchIdx = findRecordIndex(
                list = current,
                requestId = requestId.takeIf { it > 0L },
                destination = destination,
                requirePending = true
            )
            val code = errorCode ?: resultCode
            val sentTag = if (code == -1 || code == 0) "SENT_OK" else "SENT_ERR($code)"
            if (matchIdx >= 0) {
                val existing = current[matchIdx]
                val body = if (existing.messageBody.contains("[")) existing.messageBody
                else listOfNotNull(existing.messageBody.takeIf { it.isNotBlank() }, "[$sentTag]").joinToString(" ")
                val badge = if (existing.statusBadge == "PENDING") sentTag else existing.statusBadge
                current[matchIdx] = existing.copy(
                    messageBody = body,
                    statusBadge = badge
                )
            } else if (destination.isNotBlank()) {
                current.add(
                    0,
                    DeliveryReportRecord(
                        id = if (requestId > 0L) requestId else System.currentTimeMillis(),
                        destination = destination,
                        messageBody = if (note.isNotBlank()) "$note [$sentTag]" else sentTag,
                        timestampMs = System.currentTimeMillis(),
                        rawPduHex = null,
                        statusCode = null,
                        statusBadge = sentTag
                    )
                )
            }
            val next = current.take(MAX_DELIVERY_RECORDS)
            _reports.value = next
            DeliveryLabPersistence.saveReports(next)
        }
    }

    fun recordSentResult(
        requestId: Long = 0L,
        destination: String = "",
        resultCode: Int,
        note: String = "",
        errorCode: Int? = null
    ) {
        recordSentOutcome(
            requestId = requestId,
            destination = destination,
            resultCode = resultCode,
            errorCode = errorCode,
            note = note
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
                rawPduHex = rawPduHex,
                requestId = requestId
            )
        } else {
            recordProviderStatus(
                destination = destination,
                messageBody = note,
                providerStatus = resultCode,
                requestId = requestId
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

    private fun findRecordIndex(
        list: List<DeliveryReportRecord>,
        requestId: Long?,
        destination: String,
        requirePending: Boolean = false
    ): Int {
        if (requestId != null && requestId > 0L) {
            val exact = list.indexOfFirst { it.id == requestId }
            if (exact >= 0) return exact
        }
        if (destination.isBlank()) return -1
        return list.indexOfFirst { rec ->
            samePhone(rec.destination, destination) &&
                (!requirePending || (rec.rawPduHex.isNullOrBlank() && rec.statusCode == null))
        }
    }

    private fun samePhone(a: String, b: String): Boolean {
        val da = a.filter { it.isDigit() }.takeLast(10)
        val db = b.filter { it.isDigit() }.takeLast(10)
        return da.isNotEmpty() && da == db
    }
}