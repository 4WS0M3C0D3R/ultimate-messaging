package com.ultimate.messaging.messages

import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Telephony
import android.telephony.SmsManager
import com.ultimate.messaging.pdu.DeliveryReportStore

object SmsSender {
    fun sendSms(
        context: Context,
        destination: String,
        body: String,
        subscriptionId: Int,
        requestDeliveryReport: Boolean
    ): Result<String> = runCatching {
        val smsManager = if (subscriptionId >= 0) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java).createForSubscriptionId(subscriptionId)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getSmsManagerForSubscriptionId(subscriptionId)
            }
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }
        }

        // 1. Insert into Outbox first so Outbox is populated while in-flight
        val outboxUri: Uri? = runCatching {
            val values = ContentValues().apply {
                put(Telephony.Sms.ADDRESS, destination)
                put(Telephony.Sms.BODY, body)
                put(Telephony.Sms.DATE, System.currentTimeMillis())
                put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_OUTBOX)
                if (subscriptionId >= 0) put(Telephony.Sms.SUBSCRIPTION_ID, subscriptionId)
            }
            context.contentResolver.insert(Telephony.Sms.Outbox.CONTENT_URI, values)
        }.getOrNull()
        val outboxId = outboxUri?.lastPathSegment?.toLongOrNull() ?: -1L

        val reqCode = (System.currentTimeMillis() and 0x7FFFFFFF).toInt()
        val sentFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        // Delivery PendingIntent MUST be FLAG_MUTABLE on Android 12+ so OS can attach "pdu" byte array
        val deliveryFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }

        val sentIntent = PendingIntent.getBroadcast(
            context,
            reqCode,
            Intent(context, SmsStatusReceiver::class.java).apply {
                action = "com.ultimate.messaging.SMS_SENT"
                putExtra("dest", destination)
                putExtra("body", body)
                putExtra("outbox_id", outboxId)
                putExtra("sub_id", subscriptionId)
            },
            sentFlags
        )

        val deliveryIntent = if (requestDeliveryReport) {
            DeliveryReportStore.recordPending(destination = destination, messageBody = body)
            PendingIntent.getBroadcast(
                context,
                reqCode + 1,
                Intent(context, SmsStatusReceiver::class.java).apply {
                    action = "com.ultimate.messaging.SMS_DELIVERED"
                    putExtra("dest", destination)
                    putExtra("body", body)
                },
                deliveryFlags
            )
        } else null

        val parts = smsManager.divideMessage(body)
        if (parts.size > 1) {
            val sentIntents = ArrayList<PendingIntent>().apply { repeat(parts.size) { add(sentIntent) } }
            val delIntents = if (deliveryIntent != null) {
                ArrayList<PendingIntent>().apply { repeat(parts.size) { add(deliveryIntent) } }
            } else null
            smsManager.sendMultipartTextMessage(destination, null, parts, sentIntents, delIntents)
        } else {
            smsManager.sendTextMessage(destination, null, body, sentIntent, deliveryIntent)
        }

        "Queued to $destination"
    }
}
