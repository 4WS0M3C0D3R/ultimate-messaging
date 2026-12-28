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
    val statusReportSpecs = listOf(
        PduFieldSpec("SMSC", "Service Centre Address", "Len + TON/NPI + BCD", "00 / 079119...", "Length-prefixed SMSC address (00 = omitted).", "3GPP TS 23.040 §9.2.2.3", PduSectionColor.CYAN),
        PduFieldSpec("TP-MTI/FLAGS", "First Octet Flags", "MTI=10, MMS, LP, SRQ, UDHI", "0x06", "Bits 1..0=10 (Status Report), bit 2=MMS, bit 3=LP, bit 5=SRQ, bit 6=UDHI.", "3GPP TS 23.040 §9.2.3.1", PduSectionColor.BLUE),
        PduFieldSpec("TP-MR", "Message Reference", "1 byte", "42 (0x2A)", "Matches the TP-MR of the original SMS-SUBMIT.", "3GPP TS 23.040 §9.2.3.6", PduSectionColor.MAGENTA),
        PduFieldSpec("TP-RA", "Recipient Address", "Len + TON/NPI + BCD", "+9198...", "Destination handset address in semi-octet BCD.", "3GPP TS 23.040 §9.2.3.8", PduSectionColor.AMBER),
        PduFieldSpec("TP-SCTS", "SC Timestamp", "7 bytes BCD+TZ", "26-12-28 17:27", "Timestamp when SC accepted the original SMS-SUBMIT.", "3GPP TS 23.040 §9.2.3.11", PduSectionColor.BLUE),
        PduFieldSpec("TP-DT", "Discharge Time", "7 bytes BCD+TZ", "26-12-28 17:27", "Time status report was generated or delivered.", "3GPP TS 23.040 §9.2.3.12", PduSectionColor.CYAN),
        PduFieldSpec("TP-ST", "Status Code", "1 byte", "0x00", "0x00=Delivered; 0x01..0x1F=Accepted; 0x20..0x2F=Temp retry; 0x40..0x6F=Failed.", "3GPP TS 23.040 §9.2.3.15", PduSectionColor.EMERALD),
        PduFieldSpec("TP-PI", "Parameter Indicator", "1 byte (optional)", "0x07", "Bit 0=TP-PID present, bit 1=TP-DCS present, bit 2=TP-UDL present, bit 7=ext.", "3GPP TS 23.040 §9.2.3.27", PduSectionColor.MUTED),
        PduFieldSpec("TP-PID", "Protocol Identifier", "1 byte (optional)", "0x00", "Echoed protocol ID when TP-PI bit 0 is set.", "3GPP TS 23.040 §9.2.3.9", PduSectionColor.MAGENTA),
        PduFieldSpec("TP-DCS", "Data Coding Scheme", "1 byte (optional)", "0x00 / 0x08", "Echoed DCS (GSM-7, 8-bit, UCS-2, MWI, message class).", "3GPP TS 23.038", PduSectionColor.BLUE),
        PduFieldSpec("TP-UDL/UD", "User Data Length & Payload", "UDH + payload", "Payload", "Optional echoed payload or UDH when TP-PI bit 2 is set.", "3GPP TS 23.040 §9.2.3.24", PduSectionColor.EMERALD)
    )

    val incomingSmsDeliverSpecs = listOf(
        PduFieldSpec("SCA", "Service Centre Address", "Len + TON/NPI + BCD", "+9198...", "SMSC address that routed the incoming SMS-DELIVER.", "3GPP TS 23.040 §9.2.2.1", PduSectionColor.CYAN),
        PduFieldSpec("TP-MTI/MMS", "Message Type & Flags", "1 byte (MTI=00, MMS, LP, SRI, UDHI, RP)", "0x04", "00=SMS-DELIVER; bit 2=MMS; bit 5=SRI; bit 6=UDHI; bit 7=RP.", "3GPP TS 23.040 §9.2.3.1", PduSectionColor.BLUE),
        PduFieldSpec("TP-OA", "Originating Address", "Len + TON/NPI + BCD/GSM-7", "+91...", "Sender MSISDN or alphanumeric short code.", "3GPP TS 23.040 §9.2.3.7", PduSectionColor.AMBER),
        PduFieldSpec("TP-PID", "Protocol Identifier", "1 byte", "0x00", "0x00=normal SMS; 0x40..0x5F=telematic/replace; 0x7F=return call.", "3GPP TS 23.040 §9.2.3.9", PduSectionColor.MAGENTA),
        PduFieldSpec("TP-DCS", "Data Coding Scheme", "1 byte", "0x00 / 0x08 / 0xF5", "GSM-7, 8-bit data, UCS-2 UTF-16, MWI, or class 0-3.", "3GPP TS 23.038", PduSectionColor.BLUE),
        PduFieldSpec("TP-SCTS", "Service Centre Time Stamp", "7 bytes BCD+TZ", "26-12-28 17:27", "Timestamp when SMSC received the message.", "3GPP TS 23.040 §9.2.3.11", PduSectionColor.CYAN),
        PduFieldSpec("TP-UDH", "User Data Header", "IEI + IEL + IED", "05 00 03 ...", "Concatenation (0x00/0x08), port addressing (0x04/0x05), EMS.", "3GPP TS 23.040 §9.2.3.24", PduSectionColor.MAGENTA),
        PduFieldSpec("TP-UDL/UD", "User Data Length & Payload", "Septets / UCS-2 / Bytes", "Payload", "Decoded SMS text or raw 8-bit binary payload.", "3GPP TS 23.040 §9.2.3.24", PduSectionColor.EMERALD)
    )

    val incomingMmsSpecs = listOf(
        PduFieldSpec("WSP-Header", "WSP Push Envelope", "TID + Type + HeadersLen", "01 06 ...", "WAP Session Protocol push header preceding MMS encapsulation.", "WAP-230-WSP", PduSectionColor.MUTED),
        PduFieldSpec("X-Mms-Message-Type", "PDU Type", "0x8C", "m-notification-ind (0x82)", "0x80=send-req, 0x82=notification-ind, 0x84=retrieve-conf, 0x86=delivery-ind.", "OMA-TS-MMS-ENC", PduSectionColor.MAGENTA),
        PduFieldSpec("X-Mms-Transaction-Id", "Transaction ID", "0x98 / Text", "txn-01", "Correlates notification, notifyresp, retrieve, and ack PDUs.", "OMA-TS-MMS-ENC", PduSectionColor.BLUE),
        PduFieldSpec("X-Mms-MMS-Version", "Protocol Version", "0x8D", "1.3 (0x93)", "MMS encapsulation version header.", "OMA-TS-MMS-ENC", PduSectionColor.CYAN),
        PduFieldSpec("From", "Sender Address", "0x89", "+91... / Insert-token", "Originator address or insert-address-token.", "OMA-TS-MMS-ENC", PduSectionColor.AMBER),
        PduFieldSpec("To / Cc / Bcc", "Recipients", "0x97 / 0x82 / 0x81", "+91...", "Recipient address headers.", "OMA-TS-MMS-ENC", PduSectionColor.AMBER),
        PduFieldSpec("Subject", "Subject", "0x96", "Encoded-string", "MMS subject string and charset.", "OMA-TS-MMS-ENC", PduSectionColor.BLUE),
        PduFieldSpec("X-Mms-Message-Class", "Message Class", "0x8A", "Personal / Auto", "Personal, Advertisement, Informational, or Auto.", "OMA-TS-MMS-ENC", PduSectionColor.MUTED),
        PduFieldSpec("X-Mms-Expiry", "Expiry", "0x88", "Relative/Absolute", "Lifetime of the message on MMSC.", "OMA-TS-MMS-ENC", PduSectionColor.CYAN),
        PduFieldSpec("X-Mms-Message-Size", "Size", "0x8E / Long-int", "48210", "Approximate payload size in bytes.", "OMA-TS-MMS-ENC", PduSectionColor.EMERALD),
        PduFieldSpec("X-Mms-Content-Location", "Fetch URL", "0x83 / URI", "http://mmsc/...", "MMSC URL used to fetch the multimedia body.", "OMA-TS-MMS-ENC", PduSectionColor.CRIMSON),
        PduFieldSpec("Content-Type & Parts", "Multipart MIME Body", "0x84 + Parts", "application/vnd.wap.multipart", "Content-ID, Content-Location, MIME headers, and binary parts.", "OMA-TS-MMS-ENC", PduSectionColor.EMERALD)
    )

    fun sliceFor(label: String, rawHex: String): String {
        val clean = rawHex.uppercase()
        if (clean.isBlank()) return "—"
        return when {
            label.startsWith("SMSC") -> clean.take(6)
            label.startsWith("TP-MTI") -> clean.drop(2).take(2)
            label.startsWith("TP-MR") -> clean.drop(4).take(2)
            label.startsWith("TP-RA") -> clean.drop(6).take(14)
            label.startsWith("TP-SCTS") -> clean.drop(20).take(14)
            label.startsWith("TP-DT") -> clean.drop(34).take(14)
            label.startsWith("TP-PI") -> clean.drop(48).take(2)
            label.startsWith("TP-PID") -> clean.drop(50).take(2)
            label.startsWith("TP-DCS") -> clean.drop(52).take(2)
            label.startsWith("TP-UDL") -> clean.drop(54).take(16)
            label.startsWith("TP-ST") -> clean.takeLast(2)
            else -> clean.take(8)
        }
    }

    fun specFor(label: String, rawHex: String): PduFieldSpec {
        val slice = sliceFor(label, rawHex)
        val match = statusReportSpecs.firstOrNull { label.startsWith(it.key) }
        return if (match != null) {
            match.copy(hexSlice = slice, sampleValue = label)
        } else {
            PduFieldSpec("PDU_FIELD", label, slice, label, "3GPP TS 23.040 PDU field.", "3GPP TS 23.040", PduSectionColor.MUTED)
        }
    }
}