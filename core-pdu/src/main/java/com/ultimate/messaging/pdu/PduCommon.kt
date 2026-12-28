package com.ultimate.messaging.pdu

enum class PduSectionColor {
    CYAN,
    BLUE,
    MAGENTA,
    AMBER,
    EMERALD,
    CRIMSON,
    MUTED
}

data class PduSection(
    val label: String,
    val value: String,
    val color: PduSectionColor
)

internal object PduCommon {

    private val GSM7_BASIC = arrayOf(
        "@", "£", "$", "¥", "è", "é", "ù", "ì", "ò", "Ç", "\n", "Ø", "ø", "\r", "Å", "å",
        "Δ", "_", "Φ", "Γ", "Λ", "Ω", "Π", "Ψ", "Σ", "Θ", "Ξ", "\u001B", "Æ", "æ", "ß", "É",
        " ", "!", "\"", "#", "¤", "%", "&", "'", "(", ")", "*", "+", ",", "-", ".", "/",
        "0", "1", "2", "3", "4", "5", "6", "7", "8", "9", ":", ";", "<", "=", ">", "?",
        "¡", "A", "B", "C", "D", "E", "F", "G", "H", "I", "J", "K", "L", "M", "N", "O",
        "P", "Q", "R", "S", "T", "U", "V", "W", "X", "Y", "Z", "Ä", "Ö", "Ñ", "Ü", "§",
        "¿", "a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k", "l", "m", "n", "o",
        "p", "q", "r", "s", "t", "u", "v", "w", "x", "y", "z", "ä", "ö", "ñ", "ü", "à"
    )

    private val GSM7_EXT_DEFAULT = mapOf(
        0x0A to "\u000C", 0x14 to "^", 0x28 to "{", 0x29 to "}",
        0x2F to "\\", 0x3C to "[", 0x3D to "~", 0x3E to "]",
        0x40 to "|", 0x65 to "€"
    )

    // 3GPP TS 23.038 National Language Single Shift subsets (commonly encountered IDs)
    private val SINGLE_SHIFT_TABLES: Map<Int, Map<Int, String>> = mapOf(
        0x01 to GSM7_EXT_DEFAULT + mapOf( // Turkish single shift
            0x47 to "Ğ", 0x49 to "İ", 0x53 to "Ş", 0x63 to "ç", 0x67 to "ğ", 0x69 to "ı", 0x73 to "ş"
        ),
        0x02 to GSM7_EXT_DEFAULT + mapOf( // Spanish single shift
            0x09 to "ç", 0x41 to "Á", 0x49 to "Í", 0x4F to "Ó", 0x55 to "Ú",
            0x61 to "á", 0x69 to "í", 0x6F to "ó", 0x75 to "ú"
        ),
        0x03 to GSM7_EXT_DEFAULT + mapOf( // Portuguese single shift
            0x05 to "ê", 0x09 to "ç", 0x0B to "Ô", 0x0C to "ô", 0x0E to "Á", 0x0F to "á",
            0x12 to "Φ", 0x13 to "Γ", 0x14 to "^", 0x15 to "Ω", 0x16 to "Π", 0x17 to "Ψ",
            0x18 to "Σ", 0x19 to "Θ", 0x1F to "Ê", 0x24 to "Ã", 0x25 to "Õ", 0x41 to "Â",
            0x49 to "Í", 0x4F to "Ó", 0x55 to "Ú", 0x61 to "â", 0x69 to "í", 0x6F to "ó", 0x75 to "ú"
        )
    )

    fun cleanHex(rawInput: String): String =
        rawInput.replace(Regex("[^0-9A-Fa-f]"), "").uppercase()

    fun hexToBytes(cleanHex: String): ByteArray =
        ByteArray(cleanHex.length / 2) { idx ->
            cleanHex.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
        }

    fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02X".format(it) }

    fun sliceHex(cleanHex: String, startByte: Int, endByteExclusive: Int): String {
        val s = (startByte.coerceAtLeast(0) * 2).coerceAtMost(cleanHex.length)
        val e = (endByteExclusive.coerceAtLeast(startByte) * 2).coerceAtMost(cleanHex.length)
        return if (s < e) cleanHex.substring(s, e) else ""
    }

    fun udhSeptetSkip(udhlBytes: Int): Int {
        val totalBits = (1 + udhlBytes.coerceAtLeast(0)) * 8
        return (totalBits + 6) / 7
    }

