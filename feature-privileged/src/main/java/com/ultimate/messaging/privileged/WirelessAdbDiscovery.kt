package com.ultimate.messaging.privileged

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import java.util.Locale
import kotlin.collections.ArrayDeque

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

    private data class PendingResolve(
        val serviceType: String,
        val serviceInfo: NsdServiceInfo
    )

    private val resolveQueue = ArrayDeque<PendingResolve>()
    private var resolving = false
    private var lastPairingPort: Int? = null

    private fun normalizeType(raw: String?): String =
        raw.orEmpty().trim().trimEnd('.').lowercase(Locale.ROOT)

    private fun enqueueResolve(serviceType: String, serviceInfo: NsdServiceInfo) {
        mainHandler.post {
            resolveQueue.addLast(PendingResolve(serviceType, serviceInfo))
            drainResolveQueue()
        }
    }

    private fun drainResolveQueue() {
        if (resolving || listeners.isEmpty()) return
        val pending = resolveQueue.removeFirstOrNull() ?: return
        val type = pending.serviceType
        val serviceInfo = pending.serviceInfo
        resolving = true

        @Suppress("DEPRECATION")
        nsd.resolveService(serviceInfo, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                mainHandler.post {
                    AdbDiagLog.log("MDNS_ERR", "type=$type name=${info.serviceName} code=$errorCode")
                    resolving = false
                    drainResolveQueue()
                }
            }

            override fun onServiceResolved(info: NsdServiceInfo) {
                @Suppress("DEPRECATION")
                val addr = info.host?.takeIf { !it.isLoopbackAddress }?.hostAddress
                val port = info.port
                val resolvedType = normalizeType(info.serviceType).ifEmpty { normalizeType(type) }

                mainHandler.post {
                    if (addr != null && port in 1..65535) {
                        val endpoint = DiscoveredAdbEndpoint(resolvedType, addr, port)
                        AdbDiagLog.log(
                            "MDNS_OK",
                            "type=$resolvedType name=${info.serviceName} host=$addr port=$port"
                        )

                        if (resolvedType.contains("pairing")) {
                            val portChanged = lastPairingPort != port
                            lastPairingPort = port
                            WirelessAdbClient.updateConfig(appContext) { current ->
                                current.copy(host = addr, pairingPort = port)
                            }
                            if (portChanged) {
                                WirelessAdbPairingNotifier.dismiss(appContext)
                                AdbDiagLog.log("NOTIFY_PAIR", "host=$addr port=$port changed=true")
                                WirelessAdbPairingNotifier.showPairingPrompt(
                                    context = appContext,
                                    host = addr,
                                    port = port
                                )
                            }
                        } else if (resolvedType.contains("connect")) {
                            WirelessAdbClient.updateConfig(appContext) { current ->
                                current.copy(host = addr, connectPort = port)
                            }
                        }

                        WirelessAdbBus.emitEndpoint(endpoint)
                        onFound(endpoint)
                    }
                    resolving = false
                    drainResolveQueue()
                }
            }
        })
    }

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
                override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                    val lostType = normalizeType(serviceInfo.serviceType).ifEmpty { normalizeType(type) }
                    if (lostType.contains("pairing")) {
                        mainHandler.post {
                            lastPairingPort = null
                            WirelessAdbPairingNotifier.dismiss(appContext)
                        }
                    }
                }

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    enqueueResolve(type, serviceInfo)
                }
            }
            listeners += listener
            runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener) }
        }
    }

    fun stop() {
        resolveQueue.clear()
        resolving = false
        lastPairingPort = null
        listeners.forEach { runCatching { nsd.stopServiceDiscovery(it) } }
        listeners.clear()
        multicastLock?.let { runCatching { if (it.isHeld) it.release() } }
        multicastLock = null
    }
}