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
import com.ultimate.messaging.pdu.FeatureStealthPrefs

object SmsSender {
    fun sendSms(
        context: Context,
        destination: String,
        body: String,
        subscriptionId: Int,
        requestDeliveryReport: Boolean
    ): Result<String> = runCatching {
        FeatureStealthPrefs.checkAndUnhideIfMatched(context, body)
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

        val attemptId = System.currentTimeMillis()
        val baseReqCode = ((attemptId xor destination.hashCode().toLong()) and 0x3FFFFFFF).toInt()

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

        fun buildSentPi(reqCode: Int, partIndex: Int, partCount: Int): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                reqCode,
                Intent(context, SmsStatusReceiver::class.java).apply {
                    action = "com.ultimate.messaging.SMS_SENT"
                    putExtra("dest", destination)
                    putExtra("body", body)
                    putExtra("outbox_id", outboxId)
                    putExtra("sub_id", subscriptionId)
                    putExtra("attempt_id", attemptId)
                    putExtra("part_index", partIndex)
                    putExtra("part_count", partCount)
                },
                sentFlags
            )

        fun buildDeliveryPi(reqCode: Int, partIndex: Int, partCount: Int): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                reqCode,
                Intent(context, SmsStatusReceiver::class.java).apply {
                    action = "com.ultimate.messaging.SMS_DELIVERED"
                    putExtra("dest", destination)
                    putExtra("body", body)
                    putExtra("attempt_id", attemptId)
                    putExtra("part_index", partIndex)
                    putExtra("part_count", partCount)
                },
                deliveryFlags
            )

        if (requestDeliveryReport) {
            DeliveryReportStore.recordPending(
                destination = destination,
                messageBody = body,
                id = if (outboxId > 0L) outboxId else attemptId
            )
        }

        val parts = smsManager.divideMessage(body)
        val partCount = parts.size.coerceAtLeast(1)

        if (parts.size > 1) {
            val sentIntents = ArrayList<PendingIntent>(parts.size)
            val delIntents = if (requestDeliveryReport) ArrayList<PendingIntent>(parts.size) else null
            parts.indices.forEach { idx ->
                val partReq = baseReqCode + (idx * 4)
                sentIntents.add(buildSentPi(partReq, idx, partCount))
                delIntents?.add(buildDeliveryPi(partReq + 1, idx, partCount))
            }
            smsManager.sendMultipartTextMessage(destination, null, parts, sentIntents, delIntents)
        } else {
            val sentIntent = buildSentPi(baseReqCode, 0, 1)
            val deliveryIntent = if (requestDeliveryReport) {
                buildDeliveryPi(baseReqCode + 1, 0, 1)
            } else null
            smsManager.sendTextMessage(destination, null, body, sentIntent, deliveryIntent)
        }

        "Queued to $destination"
    }
}