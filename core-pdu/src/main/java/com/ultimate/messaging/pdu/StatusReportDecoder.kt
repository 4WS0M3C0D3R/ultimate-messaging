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
    val sections: List<PduSection>,
    val warnings: List<String> = emptyList()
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
                ),
                warnings = listOf("PDU shorter than minimum 4 bytes (${bytes.size}B)")
            )
        }

        val warnings = mutableListOf<String>()
        val smscLen = bytes[0].toInt() and 0xFF
        val smscEnd = (1 + smscLen).coerceAtMost(bytes.size)
        if (1 + smscLen > bytes.size) warnings += "SMSC truncated"
        val smscHex = hex.substring(0, (smscEnd * 2).coerceAtMost(hex.length))

        val tpIdx = smscEnd
        val firstOctet = bytes.getOrNull(tpIdx)?.toInt()?.and(0xFF) ?: 0
        val mti = firstOctet and 0x03
        val mms = (firstOctet and 0x04) != 0
        val lp = (firstOctet and 0x08) != 0
        val srq = (firstOctet and 0x20) != 0
        val udhi = (firstOctet and 0x40) != 0
        val msgRef = bytes.getOrNull(tpIdx + 1)?.toInt()?.and(0xFF) ?: 0

        val addrLen = bytes.getOrNull(tpIdx + 2)?.toInt()?.and(0xFF) ?: 0
        val addrType = bytes.getOrNull(tpIdx + 3)?.toInt()?.and(0xFF) ?: 0
        val addrByteCount = (addrLen + 1) / 2
        val addrStart = (tpIdx + 4).coerceAtMost(bytes.size)
        val addrEnd = (addrStart + addrByteCount).coerceAtMost(bytes.size)
        if (addrEnd < addrStart + addrByteCount) warnings += "TP-RA truncated"
        val addrBytes = if (addrEnd > addrStart) bytes.subList(addrStart, addrEnd) else emptyList()
        val address = decodeSemiOctetBcd(addrBytes, addrType)

        val sctsStart = addrEnd
        val sctsEnd = (sctsStart + 7).coerceAtMost(bytes.size)
        val scts = if (sctsEnd == sctsStart + 7) decodeTimestamp(bytes.subList(sctsStart, sctsEnd)) else "N/A"

        val dtStart = sctsEnd
        val dtEnd = (dtStart + 7).coerceAtMost(bytes.size)
        val dt = if (dtEnd == dtStart + 7) decodeTimestamp(bytes.subList(dtStart, dtEnd)) else "N/A"

        val statusIdx = dtEnd
        val statusByte = if (statusIdx < bytes.size) {
            bytes[statusIdx].toInt() and 0xFF
        } else {
            warnings += "TP-ST fell back to trailing byte"
            bytes.last().toInt() and 0xFF
        }

        val (statusLabel, statusColor) = classifyStatus(statusByte)

        val sections = buildList {
            add(PduSection("SMSC", if (smscLen == 0) "00 (None)" else "$smscHex (${smscLen}B)", PduSectionColor.CYAN))
            add(
                PduSection(
                    "TP-MTI/FLAGS",
                    "0x%02X (MTI=%d MMS=%d LP=%d SRQ=%d UDHI=%d)".format(
                        firstOctet, mti, mms.bit, lp.bit, srq.bit, udhi.bit
                    ),
                    PduSectionColor.BLUE
                )
            )
            add(PduSection("TP-MR", "$msgRef (0x%02X)".format(msgRef), PduSectionColor.MAGENTA))
            add(
                PduSection(
                    "TP-RA",
                    "${address.ifBlank { "UNKNOWN" }} (len=$addrLen toa=0x%02X)".format(addrType),
                    PduSectionColor.AMBER
                )
            )
            add(PduSection("TP-SCTS", scts, PduSectionColor.BLUE))
            add(PduSection("TP-DT", dt, PduSectionColor.CYAN))
            add(PduSection("TP-ST", "$statusLabel (0x%02X)".format(statusByte), statusColor))

            val piIdx = statusIdx + 1
            if (piIdx < bytes.size) {
                val pi = bytes[piIdx].toInt() and 0xFF
                var cursor = piIdx + 1
                val pid = if ((pi and 0x01) != 0 && cursor < bytes.size) bytes[cursor++].toInt() and 0xFF else null
                val dcs = if ((pi and 0x02) != 0 && cursor < bytes.size) bytes[cursor++].toInt() and 0xFF else null
                val udl = if ((pi and 0x04) != 0 && cursor < bytes.size) bytes[cursor++].toInt() and 0xFF else null

                add(PduSection("TP-PI", "0x%02X".format(pi), PduSectionColor.MUTED))
                pid?.let { add(PduSection("TP-PID", "0x%02X".format(it), PduSectionColor.MAGENTA)) }
                dcs?.let {
                    add(
                        PduSection(
                            "TP-DCS",
                            "0x%02X (${describeDcs(it)})".format(it),
                            PduSectionColor.BLUE
                        )
                    )
                }
                udl?.let {
                    val remaining = bytes.subList(cursor, bytes.size)
                    val udHex = remaining.joinToString("") { b -> "%02X".format(b) }
                    add(
                        PduSection(
                            "TP-UDL/UD",
                            "UDL=$it • ${udHex.ifBlank { "NONE" }}",
                            PduSectionColor.EMERALD
                        )
                    )
                }
            }
        }

        return DecodedStatusReport(
            rawHex = hex,
            messageRef = msgRef,
            statusCode = statusByte,
            statusLabel = statusLabel,
            sections = sections,
            warnings = warnings
        )
    }

    fun describeDcs(dcs: Int): String {
        val code = dcs and 0xFF
        return when {
            (code and 0xC0) == 0x00 -> {
                val alphabet = when ((code ushr 2) and 0x03) {
                    0 -> "GSM-7"
                    1 -> "8-bit"
                    2 -> "UCS-2"
                    else -> "Reserved"
                }
                val cls = if ((code and 0x10) != 0) " Class ${code and 0x03}" else ""
                "General $alphabet$cls"
            }
            (code and 0xF0) == 0xF0 -> {
                val alpha = if ((code and 0x04) != 0) "8-bit" else "GSM-7"
                "Class ${code and 0x03} $alpha"
            }
            (code and 0xF0) in listOf(0xC0, 0xD0, 0xE0) -> "MWI 0x%02X".format(code)
            else -> "Reserved 0x%02X".format(code)
        }
    }

    private val Boolean.bit: Int get() = if (this) 1 else 0

    private fun classifyStatus(code: Int): Pair<String, PduSectionColor> = when (code) {
        0x00 -> "DELIVERED" to PduSectionColor.EMERALD
        0x01 -> "FORWARDED_UNCONFIRMED" to PduSectionColor.EMERALD
        0x02 -> "REPLACED_BY_SC" to PduSectionColor.EMERALD
        in 0x03..0x1F -> "SHORT_MSG_ACCEPTED" to PduSectionColor.EMERALD
        in 0x20..0x2F -> "TEMP_ERROR_RETRYING" to PduSectionColor.AMBER
        in 0x40..0x4F -> "PERM_ERROR_FAILED" to PduSectionColor.CRIMSON
        in 0x60..0x6F -> "TEMP_ERROR_STOPPED" to PduSectionColor.CRIMSON
        else -> "STATUS_0x%02X".format(code and 0xFF) to PduSectionColor.MUTED
    }

    private fun decodeTimestamp(slice: List<Byte>): String {
        if (slice.size < 7) return slice.joinToString("") { "%02X".format(it) }
        fun swap(b: Byte): String {
            val v = b.toInt() and 0xFF
            return "${v and 0x0F}${(v ushr 4) and 0x0F}"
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
        if (((addrType ushr 4) and 0x07) == 1) sb.append("+")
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