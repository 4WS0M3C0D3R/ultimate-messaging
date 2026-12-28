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
import android.widget.Toast
import com.ultimate.messaging.pdu.DeliveryReportStore
import com.ultimate.messaging.pdu.StatusReportDecoder

class SmsStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val mainHandler = Handler(Looper.getMainLooper())
        val pendingResult = goAsync()
        val resultCodeSnapshot = resultCode

        Thread {
            try {
                when (intent.action) {
                    "com.ultimate.messaging.SMS_SENT",
                    "android.intent.action.SMS_SENT" -> {
                        val dest = intent.getStringExtra("dest").orEmpty()
                        val body = intent.getStringExtra("body").orEmpty()
                        val outboxId = intent.getLongExtra("outbox_id", -1L)
                        val subId = intent.getIntExtra("sub_id", -1)

                        if (resultCodeSnapshot == Activity.RESULT_OK) {
                            if (outboxId > 0L) {
                                runCatching {
                                    appContext.contentResolver.delete(
                                        ContentUris.withAppendedId(Telephony.Sms.Outbox.CONTENT_URI, outboxId),
                                        null,
                                        null
                                    )
                                }
                            }
                            runCatching {
                                val values = ContentValues().apply {
                                    put(Telephony.Sms.ADDRESS, dest)
                                    put(Telephony.Sms.BODY, body)
                                    put(Telephony.Sms.DATE, System.currentTimeMillis())
                                    put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_SENT)
                                    if (subId >= 0) put(Telephony.Sms.SUBSCRIPTION_ID, subId)
                                }
                                appContext.contentResolver.insert(Telephony.Sms.Sent.CONTENT_URI, values)
                            }
                            mainHandler.post {
                                Toast.makeText(appContext, "Sent OK to $dest", Toast.LENGTH_SHORT).show()
                            }
                        } else {
                            mainHandler.post {
                                Toast.makeText(appContext, "Send failed ($resultCodeSnapshot) to $dest", Toast.LENGTH_SHORT).show()
                            }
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
                        } else {
                            mainHandler.post {
                                Toast.makeText(appContext, "Delivery callback received (no PDU attached) for $dest", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }

                    "com.ultimate.messaging.MMS_SENT" -> {
                        val dest = intent.getStringExtra("dest").orEmpty()
                        val outboxMmsId = intent.getLongExtra("outbox_mms_id", -1L)
                        val subId = intent.getIntExtra("sub_id", -1)
                        val pduUri = intent.getStringExtra("pdu_uri")

                        if (resultCodeSnapshot == Activity.RESULT_OK) {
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
                            MmsSender.cleanupOutboxFile(appContext, pduUri)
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
            } finally {
                pendingResult.finish()
            }
        }.start()
    }
}