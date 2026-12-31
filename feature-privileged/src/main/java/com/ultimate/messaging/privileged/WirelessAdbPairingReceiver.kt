package com.ultimate.messaging.privileged

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.app.RemoteInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Collections

class WirelessAdbPairingReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_PAIR_REPLY) return

        val results = RemoteInput.getResultsFromIntent(intent) ?: return
        val pin = results.getCharSequence(KEY_PAIRING_PIN)
            ?.toString()
            ?.replace(Regex("\\D"), "")
            .orEmpty()

        val savedConfig = WirelessAdbClient.loadConfig(context)
        val host = intent.getStringExtra(EXTRA_HOST).orEmpty().ifBlank { savedConfig.host }
        val port = intent.getIntExtra(EXTRA_PORT, -1)
        val connectPort = intent.getIntExtra(
            WirelessAdbPairingNotifier.EXTRA_CONNECT_PORT,
            savedConfig.connectPort
        )

        if (savedConfig.pairingPort > 0 && port > 0 && port != savedConfig.pairingPort) {
            val latestPort = savedConfig.pairingPort
            AdbDiagLog.log(
                "PAIR_STALE_PORT",
                "intentPort=$port savedPort=$latestPort host=$host"
            )
            WirelessAdbClient.updateConfig(context) { current ->
                current.copy(host = host, connectPort = connectPort, pairingPort = latestPort)
            }
            WirelessAdbPairingNotifier.showPairingPrompt(context, host, latestPort)
            WirelessAdbPairingNotifier.showError(
                context = context,
                host = host,
                port = latestPort,
                message = "Port rotated to $latestPort — enter PIN again"
            )
            return
        }

        if (pin.length != 6 || host.isBlank() || port <= 0) {
            AdbDiagLog.log(
                "PAIR_INPUT_ERR",
                "host='$host' port=$port connectPort=$connectPort pinDigits=${pin.length}"
            )
            WirelessAdbPairingNotifier.showError(
                context = context,
                host = host,
                port = port,
                message = "Enter a valid 6-digit pairing PIN"
            )
            return
        }

        val flightKey = "$host:$port:$pin"
        if (!inFlightPairings.add(flightKey)) {
            AdbDiagLog.log("PAIR_DUP_SKIP", flightKey)
            return
        }

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        scope.launch {
            try {
                val result = WirelessAdbClient.pair(
                    context = appContext,
                    host = host,
                    pairingPort = port,
                    connectPort = connectPort,
                    pairingCode = pin
                )
                launch(Dispatchers.Main) {
                    result.onSuccess { msg ->
                        AdbDiagLog.log("PAIR_OK", msg)
                        WirelessAdbDiscoveryService.stop(appContext)
                        if (WirelessAdbPairingNotifier.isKeepPairedNotificationEnabled(appContext)) {
                            WirelessAdbPairingNotifier.showPaired(appContext, host, port)
                        } else {
                            WirelessAdbPairingNotifier.dismiss(appContext)
                        }
                        Toast.makeText(
                            appContext,
                            "Wireless ADB paired ($host:$port)",
                            Toast.LENGTH_SHORT
                        ).show()
                    }.onFailure { err ->
                        AdbDiagLog.log("PAIR_FAIL", "host=$host pairPort=$port", err)
                        WirelessAdbPairingNotifier.showError(
                            context = appContext,
                            host = host,
                            port = port,
                            message = err.message ?: "Pairing failed — check PIN and retry"
                        )
                    }
                }
            } finally {
                inFlightPairings.remove(flightKey)
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_PAIR_REPLY = "com.ultimate.messaging.privileged.action.ADB_PAIR_REPLY"
        const val KEY_PAIRING_PIN = "key_pairing_pin"
        const val EXTRA_HOST = "extra_host"
        const val EXTRA_PORT = "extra_port"
        const val EXTRA_CONNECT_PORT = "extra_connect_port"

        private val inFlightPairings = Collections.synchronizedSet(mutableSetOf<String>())
    }
}