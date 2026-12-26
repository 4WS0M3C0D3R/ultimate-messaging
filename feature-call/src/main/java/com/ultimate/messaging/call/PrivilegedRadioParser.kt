package com.ultimate.messaging.call

import java.io.BufferedReader
import java.io.InputStreamReader

object PrivilegedRadioParser {

    /**
     * Attempts to pull recent call/IMS lines from `logcat -b radio -d` using root (`su`).
     * On Shizuku-only setups, pass the command runner through your `:feature-privileged` bridge.
     */
    fun captureRadioTraceViaRoot(maxLines: Int = 80): List<String> {
        return try {
            val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", "logcat -b radio -d -t $maxLines"))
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