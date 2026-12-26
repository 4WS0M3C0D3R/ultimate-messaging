package com.ultimate.messaging.call

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

object CallCaptureStore {
    private val nextId = AtomicLong(1L)
    private val _records = MutableStateFlow<List<CallTelemetryRecord>>(emptyList())
    val records: StateFlow<List<CallTelemetryRecord>> = _records.asStateFlow()

    fun addRecord(record: CallTelemetryRecord): CallTelemetryRecord {
        val withId = if (record.id <= 0L) record.copy(id = nextId.getAndIncrement()) else record
        _records.update { list -> listOf(withId) + list }
        return withId
    }

    fun addAllDeduped(incoming: List<CallTelemetryRecord>) {
        _records.update { existing ->
            val seen = existing.map {
                "${it.source}|${it.normalizedNumber}|${it.timing.initiatedMs ?: 0L}|${it.subscriptionId}"
            }.toMutableSet()
            val fresh = incoming.filter {
                val key = "${it.source}|${it.normalizedNumber}|${it.timing.initiatedMs ?: 0L}|${it.subscriptionId}"
                seen.add(key)
            }.map {
                if (it.id <= 0L) it.copy(id = nextId.getAndIncrement()) else it
            }
            (fresh + existing).sortedByDescending { it.timing.initiatedMs ?: it.timing.disconnectedMs ?: it.id }
        }
    }

    fun updateRecord(id: Long, transform: (CallTelemetryRecord) -> CallTelemetryRecord) {
        _records.update { list ->
            list.map { if (it.id == id) transform(it) else it }
        }
    }

    fun clearAll() {
        _records.value = emptyList()
    }
}