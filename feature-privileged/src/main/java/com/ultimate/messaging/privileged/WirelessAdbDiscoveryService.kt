package com.ultimate.messaging.privileged

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

class WirelessAdbDiscoveryService : Service() {
    private var discovery: WirelessAdbDiscovery? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (discovery == null) {
            WirelessAdbPairingNotifier.ensureChannel(this)
            val notif = NotificationCompat.Builder(this, WirelessAdbPairingNotifier.CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Listening for Wireless ADB")
                .setContentText("Watching for pairing and connect port rotations")
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()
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
                WirelessAdbBus.emitEndpoint(endpoint)
            }.also { it.start() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        discovery?.stop()
        discovery = null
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
            context.stopService(Intent(context, WirelessAdbDiscoveryService::class.java))
        }
    }
}