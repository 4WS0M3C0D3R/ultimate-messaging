package com.ultimate.messaging.pdu

data class DecodedStatusReport(
    val rawHex: String,
    val messageRef: Int,
    val statusCode: Int,
    val statusLabel: String,
    val isStatusReportQualifierSet: Boolean = false,
    val hasMoreMessages: Boolean = false,
    val sections: List<PduSection>,
    val rawSlices: Map<String, String> = emptyMap(),
    val byteRanges: Map<String, IntRange> = emptyMap()
)

object StatusReportDecoder {
    fun decodeHex(rawHex: String): DecodedStatusReport {
        val hex = PduCommon.cleanHex(rawHex)
        val bytes = if (hex.length % 2 == 0) PduCommon.hexToBytes(hex).toList() else emptyList()
        if (bytes.size < 4) {
            return DecodedStatusReport(
                rawHex = hex,
                messageRef = 0,
                statusCode = -1,
                statusLabel = "TRUNCATED",
                sections = listOf(
                    PduSection("RAW_HEX", hex.ifBlank { "EMPTY" }, PduSectionColor.MUTED)
                ),
                rawSlices = mapOf("RAW_HEX" to hex),
                byteRanges = if (bytes.isNotEmpty()) mapOf("RAW_HEX" to (0 until bytes.size)) else emptyMap()
            )
        }

        val smscLen = bytes[0].toInt() and 0xFF
        val smscEnd = (1 + smscLen).coerceAtMost(bytes.size)
        val smscRange = 0 until smscEnd
        val smscHex = PduCommon.sliceHex(hex, smscRange.first, smscRange.last + 1)

        val tpIdx = smscEnd
        val firstOctet = bytes.getOrNull(tpIdx)?.toInt()?.and(0xFF) ?: 0
        val tpMti = firstOctet and 0x03
        val isStatusReportMti = tpMti == 0x02
        val srq = (firstOctet and 0x20) != 0
        val mms = (firstOctet and 0x04) != 0
        val msgRef = bytes.getOrNull(tpIdx + 1)?.toInt()?.and(0xFF) ?: 0

        val addrLen = bytes.getOrNull(tpIdx + 2)?.toInt()?.and(0xFF) ?: 0
        val addrType = bytes.getOrNull(tpIdx + 3)?.toInt()?.and(0xFF) ?: 0
        val addrByteCount = (addrLen + 1) / 2
        val addrStart = (tpIdx + 4).coerceAtMost(bytes.size)
        val addrEnd = (addrStart + addrByteCount).coerceAtMost(bytes.size)
        val addrBytes = if (addrEnd > addrStart) bytes.subList(addrStart, addrEnd) else emptyList()
        val address = PduCommon.decodeAddress(addrBytes, addrType, addrLen)

        val sctsStart = addrEnd
        val sctsEnd = (sctsStart + 7).coerceAtMost(bytes.size)
        val scts = if (sctsEnd > sctsStart) {
            PduCommon.decodeTimestamp(bytes.subList(sctsStart, sctsEnd), includeUtcPrefix = true)
        } else "N/A"

        val dtStart = sctsEnd
        val dtEnd = (dtStart + 7).coerceAtMost(bytes.size)
        val dt = if (dtEnd > dtStart) {
            PduCommon.decodeTimestamp(bytes.subList(dtStart, dtEnd), includeUtcPrefix = true)
        } else "N/A"

        val statusIdx = dtEnd
        val hasStatusByte = statusIdx < bytes.size
        val statusByte = if (hasStatusByte) bytes[statusIdx].toInt() and 0xFF else -1
        val (statusLabel, statusColor) = when {
            !isStatusReportMti -> "NON_SR_MTI_$tpMti" to PduSectionColor.AMBER
            hasStatusByte -> classifyStatus(statusByte)
            else -> "TRUNCATED" to PduSectionColor.CRIMSON
        }

        val tpMtiRange = tpIdx.coerceAtMost(bytes.size) until (tpIdx + 1).coerceAtMost(bytes.size)
        val tpMrRange = (tpIdx + 1).coerceAtMost(bytes.size) until (tpIdx + 2).coerceAtMost(bytes.size)
        val tpRaRange = (tpIdx + 2).coerceAtMost(bytes.size) until addrEnd
        val tpSctsRange = sctsStart until sctsEnd
        val tpDtRange = dtStart until dtEnd
        val tpStRange = if (hasStatusByte) statusIdx until (statusIdx + 1) else IntRange.EMPTY

        fun sliceRange(range: IntRange): String =
            if (range.isEmpty()) "" else PduCommon.sliceHex(hex, range.first, range.last + 1)

        val rawSlices = linkedMapOf(
            "SMSC" to smscHex,
            "TP-MTI/FLAGS" to sliceRange(tpMtiRange),
            "TP-MR" to sliceRange(tpMrRange),
            "TP-RA" to sliceRange(tpRaRange),
            "TP-SCTS" to sliceRange(tpSctsRange),
            "TP-DT" to sliceRange(tpDtRange)
        )
        val byteRanges = linkedMapOf(
            "SMSC" to smscRange,
            "TP-MTI/FLAGS" to tpMtiRange,
            "TP-MR" to tpMrRange,
            "TP-RA" to tpRaRange,
            "TP-SCTS" to tpSctsRange,
            "TP-DT" to tpDtRange
        )
        if (hasStatusByte) {
            rawSlices["TP-ST"] = sliceRange(tpStRange)
            byteRanges["TP-ST"] = tpStRange
        }

        val sections = buildList {
            add(PduSection("SMSC", if (smscLen == 0) "00 (None)" else "$smscHex (${smscLen}B)", PduSectionColor.CYAN))
            add(PduSection("TP-MTI/FLAGS", "0x%02X (SRQ=%d, MMS=%d)".format(firstOctet, if (srq) 1 else 0, if (mms) 1 else 0), PduSectionColor.BLUE))
            add(PduSection("TP-MR", "$msgRef (0x%02X)".format(msgRef), PduSectionColor.MAGENTA))
            add(PduSection("TP-RA", address.ifBlank { "UNKNOWN" }, PduSectionColor.AMBER))
            add(PduSection("TP-SCTS", scts, PduSectionColor.BLUE))
            add(PduSection("TP-DT", dt, PduSectionColor.CYAN))
            add(
                PduSection(
                    "TP-ST",
                    if (hasStatusByte) "$statusLabel (0x%02X)".format(statusByte) else "TRUNCATED",
                    statusColor
                )
            )

            val piIdx = statusIdx + 1
            if (hasStatusByte && piIdx < bytes.size) {
                val pi = bytes[piIdx].toInt() and 0xFF
                val piRange = piIdx until (piIdx + 1)
                rawSlices["TP-PI"] = sliceRange(piRange)
                byteRanges["TP-PI"] = piRange
                add(PduSection("TP-PI", "0x%02X".format(pi), PduSectionColor.MUTED))

                var cursor = piIdx + 1
                if ((pi and 0x01) != 0 && cursor < bytes.size) {
                    val pidRange = cursor until (cursor + 1)
                    rawSlices["TP-PID"] = sliceRange(pidRange)
                    byteRanges["TP-PID"] = pidRange
                    add(PduSection("TP-PID", "0x%02X".format(bytes[cursor].toInt() and 0xFF), PduSectionColor.BLUE))
                    cursor += 1
                }
                if ((pi and 0x02) != 0 && cursor < bytes.size) {
                    val dcs = bytes[cursor].toInt() and 0xFF
                    val dcsRange = cursor until (cursor + 1)
                    rawSlices["TP-DCS"] = sliceRange(dcsRange)
                    byteRanges["TP-DCS"] = dcsRange
                    add(PduSection("TP-DCS", PduCommon.describeDcsDetailed(dcs), PduSectionColor.MAGENTA))
                    cursor += 1
                }
                if ((pi and 0x04) != 0 && cursor < bytes.size) {
                    val udl = bytes[cursor].toInt() and 0xFF
                    val udEnd = (cursor + 1 + udl).coerceAtMost(bytes.size)
                    val udRange = cursor until udEnd
                    rawSlices["TP-UDL/UD"] = sliceRange(udRange)
                    byteRanges["TP-UDL/UD"] = udRange
                    add(PduSection("TP-UDL/UD", "UDL=$udl", PduSectionColor.EMERALD))
                }
            }
        }

        return DecodedStatusReport(
            rawHex = hex,
            messageRef = msgRef,
            statusCode = statusByte,
            statusLabel = statusLabel,
            isStatusReportQualifierSet = srq,
            hasMoreMessages = mms,
            sections = sections,
            rawSlices = rawSlices,
            byteRanges = byteRanges
        )
    }

