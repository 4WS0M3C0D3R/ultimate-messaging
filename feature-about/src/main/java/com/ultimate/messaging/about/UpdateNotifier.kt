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
    private var dismissedTagThisSession: String? = null

    private fun installedVersionName(context: Context): String = try {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(0L)
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0)
        }
        info.versionName.orEmpty()
    } catch (_: Exception) {
        ""
    }

    fun syncPendingFromPrefs(context: Context) {
        if (_availableUpdate.value == null) {
            val currentVersion = installedVersionName(context).takeIf { it.isNotBlank() }
            val pending = AutoUpdatePrefs.getPendingUpdate(context, currentVersion) ?: return
            if (pending.tagName == dismissedTagThisSession) return
            _availableUpdate.value = pending
        }
    }

    fun dismissPopup(context: Context, clearPending: Boolean = false) {
        dismissedTagThisSession = _availableUpdate.value?.tagName ?: dismissedTagThisSession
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
        @Suppress("UNUSED_PARAMETER") autoDownloadIfAllowed: Boolean = true
    ) {
        val currentVersion = installedVersionName(context)
        if (currentVersion.isNotBlank() &&
            !AutoUpdatePrefs.isNewerRelease(currentVersion, release.tagName)
        ) {
            AutoUpdatePrefs.setPendingUpdate(context, null)
            _availableUpdate.value = null
            val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            mgr.cancel(NOTIFICATION_ID)
            return
        }

        AutoUpdatePrefs.setPendingUpdate(context, release)
        if (showPopup) {
            _availableUpdate.value = release
        }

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

        val notes = release.changelog.trim()
        val bodyText = if (notes.isNotEmpty()) {
            notes.lineSequence().first().take(160)
        } else {
            "${release.apkAssetName} is ready to view or install."
        }

        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Update available: ${release.tagName}")
            .setContentText(bodyText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(notes.ifEmpty { bodyText }))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()

        val canPostNotifications = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        
        if (canPostNotifications) {
            val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            mgr.notify(NOTIFICATION_ID, notif)
        }
        AutoUpdatePrefs.setLastNotifiedTag(context, release.tagName)
    }
}