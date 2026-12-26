package com.ultimate.messaging.lab

enum class LabProtocol(val label: String) {
    STATUS_REPORT("Status Report"),
    SMS_DELIVER("Incoming SMS"),
    MMS("Incoming MMS")
}

data class PduFieldSpec(
    val key: String,
    val title: String,
    val hexSlice: String,
    val description: String,
    val specRef: String,
    val protocol: LabProtocol = LabProtocol.STATUS_REPORT,
    val sampleValue: String = ""
)

object PduFieldCatalog {
    private val whitespaceRegex = Regex("\\s+")

    val incomingSmsDeliverSpecs: List<PduFieldSpec> = listOf(
        PduFieldSpec(
            key = "SCA",
            title = "Service Centre Address (SCA)",
            hexSlice = "0791...",
            description = "Length byte + Type-of-Address (0x91 international E.164) + BCD-swapped SMSC digits.",
            specRef = "3GPP TS 23.040 §9.2.3.1 / TS 24.011",
            protocol = LabProtocol.SMS_DELIVER,
            sampleValue = "+91XXXXXXXXXX"
        ),
        PduFieldSpec(
            key = "TP-MTI",
            title = "Message Type Indicator",
            hexSlice = "octet 0 bits 0–1",
            description = "00 = SMS-DELIVER (incoming message), 10 = SMS-STATUS-REPORT (delivery report).",
            specRef = "3GPP TS 23.040 §9.2.3.1",
            protocol = LabProtocol.SMS_DELIVER,
            sampleValue = "00 (SMS-DELIVER)"
        ),
        PduFieldSpec(
            key = "TP-MMS",
            title = "More Messages to Send",
            hexSlice = "octet 0 bit 2",
            description = "0 = more messages are waiting at the SMSC, 1 = no more messages queued.",
            specRef = "3GPP TS 23.040 §9.2.3.2",
            protocol = LabProtocol.SMS_DELIVER,
            sampleValue = "1"
        ),
        PduFieldSpec(
            key = "TP-SRI",
            title = "Status Report Indication",
            hexSlice = "octet 0 bit 5",
            description = "Indicates whether the sender requested a delivery report for this message.",
            specRef = "3GPP TS 23.040 §9.2.3.4",
            protocol = LabProtocol.SMS_DELIVER,
            sampleValue = "0"
        ),
        PduFieldSpec(
            key = "TP-UDHI",
            title = "User Data Header Indicator",
            hexSlice = "octet 0 bit 6",
            description = "1 = TP-UD begins with a UDH (concatenated/multipart SMS, port-addressed SMS, WAP push).",
            specRef = "3GPP TS 23.040 §9.2.3.23",
            protocol = LabProtocol.SMS_DELIVER,
            sampleValue = "0"
        ),
        PduFieldSpec(
            key = "TP-RP",
            title = "Reply Path",
            hexSlice = "octet 0 bit 7",
            description = "1 = reply path is set via the originating SMSC.",
            specRef = "3GPP TS 23.040 §9.2.3.17",
            protocol = LabProtocol.SMS_DELIVER,
            sampleValue = "0"
        ),
        PduFieldSpec(
            key = "TP-OA",
            title = "Originating Address",
            hexSlice = "variable",
            description = "Address length (semi-octets), TON/NPI byte (0x91 international, 0xD0 alphanumeric), and sender digits/ID.",
            specRef = "3GPP TS 23.040 §9.2.3.7",
            protocol = LabProtocol.SMS_DELIVER,
            sampleValue = "+91XXXXXXXXXX"
        ),
        PduFieldSpec(
            key = "TP-PID",
            title = "Protocol Identifier",
            hexSlice = "1 byte",
            description = "0x00 = normal SMS, 0x40 = Type 0 (silent/ping), 0x41–0x47 = Replace Short Message.",
            specRef = "3GPP TS 23.040 §9.2.3.9",
            protocol = LabProtocol.SMS_DELIVER,
            sampleValue = "0x00"
        ),
        PduFieldSpec(
            key = "TP-DCS",
            title = "Data Coding Scheme",
            hexSlice = "1 byte",
            description = "Encoding (GSM-7, 8-bit, UCS-2), Class 0 (Flash SMS), or Message Waiting Indicator (MWI).",
            specRef = "3GPP TS 23.038 §4",
            protocol = LabProtocol.SMS_DELIVER,
            sampleValue = "0x00 (GSM-7)"
        ),
        PduFieldSpec(
            key = "TP-SCTS",
            title = "Service Centre Time Stamp",
            hexSlice = "7 bytes (BCD)",
            description = "7 semi-octet swapped bytes (YY MM DD HH mm SS TZ) showing when the SMSC received the message.",
            specRef = "3GPP TS 23.040 §9.2.3.11",
            protocol = LabProtocol.SMS_DELIVER,
            sampleValue = "2026-12-26T11:28:00+05:30"
        ),
        PduFieldSpec(
            key = "TP-UDL",
            title = "User Data Length",
            hexSlice = "1 byte",
            description = "Length of user data in septets (GSM-7) or octets (8-bit / UCS-2).",
            specRef = "3GPP TS 23.040 §9.2.3.16",
            protocol = LabProtocol.SMS_DELIVER,
            sampleValue = "14"
        ),
        PduFieldSpec(
            key = "TP-UD",
            title = "User Data Payload",
            hexSlice = "variable",
            description = "Optional UDH header followed by the encoded message body.",
            specRef = "3GPP TS 23.040 §9.2.3.24",
            protocol = LabProtocol.SMS_DELIVER,
            sampleValue = "Hello"
        )
    )

