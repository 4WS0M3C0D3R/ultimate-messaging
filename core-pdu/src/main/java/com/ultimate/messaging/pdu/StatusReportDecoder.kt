package com.ultimate.messaging.pdu

enum class PduSectionColor {
    CYAN,
    BLUE,
    MAGENTA,
    AMBER,
    EMERALD,
    CRIMSON,
    MUTED
}

data class PduSection(
    val label: String,
    val value: String,
    val color: PduSectionColor
)

data class DecodedStatusReport(
    val rawHex: String,
    val messageRef: Int,
    val statusCode: Int,
    val statusLabel: String,
    val sections: List<PduSection>
)

object StatusReportDecoder {
    fun decodeHex(rawHex: String): DecodedStatusReport {
        val hex = rawHex.replace(Regex("[^0-9A-Fa-f]"), "").uppercase()
        val bytes = hex.chunked(2).mapNotNull { it.toIntOrNull(16)?.toByte() }
        if (bytes.size < 4) {
            return DecodedStatusReport(
                rawHex = hex,
                messageRef = 0,
                statusCode = -1,
                statusLabel = "TRUNCATED",
                sections = listOf(
                    PduSection("RAW_HEX", hex.ifBlank { "EMPTY" }, PduSectionColor.MUTED)
                )
            )
        }

        val smscLen = bytes[0].toInt() and 0xFF
        val smscEnd = (1 + smscLen).coerceAtMost(bytes.size)
        val smscHex = hex.substring(0, (smscEnd * 2).coerceAtMost(hex.length))

        val tpIdx = smscEnd
        val firstOctet = bytes.getOrNull(tpIdx)?.toInt()?.and(0xFF) ?: 0
        val msgRef = bytes.getOrNull(tpIdx + 1)?.toInt()?.and(0xFF) ?: 0

        // Address (TP-RA) starts at tpIdx + 2
        val addrLen = bytes.getOrNull(tpIdx + 2)?.toInt()?.and(0xFF) ?: 0
        val addrType = bytes.getOrNull(tpIdx + 3)?.toInt()?.and(0xFF) ?: 0
        val addrByteCount = (addrLen + 1) / 2
        val addrStart = (tpIdx + 4).coerceAtMost(bytes.size)
        val addrEnd = (addrStart + addrByteCount).coerceAtMost(bytes.size)
        val addrBytes = if (addrEnd > addrStart) bytes.subList(addrStart, addrEnd) else emptyList()
        val address = decodeSemiOctetBcd(addrBytes, addrType)

        // TP-SCTS (7 bytes) then TP-DT (7 bytes) then TP-ST (1 byte)
        val sctsStart = addrEnd
        val sctsEnd = (sctsStart + 7).coerceAtMost(bytes.size)
        val scts = if (sctsEnd > sctsStart) decodeTimestamp(bytes.subList(sctsStart, sctsEnd)) else "N/A"

        val dtStart = sctsEnd
        val dtEnd = (dtStart + 7).coerceAtMost(bytes.size)
        val dt = if (dtEnd > dtStart) decodeTimestamp(bytes.subList(dtStart, dtEnd)) else "N/A"

        val statusIdx = dtEnd
        val statusByte = if (statusIdx < bytes.size) {
            bytes[statusIdx].toInt() and 0xFF
        } else {
            // Fallback for short/synthetic PDUs
            bytes.last().toInt() and 0xFF
        }

        val (statusLabel, statusColor) = classifyStatus(statusByte)

        val sections = listOf(
            PduSection("SMSC", if (smscLen == 0) "00 (None)" else "$smscHex (${smscLen}B)", PduSectionColor.CYAN),
            PduSection("TP-MTI/FLAGS", "0x%02X".format(firstOctet), PduSectionColor.BLUE),
            PduSection("TP-MR", "$msgRef (0x%02X)".format(msgRef), PduSectionColor.MAGENTA),
            PduSection("TP-RA", address.ifBlank { "UNKNOWN" }, PduSectionColor.AMBER),
            PduSection("TP-SCTS", scts, PduSectionColor.BLUE),
            PduSection("TP-DT", dt, PduSectionColor.CYAN),
            PduSection("TP-ST", "$statusLabel (0x%02X)".format(statusByte), statusColor)
        )

        return DecodedStatusReport(
            rawHex = hex,
            messageRef = msgRef,
            statusCode = statusByte,
            statusLabel = statusLabel,
            sections = sections
        )
    }

    private fun classifyStatus(code: Int): Pair<String, PduSectionColor> = when {
        code == 0x00 -> "DELIVERED" to PduSectionColor.EMERALD
        code in 0x01..0x1F -> "SHORT_MSG_ACCEPTED" to PduSectionColor.EMERALD
        code in 0x20..0x2F -> "TEMP_ERROR_RETRYING" to PduSectionColor.AMBER
        code in 0x40..0x6F -> "PERM_ERROR_FAILED" to PduSectionColor.CRIMSON
        else -> "STATUS_0x%02X".format(code and 0xFF) to PduSectionColor.MUTED
    }

    private fun decodeTimestamp(slice: List<Byte>): String {
        if (slice.size < 7) return slice.joinToString("") { "%02X".format(it) }
        fun swap(b: Byte): String {
            val v = b.toInt() and 0xFF
            val lo = v and 0x0F
            val hi = (v ushr 4) and 0x0F
            return "$lo$hi"
        }
        val yr = swap(slice[0])
        val mo = swap(slice[1])
        val dy = swap(slice[2])
        val hr = swap(slice[3])
        val mn = swap(slice[4])
        val sc = swap(slice[5])
        val tzRaw = slice[6].toInt() and 0xFF
        val sign = if ((tzRaw and 0x08) != 0) "-" else "+"
        val tzQuarters = ((tzRaw and 0x07) * 10) + ((tzRaw ushr 4) and 0x0F)
        val tzHours = tzQuarters / 4
        val tzMins = (tzQuarters % 4) * 15
        return "20$yr-$mo-$dy $hr:$mn:$sc UTC$sign%02d:%02d".format(tzHours, tzMins)
    }

    private fun decodeSemiOctetBcd(bytes: List<Byte>, addrType: Int): String {
        val sb = StringBuilder()
        //if ((addrType and 0x70) == 0x50) sb.append("+")
        val ton = (addrType ushr 4) and 0x07
        if (ton == 1) sb.append("+")

        for (b in bytes) {
            val v = b.toInt() and 0xFF
            val lo = v and 0x0F
            val hi = (v ushr 4) and 0x0F
            if (lo <= 9) sb.append(lo)
            if (hi <= 9) sb.append(hi)
        }
        return sb.toString()
    }
}
