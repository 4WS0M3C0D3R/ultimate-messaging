package com.ultimate.messaging.pdu

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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
    private val _reports = MutableStateFlow<List<DeliveryReportRecord>>(emptyList())
    val reports: StateFlow<List<DeliveryReportRecord>> = _reports.asStateFlow()

    fun recordPending(
        destination: String,
        messageBody: String,
        id: Long = System.currentTimeMillis()
    ) {
        val item = DeliveryReportRecord(
            id = id,
            destination = destination,
            messageBody = messageBody,
            timestampMs = System.currentTimeMillis(),
            rawPduHex = null,
            statusCode = null,
            statusBadge = "PENDING"
        )
        _reports.value = listOf(item) + _reports.value
        DeliveryLabPersistence.saveReports(_reports.value)
    }

    fun recordDeliveryPdu(
        destination: String,
        messageBody: String,
        rawPduHex: String
    ) {
        val cleanHex = rawPduHex.trim().uppercase()
        val decoded = StatusReportDecoder.decodeHex(cleanHex)
        val badge = "0x%02X".format(decoded.statusCode and 0xFF)
        val current = _reports.value.toMutableList()
        val pendingIdx = current.indexOfFirst { it.rawPduHex.isNullOrBlank() && samePhone(it.destination, destination) }
        val updated = DeliveryReportRecord(
            id = if (pendingIdx >= 0) current[pendingIdx].id else System.currentTimeMillis(),
            destination = destination.ifBlank { if (pendingIdx >= 0) current[pendingIdx].destination else "UNKNOWN" },
            messageBody = messageBody.ifBlank { if (pendingIdx >= 0) current[pendingIdx].messageBody else "" },
            timestampMs = System.currentTimeMillis(),
            rawPduHex = cleanHex,
            statusCode = decoded.statusCode,
            statusBadge = badge
        )
        if (pendingIdx >= 0) {
            current[pendingIdx] = updated
        } else {
            current.add(0, updated)
        }
        _reports.value = current
        DeliveryLabPersistence.saveReports(_reports.value)
    }

    internal fun restore(items: List<DeliveryReportRecord>) {
        _reports.value = items
    }

    fun clearAll() {
        _reports.value = emptyList()
        DeliveryLabPersistence.saveReports(_reports.value)
    }

    private fun samePhone(a: String, b: String): Boolean {
        val da = a.filter { it.isDigit() }.takeLast(10)
        val db = b.filter { it.isDigit() }.takeLast(10)
        return da.isNotEmpty() && da == db
    }
}
