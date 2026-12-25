package com.ultimate.messaging.messages

import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Telephony
import android.telephony.SmsManager
import com.ultimate.messaging.pdu.DeliveryReportStore

object SmsSender {
    const val ACTION_SMS_SENT = "com.ultimate.messaging.SMS_SENT"
    const val ACTION_SMS_DELIVERED = "com.ultimate.messaging.SMS_DELIVERED"

    fun sendSms(
        context: Context,
        destination: String,
        body: String,
        subscriptionId: Int = -1,
        requestDeliveryReport: Boolean = true
    ): Result<String> {
        return try {
            val smsManager: SmsManager = if (subscriptionId >= 0) {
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

            val insertedUri = runCatching {
                val values = ContentValues().apply {
                    put(Telephony.Sms.ADDRESS, destination)
                    put(Telephony.Sms.BODY, body)
                    put(Telephony.Sms.DATE, System.currentTimeMillis())
                    put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_OUTBOX)
                    if (subscriptionId >= 0) {
                        put(Telephony.Sms.SUBSCRIPTION_ID, subscriptionId)
                    }
                }
                context.contentResolver.insert(Telephony.Sms.Outbox.CONTENT_URI, values)
            }.getOrNull()

            val reqBase = (System.currentTimeMillis() and 0x3FFF).toInt()
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

            val sentIntent = PendingIntent.getBroadcast(
                context,
                reqBase,
                Intent(context, SmsStatusReceiver::class.java).apply {
                    action = ACTION_SMS_SENT
                    putExtra("dest", destination)
                    putExtra("sub_id", subscriptionId)
                    insertedUri?.let { putExtra("msg_uri", it.toString()) }
                },
                flags
            )
            val deliveryIntent = if (requestDeliveryReport) {
                PendingIntent.getBroadcast(
                    context,
                    reqBase + 1,
                    Intent(context, SmsStatusReceiver::class.java).apply {
                        action = ACTION_SMS_DELIVERED
                        putExtra("dest", destination)
                        putExtra("sub_id", subscriptionId)
                        insertedUri?.let { putExtra("msg_uri", it.toString()) }
                    },
                    flags
                )
            } else null

            val parts = smsManager.divideMessage(body)
            if (parts.size > 1) {
                val sentList = ArrayList<PendingIntent>(parts.size).apply { repeat(parts.size) { add(sentIntent) } }
                val delList = deliveryIntent?.let { di ->
                    ArrayList<PendingIntent>(parts.size).apply { repeat(parts.size) { add(di) } }
                }
                smsManager.sendMultipartTextMessage(destination, null, parts, sentList, delList)
            } else {
                smsManager.sendTextMessage(destination, null, body, sentIntent, deliveryIntent)
            }

            DeliveryReportStore.record(
                destination = destination,
                messageBody = body,
                subscriptionId = subscriptionId,
                statusCode = -1,
                rawPduHex = null
            )

            Result.success("Queued to $destination")
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
