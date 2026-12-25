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
)

object DeliveryReportStore {
    private val _reports = MutableStateFlow<List<CapturedReport>>(emptyList())
    val reports: StateFlow<List<CapturedReport>> = _reports.asStateFlow()

    fun record(
        destination: String,
        messageBody: String,
        subscriptionId: Int,
        statusCode: Int,
        rawPduHex: String?
    ) {
        val entry = CapturedReport(
            id = System.currentTimeMillis(),
            destination = destination,
            messageBody = messageBody,
            subscriptionId = subscriptionId,
            timestampMs = System.currentTimeMillis(),
            statusCode = statusCode,
            rawPduHex = rawPduHex
        )
        _reports.value = listOf(entry) + _reports.value
    }

    fun clear() {
        _reports.value = emptyList()
    }
}
