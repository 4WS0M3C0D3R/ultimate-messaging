package com.ultimate.messaging.pdu

import kotlin.math.ln

data class MultipartPart(
    val index: Int,
    val headerRange: IntRange,
    val bodyRange: IntRange,
    val sizeBytes: Int
)

data class MmsDecodeResult(
    val rawHex: String,
    val format: String,
    val warnings: List<String>,
    val sections: List<PduSection>,
    val slices: Map<String, String>,
    val xmlPreview: String? = null,
    val payloadOffsetBytes: Int = 0,
    val candidates: List<String> = emptyList(),
    val metadata: Map<String, String> = emptyMap(),
    val innerDecode: MmsDecodeResult? = null,
    val ranges: Map<String, IntRange> = emptyMap(),
    val multipartParts: List<MultipartPart> = emptyList()
)

object MmsHeaderDecoder {

    private const val MAX_RECURSION_DEPTH = 2
    private const val MAX_UINTVAR_BYTES = 4
    private const val MAX_MULTIPART_ENTRIES = 16

    private fun safeRange(start: Int, endExclusive: Int): IntRange {
        val s = start.coerceAtLeast(0)
        val e = endExclusive.coerceAtLeast(s)
        return if (s < e) s until e else IntRange.EMPTY
    }

    private data class CandidateMatch(
        val score: Int,
        val result: MmsDecodeResult
    )

    private data class WbxmlTableKey(
        val publicId: Int,
        val codePage: Int
    )

    private val MESSAGE_TYPES = mapOf(
        0x80 to "m-send-req",
        0x81 to "m-send-conf",
        0x82 to "m-notification-ind",
        0x83 to "m-notifyresp-ind",
        0x84 to "m-retrieve-conf",
        0x85 to "m-acknowledge-ind",
        0x86 to "m-delivery-ind",
        0x87 to "m-read-rec-ind",
        0x88 to "m-read-orig-ind",
        0x89 to "m-forward-req",
        0x8A to "m-forward-conf",
        0x8B to "m-forward-conf (ext)",
        0x8C to "m-mbox-store-req",
        0x8D to "m-mbox-store-conf",
        0x8E to "m-mbox-view-req",
        0x8F to "m-mbox-view-conf",
        0x90 to "m-mbox-upload-req",
        0x91 to "m-mbox-upload-conf",
        0x92 to "m-mbox-delete-req",
        0x93 to "m-mbox-delete-conf"
    )

    private val STANDARD_HEADER_NAMES = mapOf(
        0x81 to "Bcc",
        0x82 to "Cc",
        0x83 to "X-Mms-Content-Location",
        0x84 to "Content-Type",
        0x85 to "Date",
        0x86 to "X-Mms-Delivery-Report",
        0x87 to "X-Mms-Delivery-Time",
        0x88 to "X-Mms-Expiry",
        0x89 to "From",
        0x8A to "X-Mms-Message-Class",
        0x8B to "Message-ID",
        0x8C to "X-Mms-Message-Type",
        0x8D to "X-Mms-MMS-Version",
        0x8E to "X-Mms-Message-Size",
        0x8F to "X-Mms-Priority",
        0x90 to "X-Mms-Read-Report",
        0x91 to "X-Mms-Report-Allowed",
        0x92 to "X-Mms-Response-Status",
        0x93 to "X-Mms-Response-Text",
        0x94 to "X-Mms-Sender-Visibility",
        0x95 to "X-Mms-Status",
        0x96 to "Subject",
        0x97 to "To",
        0x98 to "X-Mms-Transaction-Id",
        0x99 to "X-Mms-Retrieve-Status",
        0x9A to "X-Mms-Retrieve-Text",
        0x9B to "X-Mms-Read-Status",
        0x9C to "X-Mms-Report-Allowed",
        0x9D to "X-Mms-Distribution-Indicator",
        0x9E to "X-Mms-Element-Descriptor"
    )

    private val MMS_ENUM_TABLES = mapOf(
        0x86 to mapOf(0x80 to "Yes", 0x81 to "No"),
        0x8A to mapOf(0x80 to "Personal", 0x81 to "Advertisement", 0x82 to "Informational", 0x83 to "Auto"),
        0x8F to mapOf(0x80 to "Low", 0x81 to "Normal", 0x82 to "High"),
        0x90 to mapOf(0x80 to "Yes", 0x81 to "No"),
        0x91 to mapOf(0x80 to "Yes", 0x81 to "No"),
        0x92 to mapOf(
            0x80 to "Ok", 0x81 to "Error-unspecified", 0x82 to "Error-service-denied",
            0x83 to "Error-message-format-corrupt", 0x84 to "Error-sending-address-unresolved",
            0x85 to "Error-message-not-found", 0x86 to "Error-network-problem",
            0x87 to "Error-content-not-accepted", 0x88 to "Error-unsupported-message"
        ),
        0x94 to mapOf(0x80 to "Hide", 0x81 to "Show"),
        0x95 to mapOf(
            0x80 to "Expired", 0x81 to "Retrieved", 0x82 to "Rejected", 0x83 to "Deferred",
            0x84 to "Unrecognised", 0x85 to "Indeterminate", 0x86 to "Forwarded", 0x87 to "Unreachable"
        ),
        0x9B to mapOf(0x80 to "Read", 0x81 to "Deleted-without-being-read")
    )

    private val CUSTOM_HEADER_NAMES = mapOf(
        0xBE to "Custom-Cancel-Id (non-standard)"
    )

    private val WSP_CONTENT_TYPES = mapOf(
        0x2E to "application/vnd.wap.sic",
        0xAE to "application/vnd.wap.sic",
        0x30 to "application/vnd.wap.slc",
        0xB0 to "application/vnd.wap.slc",
        0x33 to "application/vnd.wap.multipart.related",
        0xB3 to "application/vnd.wap.multipart.related",
        0x34 to "application/vnd.wap.mms-message",
        0xB4 to "application/vnd.wap.mms-message",
        0x36 to "application/vnd.wap.connectivity-wbxml",
        0xB6 to "application/vnd.wap.connectivity-wbxml"
    )

    private val WBXML_TAG_TABLES: Map<WbxmlTableKey, Map<Int, String>> = mapOf(
        WbxmlTableKey(0x05, 0x00) to mapOf(0x05 to "si", 0x06 to "indication", 0x07 to "info", 0x08 to "item"),
        WbxmlTableKey(0x06, 0x00) to mapOf(0x05 to "sl"),
        WbxmlTableKey(0x0B, 0x00) to mapOf(0x05 to "wap-provisioningdoc", 0x06 to "characteristic", 0x07 to "parm"),
        WbxmlTableKey(0x0C, 0x00) to mapOf(0x05 to "wap-provisioningdoc", 0x06 to "characteristic", 0x07 to "parm"),
        WbxmlTableKey(0x09, 0x00) to mapOf(0x05 to "wcss", 0x06 to "card", 0x07 to "property")
    )

    private val WBXML_ATTR_TABLES: Map<WbxmlTableKey, Map<Int, String>> = mapOf(
        WbxmlTableKey(0x05, 0x00) to mapOf(
            0x05 to "action=\"signal-none\" href=\"",
            0x06 to "action=\"signal-low\" href=\"",
            0x07 to "action=\"signal-medium\" href=\"",
            0x08 to "action=\"signal-high\" href=\"",
            0x09 to "action=\"delete\" href=\"",
            0x0A to "created=\"",
            0x0B to "href=\"",
            0x0C to "href=\"http://",
            0x0D to "href=\"http://www.",
            0x0E to "href=\"https://",
            0x0F to "href=\"https://www.",
            0x10 to "si-id=\"",
            0x11 to "class=\""
        ),
        WbxmlTableKey(0x06, 0x00) to mapOf(
            0x05 to "action=\"cache\"",
            0x06 to "action=\"signal-none\"",
            0x07 to "action=\"signal-low\"",
            0x08 to "action=\"signal-medium\"",
            0x09 to "action=\"signal-high\"",
            0x0A to "action=\"execute-low\"",
            0x0B to "href=\"",
            0x0C to "href=\"http://",
            0x0D to "href=\"http://www.",
            0x0E to "href=\"https://",
            0x0F to "href=\"https://www."
        ),
        WbxmlTableKey(0x0B, 0x00) to mapOf(0x05 to "type=\"", 0x06 to "name=\"", 0x07 to "value=\""),
        WbxmlTableKey(0x0C, 0x00) to mapOf(0x05 to "type=\"", 0x06 to "name=\"", 0x07 to "value=\"")
    )

