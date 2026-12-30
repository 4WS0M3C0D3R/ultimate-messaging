package com.ultimate.messaging.privileged

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper

data class DiscoveredAdbEndpoint(
    val serviceType: String,
    val host: String,
    val port: Int
)

class WirelessAdbDiscovery(
    context: Context,
    private val onFound: (DiscoveredAdbEndpoint) -> Unit
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val nsd = appContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private var multicastLock: WifiManager.MulticastLock? = null
    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()

    fun start() {
        if (listeners.isNotEmpty()) return
        multicastLock = wifi?.createMulticastLock("adb_mdns_lock")?.apply {
            setReferenceCounted(false)
            runCatching { acquire() }
        }
        listOf("_adb-tls-pairing._tcp.", "_adb-tls-connect._tcp.").forEach { type ->
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String) = Unit
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
                override fun onDiscoveryStopped(serviceType: String) = Unit
                override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    @Suppress("DEPRECATION")
                    nsd.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            @Suppress("DEPRECATION")
                            val host = info.host?.hostAddress ?: return
                            if (info.port > 0) {
                                if (type.contains("pairing")) {
                                    WirelessAdbPairingNotifier.showPairingPrompt(
                                        context = appContext,
                                        host = host,
                                        port = info.port
                                    )
                                }
                                mainHandler.post {
                                    onFound(DiscoveredAdbEndpoint(type, host, info.port))
                                }
                            }
                        }
                    })
                }
            }
            listeners += listener
            runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener) }
        }
    }

    fun stop() {
        listeners.forEach { runCatching { nsd.stopServiceDiscovery(it) } }
        listeners.clear()
        multicastLock?.let { runCatching { if (it.isHeld) it.release() } }
        multicastLock = null
    }
}