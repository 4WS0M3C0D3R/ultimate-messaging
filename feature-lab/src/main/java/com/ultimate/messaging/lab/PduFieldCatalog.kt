package com.ultimate.messaging.lab

import com.ultimate.messaging.pdu.PduSectionColor
import com.ultimate.messaging.pdu.StatusReportDecoder

enum class LabProtocol(val label: String) {
    STATUS_REPORT("Status Report"),
    SMS_DELIVER("SMS-DELIVER"),
    MMS("MMS / WAP")
}

data class PduFieldSpec(
    val key: String,
    val title: String,
    val hexSlice: String,
    val sampleValue: String,
    val description: String,
    val specRef: String,
    val color: PduSectionColor
)

object PduFieldCatalog {
    val incomingSmsDeliverSpecs = listOf(
        PduFieldSpec("SCA", "Service Centre Address", "Len + TON/NPI + BCD", "+9198...", "SMSC address that routed the incoming SMS-DELIVER.", "3GPP TS 23.040 §9.2.2.1", PduSectionColor.CYAN),
        PduFieldSpec("TP-MTI/MMS", "Message Type & More Messages", "1 byte (bits 0-2)", "0x04", "00 = SMS-DELIVER; bit 2 = More Messages to Send.", "3GPP TS 23.040 §9.2.3.1", PduSectionColor.BLUE),
        PduFieldSpec("TP-OA", "Originating Address", "Len + TON/NPI + BCD", "+91...", "Sender MSISDN or alphanumeric short code.", "3GPP TS 23.040 §9.2.3.7", PduSectionColor.AMBER),
        PduFieldSpec("TP-PID", "Protocol Identifier", "1 byte", "0x00", "0x00 = standard SMS; 0x7F = Return Call; Type 0 silent.", "3GPP TS 23.040 §9.2.3.9", PduSectionColor.MAGENTA),
        PduFieldSpec("TP-DCS", "Data Coding Scheme", "1 byte", "0x00 / 0x08", "GSM 7-bit, 8-bit data, or UCS-2 UTF-16.", "3GPP TS 23.038", PduSectionColor.BLUE),
        PduFieldSpec("TP-SCTS", "Service Centre Time Stamp", "7 bytes BCD+TZ", "26-12-26 13:05", "Timestamp when SMSC received the message.", "3GPP TS 23.040 §9.2.3.11", PduSectionColor.CYAN),
        PduFieldSpec("TP-UDL/UD", "User Data Length & Payload", "UDH + Septets/UCS-2", "Payload", "Includes UDH concatenation/port headers if TP-UDHI=1.", "3GPP TS 23.040 §9.2.3.24", PduSectionColor.EMERALD)
    )

    val incomingMmsSpecs = listOf(
        PduFieldSpec("X-Mms-Message-Type", "PDU Type", "0x8C", "m-notification-ind", "WAP Push MMS notification announcing content on MMSC.", "OMA-TS-MMS-ENC", PduSectionColor.MAGENTA),
        PduFieldSpec("X-Mms-Transaction-Id", "Transaction ID", "Text / Octets", "txn-01", "Correlates notification, response, and ACK PDUs.", "OMA-TS-MMS-ENC", PduSectionColor.BLUE),
        PduFieldSpec("X-Mms-MMS-Version", "Protocol Version", "0x8D", "1.3", "MMS encapsulation version header.", "OMA-TS-MMS-ENC", PduSectionColor.CYAN),
        PduFieldSpec("From", "Sender Address", "Encoded-string", "+91...", "Originator address or insert-address-token.", "OMA-TS-MMS-ENC", PduSectionColor.AMBER),
        PduFieldSpec("X-Mms-Message-Size", "Size", "Long-integer", "48210", "Approximate payload size in bytes.", "OMA-TS-MMS-ENC", PduSectionColor.EMERALD),
        PduFieldSpec("X-Mms-Content-Location", "Fetch URL", "URI", "http://mmsc/...", "MMSC URL used to fetch the multimedia body.", "OMA-TS-MMS-ENC", PduSectionColor.CRIMSON)
    )