    fun decodeHex(
        rawInput: String,
        allowCustomTags: Boolean = false
    ): MmsDecodeResult = decodeHexInternal(rawInput, allowCustomTags, depth = 0, forcedFamily = null, baseByteOffset = 0)

    fun decodeAs(
        rawInput: String,
        family: String,
        allowCustomTags: Boolean = false
    ): MmsDecodeResult = decodeHexInternal(rawInput, allowCustomTags, depth = 0, forcedFamily = family.lowercase(), baseByteOffset = 0)

    private fun decodeHexInternal(
        rawInput: String,
        allowCustomTags: Boolean,
        depth: Int,
        forcedFamily: String?,
        baseByteOffset: Int
    ): MmsDecodeResult {
        val clean = PduCommon.cleanHex(rawInput)
        if (clean.length < 2 || clean.length % 2 != 0) {
            return MmsDecodeResult(
                rawHex = clean,
                format = "invalid-hex",
                warnings = listOf("Hex input must contain an even number of nibbles."),
                sections = emptyList(),
                slices = emptyMap()
            )
        }

        val bytes = PduCommon.hexToBytes(clean)
        val wsp = unwrapWspPushUintVar(bytes)
        val innerBytes = wsp.payload
        val innerOffset = baseByteOffset + wsp.payloadOffset

        when (forcedFamily) {
            "sms" -> tryDecodeSmsWithOptionalSmsc(clean, bytes, allowCustomTags, depth, baseByteOffset)?.let { return it.second }
            "wbxml" -> return decodeWbxml(clean, innerBytes, innerOffset, wsp.warnings, wsp.wasWrapped, wsp.kind, wsp.metadata)
            "mms" -> return decodeMmsHeaders(clean, innerBytes, innerOffset, wsp.warnings, allowCustomTags, wsp.metadata)
            "text" -> tryDecodeTextProbe(clean, bytes, baseByteOffset)?.let { return it }
        }

        val matches = mutableListOf<CandidateMatch>()

        tryDecodeContainerOrProtocol(clean, bytes, baseByteOffset)?.let { matches += CandidateMatch(95, it) }
        tryDecodeSmsWithOptionalSmsc(clean, bytes, allowCustomTags, depth, baseByteOffset)?.let { (score, res) ->
            matches += CandidateMatch(score, res)
        }
        tryDecodeCellBroadcast(clean, bytes, baseByteOffset)?.let { matches += CandidateMatch(52, it) }
        tryDecode3gpp2Heuristic(clean, bytes, baseByteOffset)?.let { matches += CandidateMatch(45, it) }

        if (looksLikeWbxml(innerBytes)) {
            val wb = decodeWbxml(clean, innerBytes, innerOffset, wsp.warnings, wsp.wasWrapped, wsp.kind, wsp.metadata)
            val wbScore = if (wsp.wasWrapped) 92 else 84
            matches += CandidateMatch(wbScore - (wb.warnings.size * 5), wb)
        }

        if (looksLikeMmsHeaders(innerBytes)) {
            val mms = decodeMmsHeaders(clean, innerBytes, innerOffset, wsp.warnings, allowCustomTags, wsp.metadata)
            val mmsScore = if (wsp.wasWrapped && wsp.kind == "mms") 94 else 78
            matches += CandidateMatch(mmsScore - (mms.warnings.size * 6), mms)
        }

        tryDecodeTextProbe(clean, bytes, baseByteOffset)?.let { matches += CandidateMatch(40, it) }
        matches += CandidateMatch(10, decodeUnknownBinary(clean, bytes, baseByteOffset))

        val sorted = matches.sortedByDescending { it.score }
        val candidateLabels = sorted.map { "${it.result.format}(${it.score})" }
        val best = sorted.first()
        val runnerUp = sorted.getOrNull(1)

        val extraWarnings = mutableListOf<String>()
        if (runnerUp != null && runnerUp.score >= 45 && (best.score - runnerUp.score) <= 10) {
            extraWarnings += "Ambiguous framing: ${best.result.format} (${best.score}) vs ${runnerUp.result.format} (${runnerUp.score})."
        }

        return best.result.copy(
            warnings = best.result.warnings + extraWarnings,
            candidates = candidateLabels
        )
    }

    private fun tryDecodeContainerOrProtocol(cleanHex: String, bytes: ByteArray, baseOffset: Int): MmsDecodeResult? {
        if (bytes.size < 4) return null
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val b3 = bytes[3].toInt() and 0xFF

        val (fmt, note) = when {
            b0 == 0x1F && b1 == 0x8B -> "gzip-compressed" to "GZIP stream magic (1F 8B)"
            b0 == 0x78 && b1 in setOf(0x01, 0x5E, 0x9C, 0xDA) -> "zlib-compressed" to "ZLIB header (78 %02X)".format(b1)
            b0 == 0x50 && b1 == 0x4B && b2 == 0x03 && b3 == 0x04 -> "zip-archive" to "ZIP local file header"
            b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47 -> "png-image" to "PNG signature"
            b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF -> "jpeg-image" to "JPEG SOI marker"
            else -> return null
        }

        return MmsDecodeResult(
            rawHex = cleanHex,
            format = fmt,
            warnings = listOf("Container/opaque payload; inner content requires decompression or media parser."),
            sections = listOf(PduSection("Magic", note, PduSectionColor.CYAN)),
            slices = mapOf("Magic" to PduCommon.sliceHex(cleanHex, baseOffset, baseOffset + 4)),
            metadata = mapOf("sizeBytes" to bytes.size.toString()),
            ranges = mapOf("Magic" to safeRange(baseOffset, baseOffset + 4))
        )
    }

    private fun tryDecodeSmsWithOptionalSmsc(
        cleanHex: String,
        bytes: ByteArray,
        allowCustomTags: Boolean,
        depth: Int,
        baseOffset: Int
    ): Pair<Int, MmsDecodeResult>? {
        tryDecodeSmsTpdu(cleanHex, bytes, scOffset = 0, scHex = null, allowCustomTags, depth, baseOffset)?.let { res ->
            val score = when {
                res.format.contains("type-0") -> 96
                res.innerDecode != null && res.innerDecode.format != "unknown-binary" -> 93
                res.format.contains("udh") -> 86
                else -> 70
            }
            return score to res
        }

        if (bytes.size >= 12) {
            val scLen = bytes[0].toInt() and 0xFF
            if (scLen in 1..11 && 1 + scLen + 8 <= bytes.size) {
                val scTon = bytes[1].toInt() and 0xFF
                if ((scTon and 0x80) != 0) {
                    val tpduBytes = bytes.copyOfRange(1 + scLen, bytes.size)
                    val scHex = PduCommon.sliceHex(cleanHex, baseOffset, baseOffset + 1 + scLen)
                    tryDecodeSmsTpdu(cleanHex, tpduBytes, scOffset = 1 + scLen, scHex = scHex, allowCustomTags, depth, baseOffset)?.let { res ->
                        val score = when {
                            res.format.contains("type-0") -> 97
                            res.innerDecode != null && res.innerDecode.format != "unknown-binary" -> 94
                            res.format.contains("udh") -> 88
                            else -> 74
                        }
                        return score to res.copy(
                            payloadOffsetBytes = baseOffset + 1 + scLen,
                            metadata = res.metadata + ("smscOctets" to scLen.toString())
                        )
                    }
                }
            }
        }
        return null
    }

