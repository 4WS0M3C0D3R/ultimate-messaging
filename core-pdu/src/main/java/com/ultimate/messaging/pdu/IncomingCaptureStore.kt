package com.ultimate.messaging.pdu

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class CapturedSmsDeliver(
    val id: Long,
    val originator: String,
    val body: String,
    val subscriptionId: Int,
    val timestampMs: Long,
    val rawPduHex: String
)

data class CapturedMmsEvent(
    val id: Long,
    val messageType: String,
    val transactionId: String,
    val from: String,
    val contentLocation: String,
    val sizeBytes: Int,
    val subscriptionId: Int,
    val timestampMs: Long,
    val rawHex: String
)

object IncomingCaptureStore {
    private val _smsDelivers = MutableStateFlow<List<CapturedSmsDeliver>>(emptyList())
    val smsDelivers: StateFlow<List<CapturedSmsDeliver>> = _smsDelivers.asStateFlow()

    private val _mmsEvents = MutableStateFlow<List<CapturedMmsEvent>>(emptyList())
    val mmsEvents: StateFlow<List<CapturedMmsEvent>> = _mmsEvents.asStateFlow()

    fun recordSmsDeliver(
        originator: String,
        body: String,
        subscriptionId: Int,
        rawPduHex: String,
        id: Long = System.currentTimeMillis()
    ) {
        val item = CapturedSmsDeliver(
            id = id,
            originator = originator,
            body = body,
            subscriptionId = subscriptionId,
            timestampMs = System.currentTimeMillis(),
            rawPduHex = rawPduHex.uppercase()
        )
        _smsDelivers.value = listOf(item) + _smsDelivers.value
        DeliveryLabPersistence.saveSmsDelivers(_smsDelivers.value)
    }

    fun recordMmsEvent(
        messageType: String,
        transactionId: String,
        from: String,
        contentLocation: String,
        sizeBytes: Int,
        subscriptionId: Int,
        rawHex: String,
        id: Long = System.currentTimeMillis()
    ) {
        val item = CapturedMmsEvent(
            id = id,
            messageType = messageType,
            transactionId = transactionId,
            from = from,
            contentLocation = contentLocation,
            sizeBytes = sizeBytes,
            subscriptionId = subscriptionId,
            timestampMs = System.currentTimeMillis(),
            rawHex = rawHex.uppercase()
        )
        _mmsEvents.value = listOf(item) + _mmsEvents.value
        DeliveryLabPersistence.saveMmsEvents(_mmsEvents.value)
    }

    internal fun restoreSmsDelivers(items: List<CapturedSmsDeliver>) {
        _smsDelivers.value = items
    }
    
    internal fun restoreMmsEvents(items: List<CapturedMmsEvent>) {
        _mmsEvents.value = items
    }

    fun clearSmsDelivers() {
        _smsDelivers.value = emptyList()
        DeliveryLabPersistence.saveSmsDelivers(_smsDelivers.value)
    }

    fun clearMmsEvents() {
        _mmsEvents.value = emptyList()
        DeliveryLabPersistence.saveMmsEvents(_mmsEvents.value)
    }
}
