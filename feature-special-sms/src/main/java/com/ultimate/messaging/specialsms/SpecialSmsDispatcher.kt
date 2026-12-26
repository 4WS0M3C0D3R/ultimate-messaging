package com.ultimate.messaging.specialsms

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telephony.SmsManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

object SpecialSmsDispatcher {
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

    /**
     * Builds a diagnostic SMS-SUBMIT PDU preview hex showing the selected flags,
     * SMSC header, TP-PID, TP-DCS, VP, and payload length.
     */
    fun buildPduPreview(req: SpecialSmsRequest): String {
        val firstOctet = 0x01 or
            (if (req.rejectDuplicates) 0x04 else 0x00) or
            (if (req.validityPeriod != ValidityPeriodPreset.NONE) 0x10 else 0x00) or
            (if (req.requestStatusReport) 0x20 else 0x00) or
            (if (req.udhHex.isNotBlank()) 0x40 else 0x00) or
            (if (req.replyPath) 0x80 else 0x00)

        val vpPart = if (req.validityPeriod != ValidityPeriodPreset.NONE) {
            "%02X".format(req.validityPeriod.vpByte and 0xFF)
        } else {
            ""
        }
        val udhBytes = hexToBytes(req.udhHex)
        val payloadBytes = if (req.rawHexPayload.isNotBlank()) {
            hexToBytes(req.rawHexPayload)
        } else {
            req.body.toByteArray(Charsets.UTF_8)
        }
        val totalLen = udhBytes.size + payloadBytes.size
        val smscTag = if (req.smscAddress.isNotBlank()) "SMSC[${req.smscAddress}]" else "SMSC[DEFAULT]"

        return "$smscTag | FO=${"%02X".format(firstOctet)} | MR=00 | DA=${req.destination.ifBlank { "?" }} | " +
            "PID=${"%02X".format(req.pid and 0xFF)} | DCS=${"%02X".format(req.dcs and 0xFF)} | " +
            (if (vpPart.isNotEmpty()) "VP=$vpPart | " else "") +
            "UDL=${"%02X".format(totalLen and 0xFF)} | " +
            (if (udhBytes.isNotEmpty()) "UDH=${bytesToHex(udhBytes)} | " else "") +
            "DATA=${bytesToHex(payloadBytes).take(64)}"
    }

    @SuppressLint("MissingPermission")
    fun send(context: Context, req: SpecialSmsRequest): String {
        val dest = req.destination.trim()
        if (dest.isBlank()) return "ERROR: Destination number is required."

        val preview = buildPduPreview(req)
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
                (System.currentTimeMillis() and 0xFFFF).toInt(),
                Intent("android.intent.action.SMS_SENT"),
                flags
            )
            val deliveryIntent = if (req.requestStatusReport) {
                PendingIntent.getBroadcast(
                    context,
                    ((System.currentTimeMillis() + 1) and 0xFFFF).toInt(),
                    Intent("android.intent.action.SMS_DELIVERED"),
                    flags
                )
            } else null

            val scAddr = req.smscAddress.trim().ifBlank { null }

            when {
                req.useBinaryDataApi || req.type == SpecialSmsType.BINARY_DATA || req.type == SpecialSmsType.WAP_PUSH -> {
                    val data = if (req.rawHexPayload.isNotBlank()) {
                        hexToBytes(req.rawHexPayload)
                    } else {
                        req.body.toByteArray(Charsets.UTF_8)
                    }
                    val port = (req.destPort ?: req.type.defaultPort ?: 0).toShort()
                    smsManager.sendDataMessage(dest, scAddr, port, data, sentIntent, deliveryIntent)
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

            log(req, "Dispatched via SmsManager", preview)
            "SENT OK (${req.type.label})"
        } catch (e: SecurityException) {
            val msg = "PERMISSION DENIED: ${e.message ?: "SEND_SMS required"}"
            log(req, msg, preview)
            msg
        } catch (e: Exception) {
            val msg = "FAILED: ${e.message ?: e.javaClass.simpleName}"
            log(req, msg, preview)
            msg
        }
    }

    private fun log(req: SpecialSmsRequest, summary: String, preview: String) {
        val entry = SpecialSmsLogEntry(
            id = nextId.getAndIncrement(),
            timestampMs = System.currentTimeMillis(),
            typeLabel = req.type.label,
            destination = req.destination,
            summary = summary,
            pduPreviewHex = preview
        )
        _history.update { listOf(entry) + it.take(49) }
    }

    fun clearHistory() {
        _history.value = emptyList()
    }
}