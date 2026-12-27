package com.ultimate.messaging.lab

import com.ultimate.messaging.pdu.PduSectionColor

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

    fun sliceFor(label: String, rawHex: String, protocol: LabProtocol = LabProtocol.STATUS_REPORT): String {
        val clean = rawHex.replace(Regex("[^0-9A-Fa-f]"), "").uppercase()
        if (clean.isBlank()) return "—"
        if (protocol == LabProtocol.SMS_DELIVER) {
            val decoded = com.ultimate.messaging.pdu.SmsDeliverDecoder.decodeHex(clean)
            val key = decoded.slices.keys.firstOrNull { label.startsWith(it) }
            return key?.let { decoded.slices[it] }.orEmpty().ifBlank { clean.take(8) }
        }
        return when {
            label.startsWith("SMSC") -> {
                val len = clean.take(2).toIntOrNull(16) ?: 0
                clean.take((1 + len) * 2).ifBlank { clean.take(6) }
            }
            label.startsWith("TP-MTI") -> clean.drop(2).take(2)
            label.startsWith("TP-MR") -> clean.drop(4).take(2)
            label.startsWith("TP-RA") -> clean.drop(6).take(14)
            label.startsWith("TP-SCTS") -> clean.drop(20).take(14)
            label.startsWith("TP-DT") -> clean.drop(34).take(14)
            label.startsWith("TP-ST") -> clean.takeLast(2)
            else -> clean.take(8)
        }
    }

    fun specFor(label: String, rawHex: String, protocol: LabProtocol = LabProtocol.STATUS_REPORT): PduFieldSpec {
        val slice = sliceFor(label, rawHex, protocol)
        if (protocol == LabProtocol.SMS_DELIVER) {
            val baseKey = when {
                label.startsWith("SMSC") -> "SCA"
                label.startsWith("TP-MTI") -> "TP-MTI/MMS"
                label.startsWith("TP-OA") -> "TP-OA"
                label.startsWith("TP-PID") -> "TP-PID"
                label.startsWith("TP-DCS") -> "TP-DCS"
                label.startsWith("TP-SCTS") -> "TP-SCTS"
                else -> "TP-UDL/UD"
            }
            val base = incomingSmsDeliverSpecs.firstOrNull { it.key == baseKey }
            return base?.copy(hexSlice = slice, sampleValue = label)
                ?: PduFieldSpec(label, label, slice, label, "3GPP TS 23.040 SMS-DELIVER field.", "3GPP TS 23.040", PduSectionColor.MUTED)
        }
        return when {
            label.startsWith("SMSC") -> PduFieldSpec("SMSC", "Service Centre Address", slice, label, "Length-prefixed SMSC address.", "3GPP TS 23.040", PduSectionColor.CYAN)
            label.startsWith("TP-MTI") -> PduFieldSpec("TP-MTI/FLAGS", "First Octet Flags", slice, label, "Message type indicator & status report qualifiers.", "3GPP TS 23.040 §9.2.3.1", PduSectionColor.BLUE)
            label.startsWith("TP-MR") -> PduFieldSpec("TP-MR", "Message Reference", slice, label, "Matches SMS-SUBMIT reference number.", "3GPP TS 23.040 §9.2.3.6", PduSectionColor.MAGENTA)
            label.startsWith("TP-RA") -> PduFieldSpec("TP-RA", "Recipient Address", slice, label, "Destination handset address in semi-octet BCD.", "3GPP TS 23.040 §9.2.3.8", PduSectionColor.AMBER)
            label.startsWith("TP-SCTS") -> PduFieldSpec("TP-SCTS", "SC Timestamp", slice, label, "Time SMSC accepted the original SMS-SUBMIT.", "3GPP TS 23.040 §9.2.3.11", PduSectionColor.BLUE)
            label.startsWith("TP-DT") -> PduFieldSpec("TP-DT", "Discharge Time", slice, label, "Time status report was generated / delivered.", "3GPP TS 23.040 §9.2.3.12", PduSectionColor.CYAN)
            else -> PduFieldSpec("TP-ST", "Status Code", slice, label, "0x00=Delivered; 0x20-0x2F=Temporary/Pending; 0x40+=Failed.", "3GPP TS 23.040 §9.2.3.15", PduSectionColor.EMERALD)
        }
    }
}
