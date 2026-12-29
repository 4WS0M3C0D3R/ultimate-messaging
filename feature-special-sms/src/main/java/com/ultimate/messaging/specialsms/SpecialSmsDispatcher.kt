package com.ultimate.messaging.specialsms

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telephony.SmsManager
import com.ultimate.messaging.pdu.DeliveryReportStore
import com.ultimate.messaging.pdu.IncomingCaptureStore
import com.ultimate.messaging.pdu.SpecialSmsLabRecord
import com.ultimate.messaging.pdu.SpecialSmsLabStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

object SpecialSmsDispatcher {
    const val ACTION_SPECIAL_SMS_SENT = "com.ultimate.messaging.action.SPECIAL_SMS_SENT"
    const val ACTION_SPECIAL_SMS_DELIVERED = "com.ultimate.messaging.action.SPECIAL_SMS_DELIVERED"

    const val EXTRA_REQUEST_ID = "request_id"
    const val EXTRA_DESTINATION = "destination"
    const val EXTRA_TYPE_LABEL = "type_label"
    const val EXTRA_BODY = "body"
    const val EXTRA_PREVIEW_HEX = "preview_hex"
    const val EXTRA_PAYLOAD_HEX = "payload_hex"

    private val nextId = AtomicLong(1L)
    private val _history = MutableStateFlow<List<SpecialSmsLogEntry>>(emptyList())
    val history: StateFlow<List<SpecialSmsLogEntry>> = _history.asStateFlow()

    fun normalizeHex(hex: String): String =
        hex.replace(Regex("[^0-9A-Fa-f]"), "").uppercase()

    fun hasOddNibbles(hex: String): Boolean =
        normalizeHex(hex).length % 2 != 0

