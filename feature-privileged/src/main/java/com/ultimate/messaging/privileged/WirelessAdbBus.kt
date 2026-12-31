package com.ultimate.messaging.privileged

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

object WirelessAdbBus {
    private val _config = MutableStateFlow(WirelessAdbConfig())
    val config: StateFlow<WirelessAdbConfig> = _config.asStateFlow()

    private val _endpoints = MutableSharedFlow<DiscoveredAdbEndpoint>(extraBufferCapacity = 16)
    val endpoints: SharedFlow<DiscoveredAdbEndpoint> = _endpoints.asSharedFlow()

    fun publishConfig(config: WirelessAdbConfig) {
        _config.value = config
    }

    fun emitEndpoint(endpoint: DiscoveredAdbEndpoint) {
        _endpoints.tryEmit(endpoint)
    }
}