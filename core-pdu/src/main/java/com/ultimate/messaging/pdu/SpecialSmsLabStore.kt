package com.ultimate.messaging.pdu

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class SpecialSmsLabRecord(
    val id: Long,
    val timestampMs: Long,
    val typeLabel: String,
    val destination: String,
    val summary: String,
    val pduPreviewHex: String,
    val payloadHex: String = "",
    val warnings: List<String> = emptyList(),
    val callbackStatus: String = "PENDING",
    val deliveryPduHex: String? = null
)

object SpecialSmsLabStore {
    private const val MAX_RECORDS = 200
    private val _records = MutableStateFlow<List<SpecialSmsLabRecord>>(emptyList())
    val records: StateFlow<List<SpecialSmsLabRecord>> = _records.asStateFlow()

    internal fun restore(items: List<SpecialSmsLabRecord>) {
        _records.value = items.take(MAX_RECORDS)
    }

    fun upsert(record: SpecialSmsLabRecord) {
        _records.update { current ->
            val withoutDup = current.filterNot { it.id == record.id }
            val next = (listOf(record) + withoutDup).take(MAX_RECORDS)
            DeliveryLabPersistence.saveSpecialRecords(next)
            next
        }
    }

    fun updateCallbackStatus(requestId: Long, status: String, deliveryPduHex: String? = null) {
        if (requestId <= 0L) return
        _records.update { list ->
            val next = list.map { rec ->
                if (rec.id == requestId) {
                    rec.copy(
                        callbackStatus = status,
                        deliveryPduHex = deliveryPduHex ?: rec.deliveryPduHex
                    )
                } else {
                    rec
                }
            }
            DeliveryLabPersistence.saveSpecialRecords(next)
            next
        }
    }

    fun clear() {
        _records.value = emptyList()
        DeliveryLabPersistence.saveSpecialRecords(emptyList())
    }
}