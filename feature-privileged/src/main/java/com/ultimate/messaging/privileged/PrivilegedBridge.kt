package com.ultimate.messaging.privileged

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class PrivilegeMode {
    NONE,
    WIRELESS_ADB,
    ROOT_SU
}

data class PrivilegeSnapshot(
    val wirelessAdbPaired: Boolean,
    val wirelessAdbReachable: Boolean,
    val wirelessAdbEndpoint: String,
    val rootAvailable: Boolean,
    val activeMode: PrivilegeMode,
    val detail: String
)

object PrivilegedBridge {
    suspend fun probe(context: Context, checkRoot: Boolean = true): PrivilegeSnapshot =
        withContext(Dispatchers.IO) {
            val appCtx = context.applicationContext
            val cfg = WirelessAdbClient.loadConfig(appCtx)
            val reachable = WirelessAdbClient.isReachable(cfg)
            val rootOk = if (checkRoot) probeRootSu() else false
            val mode = when {
                rootOk -> PrivilegeMode.ROOT_SU
                reachable -> PrivilegeMode.WIRELESS_ADB
                else -> PrivilegeMode.NONE
            }

            val endpoint = "${cfg.host}:${cfg.connectPort}"
            val detail = buildString {
                append("Wireless ADB ($endpoint): ")
                append(
                    when {
                        reachable -> "reachable"
                        cfg.paired -> "paired (offline/port closed)"
                        else -> "not paired"
                    }
                )
                if (checkRoot) {
                    append(" • Root(su): ")
                    append(if (rootOk) "available" else "not granted")
                }
            }

            PrivilegeSnapshot(
                wirelessAdbPaired = cfg.paired,
                wirelessAdbReachable = reachable,
                wirelessAdbEndpoint = endpoint,
                rootAvailable = rootOk,
                activeMode = mode,
                detail = detail
            )
        }

    suspend fun runShell(context: Context, command: String): Result<String> {
        val rootResult = runRootShell(command)
        if (rootResult.isSuccess) return rootResult
        return WirelessAdbClient.execShell(context, command)
    }

    suspend fun runRootShell(command: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val process = ProcessBuilder("su", "-c", command)
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
            val code = process.waitFor()
            if (code != 0) {
                error("su exited with $code: $output")
            }
            output
        }
    }

    private fun probeRootSu(): Boolean = runCatching {
        val process = ProcessBuilder("su", "-c", "id")
            .redirectErrorStream(false)
            .start()
        process.inputStream.bufferedReader().use { it.readText() }
        process.errorStream.bufferedReader().use { it.readText() }
        process.waitFor() == 0
    }.getOrDefault(false)
}