    private fun tryDecodeSmsTpdu(
        cleanHex: String,
        bytes: ByteArray,
        scOffset: Int,
        scHex: String?,
        allowCustomTags: Boolean,
        depth: Int,
        baseOffset: Int
    ): MmsDecodeResult? {
        if (bytes.size < 4) return null
        val firstOctet = bytes[0].toInt() and 0xFF
        val mti = firstOctet and 0x03
        val udhi = (firstOctet and 0x40) != 0

        return when (mti) {
            0x00 -> decodeSmsDeliver(cleanHex, bytes, scOffset, scHex, firstOctet, udhi, allowCustomTags, depth, baseOffset)
            0x01 -> decodeSmsSubmit(cleanHex, bytes, scOffset, scHex, firstOctet, udhi, allowCustomTags, depth, baseOffset)
            0x02 -> {
                val tpOffset = baseOffset + scOffset
                val sections = buildList {
                    if (scHex != null) add(PduSection("SMSC", scHex, PduSectionColor.MUTED))
                    add(PduSection("TP-MTI", "SMS-STATUS-REPORT (0x%02X)".format(firstOctet), PduSectionColor.CYAN))
                    add(PduSection("TP-MR", "0x%02X".format(bytes[1].toInt() and 0xFF), PduSectionColor.BLUE))
                    if (bytes.size >= 9) {
                        add(PduSection("TP-SCTS", PduCommon.decodeTimestamp(bytes.copyOfRange(2, 9).toList()), PduSectionColor.EMERALD))
                    }
                }
                MmsDecodeResult(
                    rawHex = cleanHex,
                    format = "sms-status-report",
                    warnings = emptyList(),
                    sections = sections,
                    slices = mapOf("TP-MTI" to PduCommon.sliceHex(cleanHex, tpOffset, tpOffset + 1)),
                    payloadOffsetBytes = tpOffset,
                    ranges = mapOf("TP-MTI" to safeRange(tpOffset, tpOffset + 1))
                )
            }
            else -> null
        }
    }

    private fun decodeSmsDeliver(
        cleanHex: String,
        bytes: ByteArray,
        scOffset: Int,
        scHex: String?,
        firstOctet: Int,
        udhi: Boolean,
        allowCustomTags: Boolean,
        depth: Int,
        baseOffset: Int
    ): MmsDecodeResult? {
        if (bytes.size < 11) return null
        val oaLenSemi = bytes[1].toInt() and 0xFF
        val oaOctets = (oaLenSemi + 1) / 2
        val pidIdx = 2 + oaOctets
        if (pidIdx + 3 >= bytes.size) return null

        val pid = bytes[pidIdx].toInt() and 0xFF
        val dcs = bytes[pidIdx + 1].toInt() and 0xFF
        val sctsStart = pidIdx + 2
        val sctsEnd = minOf(bytes.size, sctsStart + 7)
        val udlIdx = sctsEnd
        val udl = if (udlIdx < bytes.size) (bytes[udlIdx].toInt() and 0xFF) else 0

        val oaTon = bytes.getOrNull(2)?.toInt()?.and(0xFF) ?: 0
        val oaAddrEnd = minOf(bytes.size, 3 + oaOctets)
        val oaDecoded = PduCommon.decodeAddress(
            if (oaAddrEnd > 3) bytes.copyOfRange(3, oaAddrEnd).toList() else emptyList(),
            addrType = oaTon,
            semiOctetLen = oaLenSemi
        )
        val sctsFormatted = if (sctsEnd - sctsStart == 7) {
            PduCommon.decodeTimestamp(bytes.copyOfRange(sctsStart, sctsEnd).toList())
        } else "truncated"

        val udInfo = extractUserDataPayload(
            bytes = bytes,
            udStart = udlIdx + 1,
            udhi = udhi,
            dcs = dcs,
            depth = depth,
            allowCustomTags = allowCustomTags,
            baseByteOffset = baseOffset + scOffset
        )

        val tpOffset = baseOffset + scOffset
        val sections = buildList {
            if (scHex != null) add(PduSection("SMSC", scHex, PduSectionColor.MUTED))
            add(PduSection("TP-MTI", "SMS-DELIVER (0x%02X)".format(firstOctet), PduSectionColor.CYAN))
            add(PduSection("TP-OA", oaDecoded, PduSectionColor.BLUE))
            add(PduSection("TP-PID", describePid(pid), PduSectionColor.MAGENTA))
            add(PduSection("TP-DCS", PduCommon.describeDcsDetailed(dcs), PduSectionColor.EMERALD))
            add(PduSection("TP-SCTS", sctsFormatted, PduSectionColor.CYAN))
            add(PduSection("TP-UDL", "$udl", PduSectionColor.AMBER))
            udInfo.udhSummary?.let { add(PduSection("TP-UDH", it, PduSectionColor.AMBER)) }
            udInfo.textPreview?.let { add(PduSection("TP-UD-Text", it, PduSectionColor.EMERALD)) }
        }
        val slices = linkedMapOf<String, String>().apply {
            if (scHex != null) put("SMSC", scHex)
            put("TP-MTI", PduCommon.sliceHex(cleanHex, tpOffset, tpOffset + 1))
            put("TP-OA", PduCommon.sliceHex(cleanHex, tpOffset + 1, tpOffset + 2 + oaOctets))
            put("TP-PID", PduCommon.sliceHex(cleanHex, tpOffset + pidIdx, tpOffset + pidIdx + 1))
            put("TP-DCS", PduCommon.sliceHex(cleanHex, tpOffset + pidIdx + 1, tpOffset + pidIdx + 2))
            put("TP-UDL", PduCommon.sliceHex(cleanHex, tpOffset + udlIdx, tpOffset + udlIdx + 1))
        }
        val ranges = linkedMapOf<String, IntRange>().apply {
            if (scHex != null) put("SMSC", safeRange(baseOffset, tpOffset))
            put("TP-MTI", safeRange(tpOffset, tpOffset + 1))
            put("TP-OA", safeRange(tpOffset + 1, tpOffset + 2 + oaOctets))
            put("TP-PID", safeRange(tpOffset + pidIdx, tpOffset + pidIdx + 1))
            put("TP-DCS", safeRange(tpOffset + pidIdx + 1, tpOffset + pidIdx + 2))
            put("TP-UDL", safeRange(tpOffset + udlIdx, tpOffset + udlIdx + 1))
        }

        val warnings = mutableListOf<String>()
        if (pid == 0x7F) warnings += "SIM Data Download (0x7F); secured TS 31.115/102.225 envelope may be encrypted/MAC'd."
        warnings += udInfo.warnings

        val format = when {
            pid == 0x40 -> "sms-tpdu-type-0"
            udhi -> "sms-deliver-udh"
            else -> "sms-deliver"
        }
        val meta = buildMap {
            putAll(udInfo.udhMetadata)
            put("originator", oaDecoded)
            put("dcs", "0x%02X".format(dcs))
            if (udInfo.rawPayloadHex.isNotEmpty()) put("udPayloadHex", udInfo.rawPayloadHex)
        }
        return MmsDecodeResult(
            rawHex = cleanHex,
            format = format,
            warnings = warnings,
            sections = sections,
            slices = slices,
            xmlPreview = udInfo.innerDecode?.xmlPreview,
            payloadOffsetBytes = tpOffset,
            metadata = meta,
            innerDecode = udInfo.innerDecode,
            ranges = ranges
        )
    }

