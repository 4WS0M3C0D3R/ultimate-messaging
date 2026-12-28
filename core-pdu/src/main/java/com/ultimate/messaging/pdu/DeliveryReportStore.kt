package com.ultimate.messaging.pdu

import android.content.Context
import android.provider.Telephony
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private const val MAX_STORED_RECORDS = 500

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
    private val lock = Any()
    private val _reports = MutableStateFlow<List<DeliveryReportRecord>>(emptyList())
    val reports: StateFlow<List<DeliveryReportRecord>> = _reports.asStateFlow()

    fun recordPending(
        destination: String,
        messageBody: String,
        id: Long = System.currentTimeMillis()
    ) {
        synchronized(lock) {
            val item = DeliveryReportRecord(
                id = id,
                destination = destination,
                messageBody = messageBody,
                timestampMs = System.currentTimeMillis(),
                rawPduHex = null,
                statusCode = null,
                statusBadge = "PENDING"
            )
            val next = (listOf(item) + _reports.value).take(MAX_STORED_RECORDS)
            _reports.value = next
            DeliveryLabPersistence.saveReports(next)
        }
    }

    fun recordDeliveryPdu(
        destination: String,
        messageBody: String,
        rawPduHex: String
    ) {
        synchronized(lock) {
            val cleanHex = rawPduHex.trim().uppercase()
            val decoded = StatusReportDecoder.decodeHex(cleanHex)
            val badge = "0x%02X".format(decoded.statusCode and 0xFF)
            val current = _reports.value.toMutableList()
            val pendingIdx = current.indexOfFirst {
                it.rawPduHex.isNullOrBlank() && samePhone(it.destination, destination)
            }
            val updated = DeliveryReportRecord(
                id = if (pendingIdx >= 0) current[pendingIdx].id else System.currentTimeMillis(),
                destination = destination.ifBlank { if (pendingIdx >= 0) current[pendingIdx].destination else "UNKNOWN" },
                messageBody = messageBody.ifBlank { if (pendingIdx >= 0) current[pendingIdx].messageBody else "" },
                timestampMs = System.currentTimeMillis(),
                rawPduHex = cleanHex,
                statusCode = decoded.statusCode,
                statusBadge = badge
            )
            if (pendingIdx >= 0) current[pendingIdx] = updated else current.add(0, updated)
            val next = current.take(MAX_STORED_RECORDS)
            _reports.value = next
            DeliveryLabPersistence.saveReports(next)
        }
    }

    fun recordProviderStatus(
        destination: String,
        messageBody: String,
        providerStatus: Int
    ) {
        synchronized(lock) {
            val mappedCode = when (providerStatus) {
                Telephony.Sms.STATUS_COMPLETE -> 0x00
                Telephony.Sms.STATUS_PENDING -> 0x20
                Telephony.Sms.STATUS_FAILED -> 0x40
                else -> providerStatus
            }
            val badge = "PROV:0x%02X".format(mappedCode and 0xFF)
            val current = _reports.value.toMutableList()
            val idx = current.indexOfFirst { samePhone(it.destination, destination) && it.rawPduHex == null }
            val record = DeliveryReportRecord(
                id = if (idx >= 0) current[idx].id else System.currentTimeMillis(),
                destination = destination.ifBlank { "PROVIDER" },
                messageBody = messageBody.ifBlank { if (idx >= 0) current[idx].messageBody else "" },
                timestampMs = System.currentTimeMillis(),
                rawPduHex = null,
                statusCode = mappedCode,
                statusBadge = badge
            )
            if (idx >= 0) current[idx] = record else current.add(0, record)
            val next = current.take(MAX_STORED_RECORDS)
            _reports.value = next
            DeliveryLabPersistence.saveReports(next)
        }
    }

    internal fun restore(items: List<DeliveryReportRecord>) {
        synchronized(lock) {
            _reports.value = items.take(MAX_STORED_RECORDS)
        }
    }

    fun clearAll() {
        synchronized(lock) {
            _reports.value = emptyList()
            DeliveryLabPersistence.saveReports(emptyList())
        }
    }

    private fun samePhone(a: String, b: String): Boolean {
        val da = a.filter { it.isDigit() }.takeLast(10)
        val db = b.filter { it.isDigit() }.takeLast(10)
        return da.isNotEmpty() && da == db
    }
}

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
            val next = (listOf(item) + _smsDelivers.value).take(MAX_STORED_RECORDS)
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
            val next = (listOf(item) + _mmsEvents.value).take(MAX_STORED_RECORDS)
            _mmsEvents.value = next
            DeliveryLabPersistence.saveMmsEvents(next)
        }
    }

    internal fun restoreSmsDelivers(items: List<CapturedSmsDeliver>) {
        synchronized(lock) {
            _smsDelivers.value = items.take(MAX_STORED_RECORDS)
        }
    }

    internal fun restoreMmsEvents(items: List<CapturedMmsEvent>) {
        synchronized(lock) {
            _mmsEvents.value = items.take(MAX_STORED_RECORDS)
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
}

object DeliveryLabPersistence {
    private const val DIR_NAME = "delivery_lab"
    private const val SR_FILE = "status_reports.json"
    private const val SMS_FILE = "sms_delivers.json"
    private const val MMS_FILE = "mms_events.json"

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var appContext: Context? = null

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        loadAll(ctx)
    }

    fun saveReports(list: List<DeliveryReportRecord>) {
        val snapshot = list.toList()
        ioScope.launch {
            val file = file(SR_FILE) ?: return@launch
            val arr = JSONArray()
            snapshot.forEach { r ->
                arr.put(JSONObject().apply {
                    put("id", r.id)
                    put("destination", r.destination)
                    put("messageBody", r.messageBody)
                    put("timestampMs", r.timestampMs)
                    put("rawPduHex", r.rawPduHex ?: JSONObject.NULL)
                    put("statusCode", r.statusCode ?: JSONObject.NULL)
                    put("statusBadge", r.statusBadge)
                })
            }
            writeAtomic(file, arr.toString())
        }
    }

    fun saveSmsDelivers(list: List<CapturedSmsDeliver>) {
        val snapshot = list.toList()
        ioScope.launch {
            val file = file(SMS_FILE) ?: return@launch
            val arr = JSONArray()
            snapshot.forEach { s ->
                arr.put(JSONObject().apply {
                    put("id", s.id)
                    put("originator", s.originator)
                    put("body", s.body)
                    put("subscriptionId", s.subscriptionId)
                    put("timestampMs", s.timestampMs)
                    put("rawPduHex", s.rawPduHex)
                })
            }
            writeAtomic(file, arr.toString())
        }
    }

    fun saveMmsEvents(list: List<CapturedMmsEvent>) {
        val snapshot = list.toList()
        ioScope.launch {
            val file = file(MMS_FILE) ?: return@launch
            val arr = JSONArray()
            snapshot.forEach { m ->
                arr.put(JSONObject().apply {
                    put("id", m.id)
                    put("messageType", m.messageType)
                    put("transactionId", m.transactionId)
                    put("from", m.from)
                    put("contentLocation", m.contentLocation)
                    put("sizeBytes", m.sizeBytes)
                    put("subscriptionId", m.subscriptionId)
                    put("timestampMs", m.timestampMs)
                    put("rawHex", m.rawHex)
                })
            }
            writeAtomic(file, arr.toString())
        }
    }

    private fun loadAll(ctx: Context) {
        runCatching {
            val srFile = File(File(ctx.filesDir, DIR_NAME), SR_FILE)
            if (srFile.exists()) {
                val arr = JSONArray(srFile.readText())
                val parsed = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        add(
                            DeliveryReportRecord(
                                id = o.getLong("id"),
                                destination = o.optString("destination"),
                                messageBody = o.optString("messageBody"),
                                timestampMs = o.optLong("timestampMs"),
                                rawPduHex = if (o.isNull("rawPduHex")) null else o.optString("rawPduHex"),
                                statusCode = if (o.isNull("statusCode")) null else o.optInt("statusCode"),
                                statusBadge = o.optString("statusBadge", "PENDING")
                            )
                        )
                    }
                }
                DeliveryReportStore.restore(parsed)
            }
        }
        runCatching {
            val smsFile = File(File(ctx.filesDir, DIR_NAME), SMS_FILE)
            if (smsFile.exists()) {
                val arr = JSONArray(smsFile.readText())
                val parsed = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        add(
                            CapturedSmsDeliver(
                                id = o.getLong("id"),
                                originator = o.optString("originator"),
                                body = o.optString("body"),
                                subscriptionId = o.optInt("subscriptionId", -1),
                                timestampMs = o.optLong("timestampMs"),
                                rawPduHex = o.optString("rawPduHex")
                            )
                        )
                    }
                }
                IncomingCaptureStore.restoreSmsDelivers(parsed)
            }
        }
        runCatching {
            val mmsFile = File(File(ctx.filesDir, DIR_NAME), MMS_FILE)
            if (mmsFile.exists()) {
                val arr = JSONArray(mmsFile.readText())
                val parsed = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        add(
                            CapturedMmsEvent(
                                id = o.getLong("id"),
                                messageType = o.optString("messageType"),
                                transactionId = o.optString("transactionId"),
                                from = o.optString("from"),
                                contentLocation = o.optString("contentLocation"),
                                sizeBytes = o.optInt("sizeBytes"),
                                subscriptionId = o.optInt("subscriptionId", -1),
                                timestampMs = o.optLong("timestampMs"),
                                rawHex = o.optString("rawHex")
                            )
                        )
                    }
                }
                IncomingCaptureStore.restoreMmsEvents(parsed)
            }
        }
    }

    private fun file(name: String): File? {
        val ctx = appContext ?: return null
        val dir = File(ctx.filesDir, DIR_NAME).apply { mkdirs() }
        return File(dir, name)
    }

    private fun writeAtomic(target: File, content: String) {
        val parent = target.parentFile ?: return
        val tmp = File(parent, "${target.name}.tmp")
        tmp.writeText(content)
        if (!tmp.renameTo(target)) {
            target.writeText(content)
            tmp.delete()
        }
    }
}