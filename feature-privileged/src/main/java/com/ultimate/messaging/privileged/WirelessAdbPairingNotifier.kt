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
    const val CHANNEL_ID = "wireless_adb_pairing_v2"
    const val EXTRA_CONNECT_PORT = "com.ultimate.messaging.privileged.extra.CONNECT_PORT"
    private const val NOTIFICATION_ID = 4192
    private const val PREFS_NAME = "wireless_adb_pairing_prefs"
    private const val KEY_KEEP_PAIRED_NOTIFICATION = "keep_paired_notification"
    private const val KEY_ACTIVE_PAIR_TAG = "active_pair_tag"
    private const val KEY_ACTIVE_PAIR_PORT = "active_pair_port"
    private const val KEY_ACTIVE_REQ_CODE = "active_req_code"

    private fun pairTag(port: Int) = "pair_$port"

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
        if (!canPostNotifications(context) || port <= 0) return
        ensureChannel(context)

        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val previousPort = prefs.getInt(KEY_ACTIVE_PAIR_PORT, -1).takeIf { it > 0 }
        val previousTag = prefs.getString(KEY_ACTIVE_PAIR_TAG, null)
        val previousRequestCode = prefs.getInt(KEY_ACTIVE_REQ_CODE, -1).takeIf { it > 0 }

        val currentTag = pairTag(port)
        val requestCode = NOTIFICATION_ID xor port

        if (previousPort != null && previousPort != port) {
            previousTag?.let { nm.cancel(it, NOTIFICATION_ID) }
            nm.cancel(NOTIFICATION_ID)
            nm.cancel(NOTIFICATION_ID + 1)
            previousRequestCode?.let { oldCode ->
                val staleIntent = Intent(context, WirelessAdbPairingReceiver::class.java).apply {
                    action = WirelessAdbPairingReceiver.ACTION_PAIR_REPLY
                }
                val noCreateFlags = PendingIntent.FLAG_NO_CREATE or (
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_IMMUTABLE else 0
                )
                PendingIntent.getBroadcast(context, oldCode, staleIntent, noCreateFlags)?.cancel()
            }
        }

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
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setOngoing(true)
            .setOnlyAlertOnce(previousPort == port)
            .addAction(replyAction)
            .build()

        prefs.edit()
            .putInt(KEY_ACTIVE_PAIR_PORT, port)
            .putString(KEY_ACTIVE_PAIR_TAG, currentTag)
            .putInt(KEY_ACTIVE_REQ_CODE, requestCode)
            .apply()

        nm.notify(currentTag, NOTIFICATION_ID, notification)
    }

    fun showPaired(context: Context, host: String, port: Int) {
        if (!canPostNotifications(context)) return
        ensureChannel(context)

        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.getString(KEY_ACTIVE_PAIR_TAG, null)?.let { nm.cancel(it, NOTIFICATION_ID) }
        nm.cancel(NOTIFICATION_ID + 1)

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Wireless ADB Paired")
            .setContentText("Authorized $host:$port")
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setAutoCancel(true)
            .build()

        prefs.edit()
            .remove(KEY_ACTIVE_PAIR_TAG)
            .remove(KEY_ACTIVE_PAIR_PORT)
            .remove(KEY_ACTIVE_REQ_CODE)
            .apply()

        nm.notify(NOTIFICATION_ID, notification)
    }

    fun showError(context: Context, host: String, port: Int, message: String) {
        if (!canPostNotifications(context)) return
        ensureChannel(context)

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val activePort = prefs.getInt(KEY_ACTIVE_PAIR_PORT, -1)
        if (port > 0 && activePort != port) {
            showPairingPrompt(context, host, port)
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("ADB Pairing Retry ($host:$port)")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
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
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.getString(KEY_ACTIVE_PAIR_TAG, null)?.let { nm.cancel(it, NOTIFICATION_ID) }
        prefs.edit()
            .remove(KEY_ACTIVE_PAIR_TAG)
            .remove(KEY_ACTIVE_PAIR_PORT)
            .remove(KEY_ACTIVE_REQ_CODE)
            .apply()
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