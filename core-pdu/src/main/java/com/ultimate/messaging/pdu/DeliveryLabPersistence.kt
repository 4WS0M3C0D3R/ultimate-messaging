package com.ultimate.messaging.pdu

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object DeliveryLabPersistence {
    private const val DIR_NAME = "delivery_lab"
    private const val SR_FILE = "status_reports.json"
    private const val SMS_FILE = "sms_delivers.json"
    private const val MMS_FILE = "mms_events.json"
    private const val SPECIAL_FILE = "special_sms_records.json"

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val srMutex = Mutex()
    private val smsMutex = Mutex()
    private val mmsMutex = Mutex()
    private val specialMutex = Mutex()
    private var appContext: Context? = null

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        loadAll(ctx)
    }

    fun ensureContext(context: Context) {
        if (appContext == null) {
            appContext = context.applicationContext
        }
    }

    fun saveReports(list: List<DeliveryReportRecord>) {
        val snapshot = list.toList()
        ioScope.launch {
            srMutex.withLock {
                val file = file(SR_FILE) ?: return@withLock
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
    }

    fun saveSmsDelivers(list: List<CapturedSmsDeliver>) {
        val snapshot = list.toList()
        ioScope.launch {
            smsMutex.withLock {
                val file = file(SMS_FILE) ?: return@withLock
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
    }

    fun saveMmsEvents(list: List<CapturedMmsEvent>) {
        val snapshot = list.toList()
        ioScope.launch {
            mmsMutex.withLock {
                val file = file(MMS_FILE) ?: return@withLock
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
    }

    fun saveSpecialRecords(list: List<SpecialSmsLabRecord>) {
        val snapshot = list.toList()
        ioScope.launch {
            specialMutex.withLock {
                val file = file(SPECIAL_FILE) ?: return@withLock
                val arr = JSONArray()
                snapshot.forEach { s ->
                    arr.put(JSONObject().apply {
                        put("id", s.id)
                        put("timestampMs", s.timestampMs)
                        put("typeLabel", s.typeLabel)
                        put("destination", s.destination)
                        put("summary", s.summary)
                        put("pduPreviewHex", s.pduPreviewHex)
                        put("payloadHex", s.payloadHex)
                        put("warnings", JSONArray(s.warnings))
                        put("callbackStatus", s.callbackStatus)
                        put("deliveryPduHex", s.deliveryPduHex ?: JSONObject.NULL)
                    })
                }
                writeAtomic(file, arr.toString())
            }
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
        runCatching {
            val specFile = File(File(ctx.filesDir, DIR_NAME), SPECIAL_FILE)
            if (specFile.exists()) {
                val arr = JSONArray(specFile.readText())
                val parsed = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val warnArr = o.optJSONArray("warnings")
                        val warnings = if (warnArr != null) {
                            List(warnArr.length()) { idx -> warnArr.optString(idx) }
                        } else {
                            emptyList()
                        }
                        add(
                            SpecialSmsLabRecord(
                                id = o.getLong("id"),
                                timestampMs = o.optLong("timestampMs"),
                                typeLabel = o.optString("typeLabel"),
                                destination = o.optString("destination"),
                                summary = o.optString("summary"),
                                pduPreviewHex = o.optString("pduPreviewHex"),
                                payloadHex = o.optString("payloadHex"),
                                warnings = warnings,
                                callbackStatus = o.optString("callbackStatus", "PENDING"),
                                deliveryPduHex = if (o.isNull("deliveryPduHex")) null else o.optString("deliveryPduHex")
                            )
                        )
                    }
                }
                SpecialSmsLabStore.restore(parsed)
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