    private fun decodeSmsSubmit(
        cleanHex: String,
        bytes: ByteArray,
        scOffset: Int,
        scHex: String?,
        firstOctet: Int,
        udhi: Boolean,
        allowCustomTags: Boolean,
        depth: Int,
        baseOffset: Int
    ): MmsDecodeResult? {
        if (bytes.size < 6) return null
        val mr = bytes[1].toInt() and 0xFF
        val daLenSemi = bytes[2].toInt() and 0xFF
        val daOctets = (daLenSemi + 1) / 2
        val pidIdx = 3 + daOctets
        if (pidIdx + 1 >= bytes.size) return null
        val pid = bytes[pidIdx].toInt() and 0xFF
        val dcs = bytes[pidIdx + 1].toInt() and 0xFF

        val vpf = (firstOctet shr 3) and 0x03
        val vpBytes = when (vpf) {
            0x02 -> 1
            0x01, 0x03 -> 7
            else -> 0
        }
        val udlIdx = pidIdx + 2 + vpBytes
        val daTon = bytes.getOrNull(3)?.toInt()?.and(0xFF) ?: 0
        val daEnd = minOf(bytes.size, 4 + daOctets)
        val daDecoded = PduCommon.decodeAddress(
            if (daEnd > 4) bytes.copyOfRange(4, daEnd).toList() else emptyList(),
            addrType = daTon,
            semiOctetLen = daLenSemi
        )
        val udInfo = if (udlIdx + 1 < bytes.size) {
            extractUserDataPayload(bytes, udlIdx + 1, udhi, dcs, depth, allowCustomTags, baseOffset + scOffset)
        } else UserDataInfo(null, null, null, emptyMap(), "", emptyList())

        val tpOffset = baseOffset + scOffset
        val warnings = mutableListOf<String>()
        if (udlIdx >= bytes.size) warnings += "SMS-SUBMIT truncated before TP-UD (VPF=$vpf)."
        warnings += udInfo.warnings

        val sections = buildList {
            if (scHex != null) add(PduSection("SMSC", scHex, PduSectionColor.MUTED))
            add(PduSection("TP-MTI", "SMS-SUBMIT (0x%02X)".format(firstOctet), PduSectionColor.CYAN))
            add(PduSection("TP-MR", "0x%02X".format(mr), PduSectionColor.BLUE))
            add(PduSection("TP-DA", daDecoded, PduSectionColor.BLUE))
            add(PduSection("TP-PID", describePid(pid), PduSectionColor.MAGENTA))
            add(PduSection("TP-DCS", PduCommon.describeDcsDetailed(dcs), PduSectionColor.EMERALD))
            add(PduSection("TP-VP", "VPF=$vpf (${vpBytes}B)", PduSectionColor.MUTED))
            udInfo.udhSummary?.let { add(PduSection("TP-UDH", it, PduSectionColor.AMBER)) }
            udInfo.textPreview?.let { add(PduSection("TP-UD-Text", it, PduSectionColor.EMERALD)) }
        }
        val slices: Map<String, String> = mapOf(
            "TP-MTI" to PduCommon.sliceHex(cleanHex, tpOffset, tpOffset + 1),
            "TP-MR" to PduCommon.sliceHex(cleanHex, tpOffset + 1, tpOffset + 2),
            "TP-DA" to PduCommon.sliceHex(cleanHex, tpOffset + 2, tpOffset + 3 + daOctets),
            "TP-PID" to PduCommon.sliceHex(cleanHex, tpOffset + pidIdx, tpOffset + pidIdx + 1),
            "TP-DCS" to PduCommon.sliceHex(cleanHex, tpOffset + pidIdx + 1, tpOffset + pidIdx + 2)
        )
        val ranges: Map<String, IntRange> = mapOf(
            "TP-MTI" to safeRange(tpOffset, tpOffset + 1),
            "TP-MR" to safeRange(tpOffset + 1, tpOffset + 2),
            "TP-DA" to safeRange(tpOffset + 2, tpOffset + 3 + daOctets),
            "TP-PID" to safeRange(tpOffset + pidIdx, tpOffset + pidIdx + 1),
            "TP-DCS" to safeRange(tpOffset + pidIdx + 1, tpOffset + pidIdx + 2)
        )
        val meta = buildMap {
            putAll(udInfo.udhMetadata)
            put("originator", daDecoded)
            put("dcs", "0x%02X".format(dcs))
            if (udInfo.rawPayloadHex.isNotEmpty()) put("udPayloadHex", udInfo.rawPayloadHex)
        }
        return MmsDecodeResult(
            rawHex = cleanHex,
            format = if (udhi) "sms-submit-udh" else "sms-submit",
            warnings = warnings,
            sections = sections,
            slices = slices,
            xmlPreview = udInfo.innerDecode?.xmlPreview,
            payloadOffsetBytes = tpOffset,
            metadata = meta,
            innerDecode = udInfo.innerDecode,
            ranges = ranges
        )
    }

    private data class UserDataInfo(
        val udhSummary: String?,
        val textPreview: String?,
        val innerDecode: MmsDecodeResult?,
        val udhMetadata: Map<String, String>,
        val rawPayloadHex: String,
        val warnings: List<String>
    )

    private fun extractUserDataPayload(
        bytes: ByteArray,
        udStart: Int,
        udhi: Boolean,
        dcs: Int,
        depth: Int,
        allowCustomTags: Boolean,
        baseByteOffset: Int
    ): UserDataInfo {
        if (udStart >= bytes.size) return UserDataInfo(null, null, null, emptyMap(), "", emptyList())

        var udhSummary: String? = null
        var udhMeta: Map<String, String> = emptyMap()
        var payloadStart = udStart
        var septetSkip = 0
        var singleShiftId: Int? = null
        val warnings = mutableListOf<String>()

        if (udhi) {
            val udhl = bytes[udStart].toInt() and 0xFF
            val udhEnd = minOf(bytes.size, udStart + 1 + udhl)
            val parsed = parseUdh(bytes, udStart)
            udhSummary = parsed.first
            udhMeta = parsed.second
            singleShiftId = parsed.second["langSingleShift"]?.toIntOrNull()
            payloadStart = udhEnd
            septetSkip = PduCommon.udhSeptetSkip(udhl)
        }

        if (payloadStart >= bytes.size) return UserDataInfo(udhSummary, null, null, udhMeta, "", warnings)
        val payload = bytes.copyOfRange(payloadStart, bytes.size)
        val payloadHex = PduCommon.bytesToHex(payload)

        val alphabet = (dcs shr 2) and 0x03
        val textPreview = when (alphabet) {
            0x00 -> {
                if (udhi) {
                    PduCommon.decodeGsm7Septets(
                        bytes.copyOfRange(udStart, bytes.size).toList(),
                        skipSeptets = septetSkip,
                        maxChars = 160,
                        singleShiftId = singleShiftId
                    )
                } else {
                    PduCommon.decodeGsm7Septets(payload.toList(), skipSeptets = 0, maxChars = 160)
                }
            }
            0x02 -> payload.toString(Charsets.UTF_16BE).take(160)
            else -> null
        }

        val inner = if (depth < MAX_RECURSION_DEPTH && payload.size >= 4) {
            val candidate = decodeHexInternal(
                rawInput = payloadHex,
                allowCustomTags = allowCustomTags,
                depth = depth + 1,
                forcedFamily = null,
                baseByteOffset = baseByteOffset + payloadStart
            )
            if (candidate.format != "unknown-binary") candidate else null
        } else null

        return UserDataInfo(udhSummary, textPreview, inner, udhMeta, payloadHex, warnings)
    }

    private fun parseUdh(bytes: ByteArray, udhStart: Int): Pair<String, Map<String, String>> {
        val udhl = bytes[udhStart].toInt() and 0xFF
        val end = minOf(bytes.size, udhStart + 1 + udhl)
        val ies = mutableListOf<String>()
        val meta = linkedMapOf<String, String>()
        var p = udhStart + 1
        while (p + 1 < end) {
            val iei = bytes[p].toInt() and 0xFF
            val len = bytes[p + 1].toInt() and 0xFF
            val dStart = p + 2
            val dEnd = minOf(end, dStart + len)
            val name = when (iei) {
                0x00 -> {
                    if (dEnd - dStart >= 3) {
                        meta["concatRef"] = (bytes[dStart].toInt() and 0xFF).toString()
                        meta["concatTotal"] = (bytes[dStart + 1].toInt() and 0xFF).toString()
                        meta["concatSeq"] = (bytes[dStart + 2].toInt() and 0xFF).toString()
                    }
                    "Concat-8bit"
                }
                0x08 -> {
                    if (dEnd - dStart >= 4) {
                        val ref = ((bytes[dStart].toInt() and 0xFF) shl 8) or (bytes[dStart + 1].toInt() and 0xFF)
                        meta["concatRef"] = ref.toString()
                        meta["concatTotal"] = (bytes[dStart + 2].toInt() and 0xFF).toString()
                        meta["concatSeq"] = (bytes[dStart + 3].toInt() and 0xFF).toString()
                    }
                    "Concat-16bit"
                }
                0x04 -> "Port-8bit"
                0x05 -> "Port-16bit"
                0x24 -> {
                    meta["langLockShift"] = (bytes.getOrNull(dStart)?.toInt()?.and(0xFF) ?: 0).toString()
                    "Wireless-Ctrl"
                }
                0x25 -> {
                    meta["langSingleShift"] = (bytes.getOrNull(dStart)?.toInt()?.and(0xFF) ?: 0).toString()
                    "SMSC-Ctrl"
                }
                else -> "IE-0x%02X".format(iei)
            }
            ies += "$name(${len}B)"
            p += 2 + len
        }
        return (if (ies.isEmpty()) "UDHL=$udhl" else ies.joinToString(", ")) to meta
    }

