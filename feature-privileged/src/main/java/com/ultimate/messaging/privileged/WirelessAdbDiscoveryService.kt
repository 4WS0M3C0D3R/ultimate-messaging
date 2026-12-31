package com.ultimate.messaging.privileged

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

class WirelessAdbDiscoveryService : Service() {
    private var discovery: WirelessAdbDiscovery? = null
    private var lastHost: String = ""
    private var lastPairingPort: Int? = null
    private var lastConnectPort: Int? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (discovery == null) {
            WirelessAdbPairingNotifier.ensureChannel(this)
            val notif = buildForegroundNotification("Watching for pairing and connect port rotations")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    FOREGROUND_ID,
                    notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                )
            } else {
                startForeground(FOREGROUND_ID, notif)
            }

            discovery = WirelessAdbDiscovery(applicationContext) { endpoint ->
                handleDiscoveredEndpoint(endpoint)
            }.also { it.start() }
        }
        return START_STICKY
    }

    private fun handleDiscoveredEndpoint(endpoint: DiscoveredAdbEndpoint) {
        val type = endpoint.serviceType.lowercase()
        var changed = false

        if (endpoint.host.isNotBlank() && endpoint.host != lastHost) {
            lastHost = endpoint.host
            changed = true
        }
        when {
            type.contains("pairing") && endpoint.port in 1..65535 -> {
                if (lastPairingPort != endpoint.port) {
                    lastPairingPort = endpoint.port
                    changed = true
                }
            }
            type.contains("connect") && endpoint.port in 1..65535 -> {
                if (lastConnectPort != endpoint.port) {
                    lastConnectPort = endpoint.port
                    changed = true
                }
            }
        }

        if (changed) {
            val pairLabel = lastPairingPort?.toString() ?: "—"
            val connLabel = lastConnectPort?.toString() ?: "—"
            val hostLabel = lastHost.ifBlank { "scanning" }
            val text = "$hostLabel • pair:$pairLabel / conn:$connLabel"
            getSystemService(NotificationManager::class.java)
                ?.notify(FOREGROUND_ID, buildForegroundNotification(text))
        }
    }

    private fun buildForegroundNotification(contentText: String): Notification {
        return NotificationCompat.Builder(this, WirelessAdbPairingNotifier.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Listening for Wireless ADB")
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    override fun onDestroy() {
        discovery?.stop()
        discovery = null
        lastHost = ""
        lastPairingPort = null
        lastConnectPort = null
        super.onDestroy()
    }

    companion object {
        private const val FOREGROUND_ID = 4195
        private const val ACTION_STOP = "com.ultimate.messaging.privileged.action.STOP_DISCOVERY"

        fun start(context: Context) {
            val intent = Intent(context, WirelessAdbDiscoveryService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, WirelessAdbDiscoveryService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching {
                context.startService(intent)
            }.onFailure {
                context.stopService(Intent(context, WirelessAdbDiscoveryService::class.java))
            }
        }
    }
}