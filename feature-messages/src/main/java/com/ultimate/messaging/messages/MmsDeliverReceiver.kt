package com.ultimate.messaging.messages

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.util.Log
import com.ultimate.messaging.pdu.IncomingCaptureStore

class MmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != null && action != Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION) return

        val data = intent.getByteArrayExtra("data")
            ?: intent.getByteArrayExtra("pdu")
            ?: intent.getByteArrayExtra("android.telephony.extra.PDU")
        val subId = intent.getIntExtra(
            "subscription",
            intent.getIntExtra("android.telephony.extra.SUBSCRIPTION_INDEX", -1)
        )
        val rawHex = data?.joinToString("") { "%02X".format(it) }.orEmpty()
        Log.i("ULTIMATE_MMS", "WAP_PUSH action=$action bytes=${data?.size ?: 0} subId=$subId")

        val parsed = parseWapPushMms(data).let { meta ->
            if ((data == null || data.isEmpty()) && meta.messageType == "m-notification-ind") {
                meta.copy(messageType = "wap-push-0b-empty")
            } else {
                meta
            }
        }
        IncomingCaptureStore.recordMmsEvent(
            messageType = parsed.messageType,
            transactionId = parsed.transactionId,
            from = parsed.from,
            contentLocation = parsed.contentLocation,
            sizeBytes = data?.size ?: 0,
            subscriptionId = subId,
            rawHex = rawHex
        )
    }

    private data class ParsedMmsMeta(
        val messageType: String,
        val transactionId: String,
        val from: String,
        val contentLocation: String
    )

    private fun parseWapPushMms(bytes: ByteArray?): ParsedMmsMeta {
        if (bytes == null || bytes.isEmpty()) {
            return ParsedMmsMeta("m-notification-ind", "", "", "")
        }
        val ascii = String(bytes, Charsets.ISO_8859_1)
        val urlMatch = Regex("""https?://[^\x00-\x1F\x7F\s]+""").find(ascii)?.value.orEmpty()
        val msgType = when {
            bytes.any { it == 0x82.toByte() } -> "m-notification-ind"
            bytes.any { it == 0x86.toByte() } -> "m-delivery-ind"
            bytes.any { it == 0x84.toByte() } -> "m-retrieve-conf"
            bytes.any { it == 0x8C.toByte() } && urlMatch.isNotEmpty() -> "m-notification-ind"
            else -> "wap-push-mms"
        }
        val txId = Regex("[A-Za-z0-9._-]{4,32}").findAll(ascii)
            .map { it.value }
            .firstOrNull { !it.startsWith("http") && !it.contains("vnd.wap") }
            .orEmpty()
        return ParsedMmsMeta(msgType, txId, "", urlMatch)
    }
}