    private fun tryDecodeCellBroadcast(cleanHex: String, bytes: ByteArray, baseOffset: Int): MmsDecodeResult? {
        if (bytes.size < 6) return null
        val msgId = ((bytes[0].toInt() and 0xFF) shl 8) or (bytes[1].toInt() and 0xFF)
        if (msgId !in 0x1100..0x12FF) return null
        return MmsDecodeResult(
            rawHex = cleanHex,
            format = "cbs-etws-cmas",
            warnings = listOf("Heuristic CBS/alert match (MsgID=0x%04X).".format(msgId)),
            sections = listOf(
                PduSection("CBS-MsgID", "0x%04X".format(msgId), PduSectionColor.CRIMSON),
                PduSection("CBS-Page", "0x%02X".format(bytes[5].toInt() and 0xFF), PduSectionColor.AMBER)
            ),
            slices = mapOf("CBS-MsgID" to PduCommon.sliceHex(cleanHex, baseOffset, baseOffset + 2)),
            ranges = mapOf("CBS-MsgID" to safeRange(baseOffset, baseOffset + 2))
        )
    }

    private fun tryDecode3gpp2Heuristic(cleanHex: String, bytes: ByteArray, baseOffset: Int): MmsDecodeResult? {
        if (bytes.size < 5) return null
        val tsId = bytes[0].toInt() and 0xFF
        val paramLen = bytes[1].toInt() and 0xFF
        if (tsId in setOf(0x00, 0x01, 0x02) && paramLen in 1..4 && 2 + paramLen < bytes.size) {
            return MmsDecodeResult(
                rawHex = cleanHex,
                format = "3gpp2-tlv-candidate",
                warnings = listOf("Low-confidence 3GPP2/CDMA TLV heuristic."),
                sections = listOf(PduSection("TS-ID", "0x%02X".format(tsId), PduSectionColor.BLUE)),
                slices = mapOf("TS-ID" to PduCommon.sliceHex(cleanHex, baseOffset, baseOffset + 1)),
                ranges = mapOf("TS-ID" to safeRange(baseOffset, baseOffset + 1))
            )
        }
        return null
    }

    private fun describePid(pid: Int): String = when (pid) {
        0x40 -> "Type 0 / Hush SMS (0x40)"
        in 0x41..0x47 -> "Replace Type ${pid - 0x40} (0x%02X)".format(pid)
        0x5F -> "Return Call (0x5F)"
        0x7D -> "ME Data Download (0x7D)"
        0x7F -> "SIM Data Download (0x7F)"
        else -> "0x%02X".format(pid)
    }

    private data class WspUnwrap(
        val payload: ByteArray,
        val payloadOffset: Int,
        val wasWrapped: Boolean,
        val kind: String?,
        val metadata: Map<String, String>,
        val warnings: List<String>
    )

    private fun unwrapWspPushUintVar(bytes: ByteArray): WspUnwrap {
        if (bytes.size < 5) return WspUnwrap(bytes, 0, false, null, emptyMap(), emptyList())
        val pduType = bytes[1].toInt() and 0xFF
        if (pduType != 0x06) return WspUnwrap(bytes, 0, false, null, emptyMap(), emptyList())

        val (hdrLen, afterHdrLen) = readUintVar(bytes, 2)
        val hdrEnd = afterHdrLen + hdrLen
        if (hdrLen <= 0 || hdrEnd >= bytes.size) {
            return WspUnwrap(bytes, 0, false, null, emptyMap(), emptyList())
        }

        val ctByte = bytes[afterHdrLen].toInt() and 0xFF
        val ctLabel = WSP_CONTENT_TYPES[ctByte] ?: run {
            val textSlice = bytes.copyOfRange(afterHdrLen, hdrEnd).toString(Charsets.UTF_8)
            if (textSlice.contains("vnd.wap.", ignoreCase = true) || textSlice.contains("mms-message", ignoreCase = true)) {
                textSlice
            } else {
                return WspUnwrap(bytes, 0, false, null, emptyMap(), emptyList())
            }
        }
        val kind = when {
            ctLabel.contains("sic", ignoreCase = true) -> "si"
            ctLabel.contains("slc", ignoreCase = true) -> "sl"
            ctLabel.contains("mms-message", ignoreCase = true) -> "mms"
            ctLabel.contains("connectivity-wbxml", ignoreCase = true) -> "ota"
            else -> null
        }

        val meta = linkedMapOf("wspContentType" to ctLabel)
        var p = afterHdrLen + 1
        while (p + 1 < hdrEnd) {
            val h = bytes[p].toInt() and 0xFF
            if (h == 0xAF || h == 0x2F) {
                meta["xWapAppId"] = "0x%02X".format(bytes[p + 1].toInt() and 0xFF)
                break
            }
            p++
        }

        return WspUnwrap(
            payload = bytes.copyOfRange(hdrEnd, bytes.size),
            payloadOffset = hdrEnd,
            wasWrapped = true,
            kind = kind,
            metadata = meta,
            warnings = listOf("Unwrapped WSP Push ($ctLabel, $hdrEnd bytes).")
        )
    }

    private fun looksLikeWbxml(bytes: ByteArray): Boolean {
        if (bytes.size < 5) return false
        val version = bytes[0].toInt() and 0xFF
        val publicId = bytes[1].toInt() and 0xFF
        return version in 0x01..0x04 && publicId in setOf(0x05, 0x06, 0x09, 0x0B, 0x0C, 0xFD)
    }

    private data class OpenTag(val name: String, val hasContent: Boolean)

