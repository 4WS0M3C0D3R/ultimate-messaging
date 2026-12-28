package com.ultimate.messaging.pdu

data class MmsDecodeResult(
    val rawHex: String,
    val format: String,
    val warnings: List<String>,
    val sections: List<PduSection>,
    val slices: Map<String, String>
)

object MmsHeaderDecoder {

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
        0x9A to "X-Mms-Retrieve-Text"
    )

    private val CUSTOM_HEADER_NAMES = mapOf(
        0xBE to "Custom-Cancel-Id (non-standard)"
    )

    fun decodeHex(
        rawInput: String,
        allowCustomTags: Boolean = false
    ): MmsDecodeResult {
        val clean = rawInput.replace(Regex("[^0-9A-Fa-f]"), "").uppercase()
        if (clean.length < 2 || clean.length % 2 != 0) {
            return MmsDecodeResult(
                rawHex = clean,
                format = "invalid-hex",
                warnings = listOf("Hex input must contain an even number of nibbles."),
                sections = emptyList(),
                slices = emptyMap()
            )
        }

        val bytes = ByteArray(clean.length / 2) { idx ->
            clean.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
        }

        // Check if this looks like a 3GPP SMS-DELIVER TPDU with Type 0 (Hush SMS: TP-PID == 0x40)
        tryDecodeSmsDeliver(clean, bytes)?.let { return it }

        val sections = mutableListOf<PduSection>()
        val slices = linkedMapOf<String, String>()
        val warnings = mutableListOf<String>()
        var i = 0
        var dupCounter = 1

        fun sliceHex(start: Int, endExclusive: Int): String =
            clean.substring(start * 2, minOf(endExclusive * 2, clean.length))

        fun addField(
            label: String,
            value: String,
            start: Int,
            endExclusive: Int,
            color: PduSectionColor
        ) {
            val uniqueLabel = if (slices.containsKey(label)) "${label}_${dupCounter++}" else label
            sections.add(PduSection(label = uniqueLabel, value = value, color = color))
            slices[uniqueLabel] = sliceHex(start, endExclusive)
        }

        while (i < bytes.size) {
            val tag = bytes[i].toInt() and 0xFF
            val start = i
            i++

            when (tag) {
                0x8C -> { // X-Mms-Message-Type
                    if (i < bytes.size) {
                        val typeVal = bytes[i].toInt() and 0xFF
                        i++
                        val desc = MESSAGE_TYPES[typeVal] ?: run {
                            warnings += "Non-standard X-Mms-Message-Type value: 0x%02X".format(typeVal)
                            "Unknown / non-standard (0x%02X)".format(typeVal)
                        }
                        addField("X-Mms-Message-Type", desc, start, i, PduSectionColor.MAGENTA)
                    } else {
                        warnings += "Truncated X-Mms-Message-Type."
                        addField("X-Mms-Message-Type", "Truncated", start, i, PduSectionColor.CRIMSON)
                    }
                }

                0x8D -> { // X-Mms-MMS-Version
                    if (i < bytes.size) {
                        val v = bytes[i].toInt() and 0xFF
                        i++
                        val major = (v and 0x70) shr 4
                        val minor = v and 0x0F
                        val desc = if (v and 0x80 != 0) "$major.$minor (0x%02X)".format(v) else "0x%02X".format(v)
                        addField("X-Mms-MMS-Version", desc, start, i, PduSectionColor.CYAN)
                    } else {
                        warnings += "Truncated X-Mms-MMS-Version."
                        addField("X-Mms-MMS-Version", "Truncated", start, i, PduSectionColor.CRIMSON)
                    }
                }

                0x98, // X-Mms-Transaction-Id
                0x83, // X-Mms-Content-Location
                0x8B  // Message-ID
                -> {
                    val (text, nextIdx, terminated) = readNulString(bytes, i)
                    if (!terminated) warnings += "Unterminated string for ${STANDARD_HEADER_NAMES[tag]}."
                    i = nextIdx
                    val color = when (tag) {
                        0x98 -> PduSectionColor.BLUE
                        0x83 -> PduSectionColor.CRIMSON
                        else -> PduSectionColor.EMERALD
                    }
                    addField(STANDARD_HEADER_NAMES.getValue(tag), text.ifEmpty { "(empty)" }, start, i, color)
                }

                0xBE -> {
                    if (allowCustomTags) {
                        val (text, nextIdx, terminated) = readNulString(bytes, i)
                        if (!terminated) warnings += "Unterminated custom 0xBE string."
                        i = nextIdx
                        warnings += "Decoded non-standard tag 0xBE as custom test field."
                        addField(CUSTOM_HEADER_NAMES.getValue(0xBE), text.ifEmpty { "(empty)" }, start, i, PduSectionColor.AMBER)
                    } else {
                        // Stop consuming as a known header so remaining bytes don't get mislabeled
                        warnings += "Encountered non-standard tag 0xBE; stopped MMS header scan to avoid drift."
                        addField("UNPARSED_TAIL", sliceHex(start, bytes.size), start, bytes.size, PduSectionColor.MUTED)
                        break
                    }
                }

                0x8E -> { // X-Mms-Message-Size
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
                    } else {
                        warnings += "Truncated X-Mms-Message-Size."
                        addField("X-Mms-Message-Size", "Truncated", start, i, PduSectionColor.CRIMSON)
                    }
                }

                0x89 -> { // From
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
                    } else {
                        warnings += "Truncated From header."
                        addField("From", "Truncated", start, i, PduSectionColor.CRIMSON)
                    }
                }

                else -> {
                    // Unknown tag: do NOT blindly re-interpret arbitrary bytes as a new header chain
                    val label = STANDARD_HEADER_NAMES[tag] ?: "UNKNOWN_TAG_0x%02X".format(tag)
                    warnings += "Unknown/unhandled MMS tag 0x%02X at offset $start; remaining bytes preserved as raw tail.".format(tag)
                    addField(label, "0x%02X".format(tag), start, start + 1, PduSectionColor.MUTED)
                    if (i < bytes.size) {
                        addField("UNPARSED_TAIL", sliceHex(i, bytes.size), i, bytes.size, PduSectionColor.MUTED)
                    }
                    break
                }
            }
        }

        val format = if (warnings.isEmpty()) "mms-headers" else "mms-headers-with-warnings"
        return MmsDecodeResult(
            rawHex = clean,
            format = format,
            warnings = warnings,
            sections = sections,
            slices = slices
        )
    }

    private fun tryDecodeSmsDeliver(cleanHex: String, bytes: ByteArray): MmsDecodeResult? {
        // Minimal structural check for 3GPP SMS-DELIVER:
        // [0] First octet (MTI 00 in bits 1..0)
        // [1] OA length (in semi-octets), [2] Type-of-Address, [3..oaEnd] BCD digits
        // [oaEnd] TP-PID (0x40 == Type 0 / Short Message Type 0 / Hush SMS)
        // [oaEnd+1] TP-DCS, [oaEnd+2..+8] TP-SCTS (7 bytes), [oaEnd+9] TP-UDL
        if (bytes.size < 11) return null
        val firstOctet = bytes[0].toInt() and 0xFF
        if ((firstOctet and 0x03) != 0x00) return null // Not SMS-DELIVER

        val oaLenSemi = bytes[1].toInt() and 0xFF
        val oaOctets = (oaLenSemi + 1) / 2
        val pidIdx = 2 + oaOctets
        if (pidIdx + 3 >= bytes.size) return null

        val pid = bytes[pidIdx].toInt() and 0xFF
        if (pid != 0x40) return null // Not Type 0 / Hush SMS

        val dcs = bytes[pidIdx + 1].toInt() and 0xFF
        val sctsEnd = minOf(bytes.size, pidIdx + 2 + 7)
        val udl = if (sctsEnd < bytes.size) (bytes[sctsEnd].toInt() and 0xFF) else 0

        val sections = listOf(
            PduSection("TP-MTI", "SMS-DELIVER (0x%02X)".format(firstOctet), PduSectionColor.CYAN),
            PduSection("TP-OA", cleanHex.substring(2, (2 + oaOctets) * 2), PduSectionColor.BLUE),
            PduSection("TP-PID", "Type 0 / Hush SMS (0x40)", PduSectionColor.MAGENTA),
            PduSection("TP-DCS", "0x%02X".format(dcs), PduSectionColor.EMERALD),
            PduSection("TP-UDL", "$udl", PduSectionColor.AMBER)
        )
        val slices = mapOf(
            "TP-MTI" to cleanHex.substring(0, 2),
            "TP-OA" to cleanHex.substring(2, (2 + oaOctets) * 2),
            "TP-PID" to cleanHex.substring(pidIdx * 2, (pidIdx + 1) * 2),
            "TP-DCS" to cleanHex.substring((pidIdx + 1) * 2, (pidIdx + 2) * 2),
            "TP-UDL" to cleanHex.substring(sctsEnd * 2, minOf(cleanHex.length, (sctsEnd + 1) * 2))
        )
        return MmsDecodeResult(
            rawHex = cleanHex,
            format = "sms-tpdu-type-0",
            warnings = emptyList(),
            sections = sections,
            slices = slices
        )
    }

    private data class NulStringResult(val text: String, val nextIndex: Int, val terminated: Boolean)

    private fun readNulString(bytes: ByteArray, start: Int): NulStringResult {
        var i = start
        while (i < bytes.size && (bytes[i].toInt() and 0xFF) != 0x00) {
            i++
        }
        val terminated = i < bytes.size && (bytes[i].toInt() and 0xFF) == 0x00
        val text = if (i > start) bytes.copyOfRange(start, i).toString(Charsets.UTF_8) else ""
        val nextIndex = if (terminated) i + 1 else i
        return NulStringResult(text, nextIndex, terminated)
    }
}