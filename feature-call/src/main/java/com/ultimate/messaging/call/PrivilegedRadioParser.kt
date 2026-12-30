package com.ultimate.messaging.call

import java.io.BufferedReader
import java.io.InputStreamReader

object PrivilegedRadioParser {

    /**
     * Attempts to pull recent call/IMS lines from `logcat -b radio -d` using root (`su`).
     * On Shizuku-only setups, pass the command runner through your `:feature-privileged` bridge.
     */
    suspend fun captureIncomingCallTrace(
        context: Context,
        maxLines: Int = 120
    ): List<String> {
        val cmd =
            "logcat -b radio -d -t $maxLines; echo '---TELEPHONY_REG---'; dumpsys telephony.registry | head -n 60"
        val raw = PrivilegedBridge.runShell(context, cmd).getOrElse { return emptyList() }
        return raw.lineSequence()
            .filter { line ->
                line.contains("---", ignoreCase = false) ||
                    line.contains("RING", ignoreCase = true) ||
                    line.contains("MT_CALL", ignoreCase = true) ||
                    line.contains("CALL_STATE", ignoreCase = true) ||
                    line.contains("INVITE", ignoreCase = true) ||
                    line.contains("SIP/2.0", ignoreCase = true) ||
                    line.contains("DISCONNECT", ignoreCase = true) ||
                    line.contains("CAUSE", ignoreCase = true) ||
                    line.contains("SRVCC", ignoreCase = true) ||
                    line.contains("IMS", ignoreCase = true)
            }
            .take(80)
            .toList()
    }
            val out = BufferedReader(InputStreamReader(proc.inputStream)).use { br ->
                br.lineSequence()
                    .filter { line ->
                        line.contains("CALL", ignoreCase = true) ||
                            line.contains("IMS", ignoreCase = true) ||
                            line.contains("SIP", ignoreCase = true) ||
                            line.contains("DISCONNECT", ignoreCase = true) ||
                            line.contains("P-Asserted-Identity", ignoreCase = true) ||
                            line.contains("CELL", ignoreCase = true)
                    }
                    .take(40)
                    .toList()
            }
            proc.waitFor()
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun captureDumpsysTelecomViaRoot(maxLines: Int = 60): List<String> {
        return try {
            val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", "dumpsys telecom"))
            val out = BufferedReader(InputStreamReader(proc.inputStream)).use { br ->
                br.lineSequence().take(maxLines).toList()
            }
            proc.waitFor()
            out
        } catch (_: Exception) {
            emptyList()
        }
    }
}