    private fun decodeWbxml(
        rawCleanHex: String,
        bytes: ByteArray,
        baseOffset: Int,
        prefixWarnings: List<String>,
        wasWrapped: Boolean,
        wspKind: String?,
        wspMeta: Map<String, String>
    ): MmsDecodeResult {
        val sections = mutableListOf<PduSection>()
        val slices = linkedMapOf<String, String>()
        val ranges = linkedMapOf<String, IntRange>()
        val warnings = prefixWarnings.toMutableList()
        var dupCounter = 1

        fun sliceHex(start: Int, endExclusive: Int) =
            PduCommon.sliceHex(rawCleanHex, baseOffset + start, baseOffset + endExclusive)

        fun addField(label: String, value: String, start: Int, endExclusive: Int, color: PduSectionColor) {
            val unique = if (slices.containsKey(label)) "${label}_${dupCounter++}" else label
            sections.add(PduSection(label = unique, value = value, color = color))
            slices[unique] = sliceHex(start, endExclusive)
            ranges[unique] = safeRange(baseOffset + start, baseOffset + endExclusive)
        }

        var i = 0
        val version = bytes[i++].toInt() and 0xFF
        addField("WBXML-Version", "1.$version (0x%02X)".format(version), 0, 1, PduSectionColor.CYAN)

        val publicId = bytes[i++].toInt() and 0xFF
        addField("Public-ID", "0x%02X".format(publicId), 1, 2, PduSectionColor.BLUE)

        val charset = if (i < bytes.size) bytes[i++].toInt() and 0xFF else -1
        if (charset >= 0) {
            addField("Charset", if (charset == 0x6A) "UTF-8 (0x6A)" else "0x%02X".format(charset), 2, 3, PduSectionColor.EMERALD)
        }

        val (strTableLen, strTableStart) = readUintVar(bytes, i)
        addField("String-Table-Len", "$strTableLen", i, strTableStart, PduSectionColor.MUTED)
        if (strTableStart + strTableLen > bytes.size) {
            warnings += "WBXML string table exceeds remaining bytes."
            return MmsDecodeResult(rawCleanHex, "wbxml-corrupt", warnings, sections, slices, payloadOffsetBytes = baseOffset, ranges = ranges)
        }
        val strTable = bytes.copyOfRange(strTableStart, strTableStart + strTableLen)
        i = strTableStart + strTableLen

        val xml = StringBuilder()
        val openTags = ArrayDeque<OpenTag>()
        var inAttrs = false
        var codePage = 0
        var stoppedEarly = false

        while (i < bytes.size) {
            val b = bytes[i].toInt() and 0xFF
            val start = i

            when (b) {
                0x00 -> {
                    if (i + 1 < bytes.size) {
                        codePage = bytes[i + 1].toInt() and 0xFF
                        i += 2
                        addField("SWITCH_PAGE", "cp=$codePage", start, i, PduSectionColor.MUTED)
                    } else {
                        warnings += "Truncated WBXML SWITCH_PAGE."
                        break
                    }
                }
                0x01 -> {
                    i++
                    if (inAttrs) {
                        val cur = openTags.lastOrNull()
                        if (cur != null && cur.hasContent) xml.append(">") else {
                            xml.append(" />")
                            if (cur != null) openTags.removeLast()
                        }
                        inAttrs = false
                    } else if (openTags.isNotEmpty()) {
                        val tag = openTags.removeLast()
                        xml.append("</").append(tag.name).append(">")
                    } else {
                        warnings += "Unexpected WBXML END (0x01) at offset $start; stopping before trailing bytes."
                        addField("UNPARSED_TAIL", sliceHex(start, bytes.size), start, bytes.size, PduSectionColor.MUTED)
                        stoppedEarly = true
                        break
                    }
                    addField("END", "0x01", start, i, PduSectionColor.MUTED)
                }
                0x02 -> {
                    val (entityVal, nextIdx) = readUintVar(bytes, i + 1)
                    i = nextIdx
                    xml.append("&#").append(entityVal).append(";")
                    addField("ENTITY", "&#$entityVal;", start, i, PduSectionColor.AMBER)
                }
                0x03 -> {
                    i++
                    val (text, nextIdx, terminated) = readNulString(bytes, i)
                    if (!terminated) warnings += "Unterminated WBXML inline string at offset $start."
                    i = nextIdx
                    xml.append(escapeXml(text))
                    if (inAttrs) xml.append("\"")
                    addField(if (inAttrs) "Attr-Value" else "Text", text.ifEmpty { "(empty)" }, start, i, PduSectionColor.EMERALD)
                }
                0x04, 0x40, 0x41 -> {
                    i++
                    val (_, nextIdx, _) = readNulString(bytes, i)
                    i = nextIdx
                    addField("EXT_I", sliceHex(start, i), start, i, PduSectionColor.MUTED)
                }
                0x83 -> {
                    val (offset, nextIdx) = readUintVar(bytes, i + 1)
                    i = nextIdx
                    val text = strTable.getNulString(offset)
                    xml.append(escapeXml(text))
                    if (inAttrs) xml.append("\"")
                    addField("STR_T", text.ifEmpty { "@$offset" }, start, i, PduSectionColor.EMERALD)
                }
                0xC0, 0xC1, 0xC2 -> {
                    val (offset, nextIdx) = readUintVar(bytes, i + 1)
                    i = nextIdx
                    addField("EXT_T", "@$offset", start, i, PduSectionColor.MUTED)
                }
                0xC3 -> {
                    val (len, afterLen) = readUintVar(bytes, i + 1)
                    val end = minOf(bytes.size, afterLen + len)
                    i = end
                    warnings += "WBXML OPAQUE block ($len bytes) at offset $start."
                    addField("OPAQUE", "${len}B", start, i, PduSectionColor.AMBER)
                }
                else -> {
                    val attrPrefix = if (inAttrs) WBXML_ATTR_TABLES[WbxmlTableKey(publicId, codePage)]?.get(b) else null
                    if (attrPrefix != null) {
                        i++
                        xml.append(" ").append(attrPrefix)
                        addField("Attr", attrPrefix.trimEnd('"', ' '), start, i, PduSectionColor.BLUE)
                    } else {
                        val hasAttrs = (b and 0x80) != 0
                        val hasContent = (b and 0x40) != 0
                        val tagCode = b and 0x3F
                        val tagName = if (tagCode == 0x04) {
                            val (offset, nextIdx) = readUintVar(bytes, i + 1)
                            i = nextIdx
                            strTable.getNulString(offset).ifEmpty { "literal" }
                        } else {
                            val resolved = WBXML_TAG_TABLES[WbxmlTableKey(publicId, codePage)]?.get(tagCode)
                            if (resolved != null) i++
                            resolved
                        }
                        if (tagName == null) {
                            warnings += "Unknown WBXML token 0x%02X (pub=0x%02X, cp=$codePage) at offset $start; stopped.".format(b, publicId)
                            addField("UNKNOWN_0x%02X".format(b), "0x%02X".format(b), start, start + 1, PduSectionColor.CRIMSON)
                            if (start + 1 < bytes.size) {
                                addField("UNPARSED_TAIL", sliceHex(start + 1, bytes.size), start + 1, bytes.size, PduSectionColor.MUTED)
                            }
                            stoppedEarly = true
                            break
                        }
                        xml.append("<").append(tagName)
                        if (hasAttrs) {
                            inAttrs = true
                            openTags.addLast(OpenTag(tagName, hasContent))
                        } else if (hasContent) {
                            xml.append(">")
                            openTags.addLast(OpenTag(tagName, true))
                        } else {
                            xml.append(" />")
                        }
                        addField("Tag", "<$tagName>", start, i, PduSectionColor.MAGENTA)
                    }
                }
            }
        }

        if (openTags.isNotEmpty() && !stoppedEarly) {
            warnings += "Unclosed WBXML tags remaining: ${openTags.joinToString(", ") { it.name }}."
        }

        val docKind = wspKind ?: when (publicId) {
            0x06 -> "sl"
            0x0B, 0x0C -> "prov"
            0x09 -> "wcss"
            else -> "si"
        }
        val format = when {
            wasWrapped && warnings.size <= 1 -> "wap-push-$docKind"
            warnings.isEmpty() -> "wbxml-$docKind"
            stoppedEarly -> "wbxml-$docKind-partial"
            else -> "wbxml-$docKind-warnings"
        }
        return MmsDecodeResult(
            rawHex = rawCleanHex,
            format = format,
            warnings = warnings,
            sections = sections,
            slices = slices,
            xmlPreview = xml.toString(),
            payloadOffsetBytes = baseOffset,
            metadata = wspMeta + ("publicId" to "0x%02X".format(publicId)),
            ranges = ranges
        )
    }

    private fun looksLikeMmsHeaders(bytes: ByteArray): Boolean {
        if (bytes.size < 2) return false
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        return b0 == 0x8C && (b1 in MESSAGE_TYPES || b1 == 0x96)
    }

