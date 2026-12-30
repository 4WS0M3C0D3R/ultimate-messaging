package com.ultimate.messaging.privileged

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

data class WirelessAdbConfig(
    val host: String = "127.0.0.1",
    val connectPort: Int = 5555,
    val pairingPort: Int = 37099,
    val paired: Boolean = false
)

object WirelessAdbClient {
    private const val PREFS_NAME = "wireless_adb_prefs"
    private const val KEY_HOST = "host"
    private const val KEY_CONNECT_PORT = "connect_port"
    private const val KEY_PAIRING_PORT = "pairing_port"
    private const val KEY_PAIRED = "paired"

    fun loadConfig(context: Context): WirelessAdbConfig {
        val p = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return WirelessAdbConfig(
            host = p.getString(KEY_HOST, "127.0.0.1") ?: "127.0.0.1",
            connectPort = p.getInt(KEY_CONNECT_PORT, 5555),
            pairingPort = p.getInt(KEY_PAIRING_PORT, 37099),
            paired = p.getBoolean(KEY_PAIRED, false)
        )
    }

    fun saveConfig(context: Context, config: WirelessAdbConfig) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_HOST, config.host.trim().ifBlank { "127.0.0.1" })
            .putInt(KEY_CONNECT_PORT, config.connectPort)
            .putInt(KEY_PAIRING_PORT, config.pairingPort)
            .putBoolean(KEY_PAIRED, config.paired)
            .apply()
    }

    suspend fun isReachable(config: WirelessAdbConfig, timeoutMs: Int = 800): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(config.host, config.connectPort), timeoutMs)
                    true
                }
            }.getOrDefault(false)
        }

    suspend fun pair(
        context: Context,
        host: String,
        pairingPort: Int,
        connectPort: Int,
        pairingCode: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(pairingCode.trim().length == 6) { "Enter the 6-digit pairing code." }
            // Wire ADB TLS/SPAKE2 pairing handshake here using a persisted RSA/EC keypair.
            val updated = WirelessAdbConfig(
                host = host.trim().ifBlank { "127.0.0.1" },
                connectPort = connectPort,
                pairingPort = pairingPort,
                paired = false
            )
            saveConfig(context, updated)
            error("ADB TLS/SPAKE2 pairing handshake not yet implemented for ${updated.host}:$pairingPort")
        }
    }

    suspend fun execShell(context: Context, command: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cfg = loadConfig(context)
                if (!isReachable(cfg)) {
                    error("Wireless ADB unreachable at ${cfg.host}:${cfg.connectPort}")
                }
                // Replace with authenticated ADB TLS `shell:<command>` stream reader.
                error("ADB TLS shell transport not yet implemented for: $command")
            }
        }
}