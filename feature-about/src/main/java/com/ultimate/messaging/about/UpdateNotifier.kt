package com.ultimate.messaging.about

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object UpdateNotifier {
    const val CHANNEL_ID = "update_available_channel"
    const val NOTIFICATION_ID = 4110
    const val EXTRA_OPEN_ABOUT_TAB = "com.ultimate.messaging.extra.OPEN_ABOUT_TAB"

    private val _availableUpdate = MutableStateFlow<ReleaseAssetOption?>(null)
    val availableUpdate: StateFlow<ReleaseAssetOption?> = _availableUpdate.asStateFlow()

    fun syncPendingFromPrefs(context: Context) {
        if (_availableUpdate.value == null) {
            _availableUpdate.value = AutoUpdatePrefs.getPendingUpdate(context)
        }
    }

    fun dismissPopup(context: Context, clearPending: Boolean = false) {
        _availableUpdate.value = null
        if (clearPending) {
            AutoUpdatePrefs.setPendingUpdate(context, null)
        }
    }

    fun isNetworkAllowed(context: Context, policy: UpdateNetworkPolicy): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false

        return when (policy) {
            UpdateNetworkPolicy.ANY -> true
            UpdateNetworkPolicy.WIFI -> caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            UpdateNetworkPolicy.DATA ->
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
                    !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        }
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "App Updates",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Alerts when a new GitHub release APK is available"
            }
            mgr.createNotificationChannel(channel)
        }
    }

    fun notifyNewUpdate(
        context: Context,
        release: ReleaseAssetOption,
        showPopup: Boolean = true,
        autoDownloadIfAllowed: Boolean = true
    ) {
        AutoUpdatePrefs.setPendingUpdate(context, release)
        if (showPopup) {
            _availableUpdate.value = release
        }

        val policy = AutoUpdatePrefs.getNetworkPolicy(context)
        val shouldAutoDownload = autoDownloadIfAllowed &&
            AutoUpdatePrefs.isAutoDownloadEnabled(context) &&
            isNetworkAllowed(context, policy)

        if (shouldAutoDownload) {
            ApkDownloadService.startDownload(
                context = context,
                assetDownloadUrl = release.apkDownloadUrl,
                releaseTag = release.tagName,
                assetName = release.apkAssetName,
                launchInstaller = false,
                forDowngrade = false
            )
        }
        if (AutoUpdatePrefs.getLastNotifiedTag(context) == release.tagName) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        ensureChannel(context)
        ensureChannel(context)
        val intent = (context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent(Intent.ACTION_MAIN).setPackage(context.packageName)).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_OPEN_ABOUT_TAB, true)
        }
        val pi = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val bodyText = if (shouldAutoDownload) {
            "Auto-downloading ${release.apkAssetName} (${policy.label}). Tap to view."
        } else {
            "Release ${release.tagName} (${release.apkAssetName}) is ready. Tap to view."
        }

        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Update available: ${release.tagName}")
            .setContentText(bodyText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bodyText))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()

        val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        mgr.notify(NOTIFICATION_ID, notif)
        AutoUpdatePrefs.setLastNotifiedTag(context, release.tagName)
    }
}