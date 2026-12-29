package com.ultimate.messaging.pdu

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File

enum class BroadcastChannel(
    val prefKey: String,
    val label: String,
    val defaultEnabled: Boolean
) {
    SMS_STATUS("toggle_sms_status", "SMS/MMS Sent & Delivery", true),
    SMS_INCOMING("toggle_sms_incoming", "Incoming SMS (Deliver/Recv)", true),
    WAP_PUSH_MMS("toggle_wap_push_mms", "WAP Push / MMS Notify", true),
    EMERGENCY_CB("toggle_emergency_cb", "Emergency / Cell Broadcast Lab", false),
    SYSTEM_TELEMETRY("toggle_system_telemetry", "SIM / Boot / Network Events", false),
    CELL_TOWER_CHANGES("toggle_cell_tower_changes", "Cell Tower / Handover Events", false)
}

data class BroadcastEventLog(
    val timestampMs: Long,
    val channel: BroadcastChannel,
    val action: String,
    val detail: String
)

object BroadcastLogStore {
    private const val MAX_ITEMS = 200
    private const val FILE_NAME = "broadcast_events.jsonl"

    private val _events = MutableStateFlow<List<BroadcastEventLog>>(emptyList())
    val events: StateFlow<List<BroadcastEventLog>> = _events.asStateFlow()

    @Volatile
    private var logFile: File? = null

    @Volatile
    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val file = File(context.applicationContext.filesDir, FILE_NAME)
            logFile = file
            val loaded = loadFromDisk(file)
            _events.value = if (loaded.isNotEmpty() || _events.value.isEmpty()) {
                loaded.take(MAX_ITEMS)
            } else {
                _events.value.take(MAX_ITEMS)
            }
            initialized = true
        }
    }

    fun record(channel: BroadcastChannel, action: String, detail: String) {
        val entry = BroadcastEventLog(
            timestampMs = System.currentTimeMillis(),
            channel = channel,
            action = action,
            detail = detail
        )
        synchronized(this) {
            val updated = (listOf(entry) + _events.value).take(MAX_ITEMS)
            _events.value = updated
            saveToDisk(updated)
        }
    }

    fun clear() {
        synchronized(this) {
            _events.value = emptyList()
            logFile?.let { file ->
                if (file.exists()) runCatching { file.delete() }
            }
        }
    }

    private fun loadFromDisk(file: File): List<BroadcastEventLog> {
        if (!file.exists()) return emptyList()
        return runCatching {
            file.readLines().mapNotNull { line ->
                if (line.isBlank()) return@mapNotNull null
                runCatching {
                    val obj = JSONObject(line)
                    val chName = obj.optString("ch", "")
                    val channel = BroadcastChannel.entries.firstOrNull { it.name == chName }
                        ?: return@mapNotNull null
                    BroadcastEventLog(
                        timestampMs = obj.optLong("ts", 0L),
                        channel = channel,
                        action = obj.optString("action", ""),
                        detail = obj.optString("detail", "")
                    )
                }.getOrNull()
            }
        }.getOrDefault(emptyList())
    }

    private fun saveToDisk(entries: List<BroadcastEventLog>) {
        val file = logFile ?: return
        runCatching {
            val tmp = File(file.parentFile, "$FILE_NAME.tmp")
            val payload = entries.joinToString("\n", postfix = if (entries.isEmpty()) "" else "\n") { ev ->
                JSONObject()
                    .put("ts", ev.timestampMs)
                    .put("ch", ev.channel.name)
                    .put("action", ev.action)
                    .put("detail", ev.detail)
                    .toString()
            }
            tmp.writeText(payload)
            if (!tmp.renameTo(file)) {
                file.writeText(payload)
                tmp.delete()
            }
        }
    }
}