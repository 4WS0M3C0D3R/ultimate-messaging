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

class WirelessAdbPairingReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_PAIR_REPLY) return

        val results = RemoteInput.getResultsFromIntent(intent) ?: return
        val pin = results.getCharSequence(KEY_PAIRING_PIN)
            ?.toString()
            ?.replace(Regex("\\D"), "")
            .orEmpty()

        val host = intent.getStringExtra(EXTRA_HOST).orEmpty()
        val port = intent.getIntExtra(EXTRA_PORT, -1)
        val connectPort = intent.getIntExtra(
            WirelessAdbPairingNotifier.EXTRA_CONNECT_PORT,
            WirelessAdbClient.loadConfig(context).connectPort
        )

        if (pin.length != 6 || host.isBlank() || port <= 0) {
            AdbDiagLog.log("PAIR_INPUT_ERR", "host='$host' port=$port connectPort=$connectPort pinDigits=${pin.length}")
            WirelessAdbPairingNotifier.showError(
                context = context,
                host = host,
                port = port,
                message = "Enter a valid 6-digit pairing PIN"
            )
            return
        }

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        scope.launch {
            try {
                val ok = performWirelessAdbPair(
                    context = appContext,
                    host = host,
                    pairingPort = port,
                    connectPort = connectPort,
                    pairingCode = pin
                )
                launch(Dispatchers.Main) {
                    if (ok) {
                        if (WirelessAdbPairingNotifier.isKeepPairedNotificationEnabled(appContext)) {
                            WirelessAdbPairingNotifier.showPaired(appContext, host, port)
                        } else {
                            WirelessAdbPairingNotifier.dismiss(appContext)
                        }
                        Toast.makeText(appContext, "Wireless ADB paired ($host:$port)", Toast.LENGTH_SHORT).show()
                    } else {
                        WirelessAdbPairingNotifier.showError(
                            context = appContext,
                            host = host,
                            port = port,
                            message = "Pairing failed — check PIN and retry"
                        )
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private suspend fun performWirelessAdbPair(
        context: Context,
        host: String,
        pairingPort: Int,
        connectPort: Int,
        pairingCode: String
    ): Boolean {
        AdbDiagLog.log("RECEIVER_PAIR", "host=$host pairPort=$pairingPort connPort=$connectPort")
        val result = WirelessAdbClient.pair(
            context = context,
            host = host,
            pairingPort = pairingPort,
            connectPort = connectPort,
            pairingCode = pairingCode
        )
        result.onSuccess { msg -> AdbDiagLog.log("PAIR_OK", msg) }
            .onFailure { err -> AdbDiagLog.log("PAIR_FAIL", "host=$host pairPort=$pairingPort", err) }
        return result.isSuccess
    }

    companion object {
        const val ACTION_PAIR_REPLY = "com.ultimate.messaging.privileged.action.ADB_PAIR_REPLY"
        const val KEY_PAIRING_PIN = "key_pairing_pin"
        const val EXTRA_HOST = "extra_host"
        const val EXTRA_PORT = "extra_port"
        const val EXTRA_CONNECT_PORT = "extra_connect_port"
    }
}