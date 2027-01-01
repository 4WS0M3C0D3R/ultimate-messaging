package com.ultimate.messaging.specialsms

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Telephony
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.ultimate.messaging.pdu.DeliveryReportStore
import com.ultimate.messaging.pdu.SpecialSmsLabStore

class SpecialSmsCallbackReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        com.ultimate.messaging.pdu.DeliveryLabPersistence.ensureContext(context.applicationContext)
        val reqId = intent.getLongExtra(SpecialSmsDispatcher.EXTRA_REQUEST_ID, -1L)
        val dest = intent.getStringExtra(SpecialSmsDispatcher.EXTRA_DESTINATION).orEmpty()
        val typeLabel = intent.getStringExtra(SpecialSmsDispatcher.EXTRA_TYPE_LABEL).orEmpty()
        val payloadHex = intent.getStringExtra(SpecialSmsDispatcher.EXTRA_PAYLOAD_HEX).orEmpty()
        val pduBytes = intent.getByteArrayExtra("pdu")
            ?: intent.getByteArrayExtra("android.telephony.extra.PDU")
        val pduHex = pduBytes?.let { SpecialSmsDispatcher.bytesToHex(it) }
        val errorCode = if (intent.hasExtra("errorCode")) intent.getIntExtra("errorCode", 0) else null

        when (intent.action) {
            SpecialSmsDispatcher.ACTION_SPECIAL_SMS_SENT -> {
                val status = if (resultCode == Activity.RESULT_OK) "SENT_OK" else "SENT_ERR($resultCode)"
                SpecialSmsDispatcher.updateCallbackStatus(reqId, status)
                SpecialSmsLabStore.updateCallbackStatus(reqId, status)
                DeliveryReportStore.recordSentOutcome(
                    requestId = reqId,
                    destination = dest,
                    resultCode = resultCode,
                    errorCode = errorCode,
                    note = "$typeLabel | ${payloadHex.take(32)}"
                )
            }
            SpecialSmsDispatcher.ACTION_SPECIAL_SMS_DELIVERED -> {
                val status = if (resultCode == Activity.RESULT_OK) "DELIVERED" else "DELIV_ERR($resultCode)"
                SpecialSmsDispatcher.updateCallbackStatus(reqId, status, deliveryPduHex = pduHex)
                SpecialSmsLabStore.updateCallbackStatus(reqId, status, deliveryPduHex = pduHex)
                val normalizedStatus = if (pduHex == null && resultCode == Activity.RESULT_OK) {
                    Telephony.Sms.STATUS_COMPLETE
                } else {
                    resultCode
                }
                DeliveryReportStore.recordDeliveryCallback(
                    requestId = reqId,
                    destination = dest,
                    resultCode = normalizedStatus,
                    rawPduHex = pduHex,
                    note = "$typeLabel | ${payloadHex.take(32)}"
                )
                postDeliveryNotification(
                    context = context,
                    reqId = reqId,
                    dest = dest,
                    status = status,
                    typeLabel = typeLabel
                )
            }
        }
    }

    private fun postDeliveryNotification(
        context: Context,
        reqId: Long,
        dest: String,
        status: String,
        typeLabel: String
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val channelId = "special_sms_delivery"
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            nm.getNotificationChannel(channelId) == null
        ) {
            val channel = NotificationChannel(
                channelId,
                "Special SMS Delivery",
                NotificationManager.IMPORTANCE_HIGH
            )
            nm.createNotificationChannel(channel)
        }

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("$typeLabel: $status")
            .setContentText("To $dest (req #$reqId)")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()

        NotificationManagerCompat.from(context).notify(
            (reqId and 0x7FFFFFFF).toInt(),
            notification
        )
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