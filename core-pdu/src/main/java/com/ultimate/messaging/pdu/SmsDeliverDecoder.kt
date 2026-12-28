package com.ultimate.messaging.pdu

data class DecodedSmsDeliver(
    val rawHex: String,
    val originator: String,
    val timestamp: String,
    val hasUdh: Boolean,
    val sections: List<PduSection>,
    val slices: Map<String, String>
)

object SmsDeliverDecoder {
    fun decodeHex(rawHex: String): DecodedSmsDeliver {
        val hex = rawHex.replace(Regex("[^0-9A-Fa-f]"), "").uppercase()
        val bytes = hex.chunked(2).mapNotNull { it.toIntOrNull(16)?.toByte() }
        if (bytes.size < 4) {
            return DecodedSmsDeliver(
                rawHex = hex,
                originator = "",
                timestamp = "N/A",
                hasUdh = false,
                sections = listOf(PduSection("RAW_HEX", hex.ifBlank { "EMPTY" }, PduSectionColor.MUTED)),
                slices = mapOf("RAW_HEX" to hex)
            )
        }

        val smscLen = bytes[0].toInt() and 0xFF
        val smscEnd = (1 + smscLen).coerceAtMost(bytes.size)
        val smscSlice = hex.substring(0, (smscEnd * 2).coerceAtMost(hex.length))

        val tpIdx = smscEnd
        val firstOctet = bytes.getOrNull(tpIdx)?.toInt()?.and(0xFF) ?: 0
        val tpUdhi = (firstOctet and 0x40) != 0
        val tpMms = (firstOctet and 0x04) != 0

        val oaLen = bytes.getOrNull(tpIdx + 1)?.toInt()?.and(0xFF) ?: 0
        val oaType = bytes.getOrNull(tpIdx + 2)?.toInt()?.and(0xFF) ?: 0
        val oaByteCount = (oaLen + 1) / 2
        val oaStart = (tpIdx + 3).coerceAtMost(bytes.size)
        val oaEnd = (oaStart + oaByteCount).coerceAtMost(bytes.size)
        val oaBytes = if (oaEnd > oaStart) bytes.subList(oaStart, oaEnd) else emptyList()
        val oaSlice = hex.substring(
            ((tpIdx + 1) * 2).coerceAtMost(hex.length),
            (oaEnd * 2).coerceAtMost(hex.length)
        )
        val originator = decodeAddress(oaBytes, oaType, oaLen)

        val pidIdx = oaEnd
        val dcsIdx = pidIdx + 1
        val pid = bytes.getOrNull(pidIdx)?.toInt()?.and(0xFF) ?: 0
        val dcs = bytes.getOrNull(dcsIdx)?.toInt()?.and(0xFF) ?: 0

        val sctsStart = (dcsIdx + 1).coerceAtMost(bytes.size)
        val sctsEnd = (sctsStart + 7).coerceAtMost(bytes.size)
        val sctsSlice = hex.substring(
            (sctsStart * 2).coerceAtMost(hex.length),
            (sctsEnd * 2).coerceAtMost(hex.length)
        )
        val scts = if (sctsEnd > sctsStart) decodeTimestamp(bytes.subList(sctsStart, sctsEnd)) else "N/A"

        val udlIdx = sctsEnd
        val udl = bytes.getOrNull(udlIdx)?.toInt()?.and(0xFF) ?: 0
        val udSlice = hex.substring((udlIdx * 2).coerceAtMost(hex.length))
        val udPayloadBytes = (bytes.size - (udlIdx + 1)).coerceAtLeast(0)

        val slices = linkedMapOf(
            "SMSC" to smscSlice,
            "TP-MTI/MMS" to hex.substring((tpIdx * 2).coerceAtMost(hex.length), ((tpIdx + 1) * 2).coerceAtMost(hex.length)),
            "TP-OA" to oaSlice,
            "TP-PID" to hex.substring((pidIdx * 2).coerceAtMost(hex.length), ((pidIdx + 1) * 2).coerceAtMost(hex.length)),
            "TP-DCS" to hex.substring((dcsIdx * 2).coerceAtMost(hex.length), ((dcsIdx + 1) * 2).coerceAtMost(hex.length)),
            "TP-SCTS" to sctsSlice,
            "TP-UDL/UD" to udSlice
        )

        val sections = listOf(
            PduSection("SMSC", if (smscLen == 0) "00 (None)" else "$smscSlice (${smscLen}B)", PduSectionColor.CYAN),
            PduSection("TP-MTI/MMS", "0x%02X (UDHI=%d, MMS=%d)".format(firstOctet, if (tpUdhi) 1 else 0, if (tpMms) 1 else 0), PduSectionColor.BLUE),
            PduSection("TP-OA", originator.ifBlank { "UNKNOWN" }, PduSectionColor.AMBER),
            PduSection("TP-PID", "0x%02X".format(pid), PduSectionColor.MAGENTA),
            PduSection("TP-DCS", "0x%02X".format(dcs), PduSectionColor.BLUE),
            PduSection("TP-SCTS", scts, PduSectionColor.CYAN),
            PduSection("TP-UDL/UD", "UDL=$udl • ${udPayloadBytes}B${if (tpUdhi) " • UDH" else ""}", PduSectionColor.EMERALD)
        )

        return DecodedSmsDeliver(
            rawHex = hex,
            originator = originator,
            timestamp = scts,
            hasUdh = tpUdhi,
            sections = sections,
            slices = slices
        )
    }

    private fun decodeAddress(bytes: List<Byte>, addrType: Int, oaLenSemiOctets: Int): String {
        val ton = (addrType ushr 4) and 0x07
        if (ton == 5) {
            val septetCount = (oaLenSemiOctets * 4) / 7
            return decodeGsm7Septets(bytes, septetCount)
        }
        val sb = StringBuilder()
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

    private fun decodeGsm7Septets(bytes: List<Byte>, septetCount: Int): String {
        if (bytes.isEmpty() || septetCount <= 0) return ""
        val out = StringBuilder(septetCount)
        for (i in 0 until septetCount) {
            val bitOffset = i * 7
            val byteIdx = bitOffset / 8
            val shift = bitOffset % 8
            val curr = bytes.getOrNull(byteIdx)?.toInt()?.and(0xFF) ?: 0
            val next = bytes.getOrNull(byteIdx + 1)?.toInt()?.and(0xFF) ?: 0
            val value = ((curr ushr shift) or (next shl (8 - shift))) and 0x7F
            out.append(if (value == 0x00) '@' else value.toChar())
        }
        return out.toString().trim()
    }

    private fun decodeTimestamp(slice: List<Byte>): String {
        if (slice.size < 7) return slice.joinToString("") { "%02X".format(it) }
        fun swap(b: Byte): String {
            val v = b.toInt() and 0xFF
            return "${v and 0x0F}${(v ushr 4) and 0x0F}"
        }
        val tzRaw = slice[6].toInt() and 0xFF
        val sign = if ((tzRaw and 0x08) != 0) "-" else "+"
        val tzQuarters = ((tzRaw and 0x07) * 10) + ((tzRaw ushr 4) and 0x0F)
        return "20${swap(slice[0])}-${swap(slice[1])}-${swap(slice[2])} ${swap(slice[3])}:${swap(slice[4])}:${swap(slice[5])} UTC$sign%02d:%02d".format(tzQuarters / 4, (tzQuarters % 4) * 15)
    }
}