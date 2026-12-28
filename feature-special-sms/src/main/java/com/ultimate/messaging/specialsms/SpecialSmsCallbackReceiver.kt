package com.ultimate.messaging.specialsms

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import com.ultimate.messaging.pdu.DeliveryReportStore

class SpecialSmsCallbackReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val reqId = intent.getLongExtra(SpecialSmsDispatcher.EXTRA_REQUEST_ID, -1L)
        val dest = intent.getStringExtra(SpecialSmsDispatcher.EXTRA_DESTINATION).orEmpty()
        val typeLabel = intent.getStringExtra(SpecialSmsDispatcher.EXTRA_TYPE_LABEL).orEmpty()
        val payloadHex = intent.getStringExtra(SpecialSmsDispatcher.EXTRA_PAYLOAD_HEX).orEmpty()
        val pduBytes = intent.getByteArrayExtra("pdu")
        val pduHex = pduBytes?.let { SpecialSmsDispatcher.bytesToHex(it) }

        when (intent.action) {
            SpecialSmsDispatcher.ACTION_SPECIAL_SMS_SENT -> {
                val status = if (resultCode == Activity.RESULT_OK) "SENT_OK" else "SENT_ERR($resultCode)"
                SpecialSmsDispatcher.updateCallbackStatus(reqId, status)
                DeliveryReportStore.recordSentResult(
                    requestId = reqId,
                    destination = dest,
                    resultCode = resultCode,
                    note = "$typeLabel | ${payloadHex.take(32)}"
                )
            }
            SpecialSmsDispatcher.ACTION_SPECIAL_SMS_DELIVERED -> {
                val status = if (resultCode == Activity.RESULT_OK) "DELIVERED" else "DELIV_ERR($resultCode)"
                SpecialSmsDispatcher.updateCallbackStatus(reqId, status, deliveryPduHex = pduHex)
                DeliveryReportStore.recordDeliveryCallback(
                    requestId = reqId,
                    destination = dest,
                    resultCode = resultCode,
                    rawPduHex = pduHex
                )
            }
        }
    }

    companion object {
        fun register(context: Context): SpecialSmsCallbackReceiver {
            val receiver = SpecialSmsCallbackReceiver()
            val filter = IntentFilter().apply {
                addAction(SpecialSmsDispatcher.ACTION_SPECIAL_SMS_SENT)
                addAction(SpecialSmsDispatcher.ACTION_SPECIAL_SMS_DELIVERED)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                context.registerReceiver(receiver, filter)
            }
            return receiver
        }
    }
}