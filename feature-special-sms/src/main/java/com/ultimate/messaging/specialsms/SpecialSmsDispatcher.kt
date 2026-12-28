package com.ultimate.messaging.specialsms

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telephony.SmsManager
import com.ultimate.messaging.pdu.DeliveryReportStore
import com.ultimate.messaging.pdu.IncomingCaptureStore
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

    fun hexToBytes(hex: String): ByteArray {
        val clean = hex.replace(Regex("[^0-9A-Fa-f]"), "")
        if (clean.isEmpty() || clean.length % 2 != 0) return ByteArray(0)
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02X".format(it) }

    fun parseHexByte(input: String, fallback: Int): Int {
        val clean = input.replace(Regex("[^0-9A-Fa-f]"), "")
        if (clean.isEmpty()) return fallback
        return clean.takeLast(2).toIntOrNull(16) ?: fallback
    }

    /**
     * Builds synthetic/OMA-style MMS header bytes for decoder & probe testing.
     * Note: HushSMS Ping uses 8C969831323334008D93BE3132333400.
     */
    fun buildMmsHeaderBytes(req: SpecialSmsRequest): ByteArray {
        val txId = req.mmsTransactionId.toByteArray(Charsets.UTF_8)
        val cancelId = req.mmsCancelId.toByteArray(Charsets.UTF_8)
        val loc = req.mmsContentLocation.toByteArray(Charsets.UTF_8)

        return buildList<Byte> {
            add(0x8C.toByte())
            add(req.mmsKind.code.toByte())

            add(0x98.toByte())
            txId.forEach { add(it) }
            add(0x00)

            add(0x8D.toByte())
            add((req.mmsVersionByte and 0xFF).toByte())

            if (req.mmsCancelId.isNotBlank()) {
                add(0xBE.toByte())
                cancelId.forEach { add(it) }
                add(0x00)
            }

            if (req.mmsContentLocation.isNotBlank()) {
                add(0x83.toByte())
                loc.forEach { add(it) }
                add(0x00)
            }
        }.toByteArray()
    }

    /**
     * Wraps a payload in a minimal connectionless WSP Push header:
     * [TID] [0x06 Push PDU] [HeadersLen] [Content-Type: application/vnd.wap.mms-message (0xB4)]
     */
    fun wrapWspPush(tid: Int, payload: ByteArray, contentTypeCode: Int = 0xB4): ByteArray {
        val headers = byteArrayOf(contentTypeCode.toByte())
        val out = ByteArray(1 + 1 + 1 + headers.size + payload.size)
        out[0] = (tid and 0xFF).toByte()
        out[1] = 0x06
        out[2] = headers.size.toByte()
        headers.copyInto(out, 3)
        payload.copyInto(out, 3 + headers.size)
        return out
    }

    fun buildBinaryPayload(req: SpecialSmsRequest): ByteArray {
        val base = when {
            req.rawHexPayload.isNotBlank() -> hexToBytes(req.rawHexPayload)
            req.type == SpecialSmsType.HUSHSMS_MMS_PING ->
                hexToBytes("8C969831323334008D93BE3132333400")
            req.type in setOf(
                SpecialSmsType.MMS_NOTIFICATION_IND,
                SpecialSmsType.MMS_DELIVERY_IND,
                SpecialSmsType.MMS_READ_ORIG_IND,
                SpecialSmsType.MMS_SEND_REQ_HDR,
                SpecialSmsType.LAB_LOOPBACK_MMS
            ) -> buildMmsHeaderBytes(req)
            req.type == SpecialSmsType.WAP_PUSH_SI -> {
                val xml = "<si><indication href=\"${req.mmsContentLocation.ifBlank { "https://example.invalid" }}\">${req.body.ifBlank { "SI" }}</indication></si>"
                xml.toByteArray(Charsets.UTF_8)
            }
            req.type == SpecialSmsType.WAP_PUSH_SL -> {
                val xml = "<sl href=\"${req.mmsContentLocation.ifBlank { "https://example.invalid" }}\"/>"
                xml.toByteArray(Charsets.UTF_8)
            }
            else -> req.body.toByteArray(Charsets.UTF_8)
        }

        val withUdh = if (req.udhHex.isNotBlank()) {
            val udh = hexToBytes(req.udhHex)
            udh + base
        } else {
            base
        }

        val isWspCategory = req.type.category == SpecialTransportCategory.WAP_PUSH ||
            req.type.category == SpecialTransportCategory.MMS_PROBES
        return if (isWspCategory && req.wrapInWspPush && req.type != SpecialSmsType.LAB_LOOPBACK_MMS) {
            wrapWspPush(req.wspTransactionId, withUdh)
        } else {
            withUdh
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

        return "$smscTag | $portTag" +
            "FO=${"%02X".format(firstOctet)} | PID=${"%02X".format(req.pid and 0xFF)} | " +
            "DCS=${"%02X".format(req.dcs and 0xFF)} | ${vpPart}LEN=${payloadBytes.size}B | " +
            "DATA=${bytesToHex(payloadBytes).take(96)}"
    }

    fun updateCallbackStatus(requestId: Long, status: String) {
        if (requestId <= 0L) return
        _history.update { list ->
            list.map { entry ->
                if (entry.id == requestId) entry.copy(callbackStatus = status) else entry
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun send(context: Context, req: SpecialSmsRequest): String {
        val requestId = nextId.getAndIncrement()
        val preview = buildPduPreview(req)
        val payloadBytes = buildBinaryPayload(req)
        val payloadHex = bytesToHex(payloadBytes)

        if (req.type == SpecialSmsType.LAB_LOOPBACK_MMS) {
            val rawMmsHex = if (req.rawHexPayload.isNotBlank()) {
                req.rawHexPayload.replace(Regex("[^0-9A-Fa-f]"), "").uppercase()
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
            log(requestId, req, "Injected into IncomingCaptureStore (local lab)", preview, "INJECTED")
            return "INJECTED MMS (${rawMmsHex.length / 2}B)"
        }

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

            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0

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
                req.type == SpecialSmsType.PORT_16BIT_DATA ||
                req.type == SpecialSmsType.VCARD_PUSH ||
                req.type == SpecialSmsType.OTA_PROVISIONING

            when {
                useBinary -> {
                    val port = (req.destPort ?: req.type.defaultPort ?: 2948).toShort()
                    smsManager.sendDataMessage(dest, scAddr, port, payloadBytes, sentIntent, deliveryIntent)
                }
                req.isMultipart && req.body.length > 160 -> {
                    val parts = smsManager.divideMessage(req.body)
                    val sentList = ArrayList<PendingIntent>(List(parts.size) { sentIntent })
                    val delivList = deliveryIntent?.let { di -> ArrayList<PendingIntent>(List(parts.size) { di }) }
                    smsManager.sendMultipartTextMessage(dest, scAddr, parts, sentList, delivList)
                }
                else -> {
                    smsManager.sendTextMessage(dest, scAddr, req.body, sentIntent, deliveryIntent)
                }
            }

            DeliveryReportStore.recordSentPending(
                requestId = requestId,
                destination = dest,
                messageBody = req.body.ifBlank { "${req.type.label} [${payloadBytes.size}B]" }
            )
            log(requestId, req, "Dispatched via SmsManager", preview, "SENT_PENDING")
            "SENT OK (${req.type.label})"
        } catch (e: SecurityException) {
            val msg = "PERMISSION DENIED: ${e.message ?: "SEND_SMS required"}"
            log(requestId, req, msg, preview, "PERM_DENIED")
            msg
        } catch (e: Exception) {
            val msg = "FAILED: ${e.message ?: e.javaClass.simpleName}"
            log(requestId, req, msg, preview, "FAILED")
            msg
        }
    }

    private fun log(
        requestId: Long,
        req: SpecialSmsRequest,
        summary: String,
        preview: String,
        callbackStatus: String
    ) {
        val entry = SpecialSmsLogEntry(
            id = requestId,
            timestampMs = System.currentTimeMillis(),
            typeLabel = req.type.label,
            destination = req.destination,
            summary = summary,
            pduPreviewHex = preview,
            callbackStatus = callbackStatus
        )
        _history.update { listOf(entry) + it.take(49) }
    }

    fun clearHistory() {
        _history.value = emptyList()
    }
}