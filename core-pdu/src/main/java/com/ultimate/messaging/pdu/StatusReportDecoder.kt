package com.ultimate.messaging.pdu

enum class PduSectionColor {
    CYAN, BLUE, MAGENTA, AMBER, EMERALD, CRIMSON, MUTED
}

data class PduFieldBadge(
    val label: String,
    val value: String,
    val color: PduSectionColor
)

data class DecodedStatusReport(
    val rawHex: String,
    val smsc: String,
    val smscLookupTag: String,
    val messageRef: Int,
    val recipient: String,
    val scts: String,
    val dischargeTime: String,
    val statusByte: Int,
    val statusLabel: String,
    val isPermanentError: Boolean,
    val hasExtraBytes: Boolean,
    val sections: List<PduFieldBadge>
)

object StatusReportDecoder {
    fun decodeHex(hexInput: String): DecodedStatusReport {
        val hex = hexInput.filter { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }.uppercase()
        val bytes = hex.chunked(2).filter { it.length == 2 }.map { it.toInt(16) }
        if (bytes.size < 18) {
            return DecodedStatusReport(
                rawHex = hex,
                smsc = "INVALID",
                smscLookupTag = "TRUNCATED_PDU",
                messageRef = -1,
                recipient = "",
                scts = "",
                dischargeTime = "",
                statusByte = -1,
                statusLabel = "INVALID_PDU",
                isPermanentError = false,
                hasExtraBytes = false,
                sections = listOf(PduFieldBadge("ERROR", "PDU too short", PduSectionColor.CRIMSON))
            )
        }

        var idx = 0
        val scaLen = bytes[idx++]
        val scaTon = if (scaLen >= 1) bytes[idx] else 0
        val smscDigits = if (scaLen > 1) bcdSwap(bytes.subList(idx + 1, (idx + scaLen).coerceAtMost(bytes.size))) else ""
        idx = (1 + scaLen).coerceAtMost(bytes.size)

        val hdr = bytes.getOrElse(idx++) { 0 }
        val mms = if ((hdr and 0x04) != 0) "NO_MORE(1)" else "MORE(0)"

        val mr = bytes.getOrElse(idx++) { 0 }
        val raLen = bytes.getOrElse(idx++) { 0 }
        val raTon = bytes.getOrElse(idx++) { 0 }
        val raBytesCount = (raLen + 1) / 2
        val raDigits = bcdSwap(bytes.subList(idx, (idx + raBytesCount).coerceAtMost(bytes.size))).take(raLen)
        idx = (idx + raBytesCount).coerceAtMost(bytes.size)

        val scts = decodeTimestamp(bytes, idx); idx += 7
        val dt = decodeTimestamp(bytes, idx); idx += 7
        val st = bytes.getOrElse(idx++) { -1 }
        val hasExtra = idx < bytes.size

        val (statusLabel, statusColor, isPerm) = when (st) {
            0x00 -> Triple("DELIVERED (0x00)", PduSectionColor.EMERALD, false)
            0x45 -> Triple("PERM_ERROR (0x45)", PduSectionColor.CRIMSON, true)
            else -> Triple("STATUS 0x${st.toString(16).uppercase().padStart(2, '0')}", PduSectionColor.AMBER, st in 0x40..0x7F)
        }

        val smscTag = when {
            smscDigits.startsWith("91981005") -> "Airtel/Vi India [HARDCODED_PREFIX]"
            else -> "UNMAPPED_SMSC"
        }

        val sections = listOf(
            PduFieldBadge("SCA", "+$smscDigits (TON=${scaTon.toString(16).uppercase()})", PduSectionColor.CYAN),
            PduFieldBadge("HDR", "MTI=02 $mms", PduSectionColor.BLUE),
            PduFieldBadge("MR", "$mr (0x${mr.toString(16).uppercase().padStart(2, '0')})", PduSectionColor.MAGENTA),
            PduFieldBadge("TO", "$raDigits (TON=${raTon.toString(16).uppercase()})", PduSectionColor.AMBER),
            PduFieldBadge("SCTS/DT", "$scts | $dt", PduSectionColor.AMBER),
            PduFieldBadge("ST", statusLabel, statusColor),
            PduFieldBadge("EXTRA", if (hasExtra) "PRESENT" else "NONE (no TP-PI/UD)", PduSectionColor.MUTED)
        )

        return DecodedStatusReport(
            rawHex = hex,
            smsc = "+$smscDigits",
            smscLookupTag = smscTag,
            messageRef = mr,
            recipient = raDigits,
            scts = scts,
            dischargeTime = dt,
            statusByte = st,
            statusLabel = statusLabel,
            isPermanentError = isPerm,
            hasExtraBytes = hasExtra,
            sections = sections
        )
    }

    private fun bcdSwap(bytes: List<Int>): String = buildString {
        for (b in bytes) {
            val lo = b and 0x0F
            val hi = (b ushr 4) and 0x0F
            if (lo in 0..9) append(lo)
            if (hi in 0..9) append(hi)
        }
    }

    private fun decodeTimestamp(bytes: List<Int>, offset: Int): String {
        if (offset + 6 >= bytes.size) return "N/A"
        fun swapByte(v: Int): String = "${(v and 0x0F)}${(v ushr 4) and 0x0F}"
        val y = swapByte(bytes[offset])
        val m = swapByte(bytes[offset + 1])
        val d = swapByte(bytes[offset + 2])
        val h = swapByte(bytes[offset + 3])
        val min = swapByte(bytes[offset + 4])
        val s = swapByte(bytes[offset + 5])
        val tzRaw = bytes[offset + 6]
        val sign = if ((tzRaw and 0x08) != 0) "-" else "+"
        val qh = ((tzRaw and 0x0F) * 10) + ((tzRaw ushr 4) and 0x07)
        val mins = qh * 15
        val tzStr = "UTC$sign${(mins / 60).toString().padStart(2, '0')}:${(mins % 60).toString().padStart(2, '0')}"
        return "20$y-$m-$d $h:$min:$s ($tzStr)"
    }
}
