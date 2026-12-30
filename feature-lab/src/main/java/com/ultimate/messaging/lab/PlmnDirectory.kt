package com.ultimate.messaging.lab

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

object PlmnDirectory {
    private const val ASSET_FILE = "plmn_table.tsv"

    @Volatile
    private var assetTable: Map<String, String> = emptyMap()

    private val loaded = AtomicBoolean(false)

    private val knownPlmnNames = mapOf(
        // India (404 / 405) overrides
        "404-10" to "Vi India",
        "404-45" to "Airtel India",
        "405-854" to "Airtel India",
        "405-869" to "Jio India",
        "405-874" to "Jio India",
        "404-80" to "BSNL India",
        // Common roaming examples
        "310-260" to "T-Mobile US",
        "311-480" to "Verizon US",
        "234-15" to "Vodafone UK",
        "525-01" to "Singtel SG"
    )

    private val mccCountryNames = mapOf(
        "208" to "France",
        "234" to "UK",
        "262" to "Germany",
        "310" to "US",
        "311" to "US",
        "404" to "India",
        "405" to "India",
        "440" to "Japan",
        "454" to "Hong Kong",
        "460" to "China",
        "505" to "Australia",
        "525" to "Singapore"
    )

    suspend fun ensureLoaded(context: Context) {
        if (loaded.get()) return
        withContext(Dispatchers.IO) {
            if (!loaded.compareAndSet(false, true)) return@withContext
            val parsed = runCatching {
                context.assets.open(ASSET_FILE).bufferedReader().useLines { lines ->
                    buildMap {
                        lines.forEach { line ->
                            val trimmed = line.trim()
                            if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEach
                            val parts = trimmed.split('\t', limit = 2)
                            if (parts.size == 2) {
                                val key = normalizePlmn(parts[0])
                                val name = parts[1].trim()
                                if (key.isNotEmpty() && name.isNotEmpty()) {
                                    put(key, name)
                                }
                            }
                        }
                    }
                }
            }.getOrDefault(emptyMap())
            assetTable = parsed
        }
    }

    fun normalizePlmn(raw: String): String {
        val digits = raw.filter(Char::isDigit)
        return if (digits.length in 5..6) {
            "${digits.take(3)}-${digits.drop(3)}"
        } else {
            raw.trim()
        }
    }

    fun label(plmn: String, fallbackOperatorName: String? = null): String {
        val normalized = normalizePlmn(plmn)
        if (normalized.isBlank()) return fallbackOperatorName?.trim().orEmpty()

        val operator = knownPlmnNames[normalized]
            ?: assetTable[normalized]
            ?: fallbackOperatorName?.trim()?.takeIf { it.isNotEmpty() }

        if (operator != null) return "$operator ($normalized)"

        val mcc = normalized.substringBefore('-', missingDelimiterValue = "")
        val country = mccCountryNames[mcc]
        return if (country != null) "$normalized ($country)" else normalized
    }
}