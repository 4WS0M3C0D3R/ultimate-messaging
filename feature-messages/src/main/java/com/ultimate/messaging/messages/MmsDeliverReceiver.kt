package com.ultimate.messaging.messages

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class MmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val data = intent.getByteArrayExtra("data")
        Log.i("ULTIMATE_MMS", "WAP_PUSH received bytes=${data?.size ?: 0}")
    }
}