    private fun decodeMmsHeaders(
        rawCleanHex: String,
        bytes: ByteArray,
        baseOffset: Int,
        prefixWarnings: List<String>,
        allowCustomTags: Boolean,
        extraMeta: Map<String, String>
    ): MmsDecodeResult {
        val sections = mutableListOf<PduSection>()
        val slices = linkedMapOf<String, String>()
        val ranges = linkedMapOf<String, IntRange>()
        val warnings = prefixWarnings.toMutableList()
        var partsList: List<MultipartPart> = emptyList()
        var i = 0
        var dupCounter = 1

        fun sliceHex(start: Int, endExclusive: Int) =
            PduCommon.sliceHex(rawCleanHex, baseOffset + start, baseOffset + endExclusive)

        fun addField(label: String, value: String, start: Int, endExclusive: Int, color: PduSectionColor) {
            val unique = if (slices.containsKey(label)) "${label}_${dupCounter++}" else label
            sections.add(PduSection(label = unique, value = value, color = color))
            slices[unique] = sliceHex(start, endExclusive)
            ranges[unique] = safeRange(baseOffset + start, baseOffset + endExclusive)
        }

        while (i < bytes.size) {
            val tag = bytes[i].toInt() and 0xFF
            val start = i
            i++

            when (tag) {
                0x8C -> {
                    if (i < bytes.size) {
                        val typeVal = bytes[i].toInt() and 0xFF
                        i++
                        val desc = MESSAGE_TYPES[typeVal] ?: run {
                            warnings += "Non-standard X-Mms-Message-Type: 0x%02X".format(typeVal)
                            "Synthetic / non-standard (0x%02X)".format(typeVal)
                        }
                        addField("X-Mms-Message-Type", desc, start, i, PduSectionColor.MAGENTA)
                    } else break
                }
                0x8D -> {
                    if (i < bytes.size) {
                        val v = bytes[i].toInt() and 0xFF
                        i++
                        addField("X-Mms-MMS-Version", "${(v and 0x70) shr 4}.${v and 0x0F} (0x%02X)".format(v), start, i, PduSectionColor.CYAN)
                    } else break
                }
                0x86, 0x8A, 0x8F, 0x90, 0x91, 0x92, 0x94, 0x95, 0x9B, 0x9C, 0x9D -> {
                    if (i < bytes.size) {
                        val v = bytes[i].toInt() and 0xFF
                        i++
                        val label = MMS_ENUM_TABLES[tag]?.get(v) ?: "0x%02X".format(v)
                        addField(STANDARD_HEADER_NAMES.getValue(tag), label, start, i, PduSectionColor.BLUE)
                    } else break
                }
                0x89 -> {
                    if (i < bytes.size) {
                        val valueLen = bytes[i].toInt() and 0xFF
                        i++
                        val end = minOf(bytes.size, i + valueLen)
                        val token = if (i < end) bytes[i].toInt() and 0xFF else -1
                        val addr = when {
                            token == 0x80 && i + 1 < end ->
                                bytes.copyOfRange(i + 1, end).takeWhile { it.toInt() != 0 }.toByteArray().toString(Charsets.UTF_8)
                            token == 0x81 -> "Insert-address-token"
                            i < end -> "0x${sliceHex(i, end)}"
                            else -> "(empty)"
                        }
                        i = end
                        addField("From", addr.ifEmpty { "(empty)" }, start, i, PduSectionColor.AMBER)
                    } else break
                }
                0x8E -> {
                    if (i < bytes.size) {
                        val len = bytes[i].toInt() and 0xFF
                        i++
                        if (i + len <= bytes.size && len in 1..8) {
                            var size = 0L
                            for (k in 0 until len) {
                                size = (size shl 8) or (bytes[i + k].toLong() and 0xFF)
                            }
                            i += len
                            addField("X-Mms-Message-Size", "$size bytes", start, i, PduSectionColor.EMERALD)
                        } else {
                            warnings += "Invalid/truncated X-Mms-Message-Size."
                            val end = minOf(bytes.size, i + len)
                            i = end
                            addField("X-Mms-Message-Size", "Invalid/truncated", start, i, PduSectionColor.CRIMSON)
                        }
                    } else break
                }
                0x87, 0x88 -> {
                    if (i < bytes.size) {
                        val valueLen = bytes[i].toInt() and 0xFF
                        i++
                        val end = minOf(bytes.size, i + valueLen)
                        val token = if (i < end) bytes[i].toInt() and 0xFF else -1
                        val label = when (token) {
                            0x80 -> "Absolute(${sliceHex(i + 1, end)})"
                            0x81 -> "Relative(${sliceHex(i + 1, end)})"
                            else -> "0x${sliceHex(i, end)}"
                        }
                        i = end
                        addField(STANDARD_HEADER_NAMES.getValue(tag), label, start, i, PduSectionColor.CYAN)
                    } else break
                }
                0x81, 0x82, 0x98, 0x83, 0x8B, 0x97, 0x96, 0x93, 0x9E -> {
                    val (text, nextIdx, terminated, charsetWarning) = readEncodedOrNulString(bytes, i)
                    if (!terminated) warnings += "Unterminated string for ${STANDARD_HEADER_NAMES[tag]}."
                    charsetWarning?.let { warnings += it }
                    i = nextIdx
                    addField(STANDARD_HEADER_NAMES.getValue(tag), text.ifEmpty { "(empty)" }, start, i, PduSectionColor.BLUE)
                }
                0x84 -> {
                    val (ct, nextIdx) = readMmsContentType(bytes, i)
                    i = nextIdx
                    addField("Content-Type", ct.ifEmpty { "(binary/multipart)" }, start, i, PduSectionColor.EMERALD)
                    if (i < bytes.size) {
                        val parsedMultipart = walkBoundedMultipart(bytes, i, baseOffset)
                        if (parsedMultipart != null) {
                            partsList = parsedMultipart.parts
                            addField("Multipart", parsedMultipart.summary, i, bytes.size, PduSectionColor.AMBER)
                            break
                        }
                    }
                }
                0xBE -> {
                    val customLabel = CUSTOM_HEADER_NAMES[0xBE] ?: "Custom-0xBE"
                    if (allowCustomTags) {
                        val (text, nextIdx, terminated) = readNulString(bytes, i)
                        if (!terminated) warnings += "Unterminated custom 0xBE string."
                        i = nextIdx
                        warnings += "Decoded non-standard tag 0xBE as custom test field."
                        addField(customLabel, text.ifEmpty { "(empty)" }, start, i, PduSectionColor.AMBER)
                    } else {
                        warnings += "Encountered non-standard tag 0xBE; stopped MMS header scan."
                        addField("UNPARSED_TAIL", sliceHex(start, bytes.size), start, bytes.size, PduSectionColor.MUTED)
                        break
                    }
                }
                else -> {
                    val label = STANDARD_HEADER_NAMES[tag] ?: "UNKNOWN_TAG_0x%02X".format(tag)
                    warnings += "Unknown/unhandled MMS tag 0x%02X at offset $start.".format(tag)
                    addField(label, "0x%02X".format(tag), start, start + 1, PduSectionColor.MUTED)
                    if (i < bytes.size) addField("UNPARSED_TAIL", sliceHex(i, bytes.size), i, bytes.size, PduSectionColor.MUTED)
                    break
                }
            }
        }

        return MmsDecodeResult(
            rawHex = rawCleanHex,
            format = if (warnings.isEmpty()) "mms-headers" else "mms-headers-with-warnings",
            warnings = warnings,
            sections = sections,
            slices = slices,
            payloadOffsetBytes = baseOffset,
            metadata = extraMeta,
            ranges = ranges,
            multipartParts = partsList
        )
    }

    private data class EncodedStringResult(
        val text: String,
        val nextIndex: Int,
        val terminated: Boolean,
        val charsetWarning: String? = null
    )

    private fun readEncodedOrNulString(bytes: ByteArray, start: Int): EncodedStringResult {
        if (start < bytes.size) {
            val first = bytes[start].toInt() and 0xFF
            if (first in 1..30 && start + 1 + first <= bytes.size) {
                val charsetByte = bytes[start + 1].toInt() and 0xFF
                if (charsetByte >= 0x80) {
                    val strBytes = bytes.copyOfRange(start + 2, start + 1 + first)
                        .takeWhile { it.toInt() != 0 }.toByteArray()
                    val charsetWarning = if (charsetByte != 0xEA) {
                        "Non-UTF-8 MMS charset byte 0x%02X; decoded as UTF-8 best-effort.".format(charsetByte)
                    } else null
                    return EncodedStringResult(strBytes.toString(Charsets.UTF_8), start + 1 + first, true, charsetWarning)
                }
            }
        }
        val nul = readNulString(bytes, start)
        return EncodedStringResult(nul.text, nul.nextIndex, nul.terminated)
    }