    private fun classifyStatus(code: Int): Pair<String, PduSectionColor> = when {
        code == 0x00 -> "DELIVERED" to PduSectionColor.EMERALD
        code == 0x01 -> "FORWARDED_TO_SM_SC" to PduSectionColor.EMERALD
        code == 0x02 -> "REPLACED_BY_SC" to PduSectionColor.EMERALD
        code in 0x03..0x1F -> "SHORT_MSG_ACCEPTED" to PduSectionColor.EMERALD
        code == 0x20 -> "CONGESTION" to PduSectionColor.AMBER
        code == 0x21 -> "SME_BUSY" to PduSectionColor.AMBER
        code == 0x22 -> "NO_RESPONSE_FROM_SME" to PduSectionColor.AMBER
        code == 0x23 -> "SERVICE_REJECTED" to PduSectionColor.AMBER
        code == 0x24 -> "QOS_NOT_AVAILABLE" to PduSectionColor.AMBER
        code == 0x25 -> "SME_ERROR" to PduSectionColor.AMBER
        code in 0x26..0x2F -> "TEMP_ERROR_RETRYING" to PduSectionColor.AMBER
        code == 0x40 -> "REMOTE_PROCEDURE_ERROR" to PduSectionColor.CRIMSON
        code == 0x41 -> "INCOMPATIBLE_DEST" to PduSectionColor.CRIMSON
        code == 0x42 -> "CONNECTION_REJECTED" to PduSectionColor.CRIMSON
        code == 0x43 -> "NOT_OBTAINABLE" to PduSectionColor.CRIMSON
        code == 0x44 -> "QOS_NOT_AVAILABLE_PERM" to PduSectionColor.CRIMSON
        code == 0x45 -> "NO_INTERWORKING" to PduSectionColor.CRIMSON
        code == 0x46 -> "SM_VALIDITY_EXPIRED" to PduSectionColor.CRIMSON
        code == 0x47 -> "SM_DELETED_BY_ORIGINATOR" to PduSectionColor.CRIMSON
        code == 0x48 -> "SM_DELETED_BY_SC_ADMIN" to PduSectionColor.CRIMSON
        code == 0x49 -> "SM_DOES_NOT_EXIST" to PduSectionColor.CRIMSON
        code in 0x4A..0x6F -> "PERM_ERROR_FAILED" to PduSectionColor.CRIMSON
        else -> "STATUS_0x%02X".format(code and 0xFF) to PduSectionColor.MUTED
    }
}