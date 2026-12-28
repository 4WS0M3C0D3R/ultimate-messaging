package com.ultimate.messaging.messages

import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Telephony
import android.util.Log
import com.ultimate.messaging.pdu.IncomingCaptureStore

class SmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        val subId = intent.getIntExtra(
            "subscription",
            intent.getIntExtra("android.telephony.extra.SUBSCRIPTION_INDEX", -1)
        )
        val pendingResult = goAsync()

        Thread {
            try {
                val grouped = messages.groupBy { it.originatingAddress.orEmpty() }
                for ((origin, parts) in grouped) {
                    val body = parts.joinToString("") { it.displayMessageBody.orEmpty() }
                    val hex = parts.joinToString("") { msg ->
                        msg.pdu?.joinToString("") { "%02X".format(it) }.orEmpty()
                    }
                    val ts = parts.firstOrNull()?.timestampMillis ?: System.currentTimeMillis()
                    Log.i("ULTIMATE_SMS", "origin=$origin subId=$subId pduLen=${hex.length / 2}")

                    IncomingCaptureStore.recordSmsDeliver(
                        originator = origin.ifBlank { "UNKNOWN" },
                        body = body,
                        subscriptionId = subId,
                        rawPduHex = hex
                    )

                    if (isDefaultSmsApp(context)) {
                        runCatching {
                            val values = ContentValues().apply {
                                put(Telephony.Sms.ADDRESS, origin)
                                put(Telephony.Sms.BODY, body)
                                put(Telephony.Sms.DATE, ts)
                                put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_INBOX)
                                put(Telephony.Sms.READ, 0)
                                if (subId >= 0) put(Telephony.Sms.SUBSCRIPTION_ID, subId)
                            }
                            context.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values)
                        }
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }.start()
    }

    private fun isDefaultSmsApp(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            context.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_SMS) == true
        } else {
            Telephony.Sms.getDefaultSmsPackage(context) == context.packageName
        }
}