    private fun readMmsContentType(bytes: ByteArray, start: Int): Pair<String, Int> {
        if (start >= bytes.size) return "" to start
        val first = bytes[start].toInt() and 0xFF
        if ((first and 0x80) != 0) {
            val label = WSP_CONTENT_TYPES[first] ?: "0x%02X".format(first)
            return label to (start + 1)
        }
        if (first in 1..30 && start + 1 + first <= bytes.size) {
            val end = start + 1 + first
            val innerFirst = bytes[start + 1].toInt() and 0xFF
            val label = if ((innerFirst and 0x80) != 0) {
                WSP_CONTENT_TYPES[innerFirst] ?: "0x%02X".format(innerFirst)
            } else {
                bytes.copyOfRange(start + 1, end).takeWhile { it.toInt() != 0 }.toByteArray().toString(Charsets.UTF_8)
            }
            return label to end
        }
        val nul = readNulString(bytes, start)
        return nul.text to nul.nextIndex
    }

    private data class MultipartWalkResult(
        val summary: String,
        val parts: List<MultipartPart>
    )

    private fun walkBoundedMultipart(bytes: ByteArray, start: Int, baseOffset: Int): MultipartWalkResult? {
        if (start + 2 >= bytes.size) return null
        val (nEntries, afterEntries) = readUintVar(bytes, start)
        if (nEntries !in 1..MAX_MULTIPART_ENTRIES) return null
        var p = afterEntries
        val labels = mutableListOf<String>()
        val parts = mutableListOf<MultipartPart>()
        for (idx in 0 until nEntries) {
            if (p + 2 >= bytes.size) break
            val (hdrLen, hStart) = readUintVar(bytes, p)
            val (dataLen, dStart) = readUintVar(bytes, hStart)
            val hdrEnd = (hStart + hdrLen).coerceAtMost(bytes.size)
            val end = dStart + dataLen
            if (hdrLen < 0 || dataLen < 0 || end > bytes.size) break
            labels += "part#$idx(${dataLen}B)"
            parts += MultipartPart(
                index = idx,
                headerRange = safeRange(baseOffset + hStart, baseOffset + hdrEnd),
                bodyRange = safeRange(baseOffset + dStart, baseOffset + end),
                sizeBytes = dataLen
            )
            p = end
        }
        return if (parts.isEmpty()) null else MultipartWalkResult("entries=$nEntries [${labels.joinToString(", ")}]", parts)
    }

    private fun tryDecodeTextProbe(cleanHex: String, bytes: ByteArray, baseOffset: Int): MmsDecodeResult? {
        if (bytes.isEmpty()) return null
        val printable = bytes.count { b ->
            val v = b.toInt() and 0xFF
            v in 0x20..0x7E || v == 0x0A || v == 0x0D
        }
        if (printable.toDouble() / bytes.size < 0.90) return null
        val text = bytes.toString(Charsets.UTF_8)
        val format = when {
            text.contains("BEGIN:VCARD", ignoreCase = true) -> "vcard-text"
            text.contains("BEGIN:VCALENDAR", ignoreCase = true) -> "vcal-text"
            text.contains("SIP/2.0", ignoreCase = true) -> "sip-text"
            text.contains("Content-Type:", ignoreCase = true) -> "cpim-mime-text"
            text.trimStart().startsWith("<") -> "xml-text"
            else -> "ascii-text"
        }
        return MmsDecodeResult(
            rawHex = cleanHex,
            format = format,
            warnings = listOf("Decoded as text probe; no binary header matched."),
            sections = listOf(PduSection("Text", text.take(160), PduSectionColor.EMERALD)),
            slices = mapOf("Text" to cleanHex),
            ranges = mapOf("Text" to safeRange(baseOffset, baseOffset + bytes.size))
        )
    }

    private fun decodeUnknownBinary(cleanHex: String, bytes: ByteArray, baseOffset: Int): MmsDecodeResult {
        val entropy = shannonEntropy(bytes)
        return MmsDecodeResult(
            rawHex = cleanHex,
            format = "unknown-binary",
            warnings = listOf("Unrecognized binary format (${bytes.size}B, entropy=%.2f).".format(entropy)),
            sections = listOf(PduSection("RAW_BINARY", cleanHex, PduSectionColor.MUTED)),
            slices = mapOf("RAW_BINARY" to cleanHex),
            metadata = mapOf("entropy" to "%.2f".format(entropy)),
            ranges = mapOf("RAW_BINARY" to safeRange(baseOffset, baseOffset + bytes.size))
        )
    }

    private fun ByteArray.getNulString(offset: Int): String {
        if (offset !in indices) return ""
        var end = offset
        while (end < size && this[end].toInt() != 0) end++
        return copyOfRange(offset, end).toString(Charsets.UTF_8)
    }

    private fun shannonEntropy(bytes: ByteArray): Double {
        if (bytes.isEmpty()) return 0.0
        val counts = IntArray(256)
        for (b in bytes) counts[b.toInt() and 0xFF]++
        val n = bytes.size.toDouble()
        var h = 0.0
        for (c in counts) {
            if (c > 0) {
                val p = c / n
                h -= p * (ln(p) / ln(2.0))
            }
        }
        return h
    }

    private data class UintVarResult(val value: Int, val nextIndex: Int)

    private fun readUintVar(bytes: ByteArray, start: Int): UintVarResult {
        var i = start
        var value = 0
        var steps = 0
        while (i < bytes.size && steps < MAX_UINTVAR_BYTES) {
            val b = bytes[i].toInt() and 0xFF
            value = (value shl 7) or (b and 0x7F)
            i++
            steps++
            if ((b and 0x80) == 0) break
        }
        return UintVarResult(value, i)
    }

    private fun escapeXml(input: String): String = input
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    private data class NulStringResult(val text: String, val nextIndex: Int, val terminated: Boolean)

    private fun readNulString(bytes: ByteArray, start: Int): NulStringResult {
        var i = start
        while (i < bytes.size && (bytes[i].toInt() and 0xFF) != 0x00) i++
        val terminated = i < bytes.size && (bytes[i].toInt() and 0xFF) == 0x00
        val text = if (i > start) bytes.copyOfRange(start, i).toString(Charsets.UTF_8) else ""
        return NulStringResult(text, if (terminated) i + 1 else i, terminated)
    }
}

object SmsReassembler {
    fun reassemble(parts: List<MmsDecodeResult>, allowCustomTags: Boolean = false): List<MmsDecodeResult> {
        val grouped = parts.groupBy { res ->
            val ref = res.metadata["concatRef"] ?: return@groupBy null
            val total = res.metadata["concatTotal"] ?: return@groupBy null
            val sender = res.metadata["originator"].orEmpty()
            "$sender|$ref|$total"
        }
        return grouped.mapNotNull { (key, list) ->
            if (key == null) return@mapNotNull null
            val ordered = list.sortedBy { it.metadata["concatSeq"]?.toIntOrNull() ?: 0 }
            val dcs = ordered.firstOrNull()?.metadata["dcs"]?.removePrefix("0x")?.toIntOrNull(16) ?: 0
            val isGsm7 = ((dcs ushr 4) and 0x0F) in 0x00..0x03 && ((dcs ushr 2) and 0x03) == 0

            val combinedHex = if (isGsm7) {
                val unpacked = ordered.flatMap { part ->
                    val partHex = part.metadata["udPayloadHex"].orEmpty()
                    if (partHex.isEmpty()) emptyList()
                    else PduCommon.unpackSeptets(PduCommon.hexToBytes(partHex).toList())
                }
                if (unpacked.isEmpty()) "" else PduCommon.bytesToHex(PduCommon.packSeptets(unpacked))
            } else {
                ordered.joinToString("") { it.metadata["udPayloadHex"].orEmpty() }
            }
            if (combinedHex.isEmpty()) null else MmsHeaderDecoder.decodeHex(combinedHex, allowCustomTags)
        }
    }
}