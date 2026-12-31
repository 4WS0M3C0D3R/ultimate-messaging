package com.ultimate.messaging.privileged

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

object WirelessAdbBus {
    private val _config = MutableStateFlow(WirelessAdbConfig())
    val config: StateFlow<WirelessAdbConfig> = _config.asStateFlow()

    private val _latestPairingEndpoint = MutableStateFlow<DiscoveredAdbEndpoint?>(null)
    val latestPairingEndpoint: StateFlow<DiscoveredAdbEndpoint?> = _latestPairingEndpoint.asStateFlow()

    private val _latestConnectEndpoint = MutableStateFlow<DiscoveredAdbEndpoint?>(null)
    val latestConnectEndpoint: StateFlow<DiscoveredAdbEndpoint?> = _latestConnectEndpoint.asStateFlow()

    private val _endpoints = MutableSharedFlow<DiscoveredAdbEndpoint>(
        replay = 1,
        extraBufferCapacity = 32
    )
    val endpoints: SharedFlow<DiscoveredAdbEndpoint> = _endpoints.asSharedFlow()

    fun publishConfig(config: WirelessAdbConfig) {
        _config.value = config
    }

    fun emitEndpoint(endpoint: DiscoveredAdbEndpoint) {
        val type = endpoint.serviceType.trim().trimEnd('.').lowercase(Locale.ROOT)
        when {
            type.contains("_adb-tls-pairing._tcp") || type.contains("pairing") -> {
                _latestPairingEndpoint.value = endpoint
            }
            type.contains("_adb-tls-connect._tcp") || type.contains("connect") -> {
                _latestConnectEndpoint.value = endpoint
            }
        }
        _endpoints.tryEmit(endpoint)
    }
}