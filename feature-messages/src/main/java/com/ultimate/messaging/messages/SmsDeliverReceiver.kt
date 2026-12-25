package com.ultimate.messaging.messages

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.util.Log

class SmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        for (msg in messages) {
            val hex = msg.pdu?.joinToString("") { "%02X".format(it) }.orEmpty()
            Log.i("ULTIMATE_SMS", "origin=${msg.originatingAddress} pduLen=${hex.length / 2} hex=$hex")
        }
    }
}
