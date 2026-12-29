package com.ultimate.messaging.messages

import android.app.PendingIntent
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Telephony
import android.telephony.SmsManager
import androidx.core.content.FileProvider
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import com.ultimate.messaging.pdu.FeatureStealthPrefs

object MmsSender {
    const val DEFAULT_MAX_TOTAL_BYTES = 1_048_576L // 1 MB budget

    fun sendMms(
        context: Context,
        destination: String,
        body: String,
        subject: String = "",
        attachments: List<MmsAttachment> = emptyList(),
        subscriptionId: Int,
        maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES
    ): Result<String> = runCatching {
        FeatureStealthPrefs.checkAndUnhideIfMatched(context, body)
        val totalAttachmentBytes = attachments.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        require(totalAttachmentBytes <= maxTotalBytes) {
            "Attachments exceed ${maxTotalBytes / 1024} KB MMS limit (${totalAttachmentBytes / 1024} KB)"
        }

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

        val outboxUri = SmsRepository.writeMmsMessage(
            context = context,
            address = destination.trim(),
            body = body,
            subject = subject.trim(),
            attachments = attachments,
            subscriptionId = subscriptionId,
            messageBox = Telephony.Mms.MESSAGE_BOX_OUTBOX,
            isIncoming = false
        )
        val outboxId = outboxUri?.let { ContentUris.parseId(it) } ?: -1L

        val outDir = File(context.cacheDir, "mms_outbox").apply { mkdirs() }
        val pduFile = File(outDir, "send_${System.currentTimeMillis()}.pdu")
        BufferedOutputStream(FileOutputStream(pduFile), 16 * 1024).use { out ->
            writeMSendReqStream(
                out = out,
                to = destination.trim(),
                subject = subject.trim(),
                body = body,
                attachments = attachments,
                context = context
            )
        }

        val contentUri: Uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            pduFile
        )

        val attemptId = UUID.randomUUID().toString()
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
                putExtra("attempt_id", attemptId)
                putExtra("dest", destination.trim())
                putExtra("body", body)
                putExtra("outbox_mms_id", outboxId)
                putExtra("sub_id", subscriptionId)
                putExtra("pdu_uri", contentUri.toString())
            },
            flags
        )

        smsManager.sendMultimediaMessage(context, contentUri, null, null, sentPi)

        if (attachments.isEmpty()) "MMS queued to $destination"
        else "MMS (${attachments.size} file(s)) queued to $destination"
    }

    fun cleanupOutboxFile(context: Context, uriString: String?) {
        if (uriString.isNullOrBlank()) return
        runCatching {
            val uri = Uri.parse(uriString)
            val fileName = uri.lastPathSegment?.substringAfterLast('/') ?: return
            val file = File(File(context.cacheDir, "mms_outbox"), fileName)
            if (file.exists()) file.delete()
        }
    }

    private fun writeMSendReqStream(
        out: BufferedOutputStream,
        to: String,
        subject: String,
        body: String,
        attachments: List<MmsAttachment>,
        context: Context
    ) {
        out.write(0x8C); out.write(0x80) // X-Mms-Message-Type: m-send-req
        out.write(0x98)
        out.write("tx-${System.currentTimeMillis()}".toByteArray(Charsets.US_ASCII))
        out.write(0x00)
        out.write(0x8D); out.write(0x92) // MMS-Version 1.2
        out.write(0x89); out.write(0x01); out.write(0x81) // From: insert-address-token
        if (to.isNotBlank()) {
            out.write(0x97)
            out.write(to.toByteArray(Charsets.UTF_8))
            out.write(0x00)
        }
        if (subject.isNotBlank()) {
            out.write(0x96)
            out.write(subject.toByteArray(Charsets.UTF_8))
            out.write(0x00)
        }

        val hasBody = body.isNotBlank()
        if (!hasBody && attachments.isEmpty()) {
            out.write(0x84); out.write(0x83)
            return
        }
        if (hasBody && attachments.isEmpty()) {
            out.write(0x84); out.write(0x83)
            out.write(body.toByteArray(Charsets.UTF_8))
            return
        }

        val partCount = (if (hasBody) 1 else 0) + attachments.size
        out.write(0x84); out.write(0xA3) // multipart/mixed
        writeUintVar(out, partCount)

        if (hasBody) {
            val bodyBytes = body.toByteArray(Charsets.UTF_8)
            val ct = byteArrayOf((0x03 or 0x80).toByte())
            val hdr = buildPartHeader("body.txt")
            writeUintVar(out, ct.size)
            writeUintVar(out, hdr.size)
            out.write(ct)
            out.write(hdr)
            out.write(bodyBytes)
        }

        attachments.forEachIndexed { idx, att ->
            val safeName = att.displayName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "part_$idx" }
            val ct = encodeContentType(att.mimeType)
            val hdr = buildPartHeader(safeName)
            val size = att.sizeBytes.coerceAtLeast(0L).toInt()
            writeUintVar(out, ct.size)
            writeUintVar(out, hdr.size)
            out.write(ct)
            out.write(hdr)
            context.contentResolver.openInputStream(att.uri)?.use { input ->
                input.copyTo(out, bufferSize = 16 * 1024)
            } ?: error("Unable to read attachment: ${att.displayName}")
            if (size == 0) out.flush()
        }
    }

    private fun buildPartHeader(name: String): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x8E) // Content-Location
        out.write(name.toByteArray(Charsets.UTF_8))
        out.write(0x00)
        return out.toByteArray()
    }

    private fun encodeContentType(mime: String): ByteArray {
        val code = when (mime.lowercase()) {
            "text/plain" -> 0x03
            "text/x-vcalendar", "text/calendar" -> 0x06
            "text/x-vcard" -> 0x07
            "image/gif" -> 0x1D
            "image/jpeg", "image/jpg" -> 0x1E
            "image/tiff" -> 0x1F
            "image/png" -> 0x20
            "image/vnd.wap.wbmp" -> 0x21
            "application/xml" -> 0x27
            "text/xml" -> 0x28
            else -> null
        }
        return if (code != null) byteArrayOf((code or 0x80).toByte())
        else (mime + "\u0000").toByteArray(Charsets.UTF_8)
    }

    private fun writeUintVar(out: BufferedOutputStream, value: Int) {
        var v = value.coerceAtLeast(0)
        val stack = ArrayDeque<Int>()
        stack.addFirst(v and 0x7F)
        v = v ushr 7
        while (v > 0) {
            stack.addFirst((v and 0x7F) or 0x80)
            v = v ushr 7
        }
        stack.forEach { out.write(it) }
    }
}