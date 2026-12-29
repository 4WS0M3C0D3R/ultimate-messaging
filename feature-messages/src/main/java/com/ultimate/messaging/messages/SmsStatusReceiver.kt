package com.ultimate.messaging.messages

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import android.util.Log
import android.widget.Toast
import com.ultimate.messaging.pdu.DeliveryReportStore
import com.ultimate.messaging.pdu.StatusReportDecoder
import java.util.concurrent.ConcurrentHashMap

class SmsStatusReceiver : BroadcastReceiver() {
    companion object {
        private const val TAG = "SmsStatusReceiver"
        private val recentSentOutcomes = ConcurrentHashMap<String, Pair<Int, Long>>()
    }

    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val mainHandler = Handler(Looper.getMainLooper())
        val pendingResult = goAsync()
        val resultCodeSnapshot = resultCode

        Thread {
            try {
                val action = intent.action.orEmpty()
                val attemptId = intent.getStringExtra("attempt_id").orEmpty()
                Log.d(TAG, "action=$action result=$resultCodeSnapshot attempt=$attemptId")

                when (action) {
                    "com.ultimate.messaging.SMS_SENT",
                    "android.intent.action.SMS_SENT" -> {
                        val dest = intent.getStringExtra("dest").orEmpty()
                        val body = intent.getStringExtra("body").orEmpty()
                        val outboxId = intent.getLongExtra("outbox_id", -1L)
                        val subId = intent.getIntExtra("sub_id", -1)
                        val isLastPart = intent.getBooleanExtra("is_last_part", true)

                        val key = if (attemptId.isNotBlank()) "SMS_SENT:$attemptId" else "SMS_SENT:$dest:${body.hashCode()}"
                        val now = System.currentTimeMillis()
                        recentSentOutcomes.entries.removeIf { now - it.value.second > 30_000L }

                        if (resultCodeSnapshot == Activity.RESULT_OK) {
                            recentSentOutcomes[key] = resultCodeSnapshot to now
                            if (outboxId > 0L) {
                                runCatching {
                                    appContext.contentResolver.delete(
                                        ContentUris.withAppendedId(Telephony.Sms.Outbox.CONTENT_URI, outboxId),
                                        null,
                                        null
                                    )
                                }
                            }
                            if (isLastPart) {
                                runCatching {
                                    val values = ContentValues().apply {
                                        put(Telephony.Sms.ADDRESS, dest)
                                        put(Telephony.Sms.BODY, body)
                                        put(Telephony.Sms.DATE, now)
                                        put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_SENT)
                                        if (subId >= 0) put(Telephony.Sms.SUBSCRIPTION_ID, subId)
                                    }
                                    appContext.contentResolver.insert(Telephony.Sms.Sent.CONTENT_URI, values)
                                }
                                mainHandler.post {
                                    Toast.makeText(appContext, "Sent OK to $dest", Toast.LENGTH_SHORT).show()
                                }
                            }
                        } else {
                            val prev = recentSentOutcomes[key]
                            val alreadySucceededRecently = prev != null &&
                                prev.first == Activity.RESULT_OK &&
                                (now - prev.second) < 10_000L
                            if (!alreadySucceededRecently && isLastPart) {
                                mainHandler.post {
                                    Toast.makeText(
                                        appContext,
                                        "Send failed ($resultCodeSnapshot) to $dest",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        }

                        if (isLastPart) {
                            DeliveryReportStore.recordSentOutcome(
                                requestId = outboxId.takeIf { it > 0L } ?: 0L,
                                destination = dest,
                                resultCode = resultCodeSnapshot,
                                note = body.take(80)
                            )
                        }
                    }

                    "com.ultimate.messaging.SMS_DELIVERED",
                    "android.intent.action.SMS_DELIVERED" -> {
                        val dest = intent.getStringExtra("dest").orEmpty()
                        val body = intent.getStringExtra("body").orEmpty()
                        val pdu = intent.getByteArrayExtra("pdu")
                        val hex = pdu?.joinToString("") { "%02X".format(it) }.orEmpty()

                        if (hex.isNotBlank()) {
                            val decoded = StatusReportDecoder.decodeHex(hex)
                            DeliveryReportStore.recordDeliveryPdu(
                                destination = dest,
                                messageBody = body,
                                rawPduHex = hex
                            )
                            val statusMsg = when (decoded.statusCode) {
                                0x00 -> "Delivered (0x00) to $dest"
                                in 0x20..0x2F -> "Pending / Temporary (${decoded.statusLabel}) for $dest"
                                else -> "Not delivered (${decoded.statusLabel}) to $dest"
                            }
                            mainHandler.post {
                                Toast.makeText(appContext, statusMsg, Toast.LENGTH_SHORT).show()
                            }
                        } else if (resultCodeSnapshot == Activity.RESULT_OK) {
                            DeliveryReportStore.recordDeliveryCallback(
                                destination = dest,
                                resultCode = Telephony.Sms.STATUS_COMPLETE,
                                rawPduHex = null,
                                note = body.take(80)
                            )
                            mainHandler.post {
                                Toast.makeText(appContext, "Delivered to $dest", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }

                    "com.ultimate.messaging.MMS_SENT" -> {
                        val dest = intent.getStringExtra("dest").orEmpty()
                        val outboxMmsId = intent.getLongExtra("outbox_mms_id", -1L)
                        val subId = intent.getIntExtra("sub_id", -1)
                        val pduUri = intent.getStringExtra("pdu_uri")
                        val key = if (attemptId.isNotBlank()) "MMS_SENT:$attemptId" else "MMS_SENT:$outboxMmsId"
                        val now = System.currentTimeMillis()
                        recentSentOutcomes.entries.removeIf { now - it.value.second > 30_000L }

                        if (resultCodeSnapshot == Activity.RESULT_OK) {
                            recentSentOutcomes[key] = resultCodeSnapshot to now
                            if (outboxMmsId > 0L) {
                                runCatching {
                                    SmsRepository.promoteOutboxMmsToSent(appContext, outboxMmsId, subId)
                                }
                            }
                            MmsSender.cleanupOutboxFile(appContext, pduUri)
                            mainHandler.post {
                                Toast.makeText(appContext, "MMS sent to $dest", Toast.LENGTH_SHORT).show()
                            }
                        } else {
                            val prev = recentSentOutcomes[key]
                            val alreadySucceededRecently = prev != null &&
                                prev.first == Activity.RESULT_OK &&
                                (now - prev.second) < 10_000L
                            if (!alreadySucceededRecently) {
                                mainHandler.post {
                                    Toast.makeText(
                                        appContext,
                                        "MMS send failed ($resultCodeSnapshot) to $dest",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        }
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }.start()
    }
}