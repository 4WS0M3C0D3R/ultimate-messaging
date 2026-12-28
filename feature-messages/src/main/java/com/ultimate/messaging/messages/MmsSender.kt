package com.ultimate.messaging.messages

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Telephony
import android.telephony.SmsManager
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

object MmsSender {
    fun sendMms(
        context: Context,
        destination: String,
        body: String,
        subject: String = "",
        subscriptionId: Int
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

        val outDir = File(context.cacheDir, "mms_outbox").apply { mkdirs() }
        val pduFile = File(outDir, "send_${System.currentTimeMillis()}.pdu")
        val pduBytes = buildMinimalMSendReq(destination.trim(), subject.trim(), body)
        FileOutputStream(pduFile).use { it.write(pduBytes) }

        val contentUri: Uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            pduFile
        )

        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val sentPi = PendingIntent.getBroadcast(
            context,
            ((System.currentTimeMillis() xor destination.hashCode().toLong()) and 0x3FFFFFFF).toInt(),
            Intent(context, SmsStatusReceiver::class.java).apply {
                action = "com.ultimate.messaging.MMS_SENT"
                putExtra("dest", destination.trim())
                putExtra("body", body)
                putExtra("sub_id", subscriptionId)
            },
            flags
        )

        smsManager.sendMultimediaMessage(context, contentUri, null, null, sentPi)

        SmsRepository.writeMmsMessage(
            context = context,
            address = destination.trim(),
            body = body,
            subject = subject.trim(),
            subscriptionId = subscriptionId,
            messageBox = Telephony.Mms.MESSAGE_BOX_SENT,
            isIncoming = false
        )

        "MMS queued to $destination"
    }

    private fun buildMinimalMSendReq(to: String, subject: String, body: String): ByteArray {
        val out = ByteArrayOutputStream()
        // X-Mms-Message-Type: m-send-req (0x80)
        out.write(0x8C)
        out.write(0x80)
        // X-Mms-Transaction-Id
        out.write(0x98)
        out.write("tx-${System.currentTimeMillis()}".toByteArray(Charsets.US_ASCII))
        out.write(0x00)
        // X-Mms-MMS-Version: 1.2 (0x92)
        out.write(0x8D)
        out.write(0x92)
        // From: insert-address-token
        out.write(0x89)
        out.write(0x01)
        out.write(0x81)
        // To
        if (to.isNotBlank()) {
            out.write(0x97)
            out.write(to.toByteArray(Charsets.UTF_8))
            out.write(0x00)
        }
        // Subject
        if (subject.isNotBlank()) {
            out.write(0x96)
            out.write(subject.toByteArray(Charsets.UTF_8))
            out.write(0x00)
        }
        // Content-Type: text/plain (0x83)
        out.write(0x84)
        out.write(0x83)
        // Body payload
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        out.write(bodyBytes)
        return out.toByteArray()
    }
}