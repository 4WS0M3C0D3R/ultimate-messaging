package com.ultimate.messaging.messages

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Telephony
import com.ultimate.messaging.pdu.DeliveryReportStore

class SmsStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val dest = intent.getStringExtra("dest")
        val uriStr = intent.getStringExtra("msg_uri")
        val subId = intent.getIntExtra("sub_id", -1)

        when (action) {
            SmsSender.ACTION_SMS_SENT -> {
                val ok = resultCode == Activity.RESULT_OK
                if (uriStr != null) {
                    runCatching {
                        val values = ContentValues().apply {
                            put(
                                Telephony.Sms.TYPE,
                                if (ok) Telephony.Sms.MESSAGE_TYPE_SENT else Telephony.Sms.MESSAGE_TYPE_FAILED
                            )
                            put(Telephony.Sms.ERROR_CODE, if (ok) 0 else resultCode)
                        }
                        context.contentResolver.update(Uri.parse(uriStr), values, null, null)
                    }
                }
                DeliveryReportStore.updateLatestForDestination(
                    destination = dest,
                    statusCode = if (ok) -2 else resultCode,
                    rawPduHex = null
                )
            }

            SmsSender.ACTION_SMS_DELIVERED -> {
                val pduBytes = intent.getByteArrayExtra("pdu")
                val hex = pduBytes?.joinToString("") { "%02X".format(it) }
                val statusByte = intent.getIntExtra("status", if (resultCode == Activity.RESULT_OK) 0 else resultCode)
                if (uriStr != null) {
                    runCatching {
                        val values = ContentValues().apply {
                            put(Telephony.Sms.STATUS, statusByte)
                            put(Telephony.Sms.DATE_SENT, System.currentTimeMillis())
                        }
                        context.contentResolver.update(Uri.parse(uriStr), values, null, null)
                    }
                }
                DeliveryReportStore.updateLatestForDestination(
                    destination = dest,
                    statusCode = statusByte,
                    rawPduHex = hex
                )
            }
        }
    }
}
