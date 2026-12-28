package com.ultimate.messaging.pdu

data class MmsDecodeResult(
    val rawHex: String,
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
        0x8A to "m-forward-conf"
    )

    private val HEADER_NAMES = mapOf(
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
        0xBE to "X-Mms-Cancel-Id"
    )

    fun decodeHex(rawInput: String): MmsDecodeResult {
        val clean = rawInput.replace(Regex("[^0-9A-Fa-f]"), "").uppercase()
        if (clean.length < 2) {
            return MmsDecodeResult(clean, emptyList(), emptyMap())
        }

        val bytes = ByteArray(clean.length / 2) { idx ->
            clean.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
        }

        val sections = mutableListOf<PduSection>()
        val slices = linkedMapOf<String, String>()
        var i = 0
        var unknownCounter = 1

        fun sliceHex(start: Int, endExclusive: Int): String =
            clean.substring(start * 2, minOf(endExclusive * 2, clean.length))

        fun addField(label: String, value: String, start: Int, endExclusive: Int, color: PduSectionColor) {
            val uniqueLabel = if (slices.containsKey(label)) "${label}_$unknownCounter" else label
            if (uniqueLabel != label) unknownCounter++
            val slice = sliceHex(start, endExclusive)
            sections.add(PduSection(label = uniqueLabel, value = value, color = color))
            slices[uniqueLabel] = slice
        }

        while (i < bytes.size) {
            val tag = bytes[i].toInt() and 0xFF
            val start = i
            i++

            when (tag) {
                0x8C -> { // X-Mms-Message-Type (1 octet)
                    if (i < bytes.size) {
                        val typeVal = bytes[i].toInt() and 0xFF
                        i++
                        val desc = MESSAGE_TYPES[typeVal] ?: "Unknown / non-standard (0x%02X)".format(typeVal)
                        addField("X-Mms-Message-Type", desc, start, i, PduSectionColor.MAGENTA)
                    } else {
                        addField("X-Mms-Message-Type", "Truncated", start, i, PduSectionColor.CRIMSON)
                    }
                }

                0x8D -> { // X-Mms-MMS-Version (short-integer: 0x80 | major<<4 | minor)
                    if (i < bytes.size) {
                        val v = bytes[i].toInt() and 0xFF
                        i++
                        val major = (v and 0x70) shr 4
                        val minor = v and 0x0F
                        val desc = if (v and 0x80 != 0) "$major.$minor (0x%02X)".format(v) else "0x%02X".format(v)
                        addField("X-Mms-MMS-Version", desc, start, i, PduSectionColor.CYAN)
                    } else {
                        addField("X-Mms-MMS-Version", "Truncated", start, i, PduSectionColor.CRIMSON)
                    }
                }

                0x98, // X-Mms-Transaction-Id (Text-string, NUL-terminated)
                0x83, // X-Mms-Content-Location
                0x8B, // Message-ID
                0xBE  // X-Mms-Cancel-Id
                -> {
                    val textStart = i
                    while (i < bytes.size && (bytes[i].toInt() and 0xFF) != 0x00) {
                        i++
                    }
                    val text = if (i > textStart) {
                        bytes.copyOfRange(textStart, i).toString(Charsets.UTF_8)
                    } else ""
                    if (i < bytes.size && (bytes[i].toInt() and 0xFF) == 0x00) {
                        i++ // consume NUL terminator
                    }
                    val name = HEADER_NAMES[tag] ?: "TAG_0x%02X".format(tag)
                    val color = when (tag) {
                        0x98 -> PduSectionColor.BLUE
                        0x83 -> PduSectionColor.CRIMSON
                        0xBE -> PduSectionColor.AMBER
                        else -> PduSectionColor.EMERALD
                    }
                    addField(name, text.ifEmpty { "(empty)" }, start, i, color)
                }

                0x8E -> { // X-Mms-Message-Size (Long-integer: 1 byte len + big-endian value)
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
                            val end = minOf(bytes.size, i + len)
                            i = end
                            addField("X-Mms-Message-Size", "Invalid/truncated", start, i, PduSectionColor.CRIMSON)
                        }
                    } else {
                        addField("X-Mms-Message-Size", "Truncated", start, i, PduSectionColor.CRIMSON)
                    }
                }

                0x89 -> { // From (Value-length + token + optional address string)
                    if (i < bytes.size) {
                        val valueLen = bytes[i].toInt() and 0xFF
                        i++
                        val end = minOf(bytes.size, i + valueLen)
                        val token = if (i < end) bytes[i].toInt() and 0xFF else -1
                        val addr = if (token == 0x80 && i + 1 < end) {
                            bytes.copyOfRange(i + 1, end).takeWhile { it.toInt() != 0 }.toByteArray().toString(Charsets.UTF_8)
                        } else if (token == 0x81) {
                            "Insert-address-token"
                        } else {
                            "0x${sliceHex(i, end)}"
                        }
                        i = end
                        addField("From", addr.ifEmpty { "(empty)" }, start, i, PduSectionColor.AMBER)
                    } else {
                        addField("From", "Truncated", start, i, PduSectionColor.CRIMSON)
                    }
                }

                else -> {
                    // Fallback: read as NUL-terminated string if printable ASCII, otherwise emit raw byte
                    val isKnown = HEADER_NAMES.containsKey(tag)
                    val label = HEADER_NAMES[tag] ?: "RAW_0x%02X".format(tag)
                    if (i < bytes.size && (bytes[i].toInt() and 0xFF) in 0x20..0x7E) {
                        val textStart = i
                        while (i < bytes.size && (bytes[i].toInt() and 0xFF) != 0x00) i++
                        val str = bytes.copyOfRange(textStart, i).toString(Charsets.UTF_8)
                        if (i < bytes.size && (bytes[i].toInt() and 0xFF) == 0x00) i++
                        addField(label, str, start, i, if (isKnown) PduSectionColor.AMBER else PduSectionColor.MUTED)
                    } else {
                        addField(label, "0x%02X".format(tag), start, i, PduSectionColor.MUTED)
                    }
                }
            }
        }

        return MmsDecodeResult(rawHex = clean, sections = sections, slices = slices)
    }
}