    fun sliceFor(label: String, rawHex: String): String {
        val clean = rawHex.replace(Regex("[^0-9A-Fa-f]"), "").uppercase()
        if (clean.isBlank()) return "—"
        val decoded = StatusReportDecoder.decodeHex(clean)
        decoded.rawSlices[label]?.takeIf { it.isNotBlank() }?.let { return it }

        val smscLenBytes = clean.take(2).toIntOrNull(16) ?: 0
        val smscHexLen = ((1 + smscLenBytes) * 2).coerceAtMost(clean.length)
        val tpHex = clean.substring(smscHexLen)
        return when {
            label.startsWith("SMSC") -> clean.take(smscHexLen)
            label.startsWith("TP-MTI") -> tpHex.take(2).ifBlank { "—" }
            label.startsWith("TP-MR") -> tpHex.drop(2).take(2).ifBlank { "—" }
            label.startsWith("TP-RA") -> {
                val addrLen = tpHex.drop(4).take(2).toIntOrNull(16) ?: 0
                val addrHexLen = 4 + (((addrLen + 1) / 2) * 2)
                tpHex.drop(4).take(addrHexLen).ifBlank { "—" }
            }
            label.startsWith("TP-SCTS") -> clean.takeLast(30).take(14)
            label.startsWith("TP-DT") -> clean.takeLast(16).take(14)
            label.startsWith("TP-ST") -> clean.takeLast(2).ifBlank { "—" }
            else -> clean.take(8)
        }
    }

    fun specFor(label: String, rawHex: String): PduFieldSpec {
        val slice = sliceFor(label, rawHex)
        return when {
            label.startsWith("SMSC") -> PduFieldSpec("SMSC", "Service Centre Address", slice, label, "Length-prefixed SMSC address (length byte + ToA + BCD).", "3GPP TS 23.040", PduSectionColor.CYAN)
            label.startsWith("TP-MTI") -> PduFieldSpec("TP-MTI/FLAGS", "First Octet Flags", slice, label, "Message type indicator & status report qualifiers.", "3GPP TS 23.040 §9.2.3.1", PduSectionColor.BLUE)
            label.startsWith("TP-MR") -> PduFieldSpec("TP-MR", "Message Reference", slice, label, "Matches SMS-SUBMIT reference number.", "3GPP TS 23.040 §9.2.3.6", PduSectionColor.MAGENTA)
            label.startsWith("TP-RA") -> PduFieldSpec("TP-RA", "Recipient Address", slice, label, "Address length + ToA + destination BCD digits.", "3GPP TS 23.040 §9.2.3.8", PduSectionColor.AMBER)
            label.startsWith("TP-SCTS") -> PduFieldSpec("TP-SCTS", "SC Timestamp", slice, label, "Time SMSC accepted the original SMS-SUBMIT.", "3GPP TS 23.040 §9.2.3.11", PduSectionColor.BLUE)
            label.startsWith("TP-DT") -> PduFieldSpec("TP-DT", "Discharge Time", slice, label, "Time status report was generated / delivered.", "3GPP TS 23.040 §9.2.3.12", PduSectionColor.CYAN)
            label.startsWith("TP-PI") -> PduFieldSpec("TP-PI", "Parameter Indicator", slice, label, "Indicates presence of optional TP-PID, TP-DCS, and TP-UDL.", "3GPP TS 23.040 §9.2.3.27", PduSectionColor.MUTED)
            label.startsWith("TP-PID") -> PduFieldSpec("TP-PID", "Protocol Identifier", slice, label, "Optional protocol identifier echo.", "3GPP TS 23.040 §9.2.3.9", PduSectionColor.BLUE)
            label.startsWith("TP-DCS") -> PduFieldSpec("TP-DCS", "Data Coding Scheme", slice, label, "Optional data coding scheme echo.", "3GPP TS 23.038", PduSectionColor.MAGENTA)
            label.startsWith("TP-UDL") -> PduFieldSpec("TP-UDL/UD", "User Data Length & Payload", slice, label, "Optional user data echo.", "3GPP TS 23.040 §9.2.3.24", PduSectionColor.EMERALD)
            else -> PduFieldSpec("TP-ST", "Status Code", slice, label, "0x00=Delivered; 0x20-0x2F=Temporary/Pending; 0x40+=Failed.", "3GPP TS 23.040 §9.2.3.15", PduSectionColor.EMERALD)
        }
    }
}