    fun hexToBytes(hex: String): ByteArray {
        val clean = normalizeHex(hex)
        if (clean.length < 2 || clean.length % 2 != 0) return ByteArray(0)
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02X".format(it) }

    fun parseHexByte(input: String, fallback: Int): Int {
        val clean = normalizeHex(input)
        if (clean.isEmpty()) return fallback
        return clean.takeLast(2).toIntOrNull(16) ?: fallback
    }

    fun buildMmsHeaderBytes(req: SpecialSmsRequest): ByteArray {
        val fields = buildList<MmsHeaderField> {
            add(MmsHeaderField.Octet(0x8C, req.mmsKind.code))
            if (req.mmsTransactionId.isNotBlank()) {
                add(MmsHeaderField.NulString(0x98, req.mmsTransactionId))
            }
            add(MmsHeaderField.Octet(0x8D, req.mmsVersionByte))
            if (req.includeCustomCancelTag && req.mmsCancelId.isNotBlank()) {
                add(MmsHeaderField.NulString(0xBE, req.mmsCancelId))
            }
            if (req.mmsContentLocation.isNotBlank()) {
                add(MmsHeaderField.NulString(0x83, req.mmsContentLocation))
            }
        }

        return buildList<Byte> {
            fields.forEach { field ->
                add(field.tag.toByte())
                when (field) {
                    is MmsHeaderField.Octet -> add((field.value and 0xFF).toByte())
                    is MmsHeaderField.NulString -> {
                        field.value.toByteArray(Charsets.UTF_8).forEach { add(it) }
                        add(0x00)
                    }
                }
            }
        }.toByteArray()
    }

    fun wrapWspPush(
        tid: Int,
        payload: ByteArray,
        contentTypeCode: Int = 0xB4
    ): ByteArray {
        val headers = byteArrayOf((contentTypeCode and 0xFF).toByte())
        val out = ByteArray(1 + 1 + 1 + headers.size + payload.size)
        out[0] = (tid and 0xFF).toByte()
        out[1] = 0x06
        out[2] = headers.size.toByte()
        headers.copyInto(out, 3)
        payload.copyInto(out, 3 + headers.size)
        return out
    }

    fun buildBinaryPayload(req: SpecialSmsRequest): ByteArray {
        val effectiveReq = if (req.type == SpecialSmsType.HUSHSMS_MMS_PING && req.rawHexPayload.isBlank()) {
            req.asHushSmsPingPreset()
        } else {
            req
        }

        val base = when {
            effectiveReq.rawHexPayload.isNotBlank() -> hexToBytes(effectiveReq.rawHexPayload)
            effectiveReq.type in setOf(
                SpecialSmsType.HUSHSMS_MMS_PING,
                SpecialSmsType.MMS_NOTIFICATION_IND,
                SpecialSmsType.MMS_NOTIFY_RESP_IND,
                SpecialSmsType.MMS_SEND_CONF,
                SpecialSmsType.MMS_RETRIEVE_CONF,
                SpecialSmsType.MMS_ACKNOWLEDGE_IND,
                SpecialSmsType.MMS_DELIVERY_IND,
                SpecialSmsType.MMS_READ_ORIG_IND,
                SpecialSmsType.MMS_SEND_REQ_HDR,
                SpecialSmsType.LAB_LOOPBACK_MMS
            ) -> buildMmsHeaderBytes(effectiveReq)
            effectiveReq.type == SpecialSmsType.WAP_PUSH_SI -> {
                val href = effectiveReq.mmsContentLocation.ifBlank { "https://example.invalid" }
                val label = effectiveReq.body.ifBlank { "SI" }
                "<si><indication href=\"$href\">$label</indication></si>".toByteArray(Charsets.UTF_8)
            }
            effectiveReq.type == SpecialSmsType.WAP_PUSH_SL -> {
                val href = effectiveReq.mmsContentLocation.ifBlank { "https://example.invalid" }
                "<sl href=\"$href\"/>".toByteArray(Charsets.UTF_8)
            }
            effectiveReq.type == SpecialSmsType.WAP_PUSH_CO -> {
                val href = effectiveReq.mmsContentLocation.ifBlank { "https://example.invalid" }
                "<co><invalidate-object uri=\"$href\"/></co>".toByteArray(Charsets.UTF_8)
            }
            else -> effectiveReq.body.toByteArray(Charsets.UTF_8)
        }

        val withUdh = if (effectiveReq.udhHex.isNotBlank()) {
            hexToBytes(effectiveReq.udhHex) + base
        } else {
            base
        }

        val isWspCategory = effectiveReq.type.category == SpecialTransportCategory.WAP_PUSH ||
            effectiveReq.type.category == SpecialTransportCategory.MMS_PROBES
        return if (isWspCategory && effectiveReq.wrapInWspPush && effectiveReq.type != SpecialSmsType.LAB_LOOPBACK_MMS) {
            wrapWspPush(effectiveReq.wspTransactionId, withUdh, effectiveReq.wspContentTypeCode)
        } else {
            withUdh
        }
    }

    fun buildDiagnostics(req: SpecialSmsRequest): List<String> = buildList {
        //if (!req.type.supportsRadioSend) {
            //add("Cell Broadcast is receive-only on Android; logged/injected locally without radio TX.")
        //}
        if (req.destination.isBlank() && req.type != SpecialSmsType.LAB_LOOPBACK_MMS && req.type.supportsRadioSend) {
            add("Destination number is required for radio dispatch.")
        }
        if (req.rawHexPayload.isNotBlank() && hasOddNibbles(req.rawHexPayload)) {
            add("Raw hex payload has an odd number of nibbles; trailing nibble ignored.")
        }
        if (req.udhHex.isNotBlank() && hasOddNibbles(req.udhHex)) {
            add("UDH hex has an odd number of nibbles; trailing nibble ignored.")
        }
        if (!req.mmsKind.isStandard && req.type.category == SpecialTransportCategory.MMS_PROBES) {
            add("MMS message type 0x%02X is non-standard; real MMSCs may reject it.".format(req.mmsKind.code))
        }
        if (req.includeCustomCancelTag) {
            add("Tag 0xBE is a custom/non-standard extension, not OMA MMS 1.3.")
        }
        if (req.type == SpecialSmsType.SILENT_TYPE_0 && req.requestStatusReport) {
            add("Carrier support for Type 0 (PID 0x40) delivery receipts varies by SMSC.")
        }
        if (req.type == SpecialSmsType.SILENT_TYPE_0) {
            add("Public Android SmsManager cannot set TP-PID=0x40; true Type 0 requires root/AT+CMGS or carrier SMSC.")
        }
    }

    fun buildPduPreview(req: SpecialSmsRequest): String {
        val firstOctet = 0x01 or
            (if (req.rejectDuplicates) 0x04 else 0x00) or
            (if (req.validityPeriod != ValidityPeriodPreset.NONE) 0x10 else 0x00) or
            (if (req.requestStatusReport) 0x20 else 0x00) or
            (if (req.udhHex.isNotBlank()) 0x40 else 0x00) or
            (if (req.replyPath) 0x80 else 0x00)

        val vpPart = if (req.validityPeriod != ValidityPeriodPreset.NONE) {
            "VP=${"%02X".format(req.validityPeriod.vpByte and 0xFF)} | "
        } else ""
        val payloadBytes = buildBinaryPayload(req)
        val smscTag = if (req.smscAddress.isNotBlank()) "SMSC[${req.smscAddress}]" else "SMSC[DEFAULT]"
        val portTag = (req.destPort ?: req.type.defaultPort)?.let { "PORT[$it] | " } ?: ""
        val cbTag = (req.cbChannelId ?: req.type.defaultCbChannel)?.let { "CB_CH[$it] | " } ?: ""

        return "$smscTag | $cbTag$portTag" +
            "FO=${"%02X".format(firstOctet)} | PID=${"%02X".format(req.pid and 0xFF)} | " +
            "DCS=${"%02X".format(req.dcs and 0xFF)} | ${vpPart}LEN=${payloadBytes.size}B | " +
            "DATA=${bytesToHex(payloadBytes).take(96)}"
    }

        fun updateCallbackStatus(requestId: Long, status: String, deliveryPduHex: String? = null) {
        if (requestId <= 0L) return
        _history.update { list ->
            list.map { entry ->
                if (entry.id == requestId) {
                    entry.copy(
                        callbackStatus = status,
                        deliveryPduHex = deliveryPduHex ?: entry.deliveryPduHex
                    )
                } else {
                    entry
                }
            }
        }
        SpecialSmsLabStore.updateCallbackStatus(requestId, status, deliveryPduHex)
    }

    @SuppressLint("MissingPermission")
    fun send(context: Context, req: SpecialSmsRequest): String {
        val requestId = nextId.getAndIncrement()
        val preview = buildPduPreview(req)
        val payloadBytes = buildBinaryPayload(req)
        val payloadHex = bytesToHex(payloadBytes)
        val warnings = buildDiagnostics(req)

        if (req.type == SpecialSmsType.LAB_LOOPBACK_MMS) {
            val rawMmsHex = if (req.rawHexPayload.isNotBlank()) {
                normalizeHex(req.rawHexPayload)
            } else {
                bytesToHex(buildMmsHeaderBytes(req))
            }
            IncomingCaptureStore.recordMmsEvent(
                messageType = req.mmsKind.label,
                transactionId = req.mmsTransactionId,
                from = req.mmsFrom,
                contentLocation = req.mmsContentLocation,
                sizeBytes = rawMmsHex.length / 2,
                subscriptionId = req.subscriptionId,
                rawHex = rawMmsHex
            )
            log(requestId, req, "Injected into IncomingCaptureStore (local lab)", preview, payloadHex, warnings, "INJECTED")
            return "INJECTED MMS (${rawMmsHex.length / 2}B)"
        }

        /*if (!req.type.supportsRadioSend) {
            val ch = req.cbChannelId ?: req.type.defaultCbChannel ?: 0
            val label = "CBS_CH_$ch"
            log(
                requestId = requestId,
                req = req.copy(destination = req.destination.ifBlank { label }),
                summary = "Recorded Cell Broadcast fixture (no radio TX)",
                preview = preview,
                payloadHex = payloadHex,
                warnings = warnings,
                callbackStatus = "LAB_ONLY"
            )
            return "LOGGED CBS FIXTURE (CH $ch)"
        }*/

        val dest = req.destination.trim()
        if (dest.isBlank()) return "ERROR: Destination number is required."

        return try {
            val smsManager: SmsManager = when {
                req.subscriptionId >= 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                    context.getSystemService(SmsManager::class.java)
                        .createForSubscriptionId(req.subscriptionId)
                }
                req.subscriptionId >= 0 -> {
                    @Suppress("DEPRECATION")
                    SmsManager.getSmsManagerForSubscriptionId(req.subscriptionId)
                }
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                    context.getSystemService(SmsManager::class.java)
                }
                else -> {
                    @Suppress("DEPRECATION")
                    SmsManager.getDefault()
                }
            }

            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

            val sentIntent = PendingIntent.getBroadcast(
                context,
                ((requestId * 2) and 0x7FFFFFFF).toInt(),
                Intent(ACTION_SPECIAL_SMS_SENT).apply {
                    setPackage(context.packageName)
                    putExtra(EXTRA_REQUEST_ID, requestId)
                    putExtra(EXTRA_DESTINATION, dest)
                    putExtra(EXTRA_TYPE_LABEL, req.type.label)
                    putExtra(EXTRA_BODY, req.body)
                    putExtra(EXTRA_PREVIEW_HEX, preview)
                    putExtra(EXTRA_PAYLOAD_HEX, payloadHex)
                },
                flags
            )

            val deliveryIntent = if (req.requestStatusReport) {
                PendingIntent.getBroadcast(
                    context,
                    ((requestId * 2 + 1) and 0x7FFFFFFF).toInt(),
                    Intent(ACTION_SPECIAL_SMS_DELIVERED).apply {
                        setPackage(context.packageName)
                        putExtra(EXTRA_REQUEST_ID, requestId)
                        putExtra(EXTRA_DESTINATION, dest)
                        putExtra(EXTRA_TYPE_LABEL, req.type.label)
                        putExtra(EXTRA_BODY, req.body)
                        putExtra(EXTRA_PREVIEW_HEX, preview)
                        putExtra(EXTRA_PAYLOAD_HEX, payloadHex)
                    },
                    flags
                )
            } else null

            val scAddr = req.smscAddress.trim().ifBlank { null }
            val useBinary = req.useBinaryDataApi ||
                req.type.category == SpecialTransportCategory.WAP_PUSH ||
                req.type.category == SpecialTransportCategory.MMS_PROBES ||
                req.type == SpecialSmsType.PORT_8BIT_DATA ||
                req.type == SpecialSmsType.PORT_16BIT_DATA ||
                req.type == SpecialSmsType.VCARD_PUSH ||
                req.type == SpecialSmsType.OTA_PROVISIONING

            val effectiveBody = when {
                req.type == SpecialSmsType.SILENT_TYPE_0 && req.body.isEmpty() -> " "
                req.body.isEmpty() && !useBinary -> " "
                else -> req.body
            }

            when {
                useBinary -> {
                    val port = (req.destPort ?: req.type.defaultPort ?: 2948).toShort()
                    smsManager.sendDataMessage(dest, scAddr, port, payloadBytes, sentIntent, deliveryIntent)
                }
                req.isMultipart && effectiveBody.length > 160 -> {
                    val parts = smsManager.divideMessage(effectiveBody)
                    val sentList = ArrayList<PendingIntent>(List(parts.size) { sentIntent })
                    val delivList = deliveryIntent?.let { di -> ArrayList<PendingIntent>(List(parts.size) { di }) }
                    smsManager.sendMultipartTextMessage(dest, scAddr, parts, sentList, delivList)
                }
                else -> {
                    smsManager.sendTextMessage(dest, scAddr, effectiveBody, sentIntent, deliveryIntent)
                }
            }

            DeliveryReportStore.recordSentPending(
                requestId = requestId,
                destination = dest,
                messageBody = req.body.ifBlank { "${req.type.label} [${payloadBytes.size}B]" }
            )
            val dispatchSummary = if (req.type == SpecialSmsType.SILENT_TYPE_0 && req.body.isEmpty()) {
                "Dispatched via SmsManager (fallback 1-space body; public API cannot set TP-PID=0x40)"
            } else {
                "Dispatched via SmsManager"
            }
            log(requestId, req, dispatchSummary, preview, payloadHex, warnings, "SENT_PENDING")
            "SENT OK (${req.type.label})"
        } catch (e: SecurityException) {
            val msg = "PERMISSION DENIED: ${e.message ?: "SEND_SMS required"}"
            log(requestId, req, msg, preview, payloadHex, warnings, "PERM_DENIED")
            msg
        } catch (e: Exception) {
            val msg = "FAILED: ${e.message ?: e.javaClass.simpleName}"
            log(requestId, req, msg, preview, payloadHex, warnings, "FAILED")
            msg
        }
    }

    private fun log(
        requestId: Long,
        req: SpecialSmsRequest,
        summary: String,
        preview: String,
        payloadHex: String,
        warnings: List<String>,
        callbackStatus: String
    ) {
        val entry = SpecialSmsLogEntry(
            id = requestId,
            timestampMs = System.currentTimeMillis(),
            typeLabel = req.type.label,
            destination = req.destination,
            summary = summary,
            pduPreviewHex = preview,
            payloadHex = payloadHex,
            warnings = warnings,
            callbackStatus = callbackStatus
        )
        _history.update { listOf(entry) + it.take(49) }
        SpecialSmsLabStore.upsert(
            SpecialSmsLabRecord(
                id = entry.id,
                timestampMs = entry.timestampMs,
                typeLabel = entry.typeLabel,
                destination = entry.destination,
                summary = entry.summary,
                pduPreviewHex = entry.pduPreviewHex,
                payloadHex = payloadHex,
                warnings = warnings,
                callbackStatus = callbackStatus,
                deliveryPduHex = entry.deliveryPduHex
            )
        )
    }


    fun clearHistory() {
        _history.value = emptyList()
        SpecialSmsLabStore.clear()
    }
}