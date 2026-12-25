package com.ultimate.messaging.pdu

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class CapturedReport(
    val id: Long,
    val destination: String,
    val messageBody: String,
    val subscriptionId: Int,
    val timestampMs: Long,
    val statusCode: Int,
    val rawPduHex: String?
) {
    val statusBadge: String
        get() = when {
            !rawPduHex.isNullOrBlank() -> "0x${statusCode.coerceIn(0, 255).toString(16).uppercase().padStart(2, '0')}"
            statusCode == 0 -> "DELIVERED"
            statusCode == -1 -> "PENDING"
            statusCode == -2 -> "SENT"
            else -> "ERR($statusCode)"
        }
}

object DeliveryReportStore {
    private val _reports = MutableStateFlow<List<CapturedReport>>(emptyList())
    val reports: StateFlow<List<CapturedReport>> = _reports.asStateFlow()

    fun record(
        destination: String,
        messageBody: String,
        subscriptionId: Int,
        statusCode: Int,
        rawPduHex: String?,
        id: Long = System.currentTimeMillis()
    ): Long {
        val entry = CapturedReport(
            id = id,
            destination = destination,
            messageBody = messageBody,
            subscriptionId = subscriptionId,
            timestampMs = System.currentTimeMillis(),
            statusCode = statusCode,
            rawPduHex = rawPduHex
        )
        _reports.value = listOf(entry) + _reports.value
        return id
    }

    fun updateLatestForDestination(
        destination: String?,
        statusCode: Int,
        rawPduHex: String?,
        fallbackBody: String? = null
    ) {
        val current = _reports.value
        val targetIdx = current.indexOfFirst { r ->
            destination.isNullOrBlank() || r.destination.endsWith(destination.takeLast(10))
        }
        if (targetIdx >= 0) {
            val old = current[targetIdx]
            val updated = old.copy(
                timestampMs = System.currentTimeMillis(),
                statusCode = statusCode,
                rawPduHex = rawPduHex ?: old.rawPduHex
            )
            _reports.value = current.toMutableList().apply { set(targetIdx, updated) }
        } else {
            record(
                destination = destination ?: "UNKNOWN",
                messageBody = fallbackBody ?: "",
                subscriptionId = -1,
                statusCode = statusCode,
                rawPduHex = rawPduHex
            )
        }
    }

    fun latestBadgeFor(address: String): String? {
        val norm = address.filter { it.isDigit() }.takeLast(10)
        if (norm.isEmpty()) return null
        val match = _reports.value.firstOrNull { r ->
            r.destination.filter { it.isDigit() }.takeLast(10) == norm
        } ?: return null
        return when (match.statusCode) {
            0 -> "DELIVERED"
            in 1..31 -> "PENDING(${match.statusCode})"
            else -> "FAILED(${match.statusCode})"
        }
    }

    fun clear() {
        _reports.value = emptyList()
    }
}
