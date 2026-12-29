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
    val detail: String,
    val meta: Map<String, String> = emptyMap()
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

    fun record(
        channel: BroadcastChannel,
        action: String,
        detail: String,
        meta: Map<String, String> = emptyMap()
    ) {
        val entry = BroadcastEventLog(
            timestampMs = System.currentTimeMillis(),
            channel = channel,
            action = action,
            detail = detail,
            meta = meta
        )
        synchronized(this) {
            val updated = (listOf(entry) + _events.value).take(MAX_ITEMS)
            _events.value = updated
            saveToDisk(updated)
        }
    }

    fun recordHandover(
        subId: Int,
        rat: String,
        plmn: String,
        fromTac: Int,
        fromCi: Long,
        fromPci: Int,
        toTac: Int,
        toCi: Long,
        toPci: Int,
        earfcn: Int? = null,
        band: String? = null,
        rsrpDbm: Int? = null,
        rsrqDb: Int? = null,
        sinrDb: Double? = null,
        dataActive: Boolean? = null,
        extraMeta: Map<String, String> = emptyMap()
    ) {
        val now = System.currentTimeMillis()
        val tacScope = if (fromTac == toTac) "INTRA_TAC" else "INTER_TAC"
        val fromEnb = fromCi / 256L
        val fromLcid = fromCi % 256L
        val toEnb = toCi / 256L
        val toLcid = toCi % 256L

        val isPingPong = synchronized(this) {
            val prevHandover = _events.value.firstOrNull {
                it.channel == BroadcastChannel.CELL_TOWER_CHANGES &&
                    it.meta["sub"] == subId.toString() &&
                    (now - it.timestampMs) in 1..30_000L
            }
            prevHandover?.meta?.get("fromCi") == toCi.toString() &&
                prevHandover.meta["toCi"] == fromCi.toString()
        }

        val flags = buildList {
            add(tacScope)
            if (isPingPong) add("PING_PONG")
            dataActive?.let { add(if (it) "DATA_ACTIVE" else "IDLE") }
        }.joinToString(",")

        val rfParts = buildList {
            band?.takeIf { it.isNotBlank() }?.let { add("band=$it") }
            earfcn?.let { add("earfcn=$it") }
            rsrpDbm?.let { add("rsrp=${it}dBm") }
            rsrqDb?.let { add("rsrq=${it}dB") }
            sinrDb?.let { add("sinr=${it}dB") }
        }

        val base = "sub=$subId$rat:$plmn:tac=$fromTac:ci=$fromCi(eNB=$fromEnb/LCID=$fromLcid):pci=$fromPci" +
            " -> $rat:$plmn:tac=$toTac:ci=$toCi(eNB=$toEnb/LCID=$toLcid):pci=$toPci [$flags]"
        val detail = if (rfParts.isEmpty()) base else "$base \vert{}${rfParts.joinToString(" ")}"

        val meta = buildMap {
            putAll(extraMeta)
            put("sub", subId.toString())
            put("fromCi", fromCi.toString())
            put("toCi", toCi.toString())
            put("tacScope", tacScope)
            put("pingPong", isPingPong.toString())
            band?.let { put("band", it) }
            earfcn?.let { put("earfcn", it.toString()) }
            rsrpDbm?.let { put("rsrp", it.toString()) }
        }

        record(
            channel = BroadcastChannel.CELL_TOWER_CHANGES,
            action = if (isPingPong) "HANDOVER_PING_PONG" else "HANDOVER",
            detail = detail,
            meta = meta
        )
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
                    val metaObj = obj.optJSONObject("meta")
                    val metaMap = buildMap {
                        if (metaObj != null) {
                            val keys = metaObj.keys()
                            while (keys.hasNext()) {
                                val k = keys.next()
                                put(k, metaObj.optString(k, ""))
                            }
                        }
                    }
                    BroadcastEventLog(
                        timestampMs = obj.optLong("ts", 0L),
                        channel = channel,
                        action = obj.optString("action", ""),
                        detail = obj.optString("detail", ""),
                        meta = metaMap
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
                val metaJson = JSONObject().apply {
                    ev.meta.forEach { (k, v) -> put(k, v) }
                }
                JSONObject()
                    .put("ts", ev.timestampMs)
                    .put("ch", ev.channel.name)
                    .put("action", ev.action)
                    .put("detail", ev.detail)
                    .put("meta", metaJson)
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