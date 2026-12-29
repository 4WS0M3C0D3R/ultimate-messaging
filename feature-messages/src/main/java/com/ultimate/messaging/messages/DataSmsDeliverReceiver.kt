package com.ultimate.messaging.messages

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.util.Log
import com.ultimate.messaging.pdu.IncomingCaptureStore
import com.ultimate.messaging.specialsms.SpecialSmsDispatcher

class DataSmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.DATA_SMS_RECEIVED_ACTION) return

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        val subId = intent.getIntExtra(
            "subscription",
            intent.getIntExtra("android.telephony.extra.SUBSCRIPTION_INDEX", -1)
        )
        val port = intent.data?.port ?: -1
        val pendingResult = goAsync()

        Thread {
            try {
                val grouped = messages.groupBy { it.originatingAddress.orEmpty() }
                for ((origin, parts) in grouped) {
                    val payloadBytes = parts.fold(ByteArray(0)) { acc, msg ->
                        acc + (msg.userData ?: ByteArray(0))
                    }
                    val hex = if (payloadBytes.isNotEmpty()) {
                        SpecialSmsDispatcher.bytesToHex(payloadBytes)
                    } else {
                        parts.joinToString("") { msg ->
                            msg.pdu?.let { SpecialSmsDispatcher.bytesToHex(it) }.orEmpty()
                        }
                    }
                    val body = parts.joinToString("") { it.displayMessageBody.orEmpty() }
                        .ifBlank { "DATA_SMS port=$port (${payloadBytes.size}B)" }

                    Log.i("ULTIMATE_DATA_SMS", "origin=$origin subId=$subId port=$port bytes=${payloadBytes.size}")

                    IncomingCaptureStore.recordSmsDeliver(
                        originator = origin.ifBlank { "UNKNOWN" },
                        body = body,
                        subscriptionId = subId,
                        rawPduHex = hex
                    )
                }
            } finally {
                pendingResult.finish()
            }
        }.start()
    }
}