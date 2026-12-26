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
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        val mainHandler = Handler(Looper.getMainLooper())
        Thread {
            try {
                handleIntent(appContext, intent, mainHandler)
            } finally {
                pendingResult.finish()
            }
        }.start()
    }

    private fun handleIntent(context: Context, intent: Intent, mainHandler: Handler) {
        when (intent.action) {
            "com.ultimate.messaging.SMS_SENT" -> {
                val dest = intent.getStringExtra("dest").orEmpty()
                val body = intent.getStringExtra("body").orEmpty()
                val outboxId = intent.getLongExtra("outbox_id", -1L)
                val subId = intent.getIntExtra("sub_id", -1)

                if (resultCode == Activity.RESULT_OK) {
                    // Move from Outbox -> Sent if outboxId exists
                    if (outboxId > 0L) {
                        runCatching {
                            context.contentResolver.delete(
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
                        context.contentResolver.insert(Telephony.Sms.Sent.CONTENT_URI, values)
                    }
                    mainHandler.post {
                        Toast.makeText(context, "Sent OK to $dest", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    mainHandler.post {
                        Toast.makeText(context, "Send failed ($resultCode) to $dest", Toast.LENGTH_SHORT).show()
                    }
                }
            }

            "com.ultimate.messaging.SMS_DELIVERED" -> {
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
                    // Strictly distinguish 0x00 (Delivered) vs temporary/pending (e.g. switched off) vs failed
                    val statusMsg = when (decoded.statusCode) {
                        0x00 -> "Delivered (0x00) to $dest"
                        in 0x20..0x2F -> "Pending / Temporary (${decoded.statusLabel}) for $dest"
                        else -> "Not delivered (${decoded.statusLabel}) to $dest"
                    }
                    mainHandler.post {
                        Toast.makeText(context, statusMsg, Toast.LENGTH_SHORT).show()
                    }
                  } else {
                    val alreadyTracked = DeliveryReportStore.reports.value.any {
                        it.destination.filter(Char::isDigit).takeLast(10) ==
                            dest.filter(Char::isDigit).takeLast(10)
                    }
                    if (!alreadyTracked && dest.isNotBlank()) {
                        DeliveryReportStore.recordPending(
                            destination = dest,
                            messageBody = body.ifBlank { "[Delivery callback: no PDU extra]" }
                        )
                    }
                    mainHandler.post {
                        Toast.makeText(context, "Delivery callback received (no PDU attached) for $dest", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }
}
