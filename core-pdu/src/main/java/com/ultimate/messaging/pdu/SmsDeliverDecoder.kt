package com.ultimate.messaging.pdu

data class DecodedSmsDeliver(
    val rawHex: String,
    val originator: String,
    val timestamp: String,
    val hasUdh: Boolean,
    val hasMoreMessages: Boolean = false,
    val statusReportRequested: Boolean = false,
    val replyPath: Boolean = false,
    val pid: Int = 0,
    val dcs: Int = 0,
    val metadata: Map<String, String> = emptyMap(),
    val sections: List<PduSection>,
    val slices: Map<String, String>,
    val byteRanges: Map<String, IntRange> = emptyMap()
)

object SmsDeliverDecoder {
    fun decodeHex(rawHex: String): DecodedSmsDeliver {
        val hex = PduCommon.cleanHex(rawHex)
        val bytes = if (hex.length % 2 == 0) PduCommon.hexToBytes(hex).toList() else emptyList()
        if (bytes.size < 4) {
            return DecodedSmsDeliver(
                rawHex = hex,
                originator = "",
                timestamp = "N/A",
                hasUdh = false,
                sections = listOf(PduSection("RAW_HEX", hex.ifBlank { "EMPTY" }, PduSectionColor.MUTED)),
                slices = mapOf("RAW_HEX" to hex),
                byteRanges = if (bytes.isNotEmpty()) mapOf("RAW_HEX" to (0 until bytes.size)) else emptyMap()
            )
        }

        val smscLen = bytes[0].toInt() and 0xFF
        val smscEnd = (1 + smscLen).coerceAtMost(bytes.size)
        val smscRange = 0 until smscEnd
        val smscSlice = PduCommon.sliceHex(hex, smscRange.first, smscRange.last + 1)

        val tpIdx = smscEnd
        val firstOctet = bytes.getOrNull(tpIdx)?.toInt()?.and(0xFF) ?: 0
        val tpRp = (firstOctet and 0x80) != 0
        val tpUdhi = (firstOctet and 0x40) != 0
        val tpSri = (firstOctet and 0x20) != 0
        val tpMms = (firstOctet and 0x04) != 0

        val oaLen = bytes.getOrNull(tpIdx + 1)?.toInt()?.and(0xFF) ?: 0
        val oaType = bytes.getOrNull(tpIdx + 2)?.toInt()?.and(0xFF) ?: 0
        val oaByteCount = (oaLen + 1) / 2
        val oaStart = (tpIdx + 3).coerceAtMost(bytes.size)
        val oaEnd = (oaStart + oaByteCount).coerceAtMost(bytes.size)
        val oaBytes = if (oaEnd > oaStart) bytes.subList(oaStart, oaEnd) else emptyList()
        val oaRange = (tpIdx + 1).coerceAtMost(bytes.size) until oaEnd
        val oaSlice = PduCommon.sliceHex(hex, oaRange.first, oaRange.last + 1)
        val originator = PduCommon.decodeAddress(oaBytes, oaType, oaLen)

        val pidIdx = oaEnd
        val dcsIdx = (pidIdx + 1).coerceAtMost(bytes.size)
        val pid = bytes.getOrNull(pidIdx)?.toInt()?.and(0xFF) ?: 0
        val dcs = bytes.getOrNull(dcsIdx)?.toInt()?.and(0xFF) ?: 0

        val sctsStart = (dcsIdx + 1).coerceAtMost(bytes.size)
        val sctsEnd = (sctsStart + 7).coerceAtMost(bytes.size)
        val sctsRange = sctsStart until sctsEnd
        val sctsSlice = PduCommon.sliceHex(hex, sctsRange.first, sctsRange.last + 1)
        val scts = if (sctsEnd > sctsStart) {
            PduCommon.decodeTimestamp(bytes.subList(sctsStart, sctsEnd), includeUtcPrefix = true)
        } else "N/A"

        val udlIdx = sctsEnd
        val udl = bytes.getOrNull(udlIdx)?.toInt()?.and(0xFF) ?: 0
        val udStart = (udlIdx + 1).coerceAtMost(bytes.size)
        val udRange = udlIdx.coerceAtMost(bytes.size) until bytes.size
        val udSlice = PduCommon.sliceHex(hex, udRange.first, udRange.last + 1)
        val udBytes = if (udStart < bytes.size) bytes.subList(udStart, bytes.size) else emptyList()

        val meta = linkedMapOf<String, String>(
            "originator" to originator,
            "pid" to "0x%02X".format(pid),
            "dcs" to "0x%02X".format(dcs)
        )
        var udhSummary: String? = null
        var payloadStart = 0
        var singleShiftId: Int? = null
        if (tpUdhi && udBytes.isNotEmpty()) {
            val udhl = udBytes[0].toInt() and 0xFF
            val udhEnd = (1 + udhl).coerceAtMost(udBytes.size)
            payloadStart = udhEnd
            val ies = mutableListOf<String>()
            var p = 1
            while (p + 1 < udhEnd) {
                val iei = udBytes[p].toInt() and 0xFF
                val len = udBytes[p + 1].toInt() and 0xFF
                val dStart = p + 2
                val dEnd = (dStart + len).coerceAtMost(udhEnd)
                when (iei) {
                    0x00 -> {
                        if (dEnd - dStart >= 3) {
                            meta["concatRef"] = (udBytes[dStart].toInt() and 0xFF).toString()
                            meta["concatTotal"] = (udBytes[dStart + 1].toInt() and 0xFF).toString()
                            meta["concatSeq"] = (udBytes[dStart + 2].toInt() and 0xFF).toString()
                        }
                        ies += "Concat-8bit"
                    }
                    0x08 -> {
                        if (dEnd - dStart >= 4) {
                            val ref = ((udBytes[dStart].toInt() and 0xFF) shl 8) or (udBytes[dStart + 1].toInt() and 0xFF)
                            meta["concatRef"] = ref.toString()
                            meta["concatTotal"] = (udBytes[dStart + 2].toInt() and 0xFF).toString()
                            meta["concatSeq"] = (udBytes[dStart + 3].toInt() and 0xFF).toString()
                        }
                        ies += "Concat-16bit"
                    }
                    0x04, 0x05 -> {
                        if (iei == 0x04 && dEnd - dStart >= 2) {
                            meta["dstPort"] = (udBytes[dStart].toInt() and 0xFF).toString()
                            meta["srcPort"] = (udBytes[dStart + 1].toInt() and 0xFF).toString()
                        } else if (iei == 0x05 && dEnd - dStart >= 4) {
                            meta["dstPort"] = (((udBytes[dStart].toInt() and 0xFF) shl 8) or (udBytes[dStart + 1].toInt() and 0xFF)).toString()
                            meta["srcPort"] = (((udBytes[dStart + 2].toInt() and 0xFF) shl 8) or (udBytes[dStart + 3].toInt() and 0xFF)).toString()
                        }
                        ies += "Port-${if (iei == 0x04) "8" else "16"}bit"
                    }
                    0x24 -> {
                        meta["langLockShift"] = (udBytes.getOrNull(dStart)?.toInt()?.and(0xFF) ?: 0).toString()
                        ies += "Lang-Lock"
                    }
                    0x25 -> {
                        val id = udBytes.getOrNull(dStart)?.toInt()?.and(0xFF) ?: 0
                        singleShiftId = id
                        meta["langSingleShift"] = id.toString()
                        ies += "Lang-Single"
                    }
                    else -> ies += "IE-0x%02X".format(iei)
                }
                p += 2 + len
            }
            udhSummary = ies.joinToString(", ").ifEmpty { "UDHL=$udhl" }
        }
        val payloadBytes = if (payloadStart < udBytes.size) udBytes.subList(payloadStart, udBytes.size) else emptyList()
        if (payloadBytes.isNotEmpty()) {
            meta["udPayloadHex"] = PduCommon.bytesToHex(payloadBytes.toByteArray())
        }

        val alphabet = (dcs ushr 2) and 0x03
        val textPreview = if (alphabet == 0 && udBytes.isNotEmpty()) {
            val skip = if (tpUdhi) PduCommon.udhSeptetSkip(udBytes[0].toInt() and 0xFF) else 0
            PduCommon.decodeGsm7Septets(udBytes, skipSeptets = skip, maxChars = 160, singleShiftId = singleShiftId)
        } else null

        val tpMtiRange = tpIdx.coerceAtMost(bytes.size) until (tpIdx + 1).coerceAtMost(bytes.size)
        val tpPidRange = pidIdx.coerceAtMost(bytes.size) until (pidIdx + 1).coerceAtMost(bytes.size)
        val tpDcsRange = dcsIdx.coerceAtMost(bytes.size) until (dcsIdx + 1).coerceAtMost(bytes.size)

        val byteRanges = linkedMapOf(
            "SMSC" to smscRange,
            "TP-MTI/FLAGS" to tpMtiRange,
            "TP-OA" to oaRange,
            "TP-PID" to tpPidRange,
            "TP-DCS" to tpDcsRange,
            "TP-SCTS" to sctsRange,
            "TP-UDL/UD" to udRange
        )
        val slices = linkedMapOf(
            "SMSC" to smscSlice,
            "TP-MTI/MMS" to PduCommon.sliceHex(hex, tpMtiRange.first, tpMtiRange.last + 1),
            "TP-OA" to oaSlice,
            "TP-PID" to PduCommon.sliceHex(hex, tpPidRange.first, tpPidRange.last + 1),
            "TP-DCS" to PduCommon.sliceHex(hex, tpDcsRange.first, tpDcsRange.last + 1),
            "TP-SCTS" to sctsSlice,
            "TP-UDL/UD" to udSlice
        )

        val sections = buildList {
            add(PduSection("SMSC", if (smscLen == 0) "00 (None)" else "$smscSlice (${smscLen}B)", PduSectionColor.CYAN))
            add(
                PduSection(
                    "TP-MTI/FLAGS",
                    "0x%02X (RP=%d, UDHI=%d, SRI=%d, MMS=%d)".format(
                        firstOctet,
                        if (tpRp) 1 else 0,
                        if (tpUdhi) 1 else 0,
                        if (tpSri) 1 else 0,
                        if (tpMms) 1 else 0
                    ),
                    PduSectionColor.BLUE
                )
            )
            add(PduSection("TP-OA", originator.ifBlank { "UNKNOWN" }, PduSectionColor.AMBER))
            add(PduSection("TP-PID", "0x%02X".format(pid), PduSectionColor.MAGENTA))
            add(PduSection("TP-DCS", PduCommon.describeDcsDetailed(dcs), PduSectionColor.BLUE))
            add(PduSection("TP-SCTS", scts, PduSectionColor.CYAN))
            udhSummary?.let { add(PduSection("TP-UDH", it, PduSectionColor.AMBER)) }
            textPreview?.let { add(PduSection("TP-UD-Text", it, PduSectionColor.EMERALD)) }
            add(PduSection("TP-UDL/UD", "UDL=$udl • ${payloadBytes.size}B", PduSectionColor.EMERALD))
        }

        return DecodedSmsDeliver(
            rawHex = hex,
            originator = originator,
            timestamp = scts,
            hasUdh = tpUdhi,
            hasMoreMessages = tpMms,
            statusReportRequested = tpSri,
            replyPath = tpRp,
            pid = pid,
            dcs = dcs,
            metadata = meta,
            sections = sections,
            slices = slices,
            byteRanges = byteRanges
        )
    }
}