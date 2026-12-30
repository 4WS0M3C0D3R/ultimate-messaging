package com.ultimate.messaging.call

import android.content.Context
import com.ultimate.messaging.privileged.PrivilegedBridge
import java.io.BufferedReader
import java.io.InputStreamReader

object PrivilegedRadioParser {
    suspend fun captureIncomingCallTrace(
        context: Context,
        maxLines: Int = 120
    ): List<String> {
        val cmd =
            "logcat -b radio -d -t $maxLines; echo '---TELEPHONY_REG---'; dumpsys telephony.registry | head -n 60"
        val raw = PrivilegedBridge.runShell(context, cmd).getOrElse { return emptyList() }
        if (raw.isBlank()) return emptyList()
        val keywords = listOf(
            "---", "RING", "MT_CALL", "CALL_STATE", "INVITE",
            "SIP/2.0", "DISCONNECT", "CAUSE", "SRVCC", "IMS"
        )
        return raw.lineSequence()
            .filter { line -> keywords.any { kw -> line.contains(kw, ignoreCase = kw != "---") } }
            .take(80)
            .toList()
    }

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