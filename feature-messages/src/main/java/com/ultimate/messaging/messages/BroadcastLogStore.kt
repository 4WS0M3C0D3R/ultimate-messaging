package com.ultimate.messaging.messages

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class BroadcastEventLog(
    val timestampMs: Long,
    val channel: BroadcastChannel,
    val action: String,
    val detail: String
)

object BroadcastLogStore {
    private const val MAX_ITEMS = 200
    private val _events = MutableStateFlow<List<BroadcastEventLog>>(emptyList())
    val events: StateFlow<List<BroadcastEventLog>> = _events.asStateFlow()

    fun record(channel: BroadcastChannel, action: String, detail: String) {
        val entry = BroadcastEventLog(
            timestampMs = System.currentTimeMillis(),
            channel = channel,
            action = action,
            detail = detail
        )
        _events.value = (listOf(entry) + _events.value).take(MAX_ITEMS)
    }

    fun clear() {
        _events.value = emptyList()
    }
}