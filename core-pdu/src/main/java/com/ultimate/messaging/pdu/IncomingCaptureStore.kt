package com.ultimate.messaging.pdu

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val MAX_INCOMING_RECORDS = 500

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
    private val lock = Any()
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
        synchronized(lock) {
            val item = CapturedSmsDeliver(
                id = id,
                originator = originator,
                body = body,
                subscriptionId = subscriptionId,
                timestampMs = System.currentTimeMillis(),
                rawPduHex = rawPduHex.uppercase()
            )
            val next = (listOf(item) + _smsDelivers.value).take(MAX_INCOMING_RECORDS)
            _smsDelivers.value = next
            DeliveryLabPersistence.saveSmsDelivers(next)
        }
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
        synchronized(lock) {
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
            val next = (listOf(item) + _mmsEvents.value).take(MAX_INCOMING_RECORDS)
            _mmsEvents.value = next
            DeliveryLabPersistence.saveMmsEvents(next)
        }
    }

    internal fun restoreSmsDelivers(items: List<CapturedSmsDeliver>) {
        synchronized(lock) {
            _smsDelivers.value = items.take(MAX_INCOMING_RECORDS)
        }
    }

    internal fun restoreMmsEvents(items: List<CapturedMmsEvent>) {
        synchronized(lock) {
            _mmsEvents.value = items.take(MAX_INCOMING_RECORDS)
        }
    }

    fun clearSmsDelivers() {
        synchronized(lock) {
            _smsDelivers.value = emptyList()
            DeliveryLabPersistence.saveSmsDelivers(emptyList())
        }
    }
    
    fun clearMmsEvents() {
        synchronized(lock) {
            _mmsEvents.value = emptyList()
            DeliveryLabPersistence.saveMmsEvents(emptyList())
        }
    }
    
    fun deleteSmsDeliver(id: Long) {
        synchronized(lock) {
            val updated = _smsDelivers.value.filterNot { it.id == id }
            _smsDelivers.value = updated
            DeliveryLabPersistence.saveSmsDelivers(updated)
        }
    }
    
    fun deleteMmsEvent(id: Long) {
        synchronized(lock) {
            val updated = _mmsEvents.value.filterNot { it.id == id }
            _mmsEvents.value = updated
            DeliveryLabPersistence.saveMmsEvents(updated)
        }
    }
}