    val incomingMmsSpecs: List<PduFieldSpec> = listOf(
        PduFieldSpec(
            key = "X-Mms-Message-Type",
            title = "MMS Message Type",
            hexSlice = "header",
            description = "Identifies m-notification-ind (initial push), m-retrieve-conf (fetched message), or m-delivery-ind (delivery report).",
            specRef = "OMA MMS Encapsulation §7.3.30",
            protocol = LabProtocol.MMS,
            sampleValue = "m-notification-ind"
        ),
        PduFieldSpec(
            key = "X-Mms-Transaction-ID",
            title = "Transaction ID",
            hexSlice = "header (string)",
            description = "Correlates M-Notification.ind with the subsequent M-Retrieve.conf fetch.",
            specRef = "OMA MMS Encapsulation §7.3.52",
            protocol = LabProtocol.MMS,
            sampleValue = "tx-98a4f1"
        ),
        PduFieldSpec(
            key = "From",
            title = "Sender Address",
            hexSlice = "header",
            description = "Originating phone number (e.g. /TYPE=PLMN) or email address.",
            specRef = "OMA MMS Encapsulation §7.3.20",
            protocol = LabProtocol.MMS,
            sampleValue = "+91XXXXXXXXXX/TYPE=PLMN"
        ),
        PduFieldSpec(
            key = "Subject",
            title = "Message Subject",
            hexSlice = "header (optional)",
            description = "Encoded subject string if supplied by the sender.",
            specRef = "OMA MMS Encapsulation §7.3.50",
            protocol = LabProtocol.MMS,
            sampleValue = ""
        ),
        PduFieldSpec(
            key = "X-Mms-Message-Size",
            title = "Message Size",
            hexSlice = "header (int bytes)",
            description = "Approximate size of the MMS payload before downloading from MMSC.",
            specRef = "OMA MMS Encapsulation §7.3.29",
            protocol = LabProtocol.MMS,
            sampleValue = "142880"
        ),
        PduFieldSpec(
            key = "X-Mms-Expiry",
            title = "Expiry Time",
            hexSlice = "header (timestamp)",
            description = "Relative or absolute time showing how long the MMSC retains the message for download.",
            specRef = "OMA MMS Encapsulation §7.3.19",
            protocol = LabProtocol.MMS,
            sampleValue = "604800s (7d)"
        ),
        PduFieldSpec(
            key = "X-Mms-Content-Location",
            title = "Content Location URL",
            hexSlice = "header (URI)",
            description = "Carrier MMSC URL used by the device to download the M-Retrieve.conf body.",
            specRef = "OMA MMS Encapsulation §7.3.11",
            protocol = LabProtocol.MMS,
            sampleValue = "http://mmsc/..."
        ),
        PduFieldSpec(
            key = "X-Mms-Delivery-Report",
            title = "Delivery Report Requested",
            hexSlice = "header (Yes / No)",
            description = "Indicates whether the sender requested an M-Delivery.ind report.",
            specRef = "OMA MMS Encapsulation §7.3.14",
            protocol = LabProtocol.MMS,
            sampleValue = "Yes"
        ),
        PduFieldSpec(
            key = "X-Mms-Read-Report",
            title = "Read Report Requested",
            hexSlice = "header (Yes / No)",
            description = "Indicates whether the sender requested a read receipt.",
            specRef = "OMA MMS Encapsulation §7.3.42",
            protocol = LabProtocol.MMS,
            sampleValue = "No"
        ),
        PduFieldSpec(
            key = "X-Mms-Status",
            title = "Delivery Status (M-Delivery.ind)",
            hexSlice = "header (enum)",
            description = "Delivery outcome in M-Delivery.ind: Retrieved, Rejected, Deferred, Expired, or Unrecognised.",
            specRef = "OMA MMS Encapsulation §7.3.48",
            protocol = LabProtocol.MMS,
            sampleValue = "Retrieved"
        )
    )

    fun sliceFor(label: String, rawHex: String): String {
        val clean = rawHex.replace(whitespaceRegex, "").uppercase()
        if (clean.length < 4) return clean

        val scaLenBytes = runCatching { clean.substring(0, 2).toInt(16) }.getOrDefault(0).coerceAtLeast(0)
        val scaEnd = ((1 + scaLenBytes) * 2).coerceAtMost(clean.length)
        val scaHex = clean.substring(0, scaEnd)
        val body = if (clean.length > scaEnd) clean.substring(scaEnd) else ""

        return when (label.uppercase()) {
            "SCA", "SMSC" -> scaHex
            "HDR" -> body.take(2)
            "MR" -> if (body.length >= 4) body.substring(2, 4) else ""
            "TO", "RA", "DA" -> addressSlice(body)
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

    private fun addressSlice(body: String): String {
        if (body.length < 6) return ""
        val addrDigits = runCatching { body.substring(4, 6).toInt(16) }.getOrDefault(0).coerceAtLeast(0)
        val addrBytes = 1 + ((addrDigits + 1) / 2)
        val end = (4 + addrBytes * 2).coerceAtMost(body.length)
        return body.substring(4, end)
    }

    private fun afterAddress(body: String): String {
        val slice = addressSlice(body)
        if (slice.isEmpty()) return ""
        val start = (4 + slice.length).coerceAtMost(body.length)
        return body.substring(start)
    }

    fun specFor(label: String, rawHex: String): PduFieldSpec {
        val k = label.uppercase()
        val slice = sliceFor(k, rawHex).ifBlank { "—" }

        incomingSmsDeliverSpecs.firstOrNull { it.key.equals(k, ignoreCase = true) }?.let {
            return it.copy(hexSlice = if (slice != "—") slice else it.hexSlice)
        }
        incomingMmsSpecs.firstOrNull { it.key.equals(k, ignoreCase = true) }?.let {
            return it
        }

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