    fun unpackSeptets(bytes: List<Byte>, skipSeptets: Int = 0, maxSeptets: Int = Int.MAX_VALUE): List<Int> {
        if (bytes.isEmpty() || maxSeptets <= 0) return emptyList()
        val septets = mutableListOf<Int>()
        var carry = 0
        var carryBits = 0
        val target = skipSeptets.coerceAtLeast(0).toLong() + maxSeptets.toLong()
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            val code = ((v shl carryBits) or carry) and 0x7F
            septets += code
            if (septets.size >= target) break
            carry = v ushr (7 - carryBits)
            carryBits++
            if (carryBits == 7) {
                septets += carry and 0x7F
                if (septets.size >= target) break
                carry = 0
                carryBits = 0
            }
        }
        return if (skipSeptets in 0..septets.size) septets.drop(skipSeptets) else septets
    }

    fun packSeptets(septets: List<Int>): ByteArray {
        if (septets.isEmpty()) return ByteArray(0)
        val out = ArrayList<Byte>((septets.size * 7 + 7) / 8)
        var i = 0
        while (i < septets.size) {
            val cur = septets[i] and 0x7F
            val shift = i % 8
            if (shift == 7) {
                i++
                continue
            }
            val next = if (i + 1 < septets.size) (septets[i + 1] and 0x7F) else 0
            val packed = ((cur ushr shift) or (next shl (7 - shift))) and 0xFF
            out += packed.toByte()
            i++
        }
        return out.toByteArray()
    }

    fun decodeGsm7Septets(
        bytes: List<Byte>,
        skipSeptets: Int = 0,
        maxChars: Int = Int.MAX_VALUE,
        singleShiftId: Int? = null
    ): String {
        val septets = unpackSeptets(bytes, skipSeptets = skipSeptets, maxSeptets = maxChars * 2)
        val extTable = SINGLE_SHIFT_TABLES[singleShiftId] ?: GSM7_EXT_DEFAULT
        val sb = StringBuilder()
        var escaped = false
        for (s in septets) {
            if (sb.length >= maxChars) break
            if (escaped) {
                sb.append(extTable[s] ?: GSM7_EXT_DEFAULT[s] ?: "?")
                escaped = false
            } else if (s == 0x1B) {
                escaped = true
            } else {
                sb.append(GSM7_BASIC.getOrElse(s) { "." })
            }
        }
        return sb.toString()
    }

    fun decodeAddress(bytes: List<Byte>, addrType: Int, semiOctetLen: Int): String {
        if (semiOctetLen <= 0) return "(none)"
        if (bytes.isEmpty()) return "(empty)"
        val ton = (addrType ushr 4) and 0x07
        if (ton == 5) {
            val charCount = (semiOctetLen * 4) / 7
            return decodeGsm7Septets(bytes, skipSeptets = 0, maxChars = charCount).ifEmpty { "(empty)" }
        }
        val sb = StringBuilder(if (ton == 1) "+" else "")
        var digitsRead = 0
        for (b in bytes) {
            if (digitsRead >= semiOctetLen) break
            val v = b.toInt() and 0xFF
            val lo = v and 0x0F
            val hi = (v ushr 4) and 0x0F
            if (lo in 0..9) {
                sb.append(lo)
                digitsRead++
            }
            if (digitsRead < semiOctetLen && hi in 0..9) {
                sb.append(hi)
                digitsRead++
            }
        }
        return sb.toString().ifEmpty { "(empty)" }
    }

    fun decodeTimestamp(slice: List<Byte>, includeUtcPrefix: Boolean = false): String {
        if (slice.size < 7) return slice.joinToString("") { "%02X".format(it) }
        fun bcd(b: Byte): String {
            val v = b.toInt() and 0xFF
            return "${v and 0x0F}${(v ushr 4) and 0x0F}"
        }
        val tzRaw = slice[6].toInt() and 0xFF
        val sign = if ((tzRaw and 0x08) != 0) "-" else "+"
        val tzQuarters = ((tzRaw and 0x07) * 10) + ((tzRaw ushr 4) and 0x0F)
        val tzHours = tzQuarters / 4
        val tzMins = (tzQuarters % 4) * 15
        val tzPrefix = if (includeUtcPrefix) "UTC" else ""
        return "20${bcd(slice[0])}-${bcd(slice[1])}-${bcd(slice[2])} " +
            "${bcd(slice[3])}:${bcd(slice[4])}:${bcd(slice[5])} " +
            "$tzPrefix$sign%02d:%02d".format(tzHours, tzMins)
    }

    fun describeDcsDetailed(dcs: Int): String {
        val codingGroup = (dcs ushr 4) and 0x0F
        return when {
            codingGroup in 0x00..0x03 -> {
                val compressed = (dcs and 0x20) != 0
                val hasClass = (dcs and 0x10) != 0
                val alphabet = when ((dcs ushr 2) and 0x03) {
                    0 -> "GSM-7"
                    1 -> "8-bit"
                    2 -> "UCS-2"
                    else -> "Reserved"
                }
                val cls = if (hasClass) " Class${dcs and 0x03}" else ""
                val cmp = if (compressed) " Compressed" else ""
                "$alphabet$cls$cmp (0x%02X)".format(dcs)
            }
            codingGroup in 0x0C..0x0E -> {
                val discard = codingGroup == 0x0C
                val indType = when (dcs and 0x03) {
                    0 -> "Voicemail"
                    1 -> "Fax"
                    2 -> "Email"
                    else -> "Other"
                }
                "MWI-${if (discard) "Discard" else "Store"}-$indType (0x%02X)".format(dcs)
            }
            codingGroup == 0x0F -> {
                val alphabet = if ((dcs and 0x04) != 0) "8-bit" else "GSM-7"
                "Data-$alphabet-Class${dcs and 0x03} (0x%02X)".format(dcs)
            }
            else -> "0x%02X".format(dcs)
        }
    }
}