package com.ultimate.messaging.lab

data class PduFieldSpec(
    val key: String,
    val title: String,
    val hexSlice: String,
    val description: String,
    val specRef: String
)

object PduFieldCatalog {
    fun sliceFor(label: String, rawHex: String): String {
        val clean = rawHex.replace("\\s+".toRegex(), "")
        if (clean.length < 4) return clean
        val scaLenBytes = runCatching { clean.substring(0, 2).toInt(16) }.getOrDefault(0)
        val scaEnd = (1 + scaLenBytes) * 2
        val scaHex = if (clean.length >= scaEnd) clean.substring(0, scaEnd) else clean
        val body = if (clean.length > scaEnd) clean.substring(scaEnd) else ""

        return when (label.uppercase()) {
            "SCA", "SMSC" -> scaHex
            "HDR" -> body.take(2)
            "MR" -> if (body.length >= 4) body.substring(2, 4) else ""
            "TO", "RA", "DA" -> {
                if (body.length < 6) ""
                else {
                    val addrDigits = runCatching { body.substring(4, 6).toInt(16) }.getOrDefault(0)
                    val addrBytes = 1 + ((addrDigits + 1) / 2)
                    val end = minOf(body.length, 4 + addrBytes * 2)
                    body.substring(4, end)
                }
            }
            "SCTS" -> {
                val afterAddr = afterAddress(body)
                if (afterAddr.length >= 14) afterAddr.substring(0, 14) else ""
            }
            "DT" -> {
                val afterAddr = afterAddress(body)
                if (afterAddr.length >= 28) afterAddr.substring(14, 28) else ""
            }
            "ST" -> {
                val afterAddr = afterAddress(body)
                if (afterAddr.length >= 30) afterAddr.substring(28, 30) else ""
            }
            "EXTRA" -> {
                val afterAddr = afterAddress(body)
                if (afterAddr.length > 30) afterAddr.substring(30) else "NONE"
            }
            else -> ""
        }
    }

    private fun afterAddress(body: String): String {
        if (body.length < 6) return ""
        val addrDigits = runCatching { body.substring(4, 6).toInt(16) }.getOrDefault(0)
        val addrBytes = 1 + ((addrDigits + 1) / 2)
        val start = minOf(body.length, 4 + addrBytes * 2)
        return body.substring(start)
    }

    fun specFor(label: String, rawHex: String): PduFieldSpec {
        val k = label.uppercase()
        val slice = sliceFor(k, rawHex).ifBlank { "—" }
        return when (k) {
            "SCA", "SMSC" -> PduFieldSpec(
                key = k,
                title = "Service Centre Address (SCA)",
                hexSlice = slice,
                description = "Length byte + Type-of-Address (TON/NPI, e.g. 0x91 = international E.164) + BCD-swapped SMSC digits.",
                specRef = "3GPP TS 23.040 §9.2.3.1 / TS 24.011"
            )
            "HDR" -> PduFieldSpec(
                key = k,
                title = "First Octet / TPDU Header",
                hexSlice = slice,
                description = "Bits 0–1 MTI (0x02 = SMS-STATUS-REPORT), bit 2 MMS (0 = more messages, 1 = no more), bit 5 SRQ.",
                specRef = "3GPP TS 23.040 §9.2.3"
            )
            "MR" -> PduFieldSpec(
                key = k,
                title = "TP Message Reference",
                hexSlice = slice,
                description = "8-bit correlation ID (0–255, wraps at 255) matching this status report to the original SMS-SUBMIT.",
                specRef = "3GPP TS 23.040 §9.2.3.6"
            )
            "TO", "RA", "DA" -> PduFieldSpec(
                key = k,
                title = "Recipient / Address Field",
                hexSlice = slice,
                description = "Address length (semi-octets), TON/NPI octet (0x81 national/unknown, 0x91 international), and BCD digits.",
                specRef = "3GPP TS 23.040 §9.2.3.8"
            )
            "SCTS" -> PduFieldSpec(
                key = k,
                title = "Service Centre Time Stamp",
                hexSlice = slice,
                description = "7 BCD octets (YY MM DD HH mm SS TZ) showing when the SMSC received the message.",
                specRef = "3GPP TS 23.040 §9.2.3.11"
            )
            "DT" -> PduFieldSpec(
                key = k,
                title = "Discharge Time",
                hexSlice = slice,
                description = "7 BCD octets showing when the SMSC delivered or failed to deliver the TPDU to the recipient.",
                specRef = "3GPP TS 23.040 §9.2.3.13"
            )
            "ST" -> PduFieldSpec(
                key = k,
                title = "TP Status",
                hexSlice = slice,
                description = "1-byte delivery code: 0x00 = delivered, 0x01–0x1F = temporary error, 0x40–0x5F = permanent error.",
                specRef = "3GPP TS 23.040 §9.2.3.15"
            )
            "EXTRA" -> PduFieldSpec(
                key = k,
                title = "Optional Parameter Indicator / User Data",
                hexSlice = slice,
                description = "TP-PI flags and optional TP-DCS/TP-UDL/TP-UD tail bytes when the SMSC attaches extra metadata.",
                specRef = "3GPP TS 23.040 §9.2.3.27"
            )
            else -> PduFieldSpec(
                key = k,
                title = "PDU Field",
                hexSlice = slice,
                description = "Decoded 3GPP SMS TPDU segment.",
                specRef = "3GPP TS 23.040"
            )
        }
    }
}
