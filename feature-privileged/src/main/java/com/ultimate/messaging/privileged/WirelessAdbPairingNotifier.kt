package com.ultimate.messaging.privileged

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat

object WirelessAdbPairingNotifier {
    const val EXTRA_CONNECT_PORT = "com.ultimate.messaging.privileged.extra.CONNECT_PORT"
    private const val CHANNEL_ID = "wireless_adb_pairing"
    private const val NOTIFICATION_ID = 4192
    private const val PREFS_NAME = "wireless_adb_pairing_prefs"
    private const val KEY_KEEP_PAIRED_NOTIFICATION = "keep_paired_notification"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Wireless ADB Pairing",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Inline 6-digit PIN entry for Wireless ADB pairing"
            }
            nm.createNotificationChannel(channel)
        }
    }

    fun showPairingPrompt(context: Context, host: String, port: Int) {
        if (!canPostNotifications(context)) return
        ensureChannel(context)

        val remoteInput = RemoteInput.Builder(WirelessAdbPairingReceiver.KEY_PAIRING_PIN)
            .setLabel("6-digit pairing PIN")
            .build()

        val connectPort = WirelessAdbClient.loadConfig(context).connectPort
        val replyIntent = Intent(context, WirelessAdbPairingReceiver::class.java).apply {
            action = WirelessAdbPairingReceiver.ACTION_PAIR_REPLY
            putExtra(WirelessAdbPairingReceiver.EXTRA_HOST, host)
            putExtra(WirelessAdbPairingReceiver.EXTRA_PORT, port)
            putExtra(EXTRA_CONNECT_PORT, connectPort)
        }

        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }

        val requestCode = NOTIFICATION_ID xor port
        val replyPendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode,
            replyIntent,
            flags
        )

        val replyAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_dialog_dialer,
            "Enter PIN",
            replyPendingIntent
        )
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(false)
            .build()

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Wireless ADB Pairing Ready")
            .setContentText("Target $host:$port — reply with 6-digit code")
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(true)
            .setOnlyAlertOnce(false)
            .addAction(replyAction)
            .build()

        context.getSystemService(NotificationManager::class.java)
            ?.notify(NOTIFICATION_ID, notification)
    }

    fun showPaired(context: Context, host: String, port: Int) {
        if (!canPostNotifications(context)) return
        ensureChannel(context)

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Wireless ADB Paired")
            .setContentText("Authorized $host:$port")
            .setAutoCancel(true)
            .build()

        context.getSystemService(NotificationManager::class.java)
            ?.notify(NOTIFICATION_ID, notification)
    }

    fun showError(context: Context, host: String, port: Int, message: String) {
        if (!canPostNotifications(context)) return
        showPairingPrompt(context, host, port)

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("ADB Pairing Retry ($host:$port)")
            .setContentText(message)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()

        context.getSystemService(NotificationManager::class.java)
            ?.notify(NOTIFICATION_ID + 1, notification)
    }

    fun isKeepPairedNotificationEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_KEEP_PAIRED_NOTIFICATION, true)

    fun setKeepPairedNotificationEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_KEEP_PAIRED_NOTIFICATION, enabled)
            .apply()
    }

    fun dismiss(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.cancel(NOTIFICATION_ID)
        nm.cancel(NOTIFICATION_ID + 1)
    }

    private fun canPostNotifications(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
}