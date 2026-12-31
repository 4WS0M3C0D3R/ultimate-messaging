package com.ultimate.messaging.about

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

enum class DownloadPhase {
    IDLE,
    DOWNLOADING,
    INSTALLING,
    READY_FOR_INSTALL,
    FAILED
}

data class DownloadStatus(
    val phase: DownloadPhase = DownloadPhase.IDLE,
    val progress: Int = 0,
    val progressPercent: Double = 0.0,
    val speedText: String = "",
    val tag: String = "",
    val filePath: String? = null,
    val message: String = "",
    val forDowngrade: Boolean = false
)

class ApkDownloadService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var currentJob: Job? = null
    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        registerNetworkCallback()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                currentJob?.cancel()
                cleanupPartialFiles()
                _status.value = DownloadStatus(
                    phase = DownloadPhase.IDLE,
                    message = "Download cancelled"
                )
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val url = intent.getStringExtra(EXTRA_URL).orEmpty()
                val tag = intent.getStringExtra(EXTRA_TAG).orEmpty().ifBlank { "release" }
                val assetName = intent.getStringExtra(EXTRA_ASSET_NAME).orEmpty().ifBlank { "update.apk" }
                val launchInstaller = intent.getBooleanExtra(EXTRA_LAUNCH_INSTALLER, true)
                val forDowngrade = intent.getBooleanExtra(EXTRA_FOR_DOWNGRADE, false)
                val respectPolicy = intent.getBooleanExtra(EXTRA_RESPECT_POLICY, false)
                val policy = AutoUpdatePrefs.getNetworkPolicy(applicationContext)
                if (respectPolicy && !UpdateNotifier.isNetworkAllowed(applicationContext, policy)) {
                    _status.value = DownloadStatus(
                        phase = DownloadPhase.IDLE,
                        tag = tag,
                        message = "Auto-download waiting for ${policy.label}",
                        forDowngrade = forDowngrade
                    )
                    stopSelf()
                    return START_NOT_STICKY
                }
                ensureChannel()
                val initialNotification = buildNotification(
                    title = "Downloading $tag",
                    text = "Starting APK download...",
                    progress = 0,
                    indeterminate = true
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        initialNotification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                } else {
                    startForeground(NOTIFICATION_ID, initialNotification)
                }

                _status.value = DownloadStatus(
                    phase = DownloadPhase.DOWNLOADING,
                    progress = 0,
                    progressPercent = 0.0,
                    tag = tag,
                    message = "Downloading $tag: 0.00%",
                    forDowngrade = forDowngrade
                )

                currentJob?.cancel()
                currentJob = serviceScope.launch {
                    val result = InAppUpdateInstaller.downloadAndInstallReleaseApk(
                        context = applicationContext,
                        assetDownloadUrl = url,
                        releaseTag = tag,
                        assetName = assetName,
                        launchInstaller = false,
                        respectPolicy = respectPolicy,
                        onStatusMessage = { msg ->
                            val current = _status.value
                            _status.value = current.copy(
                                phase = DownloadPhase.DOWNLOADING,
                                message = msg
                            )
                            updateNotification(
                                title = "Downloading $tag",
                                text = msg,
                                progress = current.progress,
                                indeterminate = false
                            )
                        },
                        onProgress = { pct, bps ->
                            val speed = formatSpeed(bps)
                            val clamped = pct.coerceIn(0.0, 100.0)
                            val pctText = String.format(java.util.Locale.US, "%.2f", clamped)
                            val barProgress = clamped.toInt().coerceIn(0, 100)
                            _status.value = DownloadStatus(
                                phase = DownloadPhase.DOWNLOADING,
                                progress = barProgress,
                                progressPercent = clamped,
                                speedText = speed,
                                tag = tag,
                                message = "Downloading $tag: $pctText% ($speed)",
                                forDowngrade = forDowngrade
                            )
                            updateNotification(
                                title = "Downloading $tag",
                                text = "Downloading APK: $pctText% • $speed",
                                progress = barProgress,
                                indeterminate = false
                            )
                        }
                    )

                    result.onSuccess { apkFile ->
                        // Keep only the newly downloaded APK; remove older APKs and stale .part files
                        InAppUpdateInstaller.pruneUpdateCache(
                            context = applicationContext,
                            keepFile = apkFile,
                            deletePartFiles = true
                        )
                        if (forDowngrade) {
                            _status.value = DownloadStatus(
                                phase = DownloadPhase.READY_FOR_INSTALL,
                                progress = 100,
                                tag = tag,
                                filePath = apkFile.absolutePath,
                                message = "Cached ${apkFile.name} — uninstalling current build...",
                                forDowngrade = true
                            )
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            InAppUpdateInstaller.uninstallApp(applicationContext)
                        } else if (launchInstaller) {
                            _status.value = DownloadStatus(
                                phase = DownloadPhase.INSTALLING,
                                progress = 100,
                                tag = tag,
                                filePath = apkFile.absolutePath,
                                message = "Downloaded ${apkFile.name} — launching installer",
                                forDowngrade = false
                            )
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            val launched = runCatching {
                                InAppUpdateInstaller.installApk(applicationContext, apkFile)
                            }.getOrDefault(false)
                            _status.value = DownloadStatus(
                                phase = DownloadPhase.READY_FOR_INSTALL,
                                progress = 100,
                                tag = tag,
                                filePath = apkFile.absolutePath,
                                message = if (launched) {
                                    "Downloaded ${apkFile.name} — tap to install if dismissed"
                                } else {
                                    "Allow unknown apps in Settings, then tap Install"
                                },
                                forDowngrade = false
                            )
                        } else {
                            _status.value = DownloadStatus(
                                phase = DownloadPhase.READY_FOR_INSTALL,
                                progress = 100,
                                tag = tag,
                                filePath = apkFile.absolutePath,
                                message = "Downloaded ${apkFile.name}",
                                forDowngrade = false
                            )
                            stopForeground(STOP_FOREGROUND_REMOVE)
                        }
                    }.onFailure { err ->
                        _status.value = DownloadStatus(
                            phase = DownloadPhase.FAILED,
                            progress = 0,
                            tag = tag,
                            message = "Download failed: ${err.message ?: "error"}",
                            forDowngrade = forDowngrade
                        )
                        stopForeground(STOP_FOREGROUND_REMOVE)
                    }
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        unregisterNetworkCallback()
        currentJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun registerNetworkCallback() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        connectivityManager = cm
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (_status.value.phase == DownloadPhase.DOWNLOADING) {
                    updateNotification(
                        title = "Downloading ${_status.value.tag.ifBlank { "release" }}",
                        text = "Network restored — resuming download",
                        progress = _status.value.progress,
                        indeterminate = false
                    )
                }
            }

            override fun onLost(network: Network) {
                if (_status.value.phase == DownloadPhase.DOWNLOADING) {
                    val pausedMsg = "Network lost — waiting to resume"
                    _status.value = _status.value.copy(message = pausedMsg)
                    updateNotification(
                        title = "Downloading ${_status.value.tag.ifBlank { "release" }}",
                        text = pausedMsg,
                        progress = _status.value.progress,
                        indeterminate = false
                    )
                }
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                if (_status.value.phase == DownloadPhase.DOWNLOADING &&
                    networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                ) {
                    updateNotification(
                        title = "Downloading ${_status.value.tag.ifBlank { "release" }}",
                        text = _status.value.message.ifBlank { "Downloading APK..." },
                        progress = _status.value.progress,
                        indeterminate = false
                    )
                }
            }
        }
        networkCallback = cb
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching { cm.registerNetworkCallback(req, cb) }
    }

    private fun unregisterNetworkCallback() {
        val cm = connectivityManager ?: return
        val cb = networkCallback ?: return
        runCatching { cm.unregisterNetworkCallback(cb) }
        networkCallback = null
    }

    private fun cleanupPartialFiles() {
        InAppUpdateInstaller.pruneUpdateCache(
            context = applicationContext,
            keepFile = null,
            deletePartFiles = true
        )
    }

    private fun formatSpeed(bytesPerSec: Long): String = when {
        bytesPerSec >= 1_048_576L -> String.format("%.1f MB/s", bytesPerSec / 1_048_576.0)
        bytesPerSec >= 1_024L -> String.format("%.0f KB/s", bytesPerSec / 1_024.0)
        bytesPerSec > 0L -> "$bytesPerSec B/s"
        else -> "Calculating..."
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "APK Downloads",
                NotificationManager.IMPORTANCE_LOW
            )
            mgr.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(
        title: String,
        text: String,
        progress: Int,
        indeterminate: Boolean
    ): Notification = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle(title)
        .setContentText(text)
        .setOnlyAlertOnce(true)
        .setOngoing(true)
        .setProgress(100, progress, indeterminate)
        .build()

    private fun updateNotification(
        title: String,
        text: String,
        progress: Int,
        indeterminate: Boolean
    ) {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        mgr.notify(NOTIFICATION_ID, buildNotification(title, text, progress, indeterminate))
    }

    companion object {
        private const val CHANNEL_ID = "apk_download_channel"
        private const val NOTIFICATION_ID = 4109

        private const val ACTION_START = "com.ultimate.messaging.about.action.START_DOWNLOAD"
        private const val ACTION_CANCEL = "com.ultimate.messaging.about.action.CANCEL_DOWNLOAD"

        private const val EXTRA_URL = "extra_url"
        private const val EXTRA_TAG = "extra_tag"
        private const val EXTRA_ASSET_NAME = "extra_asset_name"
        private const val EXTRA_LAUNCH_INSTALLER = "extra_launch_installer"
        private const val EXTRA_FOR_DOWNGRADE = "extra_for_downgrade"
        private const val EXTRA_RESPECT_POLICY = "extra_respect_policy"

        private val _status = MutableStateFlow(DownloadStatus())
        val status: StateFlow<DownloadStatus> = _status.asStateFlow()

        fun startDownload(
            context: Context,
            assetDownloadUrl: String,
            releaseTag: String,
            assetName: String,
            launchInstaller: Boolean = true,
            forDowngrade: Boolean = false,
            respectPolicy: Boolean = false
        ) {
            val intent = Intent(context, ApkDownloadService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_URL, assetDownloadUrl)
                putExtra(EXTRA_TAG, releaseTag)
                putExtra(EXTRA_ASSET_NAME, assetName)
                putExtra(EXTRA_LAUNCH_INSTALLER, launchInstaller)
                putExtra(EXTRA_FOR_DOWNGRADE, forDowngrade)
                putExtra(EXTRA_RESPECT_POLICY, respectPolicy)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun cancelDownload(context: Context) {
            val intent = Intent(context, ApkDownloadService::class.java).apply {
                action = ACTION_CANCEL
            }
            context.startService(intent)
        }
    }
}