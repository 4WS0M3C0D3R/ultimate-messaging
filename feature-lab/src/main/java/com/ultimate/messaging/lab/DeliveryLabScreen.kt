package com.ultimate.messaging.lab

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.ultimate.messaging.pdu.BroadcastChannel
import com.ultimate.messaging.pdu.BroadcastEventLog
import com.ultimate.messaging.pdu.BroadcastLogStore
import com.ultimate.messaging.pdu.CapturedMmsEvent
import com.ultimate.messaging.pdu.CapturedSmsDeliver
import com.ultimate.messaging.pdu.DeliveryReportRecord
import com.ultimate.messaging.pdu.DeliveryReportStore
import com.ultimate.messaging.pdu.IncomingCaptureStore
import com.ultimate.messaging.pdu.MmsHeaderDecoder
import com.ultimate.messaging.pdu.PduSection
import com.ultimate.messaging.pdu.PduSectionColor
import com.ultimate.messaging.pdu.SmsDeliverDecoder
import com.ultimate.messaging.pdu.StatusReportDecoder
import com.ultimate.messaging.pdu.SpecialSmsLabRecord
import com.ultimate.messaging.pdu.SpecialSmsLabStore
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

private enum class ExportFormat { TSV, JSON }
private enum class LabFilter { ALL, DECODED, PENDING }

private enum class LabFeedProtocol(val label: String) {
    ALL("ALL"),
    STATUS_REPORT("SR"),
    SMS_DELIVER("SMS-DELIVER"),
    SPECIAL_SMS("SPECIAL-SMS"),
    MMS("MMS"),
    CELL_BROADCAST("CELL-CB")
}

private sealed interface UnifiedLabItem {
    val stableKey: String
    val id: Long
    val protocol: LabFeedProtocol
    val timestampMs: Long
    val isDecoded: Boolean

    data class Sr(val record: DeliveryReportRecord) : UnifiedLabItem {
        override val stableKey = "sr_${record.id}"
        override val id = record.id
        override val protocol = LabFeedProtocol.STATUS_REPORT
        override val timestampMs = record.timestampMs
        override val isDecoded = !record.rawPduHex.isNullOrBlank()
    }

    data class Sms(val item: CapturedSmsDeliver) : UnifiedLabItem {
        override val stableKey = "sms_${item.id}"
        override val id = item.id
        override val protocol = LabFeedProtocol.SMS_DELIVER
        override val timestampMs = item.timestampMs
        override val isDecoded = item.rawPduHex.isNotBlank()
    }

        data class Special(val entry: SpecialSmsLabRecord) : UnifiedLabItem {
        override val stableKey = "spec_${entry.id}_${entry.timestampMs}"
        override val id = entry.id
        override val protocol = LabFeedProtocol.SPECIAL_SMS
        override val timestampMs = entry.timestampMs
        override val isDecoded = entry.payloadHex.isNotBlank() || !entry.deliveryPduHex.isNullOrBlank()
    }

    data class Mms(val event: CapturedMmsEvent) : UnifiedLabItem {
        override val stableKey = "mms_${event.id}"
        override val id = event.id
        override val protocol = LabFeedProtocol.MMS
        override val timestampMs = event.timestampMs
        override val isDecoded = event.rawHex.isNotBlank() ||
            event.contentLocation.isNotBlank() ||
            event.messageType.isNotBlank()
    }

    data class Cell(val log: BroadcastEventLog, val index: Int) : UnifiedLabItem {
        override val stableKey = "cb_${log.timestampMs}_${log.channel.name}_$index"
        override val id = log.timestampMs
        override val protocol = LabFeedProtocol.CELL_BROADCAST
        override val timestampMs = log.timestampMs
        override val isDecoded = log.detail.isNotBlank()
    }
}

private data class PduRowData(
    val field: String,
    val pduSlice: String,
    val decodedValue: String,
    val colorTag: PduSectionColor,
    val spec: PduFieldSpec
)

private data class SmscDecodeResult(
    val rawHex: String,
    val lengthByteHex: String,
    val lengthBytes: Int,
    val toaHex: String,
    val tonDescription: String,
    val npiDescription: String,
    val bcdPairs: List<Pair<String, String>>,
    val decodedAddress: String,
    val isTruncated: Boolean,
    val warning: String? = null
)

private fun decodeSmscHex(rawInput: String): SmscDecodeResult? {
    val hex = rawInput.replace(Regex("[^0-9A-Fa-f]"), "").uppercase()
    if (hex.length < 4 || hex.length % 2 != 0) return null

    val lengthByteHex = hex.substring(0, 2)
    val lengthBytes = lengthByteHex.toInt(16)
    val toaHex = hex.substring(2, 4)
    val toa = toaHex.toInt(16)

    val ton = (toa shr 4) and 0x07
    val npi = toa and 0x0F

    val tonDesc = when (ton) {
        0 -> "Unknown"
        1 -> "International (+)"
        2 -> "National"
        3 -> "Network specific"
        4 -> "Subscriber"
        5 -> "Alphanumeric"
        6 -> "Abbreviated"
        else -> "Reserved ($ton)"
    }
    val npiDesc = when (npi) {
        0 -> "Unknown"
        1 -> "ISDN / Telephone"
        3 -> "Data"
        4 -> "Telex"
        8 -> "National"
        9 -> "Private"
        else -> "Other ($npi)"
    }

    val expectedTotalHexLen = 2 + (lengthBytes * 2)
    val isTruncated = hex.length < expectedTotalHexLen
    val payloadHex = hex.substring(4, minOf(hex.length, expectedTotalHexLen))

    val bcdPairs = mutableListOf<Pair<String, String>>()
    val digits = StringBuilder()
    if (ton == 1) digits.append("+")

    var i = 0
    while (i + 1 < payloadHex.length) {
        val byteHex = payloadHex.substring(i, i + 2)
        val swapped = "${byteHex[1]}${byteHex[0]}"
        bcdPairs.add(byteHex to swapped)
        for (ch in swapped) {
            if (ch == 'F') continue
            if (ch in '0'..'9') digits.append(ch)
        }
        i += 2
    }

    val warning = when {
        lengthBytes == 0 -> "Length byte is 0x00 (no SMSC address present)."
        isTruncated -> "Truncated: expected $lengthBytes byte(s) after length, got ${(hex.length - 2) / 2}."
        else -> null
    }

    return SmscDecodeResult(
        rawHex = hex,
        lengthByteHex = lengthByteHex,
        lengthBytes = lengthBytes,
        toaHex = toaHex,
        tonDescription = tonDesc,
        npiDescription = npiDesc,
        bcdPairs = bcdPairs,
        decodedAddress = digits.toString(),
        isTruncated = isTruncated,
        warning = warning
    )
}

private fun bestSmscDecode(pduSlice: String, decodedValue: String): SmscDecodeResult? {
    val cleanValueHex = decodedValue.substringBefore("(").replace(Regex("[^0-9A-Fa-f]"), "")
    val cleanSliceHex = pduSlice.substringBefore("(").replace(Regex("[^0-9A-Fa-f]"), "")
    val primary = if (cleanValueHex.length > cleanSliceHex.length) cleanValueHex else cleanSliceHex
    val secondary = if (primary === cleanValueHex) cleanSliceHex else cleanValueHex
    return decodeSmscHex(primary) ?: decodeSmscHex(secondary)
}

private data class SmsTelemetry(
    val charCount: Int,
    val byteCountUtf8: Int,
    val encodingHint: String,
    val segmentEstimate: Int,
    val perPartLimit: Int
)

private fun analyzeTextTelemetry(text: String): SmsTelemetry {
    val charCount = text.length
    val byteCountUtf8 = text.toByteArray(Charsets.UTF_8).size
    val isGsm7Likely = text.all { ch ->
        ch.code in 0x20..0x7E || ch == '\n' || ch == '\r' || ch in setOf(
            '@', '£', '$', '¥', 'è', 'é', 'ù', 'ì', 'ò', 'Ç', 'Ø', 'ø', 'Å', 'å',
            'Δ', '_', 'Φ', 'Γ', 'Λ', 'Ω', 'Π', 'Ψ', 'Σ', 'Θ', 'Ξ', 'Æ', 'æ', 'ß', 'É'
        )
    }
    val encodingHint = if (isGsm7Likely) "GSM-7" else "UCS-2"
    val singleLimit = if (isGsm7Likely) 160 else 70
    val multiLimit = if (isGsm7Likely) 153 else 67
    val segments = when {
        charCount == 0 -> 0
        charCount <= singleLimit -> 1
        else -> (charCount + multiLimit - 1) / multiLimit
    }
    return SmsTelemetry(
        charCount = charCount,
        byteCountUtf8 = byteCountUtf8,
        encodingHint = encodingHint,
        segmentEstimate = segments,
        perPartLimit = if (segments <= 1) singleLimit else multiLimit
    )
}

private fun copyWithToast(context: Context, label: String, text: String): Boolean = try {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "COPIED :)", Toast.LENGTH_SHORT).show()
    true
} catch (_: Exception) {
    Toast.makeText(context, "SORRY :(", Toast.LENGTH_SHORT).show()
    false
}

private fun PduSectionColor.toComposeColor(): Color = when (this) {
    PduSectionColor.CYAN -> Color(0xFF00E5FF)
    PduSectionColor.BLUE -> Color(0xFF64B5F6)
    PduSectionColor.MAGENTA -> Color(0xFFEA80FC)
    PduSectionColor.AMBER -> Color(0xFFFFCA28)
    PduSectionColor.EMERALD -> Color(0xFF00E676)
    PduSectionColor.CRIMSON -> Color(0xFFFF5252)
    PduSectionColor.MUTED -> Color(0xFFB0BEC5)
}

private fun statusBadgeColor(code: Int?): Color = when {
    code == null -> Color(0xFFFFCA28)
    code == 0x00 || code in 0x01..0x1F -> Color(0xFF00E676)
    code in 0x20..0x2F -> Color(0xFFFFB300)
    code in 0x40..0x6F -> Color(0xFFFF5252)
    else -> Color(0xFF90A4AE)
}

private fun escapeJson(value: String): String = buildString(value.length + 8) {
    append('"')
    for (ch in value) {
        when (ch) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (ch.code < 0x20) append("\\u%04x".format(ch.code)) else append(ch)
        }
    }
    append('"')
}

private fun textToPduHex(text: String): String {
    if (text.isEmpty()) return ""
    return text.toByteArray(Charsets.UTF_8).joinToString("") { "%02X".format(it) }
}

private fun buildColorCodedHex(
    rawHex: String,
    sections: List<PduSection>,
    slices: Map<String, String>
): AnnotatedString {
    val clean = rawHex.replace(Regex("[^0-9A-Fa-f]"), "").uppercase()
    if (clean.isEmpty()) return AnnotatedString("NO_RAW_PDU")
    val byteLen = clean.length / 2
    return buildAnnotatedString {
        if (clean.length < 28) {
            withStyle(SpanStyle(color = Color(0xFFFFB300), fontWeight = FontWeight.Bold)) {
                append("[SHORT:${byteLen}B] ")
            }
        }
        var paintedLen = 0
        sections.forEach { sec ->
            val slice = slices[sec.label].orEmpty()
            if (slice.isNotEmpty()) {
                withStyle(SpanStyle(color = sec.color.toComposeColor(), fontWeight = FontWeight.SemiBold)) {
                    append(slice)
                }
                paintedLen += slice.length
            }
        }
        if (paintedLen < clean.length) {
            withStyle(SpanStyle(color = PduSectionColor.MUTED.toComposeColor())) {
                append(clean.substring(paintedLen))
            }
        }
    }
}

@Composable
private fun StatusPill(text: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = 0.16f))
            .border(1.dp, color.copy(alpha = 0.65f), RoundedCornerShape(999.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = text,
            color = color,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
private fun CopyStatusIcon(
    copied: Boolean,
    desc: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    IconButton(onClick = onClick, modifier = modifier.size(32.dp)) {
        Icon(
            imageVector = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
            contentDescription = desc,
            tint = if (copied) Color(0xFF00E676) else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun PduBreakoutRows(
    cardKey: String,
    rows: List<PduRowData>,
    expandedSmscRows: MutableMap<String, Boolean>,
    copiedKeys: MutableMap<String, Boolean>,
    onCopy: (String, String, String) -> Unit,
    onInfo: (PduFieldSpec) -> Unit
) {
    val context = LocalContext.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(6.dp))
            .padding(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Field", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(0.26f))
        Text("PDU", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(0.24f))
        Text("Decoded", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(0.36f))
        Text("Row", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(0.14f))
    }

    rows.forEachIndexed { rIdx, row ->
        val tint = row.colorTag.toComposeColor()
        val rowKey = "$cardKey:r$rIdx"
        val isSmscField = row.field == "SMSC" || row.field == "SCA" || row.field.contains("SMSC", ignoreCase = true)
        val smscDecoded = if (isSmscField) {
            bestSmscDecode(row.pduSlice, row.decodedValue)
        } else null

        val smscExpanded = expandedSmscRows[rowKey] == true
        val smscDisplayDecoded = smscDecoded?.decodedAddress?.takeIf { it.isNotBlank() } ?: row.decodedValue

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(tint.copy(alpha = 0.06f), RoundedCornerShape(4.dp))
                .padding(vertical = 4.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(Modifier.weight(0.26f), verticalAlignment = Alignment.CenterVertically) {
                Text(row.field, color = tint, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f, false))
                IconButton(onClick = { onInfo(row.spec) }, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Outlined.Info, contentDescription = "Info", modifier = Modifier.size(15.dp))
                }
            }
            Text(
                row.pduSlice,
                color = if (isSmscField) Color(0xFF00E5FF) else tint,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier
                    .weight(0.24f)
                    .clickable {
                        if (isSmscField && smscDecoded != null) {
                            expandedSmscRows[rowKey] = !smscExpanded
                        } else {
                            onCopy("$rowKey:p", "${row.field} PDU", row.pduSlice)
                        }
                    }
            )
            Text(
                if (isSmscField && smscDecoded != null) {
                    "$smscDisplayDecoded ${if (smscExpanded) "▲" else "▼"}"
                } else {
                    row.decodedValue
                },
                color = if (isSmscField) Color(0xFF00E5FF) else MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .weight(0.36f)
                    .clickable {
                        if (isSmscField && smscDecoded != null) {
                            expandedSmscRows[rowKey] = !smscExpanded
                        } else {
                            onCopy("$rowKey:v", row.field, row.decodedValue)
                        }
                    }
            )
            CopyStatusIcon(
                copied = copiedKeys["$rowKey:all"] == true,
                desc = "Copy row",
                onClick = {
                    val exportDecoded = if (isSmscField) smscDisplayDecoded else row.decodedValue
                    onCopy("$rowKey:all", "Row", "${row.field}\t${row.pduSlice}\t$exportDecoded")
                },
                modifier = Modifier.weight(0.14f)
            )
        }
        if (isSmscField && smscDecoded != null) {
            AnimatedVisibility(visible = smscExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 8.dp, end = 8.dp, bottom = 6.dp)
                        .background(Color(0xFF00E5FF).copy(alpha = 0.08f), RoundedCornerShape(6.dp))
                        .border(1.dp, Color(0xFF00E5FF).copy(alpha = 0.35f), RoundedCornerShape(6.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Decoded: ${smscDecoded.decodedAddress}",
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF00E5FF),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        TextButton(onClick = { copyWithToast(context, "SMSC", smscDecoded.decodedAddress) }) {
                            Text("Copy")
                        }
                    }
                    Text("Raw: ${smscDecoded.rawHex}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                    Text("Length (${smscDecoded.lengthByteHex}): ${smscDecoded.lengthBytes} byte(s)", style = MaterialTheme.typography.bodySmall)
                    Text("ToA (${smscDecoded.toaHex}): ${smscDecoded.tonDescription}, ${smscDecoded.npiDescription}", style = MaterialTheme.typography.bodySmall)
                    if (smscDecoded.bcdPairs.isNotEmpty()) {
                        Text(
                            "BCD swap: " + smscDecoded.bcdPairs.joinToString("  ") { "${it.first}->${it.second}" },
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    smscDecoded.warning?.let {
                        Text(it, color = Color(0xFFFFB300), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        HorizontalDivider()
    }
}

private fun formatSrTsv(entry: DeliveryReportRecord): String {
    val telemetry = analyzeTextTelemetry(entry.messageBody)
    val hex = entry.rawPduHex
    return if (!hex.isNullOrBlank()) {
        val r = StatusReportDecoder.decodeHex(hex)
        val sentHex = textToPduHex(entry.messageBody)
        buildString {
            appendLine("SR | To: ${entry.destination} | ${r.statusLabel} | MsgRef ${r.messageRef} | PDU ${r.rawHex.length / 2}B | ${telemetry.encodingHint} ${telemetry.charCount}ch/${telemetry.segmentEstimate}seg")
            if (entry.messageBody.isNotBlank()) appendLine("SENT_TEXT\tUTF8:$sentHex\t${entry.messageBody}")
            r.sections.forEach { sec ->
                val slice = r.rawSlices[sec.label] ?: PduFieldCatalog.sliceFor(sec.label, r.rawHex)
                val decodedVal = if (sec.label.contains("SMSC", ignoreCase = true) || sec.label == "SCA") {
                    bestSmscDecode(slice, sec.value)?.decodedAddress?.ifBlank { sec.value } ?: sec.value
                } else {
                    sec.value
                }
                appendLine("${sec.label}\t$slice\t$decodedVal")
            }
            append("RAW_PDU\t${r.rawHex}")
        }
    } else {
        val sentHex = textToPduHex(entry.messageBody)
        val statusLine = if (entry.statusCode != null) {
            "Status: Callback received (${entry.statusBadge}, no raw PDU)"
        } else {
            "Status: Pending PDU callback"
        }
        "SR | To: ${entry.destination}\nMETA\t${telemetry.encodingHint} ${telemetry.charCount}ch/${telemetry.segmentEstimate}seg\nSENT_TEXT\tUTF8:$sentHex\t${entry.messageBody}\n$statusLine"
    }
}

private fun formatSrJson(entry: DeliveryReportRecord): String {
    val telemetry = analyzeTextTelemetry(entry.messageBody)
    val hex = entry.rawPduHex
    val sentHex = textToPduHex(entry.messageBody)
    return if (!hex.isNullOrBlank()) {
        val r = StatusReportDecoder.decodeHex(hex)
        val fieldsJson = r.sections.joinToString(prefix = "[", postfix = "]") { sec ->
            val slice = r.rawSlices[sec.label] ?: PduFieldCatalog.sliceFor(sec.label, r.rawHex)
            val decodedVal = if (sec.label.contains("SMSC", ignoreCase = true) || sec.label == "SCA") {
                bestSmscDecode(slice, sec.value)?.decodedAddress?.ifBlank { sec.value } ?: sec.value
            } else {
                sec.value
            }
            "{\"field\":${escapeJson(sec.label)},\"slice\":${escapeJson(slice)},\"value\":${escapeJson(decodedVal)}}"
        }
        "{\"kind\":\"STATUS_REPORT\",\"id\":${entry.id},\"timestampMs\":${entry.timestampMs},\"to\":${escapeJson(entry.destination)},\"sentText\":${escapeJson(entry.messageBody)},\"sentTextPduHex\":${escapeJson(sentHex)},\"charCount\":${telemetry.charCount},\"encodingHint\":${escapeJson(telemetry.encodingHint)},\"segmentEstimate\":${telemetry.segmentEstimate},\"pduBytes\":${r.rawHex.length / 2},\"status\":${escapeJson(r.statusLabel)},\"msgRef\":${r.messageRef},\"rawPdu\":${escapeJson(r.rawHex)},\"fields\":$fieldsJson}"
    } else {
        "{\"kind\":\"STATUS_REPORT\",\"id\":${entry.id},\"timestampMs\":${entry.timestampMs},\"to\":${escapeJson(entry.destination)},\"sentText\":${escapeJson(entry.messageBody)},\"sentTextPduHex\":${escapeJson(sentHex)},\"charCount\":${telemetry.charCount},\"encodingHint\":${escapeJson(telemetry.encodingHint)},\"segmentEstimate\":${telemetry.segmentEstimate},\"status\":\"PENDING\"}"
    }
}

private fun formatSpecialTsv(entry: SpecialSmsLabRecord): String = buildString {
    appendLine("SPECIAL-SMS | #${entry.id} | ${entry.typeLabel} | To: ${entry.destination.ifBlank { "LOCAL" }} | ${entry.callbackStatus}")
    appendLine("SUMMARY\t${entry.summary}")
    appendLine("PREVIEW\t${entry.pduPreviewHex}")
    if (entry.payloadHex.isNotBlank()) appendLine("PAYLOAD_HEX\t${entry.payloadHex}")
    entry.deliveryPduHex?.takeIf { it.isNotBlank() }?.let { append("DELIVERY_PDU\t$it") }
}

private fun formatSpecialJson(entry: SpecialSmsLabRecord): String {
    val warningsJson = entry.warnings.joinToString(prefix = "[", postfix = "]", transform = ::escapeJson)
    return "{\"kind\":\"SPECIAL_SMS\",\"id\":${entry.id},\"timestampMs\":${entry.timestampMs},\"type\":${escapeJson(entry.typeLabel)},\"to\":${escapeJson(entry.destination)},\"status\":${escapeJson(entry.callbackStatus)},\"summary\":${escapeJson(entry.summary)},\"preview\":${escapeJson(entry.pduPreviewHex)},\"payloadHex\":${escapeJson(entry.payloadHex)},\"deliveryPduHex\":${entry.deliveryPduHex?.let(::escapeJson) ?: "null"},\"warnings\":$warningsJson}"
}

private fun formatSmsTsv(item: CapturedSmsDeliver): String {
    val t = analyzeTextTelemetry(item.body)
    val d = SmsDeliverDecoder.decodeHex(item.rawPduHex)
    val udSlice = d.slices["TP-UDL/UD"]
        ?: d.slices.entries.firstOrNull { it.key.startsWith("TP-UD") }?.value
        ?: d.rawHex.takeLast(32)
    return buildString {
        appendLine("SMS-DELIVER | From: ${item.originator} | SIM:${item.subscriptionId} | PDU ${item.rawPduHex.length / 2}B | ${t.encodingHint} ${t.charCount}ch/${t.segmentEstimate}seg")
        if (item.body.isNotBlank()) appendLine("BODY\tTEXT:${item.body.length}ch|$udSlice\t${item.body}")
        d.sections.forEach { sec ->
            appendLine("${sec.label}\t${d.slices[sec.label].orEmpty()}\t${sec.value}")
        }
        append("RAW_PDU\t${d.rawHex}")
    }
}

private fun formatSmsJson(item: CapturedSmsDeliver): String {
    val t = analyzeTextTelemetry(item.body)
    val d = SmsDeliverDecoder.decodeHex(item.rawPduHex)
    val fieldsJson = d.sections.joinToString(prefix = "[", postfix = "]") { sec ->
        "{\"field\":${escapeJson(sec.label)},\"slice\":${escapeJson(d.slices[sec.label].orEmpty())},\"value\":${escapeJson(sec.value)}}"
    }
    return "{\"kind\":\"SMS_DELIVER\",\"id\":${item.id},\"timestampMs\":${item.timestampMs},\"origin\":${escapeJson(item.originator)},\"subId\":${item.subscriptionId},\"pduBytes\":${item.rawPduHex.length / 2},\"encodingHint\":${escapeJson(t.encodingHint)},\"segmentEstimate\":${t.segmentEstimate},\"body\":${escapeJson(item.body)},\"pdu\":${escapeJson(d.rawHex)},\"fields\":$fieldsJson}"
}

private fun formatMmsTsv(ev: CapturedMmsEvent): String = buildString {
    appendLine("MMS | ${ev.messageType} | ${ev.sizeBytes}B | TxID:${ev.transactionId} | From:${ev.from}")
    if (ev.contentLocation.isNotBlank()) appendLine("X-Mms-Content-Location\tURI\t${ev.contentLocation}")
    if (ev.rawHex.isNotBlank()) {
        val d = MmsHeaderDecoder.decodeHex(ev.rawHex)
        d.sections.forEach { sec ->
            appendLine("${sec.label}\t${d.slices[sec.label].orEmpty()}\t${sec.value}")
        }
        append("RAW_HEX\t${d.rawHex}")
    }
}

private fun formatMmsJson(ev: CapturedMmsEvent): String {
    val decoded = if (ev.rawHex.isNotBlank()) MmsHeaderDecoder.decodeHex(ev.rawHex) else null
    val fieldsJson = decoded?.sections?.joinToString(prefix = "[", postfix = "]") { sec ->
        "{\"field\":${escapeJson(sec.label)},\"slice\":${escapeJson(decoded.slices[sec.label].orEmpty())},\"value\":${escapeJson(sec.value)}}"
    } ?: "[]"
    return "{\"kind\":\"MMS\",\"id\":${ev.id},\"timestampMs\":${ev.timestampMs},\"type\":${escapeJson(ev.messageType)},\"txId\":${escapeJson(ev.transactionId)},\"from\":${escapeJson(ev.from)},\"size\":${ev.sizeBytes},\"url\":${escapeJson(ev.contentLocation)},\"rawHex\":${escapeJson(ev.rawHex)},\"fields\":$fieldsJson}"
}

private fun formatCardTimestamp(timestampMs: Long): String {
    if (timestampMs <= 0L) return "--:--:--"
    val sdf = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
    return sdf.format(java.util.Date(timestampMs))
}

@Composable
private fun CardTimestamp(timestampMs: Long) {
    Text(
        text = formatCardTimestamp(timestampMs),
        style = MaterialTheme.typography.labelSmall,
        fontFamily = FontFamily.Monospace,
        color = Color(0xFF90A4AE),
        maxLines = 1,
        softWrap = false
    )
}

private fun plmnLabel(plmn: String, fallbackOperatorName: String? = null): String =
    PlmnDirectory.label(plmn, fallbackOperatorName)

private fun bandLabel(band: String): String = when (band) {
    "B1" -> "B1 (2100 MHz)"
    "B3" -> "B3 (1800 MHz)"
    "B5" -> "B5 (850 MHz)"
    "B8" -> "B8 (900 MHz)"
    "B40" -> "B40 (2300 MHz TDD)"
    "B41" -> "B41 (2500 MHz TDD)"
    "n28" -> "n28 (700 MHz)"
    "n78" -> "n78 (3500 MHz)"
    else -> band
}

private fun rsrpColor(rsrp: Int?): Color = when {
    rsrp == null -> Color(0xFFB0BEC5)
    rsrp <= -101 -> Color(0xFFFF5252)
    rsrp <= -86 -> Color(0xFFFFCA28)
    else -> Color(0xFF00E676)
}

private fun rsrqColor(rsrq: Int?): Color = when {
    rsrq == null -> Color(0xFFB0BEC5)
    rsrq <= -16 -> Color(0xFFFF5252)
    rsrq <= -11 -> Color(0xFFFFCA28)
    else -> Color(0xFF00E676)
}

private fun sinrColor(sinr: Double?): Color = when {
    sinr == null -> Color(0xFFB0BEC5)
    sinr < 0.0 -> Color(0xFFFF5252)
    sinr < 10.0 -> Color(0xFFFFCA28)
    else -> Color(0xFF00E676)
}

private fun broadcastAccentColor(channel: BroadcastChannel, action: String): Color = when {
    action.contains("PING_PONG") -> Color(0xFFFF5252)
    channel == BroadcastChannel.SYSTEM_TELEMETRY -> Color(0xFFFFCA28)
    channel == BroadcastChannel.EMERGENCY_CB -> Color(0xFFFF5252)
    channel == BroadcastChannel.CELL_TOWER_CHANGES && action == "SERVING_CELL" -> Color(0xFF00E676)
    channel == BroadcastChannel.CELL_TOWER_CHANGES -> Color(0xFF64B5F6)
    else -> Color(0xFF00E5FF)
}

private fun buildColorCodedSummary(log: BroadcastEventLog): AnnotatedString {
    val d = log.detail
    val plmn = Regex("""\b\d{3}-\d{2,3}\b""").find(d)?.value
    val band = Regex("""band=([A-Za-z0-9/]+)""").find(d)?.groupValues?.getOrNull(1)
    val enbMatch = Regex("""eNB=(\d+)/LCID=(\d+)""").findAll(d).toList()
    val scope = when {
        d.contains("INTER_TAC") || log.meta["tacScope"] == "INTER_TAC" -> "Inter-TAC" to Color(0xFFFFCA28)
        d.contains("INTRA_TAC") || log.meta["tacScope"] == "INTRA_TAC" -> "Intra-TAC" to Color(0xFF00E676)
        else -> null
    }
    val rsrp = Regex("""rsrp=(-?\d+)dBm""").find(d)?.groupValues?.getOrNull(1)?.toIntOrNull()
    val sinr = Regex("""sinr=(-?\d+(?:\.\d+)?)dB""").find(d)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
    val rfTone = when {
        (rsrp != null && rsrp <= -105) || (sinr != null && sinr < 0.0) -> "Edge/Noisy RF" to Color(0xFFFF5252)
        (rsrp != null && rsrp <= -95) || (sinr != null && sinr < 10.0) -> "Fair RF" to Color(0xFFFFCA28)
        rsrp != null -> "Good RF" to Color(0xFF00E676)
        else -> null
    }

    val segments = buildList<Pair<String, Color>> {
        plmn?.let { add(plmnLabel(it) to Color(0xFF64B5F6)) }
        band?.let { add(bandLabel(it) to Color(0xFF00E5FF)) }
        if (enbMatch.size >= 2) {
            val (e1, l1) = enbMatch[0].destructured
            val (e2, l2) = enbMatch[1].destructured
            add((if (e1 == e2) "Same eNB $e1 (LCID $l1→$l2)" else "eNB $e1→$e2") to Color(0xFFEA80FC))
        }
        scope?.let { add(it) }
        if (log.action.contains("PING_PONG") || log.meta["pingPong"] == "true") {
            add("Ping-Pong" to Color(0xFFFF5252))
        }
        rfTone?.let { add(it) }
    }

    if (segments.isEmpty()) {
        val fallbackColor = if (log.channel == BroadcastChannel.SYSTEM_TELEMETRY) Color(0xFFFFCA28) else Color(0xFF00E5FF)
        return buildAnnotatedString {
            withStyle(SpanStyle(color = fallbackColor, fontWeight = FontWeight.Medium)) {
                append(log.channel.label)
            }
        }
    }

    return buildAnnotatedString {
        segments.forEachIndexed { idx, (label, color) ->
            if (idx > 0) {
                withStyle(SpanStyle(color = Color(0xFF78909C))) {
                    append(" • ")
                }
            }
            withStyle(SpanStyle(color = color, fontWeight = FontWeight.SemiBold)) {
                append(label)
            }
        }
    }
}

private fun buildColorCodedCellDetail(detail: String): AnnotatedString {
    if (detail.isBlank()) return AnnotatedString("—")
    val tokenRegex = Regex(
        """(HANDOVER_PING_PONG|PING_PONG|INTRA_TAC|INTER_TAC|sub=\d+|\bLTE\b|\bNR\b|->|tac=\d+|ci=\d+|nci=\d+|pci=\d+|eNB=\d+|LCID=\d+|band=[A-Za-z0-9/]+|earfcn=\d+|arfcn=\d+|rsrp=-?\d+dBm|rsrq=-?\d+dB|sinr=-?\d+(?:\.\d+)?dB|networkInfo|networkType|inetCondition|extraInfo|\b\d{3}-\d{2,3}\b)"""
    )
    return buildAnnotatedString {
        var cursor = 0
        for (match in tokenRegex.findAll(detail)) {
            if (match.range.first > cursor) {
                withStyle(SpanStyle(color = Color(0xFFCFD8DC))) {
                    append(detail.substring(cursor, match.range.first))
                }
            }
            val token = match.value
            val color = when {
                token == "HANDOVER_PING_PONG" || token == "PING_PONG" -> Color(0xFFFF5252)
                token == "INTRA_TAC" -> Color(0xFF00E676)
                token == "INTER_TAC" -> Color(0xFFFFCA28)
                token == "->" -> Color(0xFFFFB300)
                token == "LTE" || token == "NR" || token.startsWith("sub=") -> Color(0xFF40C4FF)
                token.startsWith("eNB=") || token.startsWith("LCID=") -> Color(0xFFEA80FC)
                token.startsWith("tac=") || token.startsWith("pci=") -> Color(0xFFFFCA28)
                token.startsWith("ci=") || token.startsWith("nci=") -> Color(0xFF64B5F6)
                token.startsWith("band=") || token.startsWith("earfcn=") || token.startsWith("arfcn=") -> Color(0xFF00E5FF)
                token.startsWith("rsrp=") -> rsrpColor(token.removePrefix("rsrp=").removeSuffix("dBm").toIntOrNull())
                token.startsWith("rsrq=") -> rsrqColor(token.removePrefix("rsrq=").removeSuffix("dB").toIntOrNull())
                token.startsWith("sinr=") -> sinrColor(token.removePrefix("sinr=").removeSuffix("dB").toDoubleOrNull())
                token in setOf("networkInfo", "networkType", "inetCondition", "extraInfo") -> Color(0xFFFFCA28)
                Regex("""^\d{3}-\d{2,3}$""").matches(token) -> Color(0xFF64B5F6)
                else -> Color(0xFF64B5F6)
            }
            withStyle(SpanStyle(color = color, fontWeight = FontWeight.SemiBold)) {
                append(token)
            }
            cursor = match.range.last + 1
        }
        if (cursor < detail.length) {
            withStyle(SpanStyle(color = Color(0xFFCFD8DC))) {
                append(detail.substring(cursor))
            }
        }
    }
}

private fun buildColorCodedMeta(meta: Map<String, String>): AnnotatedString = buildAnnotatedString {
    meta.entries.forEachIndexed { idx, (k, v) ->
        if (idx > 0) append("  ")
        withStyle(SpanStyle(color = Color(0xFF90A4AE), fontWeight = FontWeight.Normal)) {
            append("$k=")
        }
        val valColor = when {
            k == "pingPong" && v == "true" -> Color(0xFFFF5252)
            k == "pingPong" -> Color(0xFF00E676)
            k == "tacScope" && v == "INTER_TAC" -> Color(0xFFFFCA28)
            k == "tacScope" && v == "INTRA_TAC" -> Color(0xFF00E676)
            k == "rsrp" -> rsrpColor(v.toIntOrNull())
            k == "band" || k == "earfcn" -> Color(0xFF00E5FF)
            k == "fromCi" || k == "toCi" -> Color(0xFFEA80FC)
            k == "gpsLat" || k == "gpsLon" || k == "gpsAccM" || k == "gpsAgeS" -> Color(0xFF00E676)
            else -> Color(0xFF64B5F6)
        }
        withStyle(SpanStyle(color = valColor, fontWeight = FontWeight.SemiBold)) {
            append(v)
        }
    }
}

private fun buildColorCodedLabeledValue(label: String, value: String, valueColor: Color): AnnotatedString =
    buildAnnotatedString {
        withStyle(SpanStyle(color = Color(0xFF90A4AE), fontWeight = FontWeight.Medium)) {
            append("$label: ")
        }
        withStyle(SpanStyle(color = valueColor, fontWeight = FontWeight.SemiBold)) {
            append(value)
        }
    }

private fun constellationColor(label: String): Color = when (label) {
    "GPS" -> Color(0xFF00E676)
    "GAL" -> Color(0xFF00E5FF)
    "GLO" -> Color(0xFFFFCA28)
    "BDS" -> Color(0xFFEA80FC)
    "NavIC" -> Color(0xFFFF9100)
    "QZSS" -> Color(0xFF64B5F6)
    "SBAS" -> Color(0xFFB0BEC5)
    else -> Color(0xFF90A4AE)
}

enum class GnssQuickFilter {
    ALL,
    FIX,
    STRONG_32,
    LOST
}

@Composable
fun GnssConstellationFilterBar(
    snapshot: GnssRadarSnapshot,
    constellations: List<String>,
    selectedConstellation: String?,
    onSelectConstellation: (String?) -> Unit,
    quickFilter: GnssQuickFilter,
    onSelectQuickFilter: (GnssQuickFilter) -> Unit,
    modifier: Modifier = Modifier
) {
    val allLabels = remember(constellations, snapshot.constellationCounts.keys) {
        (constellations + snapshot.constellationCounts.keys).distinct()
    }

    if (snapshot.constellationCounts.isNotEmpty() || selectedConstellation != null || quickFilter != GnssQuickFilter.ALL) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = selectedConstellation == null && quickFilter == GnssQuickFilter.ALL,
                onClick = {
                    onSelectConstellation(null)
                    onSelectQuickFilter(GnssQuickFilter.ALL)
                },
                label = { Text("ALL (${snapshot.satellites.size})") }
            )

            FilterChip(
                selected = quickFilter == GnssQuickFilter.FIX,
                onClick = {
                    onSelectQuickFilter(
                        if (quickFilter == GnssQuickFilter.FIX) GnssQuickFilter.ALL else GnssQuickFilter.FIX
                    )
                },
                label = { Text("FIX:${snapshot.usedInFixCount}") }
            )

            FilterChip(
                selected = quickFilter == GnssQuickFilter.STRONG_32,
                onClick = {
                    onSelectQuickFilter(
                        if (quickFilter == GnssQuickFilter.STRONG_32) GnssQuickFilter.ALL else GnssQuickFilter.STRONG_32
                    )
                },
                label = { Text("≥32:${snapshot.strongLockCount}") }
            )

            if (snapshot.lostSatellites.isNotEmpty() || quickFilter == GnssQuickFilter.LOST) {
                FilterChip(
                    selected = quickFilter == GnssQuickFilter.LOST,
                    onClick = {
                        onSelectQuickFilter(
                            if (quickFilter == GnssQuickFilter.LOST) GnssQuickFilter.ALL else GnssQuickFilter.LOST
                        )
                    },
                    label = { Text("LOST:${snapshot.lostSatellites.size}") }
                )
            }

            allLabels.forEach { label ->
                key(label) {
                    val cnt = snapshot.constellationCounts[label] ?: 0
                    val color = constellationColor(label)
                    FilterChip(
                        selected = selectedConstellation == label,
                        onClick = {
                            onSelectConstellation(if (selectedConstellation == label) null else label)
                        },
                        label = { Text("$label:$cnt") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = color.copy(alpha = 0.22f),
                            selectedLabelColor = color
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun OfflineGnssRadarCard(
    snapshot: GnssRadarSnapshot,
    copied: Boolean,
    copiedKeys: MutableMap<String, Boolean>,
    selectedConstellation: String?,
    onSelectConstellation: (String?) -> Unit,
    quickFilter: GnssQuickFilter,
    onSelectQuickFilter: (GnssQuickFilter) -> Unit,
    onToggleListen: () -> Unit,
    onResetAlerts: () -> Unit,
    onCopy: () -> Unit
) {
    val context = LocalContext.current
    val constellations = remember(snapshot.constellationCounts, selectedConstellation) {
        val knownOrder = listOf("GPS", "GAL", "GLO", "BDS", "NavIC", "QZSS", "SBAS")
        val extras = snapshot.constellationCounts.keys.filterNot { it in knownOrder }.sorted()
        (knownOrder + extras).filter {
            (snapshot.constellationCounts[it] ?: 0) > 0 || it == selectedConstellation
        }
    }
    val filteredSatellites = remember(snapshot.satellites, selectedConstellation, quickFilter) {
        snapshot.satellites.filter { sv ->
            val matchesConstellation = selectedConstellation == null || sv.constellationLabel == selectedConstellation
            val matchesQuick = when (quickFilter) {
                GnssQuickFilter.ALL -> true
                GnssQuickFilter.LOST -> false
                GnssQuickFilter.FIX -> sv.usedInFix
                GnssQuickFilter.STRONG_32 -> sv.cn0DbHz >= 32f
            }
            matchesConstellation && matchesQuick
        }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, Color(0xFF00E5FF).copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Outlined.Radar, contentDescription = null, tint = Color(0xFF00E5FF))
                    Column {
                        Text("Offline GNSS Sky Radar", style = MaterialTheme.typography.titleMedium, color = Color(0xFF00E5FF))
                        val uniqueFiltered = filteredSatellites.distinctBy { it.constellation to it.svid }.size
                        Text(
                            "SVs: $uniqueFiltered uniq (${filteredSatellites.size} sig) • Fix: ${filteredSatellites.count { it.usedInFix }} • ≥32 dB-Hz: ${filteredSatellites.count { it.cn0DbHz >= 32f }}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.alpha(if (filteredSatellites.isNotEmpty()) 1f else 0.35f)) {
                        CopyStatusIcon(
                            copied = copied,
                            desc = "Copy GNSS Radar",
                            onClick = { if (filteredSatellites.isNotEmpty()) onCopy() }
                        )
                    }
                    OutlinedButton(onClick = onResetAlerts) { Text("Reset Alerts") }
                    Button(onClick = onToggleListen) { Text(if (snapshot.active) "Stop" else "Listen") }
                }
            }

            if (snapshot.permissionMissing) {
                Text(
                    "ACCESS_FINE_LOCATION is required for offline GNSS sky-radar callbacks.",
                    color = Color(0xFFFF5252),
                    style = MaterialTheme.typography.bodySmall
                )
            }

            GnssConstellationFilterBar(
                snapshot = snapshot,
                constellations = constellations,
                selectedConstellation = selectedConstellation,
                onSelectConstellation = onSelectConstellation,
                quickFilter = quickFilter,
                onSelectQuickFilter = onSelectQuickFilter
            )

            var zoom by rememberSaveable { mutableFloatStateOf(1f) }
            var panOffset by remember { mutableStateOf(Offset.Zero) }
            var globeMode by rememberSaveable { mutableStateOf(false) }
            var touchedSv by remember { mutableStateOf<GnssSatelliteBlip?>(null) }
            var lastCanvasSize by remember { mutableStateOf(Offset.Zero) }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = globeMode,
                    onClick = { globeMode = !globeMode },
                    label = { Text(if (globeMode) "Globe (Approx)" else "Sky Polar") }
                )
                OutlinedButton(onClick = { zoom = (zoom - 0.5f).coerceIn(1f, 3.5f) }) { Text("-") }
                Text("${"%.1f".format(zoom)}x", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelMedium)
                OutlinedButton(onClick = { zoom = (zoom + 0.5f).coerceIn(1f, 3.5f) }) { Text("+") }
                if (zoom > 1f || panOffset != Offset.Zero) {
                    TextButton(onClick = { zoom = 1f; panOffset = Offset.Zero }) { Text("Reset") }
                }
            }

            snapshot.hardwareInfo?.let { hw ->
                val yearPart = if (hw.yearOfHardware > 0) " (${hw.yearOfHardware})" else ""
                if (!hw.modelName.isNullOrBlank() || hw.yearOfHardware > 0) {
                    Text(
                        "Chipset: ${hw.modelName ?: "GNSS"}$yearPart",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = Color(0xFF90A4AE)
                    )
                }
            }

            snapshot.lastFix?.let { fix ->
                val altText = fix.mslAltitudeMeters?.let { "MSL ${"%.1f".format(it)}m" }
                    ?: fix.altitudeMeters?.let { "HAE ${"%.1f".format(it)}m" }
                    ?: "alt —"
                val vAcc = fix.verticalAccuracyM?.let { "±${"%.1f".format(it)}m" } ?: "—"
                val hAcc = fix.horizontalAccuracyM?.let { "±${"%.1f".format(it)}m" } ?: "—"
                val spdAcc = fix.speedAccuracyMps?.let { "±${"%.1f".format(it)}m/s" } ?: ""
                Text(
                    "Fix (${fix.provider}): ${"%.5f".format(fix.latitude)}, ${"%.5f".format(fix.longitude)} • $altText • H:$hAcc V:$vAcc $spdAcc",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = Color(0xFF64B5F6)
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF081018))
                    .border(1.dp, Color(0xFF1E3A52), RoundedCornerShape(12.dp))
                    .pointerInput(zoom) {
                        detectDragGestures { change, dragAmount ->
                            if (zoom > 1f) {
                                change.consume()
                                panOffset += dragAmount
                            }
                        }
                    }
                    .pointerInput(filteredSatellites, zoom, panOffset, globeMode) {
                        awaitPointerEventScope {
                            while (true) {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val hitRadiusPx = 24.dp.toPx()

                                fun hitTest(pos: Offset): GnssSatelliteBlip? {
                                    val w = lastCanvasSize.x
                                    val h = lastCanvasSize.y
                                    if (w <= 0f || h <= 0f) return null
                                    val center = Offset(w / 2f + panOffset.x, h / 2f + panOffset.y)
                                    val radius = (min(w, h) / 2f - 12.dp.toPx()) * zoom
                                    return filteredSatellites.minByOrNull { sv ->
                                        val elClamped = sv.elevationDeg.coerceIn(0f, 90f)
                                        val r = ((90f - elClamped) / 90f) * radius
                                        val rad = Math.toRadians((sv.azimuthDeg - 90f).toDouble())
                                        val pt = Offset(center.x + (r * cos(rad)).toFloat(), center.y + (r * sin(rad)).toFloat())
                                        hypot(pt.x - pos.x, pt.y - pos.y)
                                    }?.takeIf { sv ->
                                        val elClamped = sv.elevationDeg.coerceIn(0f, 90f)
                                        val r = ((90f - elClamped) / 90f) * radius
                                        val rad = Math.toRadians((sv.azimuthDeg - 90f).toDouble())
                                        val pt = Offset(center.x + (r * cos(rad)).toFloat(), center.y + (r * sin(rad)).toFloat())
                                        hypot(pt.x - pos.x, pt.y - pos.y) <= hitRadiusPx
                                    }
                                }

                                touchedSv = hitTest(down.position)
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val current = event.changes.firstOrNull { it.id == down.id }
                                    if (current == null || !current.pressed) {
                                        touchedSv = null
                                        break
                                    }
                                    touchedSv = hitTest(current.position)
                                }
                            }
                        }
                    }
                    .padding(8.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    lastCanvasSize = Offset(size.width, size.height)
                    val center = Offset(size.width / 2f + panOffset.x, size.height / 2f + panOffset.y)
                    val radius = (min(size.width, size.height) / 2f - 12.dp.toPx()) * zoom
                    val ringColor = Color(0xFF234763)

                    listOf(0.33f, 0.66f, 1.0f).forEach { frac ->
                        drawCircle(ringColor, radius * frac, center, style = Stroke(width = 1.dp.toPx()))
                    }
                    drawLine(ringColor, Offset(center.x - radius, center.y), Offset(center.x + radius, center.y), 1.dp.toPx())
                    drawLine(ringColor, Offset(center.x, center.y - radius), Offset(center.x, center.y + radius), 1.dp.toPx())

                    // Subtle NE-SW and NW-SE azimuth guides
                    val diag = radius * 0.7071f
                    drawLine(
                        ringColor.copy(alpha = 0.55f),
                        Offset(center.x - diag, center.y - diag),
                        Offset(center.x + diag, center.y + diag),
                        0.8.dp.toPx()
                    )
                    drawLine(
                        ringColor.copy(alpha = 0.55f),
                        Offset(center.x + diag, center.y - diag),
                        Offset(center.x - diag, center.y + diag),
                        0.8.dp.toPx()
                    )
                    
                    if (globeMode) {
                        val fixLat = (snapshot.lastFix?.latitude ?: 28.4).coerceIn(-80.0, 80.0)
                        val fixLon = (snapshot.lastFix?.longitude ?: 77.3).coerceIn(-180.0, 180.0)
                        val latRad = Math.toRadians(fixLat)
                        val graticuleColor = Color(0xFF2E6F95).copy(alpha = 0.42f)

                        // Outer limb
                        drawCircle(graticuleColor, radius, center, style = Stroke(width = 1.2.dp.toPx()))

                        // Parallels shifted by latitude
                        listOf(-60.0, -30.0, 0.0, 30.0, 60.0).forEach { latDeg ->
                            val deltaLatRad = Math.toRadians(latDeg - fixLat)
                            val yOffset = (-sin(deltaLatRad) * radius).toFloat()
                            val latScale = cos(Math.toRadians(latDeg)).toFloat().coerceIn(0.2f, 1f)
                            if (kotlin.math.abs(yOffset) < radius) {
                                val chordW = sqrt((radius * radius - yOffset * yOffset).coerceAtLeast(0f)) * latScale
                                drawLine(
                                    color = graticuleColor,
                                    start = Offset(center.x - chordW, center.y + yOffset),
                                    end = Offset(center.x + chordW, center.y + yOffset),
                                    strokeWidth = 0.9.dp.toPx()
                                )
                            }
                        }

                        // Meridians rotated by longitude relative to fixLon
                        for (lonDeg in -150..180 step 30) {
                            val dLonRad = Math.toRadians((lonDeg - fixLon))
                            val xScale = (sin(dLonRad) * cos(latRad)).toFloat().coerceIn(-1f, 1f)
                            drawOval(
                                color = graticuleColor,
                                topLeft = Offset(
                                    center.x - radius * kotlin.math.abs(xScale).coerceAtLeast(0.08f),
                                    center.y - radius
                                ),
                                size = androidx.compose.ui.geometry.Size(
                                    radius * 2f * kotlin.math.abs(xScale).coerceAtLeast(0.08f),
                                    radius * 2f
                                ),
                                style = Stroke(width = 0.85.dp.toPx())
                            )
                        }
                    }

                    filteredSatellites.forEach { sv ->
                        val elClamped = sv.elevationDeg.coerceIn(0f, 90f)
                        val r = ((90f - elClamped) / 90f) * radius
                        val rad = Math.toRadians((sv.azimuthDeg - 90f).toDouble())
                        val pos = Offset(
                            x = center.x + (r * cos(rad)).toFloat(),
                            y = center.y + (r * sin(rad)).toFloat()
                        )
                        val baseColor = constellationColor(sv.constellationLabel)
                        val isSelected = touchedSv == sv

                        if (isSelected) {
                            drawCircle(Color.White.copy(alpha = 0.35f), 16.dp.toPx(), pos)
                        }
                        drawCircle(baseColor.copy(alpha = 0.25f), 11.dp.toPx(), pos)
                        drawCircle(baseColor, if (isSelected) 7.5.dp.toPx() else 5.5.dp.toPx(), pos)
                        if (sv.usedInFix) {
                            drawCircle(Color(0xFF00E676), 7.5.dp.toPx(), pos, style = Stroke(width = 1.8.dp.toPx()))
                        }
                    }
                }

                Text(
                    "N",
                    color = Color(0xFFCFD8DC),
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.align(Alignment.TopCenter).padding(2.dp)
                )
                Text(
                    "NE",
                    color = Color(0xFF78909C),
                    fontWeight = FontWeight.Medium,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.align(Alignment.TopEnd).padding(2.dp)
                )
                Text(
                    "E",
                    color = Color(0xFFCFD8DC),
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.align(Alignment.CenterEnd).padding(2.dp)
                )
                Text(
                    "SE",
                    color = Color(0xFF78909C),
                    fontWeight = FontWeight.Medium,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(2.dp)
                )
                Text(
                    "S",
                    color = Color(0xFFCFD8DC),
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(2.dp)
                )
                Text(
                    "SW",
                    color = Color(0xFF78909C),
                    fontWeight = FontWeight.Medium,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.align(Alignment.BottomStart).padding(2.dp)
                )
                Text(
                    "W",
                    color = Color(0xFFCFD8DC),
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.align(Alignment.CenterStart).padding(2.dp)
                )
                Text(
                    "NW",
                    color = Color(0xFF78909C),
                    fontWeight = FontWeight.Medium,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.align(Alignment.TopStart).padding(2.dp)
                )

                touchedSv?.let { sv ->
                    val band = GnssRadarTracker.gnssBandLabel(sv.constellation, sv.carrierFreqMhz)
                    val bb = sv.basebandCn0DbHz?.let { "${"%.1f".format(it)}dB" } ?: "—"
                    val snr = sv.snrDb?.let { "${"%.1f".format(it)}dB" } ?: "—"
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xE60B1722))
                            .border(1.dp, constellationColor(sv.constellationLabel), RoundedCornerShape(8.dp))
                            .padding(8.dp)
                    ) {
                        Text(
                            "${sv.constellationLabel}#${sv.svid} • az ${sv.azimuthDeg.toInt()}° el ${sv.elevationDeg.toInt()}°\n" +
                                "CN0 ${"%.1f".format(sv.cn0DbHz)} • BB $bb • SNR $snr • $band • fix=${sv.usedInFix}",
                            color = Color.White,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }

            snapshot.lastAlertSummary?.let { alert ->
                Text(
                    "Last Lock Alert: $alert",
                    color = Color(0xFF00E676),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace
                )
            }

            filteredSatellites.forEach { sv ->
                val color = constellationColor(sv.constellationLabel)
                val band = GnssRadarTracker.gnssBandLabel(sv.constellation, sv.carrierFreqMhz)
                val freqTag = sv.carrierFreqMhz?.let { "${"%.1f".format(it)}MHz" } ?: "0"
                val svKey = "sv_${sv.constellationLabel}_${sv.svid}_$freqTag"
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "${sv.constellationLabel}#${sv.svid}  az=${sv.azimuthDeg.toInt()}° el=${sv.elevationDeg.toInt()}°",
                            color = color,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelSmall
                        )
                        Text(
                            "DL:${sv.carrierFreqMhz?.let { "${"%.1f".format(it)}MHz ($band)" } ?: "—"} • UL:N/A • ${"%.1f".format(sv.cn0DbHz)}dB-Hz" + (if (sv.usedInFix) " • FIX" else ""),
                            color = if (sv.usedInFix) Color(0xFF00E676) else Color(0xFFCFD8DC),
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    CopyStatusIcon(
                        copied = copiedKeys[svKey] == true,
                        desc = "Copy ${sv.constellationLabel}#${sv.svid}",
                        onClick = {
                            if (copyWithToast(context, "${sv.constellationLabel}#${sv.svid}", formatSingleSatelliteTsv(sv))) {
                                copiedKeys[svKey] = true
                            }
                        }
                    )
                }
            }

            val filteredLost = remember(snapshot.lostSatellites, selectedConstellation) {
                selectedConstellation?.let { sel ->
                    snapshot.lostSatellites.filter { it.blip.constellationLabel == sel }
                } ?: snapshot.lostSatellites
            }

            if (filteredLost.isNotEmpty() && (quickFilter == GnssQuickFilter.ALL || quickFilter == GnssQuickFilter.LOST)) {
                HorizontalDivider()
                Text(
                    "Lost History (${filteredLost.size}) — returns to active on re-sight",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFF90A4AE)
                )
                filteredLost.forEach { entry ->
                    val sv = entry.blip
                    val lostKey = "lost_${sv.constellationLabel}_${sv.svid}_${entry.lastSeenMs}"
                    Row(
                        modifier = Modifier.fillMaxWidth().alpha(0.75f),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "${sv.constellationLabel}#${sv.svid} • last ${formatCardTimestamp(entry.lastSeenMs)} • az=${sv.azimuthDeg.toInt()}° el=${sv.elevationDeg.toInt()}°",
                                color = constellationColor(sv.constellationLabel),
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelSmall
                            )
                            Text(
                                "CN0:${"%.1f".format(sv.cn0DbHz)}dB-Hz • ${sv.carrierFreqMhz?.let { "${"%.1f".format(it)}MHz" } ?: "—"}",
                                color = Color(0xFF90A4AE),
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        CopyStatusIcon(
                            copied = copiedKeys[lostKey] == true,
                            desc = "Copy lost ${sv.constellationLabel}#${sv.svid}",
                            onClick = {
                                if (copyWithToast(context, "Lost ${sv.constellationLabel}#${sv.svid}", formatSingleSatelliteTsv(sv))) {
                                    copiedKeys[lostKey] = true
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

private fun formatSingleSatelliteTsv(sv: GnssSatelliteBlip): String {
    val rxMhz = sv.carrierFreqMhz?.let { "${"%.1f".format(it)}MHz" } ?: "—"
    val band = GnssRadarTracker.gnssBandLabel(sv.constellation, sv.carrierFreqMhz)
    val bbCn0 = sv.basebandCn0DbHz?.let { "${"%.1f".format(it)}dB-Hz" } ?: "—"
    return buildString {
        append("${sv.constellationLabel}#${sv.svid}\t")
        append("az=${sv.azimuthDeg.toInt()}°\t")
        append("el=${sv.elevationDeg.toInt()}°\t")
        append("cn0=${"%.1f".format(sv.cn0DbHz)}dB-Hz\t")
        append("bb_cn0=$bbCn0\t")
        append("dl_freq=$rxMhz ($band)\t")
        append("ul_freq=N/A(RX-only)\t")
        append("fix=${sv.usedInFix}\t")
        append("eph=${sv.hasEphemeris}\t")
        append("alm=${sv.hasAlmanac}")
    }
}

private fun formatGnssRadarTsv(
    snap: GnssRadarSnapshot,
    constellationFilter: String? = null
): String = buildString {
    val svs = constellationFilter?.let { sel ->
        snap.satellites.filter { it.constellationLabel == sel }
    } ?: snap.satellites
    val filterTag = constellationFilter ?: "ALL"
    appendLine(
        "GNSS-RADAR | ts=${snap.lastUpdateMs} | active=${snap.active} | filter=$filterTag | " +
            "SVs=${svs.size} | Fix=${svs.count { it.usedInFix }} | >=32dB=${svs.count { it.cn0DbHz >= 32f }}"
    )
    if (snap.constellationCounts.isNotEmpty()) {
        appendLine("CONSTELLATIONS\t" + snap.constellationCounts.entries.joinToString(",") { "${it.key}:${it.value}" })
    }
    snap.lastAlertSummary?.let { appendLine("LAST_ALERT\t$it") }
    svs.forEach { sv ->
        val freq = sv.carrierFreqMhz?.let { "${"%.1f".format(it)}MHz" } ?: "—"
        appendLine(
            "${sv.constellationLabel}#${sv.svid}\taz=${sv.azimuthDeg.toInt()}°\t" +
                "el=${sv.elevationDeg.toInt()}°\tcn0=${"%.1f".format(sv.cn0DbHz)}\tfreq=$freq\tfix=${sv.usedInFix}"
        )
    }
}

private fun formatCellTsv(log: BroadcastEventLog): String {
    val metaPart = if (log.meta.isEmpty()) "" else " | meta=" + log.meta.entries.joinToString(",") { "${it.key}=${it.value}" }
    return "CELL-CB | ts=${log.timestampMs} | ${log.channel.name} | ${log.action} | ${log.detail.ifBlank { log.channel.label }}$metaPart"
}

private fun formatCellJson(log: BroadcastEventLog): String {
    val metaJson = log.meta.entries.joinToString(prefix = "{", postfix = "}", separator = ",") { (k, v) ->
        "${escapeJson(k)}:${escapeJson(v)}"
    }
    return "{\"kind\":\"CELL_BROADCAST\",\"timestampMs\":${log.timestampMs},\"channel\":${escapeJson(log.channel.name)},\"action\":${escapeJson(log.action)},\"detail\":${escapeJson(log.detail)},\"meta\":$metaJson}"
}

private fun formatUnifiedTsv(item: UnifiedLabItem): String = when (item) {
    is UnifiedLabItem.Sr -> formatSrTsv(item.record)
    is UnifiedLabItem.Sms -> formatSmsTsv(item.item)
    is UnifiedLabItem.Special -> formatSpecialTsv(item.entry)
    is UnifiedLabItem.Mms -> formatMmsTsv(item.event)
    is UnifiedLabItem.Cell -> formatCellTsv(item.log)
}

private fun formatUnifiedJson(item: UnifiedLabItem): String = when (item) {
    is UnifiedLabItem.Sr -> formatSrJson(item.record)
    is UnifiedLabItem.Sms -> formatSmsJson(item.item)
    is UnifiedLabItem.Special -> formatSpecialJson(item.entry)
    is UnifiedLabItem.Mms -> formatMmsJson(item.event)
    is UnifiedLabItem.Cell -> formatCellJson(item.log)
}

@Composable
fun DeliveryLabScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val captured by DeliveryReportStore.reports.collectAsState()
    val smsDelivers by IncomingCaptureStore.smsDelivers.collectAsState()
        val specialHistory by SpecialSmsLabStore.records.collectAsState()
    val mmsEvents by IncomingCaptureStore.mmsEvents.collectAsState()
    val broadcastLogs by BroadcastLogStore.events.collectAsState()
    val radarSnapshot by GnssRadarTracker.snapshot.collectAsState()

    val selected = remember { mutableStateMapOf<String, Boolean>() }
    val expandedCards = remember { mutableStateMapOf<String, Boolean>() }
    val copiedKeys = remember { mutableStateMapOf<String, Boolean>() }
    val expandedSmscRows = remember { mutableStateMapOf<String, Boolean>() }
    var activeInfo by remember { mutableStateOf<PduFieldSpec?>(null) }
    var protocol by rememberSaveable { mutableStateOf(LabFeedProtocol.ALL) }
    var filter by rememberSaveable { mutableStateOf(LabFilter.ALL) }
    var muteTowerHandovers by rememberSaveable { mutableStateOf(false) }
    var exportFormat by rememberSaveable { mutableStateOf(ExportFormat.TSV) }
    var showHexInjector by rememberSaveable { mutableStateOf(false) }
    var hexInput by rememberSaveable { mutableStateOf("") }
    var hexDest by rememberSaveable { mutableStateOf("+91") }

    LaunchedEffect(context) {
        BroadcastLogStore.init(context)
    }

    /*DisposableEffect(Unit) {
        onDispose {
            GnssRadarTracker.stop()
        }
    }*/

    LaunchedEffect(protocol, filter) {
        selected.clear()
    }

    val activeCopyKey = copiedKeys.entries.firstOrNull { it.value }?.key
    LaunchedEffect(activeCopyKey) {
        if (activeCopyKey != null) {
            delay(1800)
            copiedKeys[activeCopyKey] = false
        }
    }

    fun triggerCopy(key: String, label: String, text: String) {
        if (copyWithToast(context, label, text)) copiedKeys[key] = true
    }

    val unifiedItems = remember(captured, smsDelivers, specialHistory, mmsEvents, broadcastLogs, protocol, filter, muteTowerHandovers) {
        val merged = buildList {
            captured.forEach { add(UnifiedLabItem.Sr(it)) }
            smsDelivers.forEach { add(UnifiedLabItem.Sms(it)) }
            specialHistory.forEach { add(UnifiedLabItem.Special(it)) }
            mmsEvents.forEach { add(UnifiedLabItem.Mms(it)) }
            broadcastLogs.forEachIndexed { idx, log -> add(UnifiedLabItem.Cell(log, idx)) }
        }
        merged
            .filter { item ->
                val protocolOk = protocol == LabFeedProtocol.ALL || item.protocol == protocol
                val muteOk = !(muteTowerHandovers &&
                    item is UnifiedLabItem.Cell &&
                    item.log.channel == BroadcastChannel.CELL_TOWER_CHANGES)
                val filterOk = when (filter) {
                    LabFilter.ALL -> true
                    LabFilter.DECODED -> item.isDecoded
                    LabFilter.PENDING -> !item.isDecoded
                }
                protocolOk && muteOk && filterOk
            }
            .sortedByDescending { it.timestampMs }
    }

    activeInfo?.let { spec ->
        val tint = spec.color.toComposeColor()
        AlertDialog(
            onDismissRequest = { activeInfo = null },
            title = { Text("${spec.key} — ${spec.title}", color = tint) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusPill(text = spec.hexSlice, color = tint)
                    Text(spec.description)
                    Text(spec.specRef, style = MaterialTheme.typography.labelSmall)
                }
            },
            confirmButton = { TextButton(onClick = { activeInfo = null }) { Text("Close") } }
        )
    }

    if (showHexInjector) {
        AlertDialog(
            onDismissRequest = { showHexInjector = false },
            title = { Text("Decode / Inject Raw PDU Hex") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = hexDest,
                        onValueChange = { hexDest = it },
                        label = { Text("Destination / Origin") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = hexInput,
                        onValueChange = { hexInput = it },
                        label = { Text("Raw PDU Hex") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val clean = hexInput.replace(Regex("[^0-9A-Fa-f]"), "").uppercase()
                    if (clean.length < 4) {
                        Toast.makeText(context, "Enter valid PDU hex", Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    when (protocol) {
                        LabFeedProtocol.ALL,
                        LabFeedProtocol.STATUS_REPORT -> DeliveryReportStore.recordDeliveryPdu(hexDest, "Manual PDU", clean)
                        LabFeedProtocol.SMS_DELIVER -> IncomingCaptureStore.recordSmsDeliver(hexDest, "Manual PDU", -1, clean)
                        LabFeedProtocol.SPECIAL_SMS -> DeliveryReportStore.recordDeliveryPdu(hexDest, "Manual Special PDU", clean)
                        LabFeedProtocol.MMS -> IncomingCaptureStore.recordMmsEvent("manual-wap", "", hexDest, "", clean.length / 2, -1, clean)
                        LabFeedProtocol.CELL_BROADCAST -> BroadcastLogStore.record(
                            BroadcastChannel.CELL_TOWER_CHANGES,
                            "MANUAL_HEX",
                            clean
                        )
                    }
                    hexInput = ""
                    showHexInjector = false
                }) { Text("Decode & Add") }
            },
            dismissButton = { TextButton(onClick = { showHexInjector = false }) { Text("Cancel") } }
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("Delivery Report Lab", style = MaterialTheme.typography.headlineSmall)
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = Color(0xFFB0BEC5))) {
                            append("ALL: ${captured.size + smsDelivers.size + specialHistory.size + mmsEvents.size + broadcastLogs.size} • ")
                        }
                        withStyle(SpanStyle(color = Color(0xFF00E676))) { append("SR: ${captured.size} • ") }
                        withStyle(SpanStyle(color = Color(0xFF00E5FF))) { append("SMS: ${smsDelivers.size} • ") }
                        withStyle(SpanStyle(color = Color(0xFFFFCA28))) { append("SPEC: ${specialHistory.size} • ") }
                        withStyle(SpanStyle(color = Color(0xFFEA80FC))) { append("MMS: ${mmsEvents.size} • ") }
                        withStyle(SpanStyle(color = Color(0xFF64B5F6))) { append("CB: ${broadcastLogs.size}") }
                    },
                    style = MaterialTheme.typography.labelSmall
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { showHexInjector = true }) { Text("Hex") }
                IconButton(onClick = {
                    when (protocol) {
                        LabFeedProtocol.ALL -> {
                            DeliveryReportStore.clearAll()
                            IncomingCaptureStore.clearSmsDelivers()
                            SpecialSmsLabStore.clear()
                            IncomingCaptureStore.clearMmsEvents()
                            BroadcastLogStore.clear()
                        }
                        LabFeedProtocol.STATUS_REPORT -> DeliveryReportStore.clearAll()
                        LabFeedProtocol.SMS_DELIVER -> IncomingCaptureStore.clearSmsDelivers()
                        LabFeedProtocol.SPECIAL_SMS -> SpecialSmsLabStore.clear()
                        LabFeedProtocol.MMS -> IncomingCaptureStore.clearMmsEvents()
                        LabFeedProtocol.CELL_BROADCAST -> BroadcastLogStore.clear()
                    }
                    selected.clear()
                    Toast.makeText(context, "Cleared ${protocol.label}", Toast.LENGTH_SHORT).show()
                }) {
                    Icon(Icons.Outlined.DeleteSweep, contentDescription = "Clear feed")
                }
                Button(
                    enabled = unifiedItems.isNotEmpty(),
                    onClick = {
                        val chosen = unifiedItems.filter { selected[it.stableKey] == true }
                        val target = if (chosen.isNotEmpty()) chosen else unifiedItems
                        val exportText = when (exportFormat) {
                            ExportFormat.TSV -> target.joinToString("\n\n", transform = ::formatUnifiedTsv)
                            ExportFormat.JSON -> target.joinToString(prefix = "[\n", postfix = "\n]", separator = ",\n", transform = ::formatUnifiedJson)
                        }
                        triggerCopy("export_${protocol.name}", "${protocol.label} (${exportFormat.name})", exportText)
                    }
                ) {
                    Text("Export ${exportFormat.name}")
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LabFeedProtocol.entries.forEach { item ->
                FilterChip(
                    selected = protocol == item,
                    onClick = { protocol = item },
                    label = { Text(item.label) }
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LabFilter.entries.forEach { option ->
                FilterChip(
                    selected = filter == option,
                    onClick = { filter = option },
                    label = { Text(option.name) }
                )
            }
            ExportFormat.entries.forEach { fmt ->
                FilterChip(
                    selected = exportFormat == fmt,
                    onClick = { exportFormat = fmt },
                    label = { Text(fmt.name) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Color(0xFF00E5FF).copy(alpha = 0.2f)
                    )
                )
            }
            FilterChip(
                selected = muteTowerHandovers,
                onClick = { muteTowerHandovers = !muteTowerHandovers },
                label = { Text(if (muteTowerHandovers) "Handovers Muted" else "Mute Handovers") }
            )
            OutlinedButton(
                onClick = {
                    val allSelected = unifiedItems.isNotEmpty() && unifiedItems.all { selected[it.stableKey] == true }
                    unifiedItems.forEach { selected[it.stableKey] = !allSelected }
                }
            ) { Text("Toggle All") }
            OutlinedButton(
                onClick = {
                    val anyExpanded = unifiedItems.any { expandedCards[it.stableKey] == true }
                    unifiedItems.forEach { expandedCards[it.stableKey] = !anyExpanded }
                }
            ) { Text("Expand/Collapse") }
        }

        if (unifiedItems.isEmpty()) {
            Text(
                "No captures match the current filter. Send an SMS with delivery report enabled or tap Hex to inject a raw PDU.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        unifiedItems.forEach { item ->
            val cardKey = item.stableKey
            val expanded = expandedCards[cardKey] ?: false

            when (item) {
                is UnifiedLabItem.Sr -> {
                    val entry = item.record
                    val rawHex = entry.rawPduHex
                    val badgeColor = statusBadgeColor(entry.statusCode)
                    val telemetry = remember(entry.messageBody) { analyzeTextTelemetry(entry.messageBody) }
                    val decodedSr = remember(rawHex) {
                        rawHex?.takeIf { it.isNotBlank() }?.let { StatusReportDecoder.decodeHex(it) }
                    }

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, badgeColor.copy(alpha = 0.55f), RoundedCornerShape(12.dp)),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                    Checkbox(checked = selected[cardKey] == true, onCheckedChange = { selected[cardKey] = it })
                                    Column(modifier = Modifier.clickable { expandedCards[cardKey] = !expanded }) {
                                        Text(
                                            decodedSr?.let { "${it.statusLabel} • MsgRef ${it.messageRef}" } ?: "To: ${entry.destination}",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = badgeColor
                                        )
                                        Text(
                                            buildAnnotatedString {
                                                withStyle(SpanStyle(color = Color(0xFF00E676), fontWeight = FontWeight.SemiBold)) { append("SR") }
                                                withStyle(SpanStyle(color = Color(0xFF78909C))) { append(" • To: ") }
                                                withStyle(SpanStyle(color = Color(0xFFFFCA28), fontWeight = FontWeight.SemiBold)) { append(entry.destination) }
                                                withStyle(SpanStyle(color = Color(0xFF78909C))) { append(" • ") }
                                                withStyle(SpanStyle(color = Color(0xFF00E5FF))) { append("${telemetry.encodingHint} ${telemetry.charCount}ch/${telemetry.segmentEstimate}seg") }
                                            },
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                        if (entry.messageBody.isNotBlank()) {
                                            Text(
                                                buildColorCodedLabeledValue("Sent", entry.messageBody, Color(0xFFEA80FC)),
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        }
                                    }
                                }
                                CardTimestamp(entry.timestampMs)
                                StatusPill(entry.statusBadge, badgeColor)
                                CopyStatusIcon(
                                    copied = copiedKeys["$cardKey:table"] == true,
                                    desc = "Copy SR",
                                    onClick = { triggerCopy("$cardKey:table", "Status Report", formatSrTsv(entry)) }
                                )
                                IconButton(onClick = { DeliveryReportStore.delete(entry.id) }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Outlined.Delete, contentDescription = "Delete SR", modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = { expandedCards[cardKey] = !expanded }, modifier = Modifier.size(32.dp)) {
                                    Icon(
                                        imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                        contentDescription = if (expanded) "Collapse" else "Expand"
                                    )
                                }
                            }

                            AnimatedVisibility(visible = expanded) {
                                val decoded = decodedSr
                                if (decoded == null) {
                                    val fallbackText = if (entry.statusCode != null) {
                                        "Callback received (${entry.statusBadge}) • No raw PDU bytes attached by carrier/OS"
                                    } else {
                                        "Sent • Awaiting SMS-STATUS-REPORT PDU"
                                    }
                                    Text(
                                        fallbackText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (entry.statusCode != null) Color(0xFF00E676) else Color(0xFFFFCA28)
                                    )
                                } else {
                                    val sentHex = remember(entry.messageBody) { textToPduHex(entry.messageBody) }
                                    val rows = remember(decoded, entry.messageBody, sentHex) {
                                        buildList {
                                            if (entry.messageBody.isNotBlank()) {
                                                add(
                                                    PduRowData(
                                                        field = "SENT_TEXT",
                                                        pduSlice = "UTF8:${sentHex.length / 2}B",
                                                        decodedValue = entry.messageBody,
                                                        colorTag = PduSectionColor.MAGENTA,
                                                        spec = PduFieldSpec(
                                                            key = "SENT_TEXT",
                                                            title = "Submitted Payload Text",
                                                            hexSlice = "UTF-8 (${telemetry.byteCountUtf8} bytes)",
                                                            sampleValue = entry.messageBody.take(32),
                                                            description = "Full text recorded at send time.",
                                                            specRef = "App Capture / 3GPP TS 23.040",
                                                            color = PduSectionColor.MAGENTA
                                                        )
                                                    )
                                                )
                                            }
                                            decoded.sections.forEach { sec ->
                                                val slice = decoded.rawSlices[sec.label] ?: PduFieldCatalog.sliceFor(sec.label, decoded.rawHex)
                                                add(PduRowData(sec.label, slice, sec.value, sec.color, PduFieldCatalog.specFor(sec.label, decoded.rawHex)))
                                            }
                                        }
                                    }
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        PduBreakoutRows(cardKey, rows, expandedSmscRows, copiedKeys, ::triggerCopy) { activeInfo = it }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                buildColorCodedHex(decoded.rawHex, decoded.sections, decoded.rawSlices),
                                                fontFamily = FontFamily.Monospace,
                                                style = MaterialTheme.typography.labelSmall,
                                                modifier = Modifier.weight(1f).clickable { triggerCopy("$cardKey:hex", "RAW PDU", decoded.rawHex) }
                                            )
                                            CopyStatusIcon(
                                                copied = copiedKeys["$cardKey:hex"] == true,
                                                desc = "Copy RAW PDU",
                                                onClick = { triggerCopy("$cardKey:hex", "RAW PDU", decoded.rawHex) }
                                            )
                                        }
                                        Text(
                                            buildColorCodedLabeledValue("Timestamp", entry.timestampMs.toString(), Color(0xFF90A4AE)),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                is UnifiedLabItem.Special -> {
                    val entry = item.entry
                    val accent = when {
                        entry.callbackStatus.startsWith("DELIVERED") -> Color(0xFF00E676)
                        entry.callbackStatus.contains("ERR") || entry.callbackStatus == "FAILED" || entry.callbackStatus == "PERM_DENIED" -> Color(0xFFFF5252)
                        else -> Color(0xFFFFCA28)
                    }
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(12.dp)),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                    Checkbox(checked = selected[cardKey] == true, onCheckedChange = { selected[cardKey] = it })
                                    Column(modifier = Modifier.clickable { expandedCards[cardKey] = !expanded }) {
                                        Text(
                                            "${entry.typeLabel} • ${entry.destination.ifBlank { "LOCAL" }}",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = accent
                                        )
                                        Text(
                                            entry.summary,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                CardTimestamp(entry.timestampMs)
                                StatusPill(entry.callbackStatus, accent)
                                CopyStatusIcon(
                                    copied = copiedKeys["$cardKey:copy"] == true,
                                    desc = "Copy Special SMS",
                                    onClick = { triggerCopy("$cardKey:copy", "Special SMS", formatSpecialTsv(entry)) }
                                )
                                IconButton(onClick = { expandedCards[cardKey] = !expanded }, modifier = Modifier.size(32.dp)) {
                                    Icon(
                                        imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                        contentDescription = if (expanded) "Collapse" else "Expand"
                                    )
                                }
                            }
                            AnimatedVisibility(visible = expanded) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        buildColorCodedLabeledValue("ReqID", entry.id.toString(), Color(0xFF64B5F6)),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    Text(
                                        buildColorCodedLabeledValue("Preview", entry.pduPreviewHex, Color(0xFF00E5FF)),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    if (entry.payloadHex.isNotBlank()) {
                                        Text(
                                            buildColorCodedLabeledValue("Payload", entry.payloadHex, Color(0xFFEA80FC)),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                    entry.deliveryPduHex?.takeIf { it.isNotBlank() }?.let { delivHex ->
                                        Text(
                                            buildColorCodedLabeledValue("DeliveryPDU", delivHex, Color(0xFF00E676)),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                    if (entry.warnings.isNotEmpty()) {
                                        Text(
                                            entry.warnings.joinToString(" • "),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0xFFFFB300)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                is UnifiedLabItem.Sms -> {
                    val entry = item.item
                    val telemetry = remember(entry.body) { analyzeTextTelemetry(entry.body) }
                    val decodedSms = remember(entry.rawPduHex) { SmsDeliverDecoder.decodeHex(entry.rawPduHex) }
                    val smsRows = remember(decodedSms, entry.body, telemetry) {
                        buildList {
                            if (entry.body.isNotBlank()) {
                                val udSlice = decodedSms.slices["TP-UDL/UD"]
                                    ?: decodedSms.slices.entries.firstOrNull { it.key.startsWith("TP-UD") }?.value
                                    ?: decodedSms.rawHex.takeLast(32).ifBlank { "—" }
                                val bodyFragment = if (udSlice.length > 24) {
                                    "${udSlice.take(12)}…${udSlice.takeLast(12)}"
                                } else {
                                    udSlice
                                }
                                add(
                                    PduRowData(
                                        field = "BODY",
                                        pduSlice = "TEXT:${entry.body.length}ch • $bodyFragment",
                                        decodedValue = entry.body,
                                        colorTag = PduSectionColor.MAGENTA,
                                        spec = PduFieldSpec(
                                            key = "BODY",
                                            title = "Decoded Message Body",
                                            hexSlice = "${telemetry.encodingHint} (${telemetry.charCount} chars) • $udSlice",
                                            sampleValue = entry.body.take(32),
                                            description = "Captured SMS-DELIVER payload text with packed TP-UD fragment.",
                                            specRef = "3GPP TS 23.040",
                                            color = PduSectionColor.MAGENTA
                                        )
                                    )
                                )
                            }
                            decodedSms.sections.forEach { sec ->
                                val slice = decodedSms.slices[sec.label].orEmpty().ifBlank { "—" }
                                val catalogSpec = PduFieldCatalog.incomingSmsDeliverSpecs.firstOrNull { it.key == sec.label }
                                    ?: PduFieldCatalog.specFor(sec.label, decodedSms.rawHex)
                                add(PduRowData(sec.label, slice, sec.value, sec.color, catalogSpec))
                            }
                        }
                    }

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, Color(0xFF00E5FF).copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                    Checkbox(checked = selected[cardKey] == true, onCheckedChange = { selected[cardKey] = it })
                                    Column(modifier = Modifier.clickable { expandedCards[cardKey] = !expanded }) {
                                        Text(
                                            buildAnnotatedString {
                                                withStyle(SpanStyle(color = Color(0xFF90A4AE))) { append("From: ") }
                                                withStyle(SpanStyle(color = Color(0xFFFFCA28), fontWeight = FontWeight.SemiBold)) { append(entry.originator) }
                                                withStyle(SpanStyle(color = Color(0xFF78909C))) { append(" • ") }
                                                withStyle(SpanStyle(color = Color(0xFF40C4FF), fontWeight = FontWeight.SemiBold)) { append("SIM ${entry.subscriptionId}") }
                                            },
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                        Text(
                                            buildAnnotatedString {
                                                withStyle(SpanStyle(color = Color(0xFF00E5FF), fontWeight = FontWeight.SemiBold)) { append("SMS-DELIVER") }
                                                withStyle(SpanStyle(color = Color(0xFF78909C))) { append(" • ") }
                                                withStyle(SpanStyle(color = Color(0xFF00E676))) { append("${entry.rawPduHex.length / 2} B") }
                                                withStyle(SpanStyle(color = Color(0xFF78909C))) { append(" • ") }
                                                withStyle(SpanStyle(color = Color(0xFFEA80FC))) { append("${telemetry.encodingHint} ${telemetry.charCount}ch/${telemetry.segmentEstimate}seg") }
                                            },
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                                CardTimestamp(entry.timestampMs)
                                StatusPill("SMS-DELIVER", Color(0xFF00E5FF))
                                CopyStatusIcon(
                                    copied = copiedKeys["$cardKey:copy"] == true,
                                    desc = "Copy SMS-DELIVER",
                                    onClick = { triggerCopy("$cardKey:copy", "SMS-DELIVER", formatSmsTsv(entry)) }
                                )
                                IconButton(onClick = { IncomingCaptureStore.deleteSmsDeliver(entry.id) }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Outlined.Delete, contentDescription = "Delete SMS", modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = { expandedCards[cardKey] = !expanded }, modifier = Modifier.size(32.dp)) {
                                    Icon(
                                        imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                        contentDescription = if (expanded) "Collapse" else "Expand"
                                    )
                                }
                            }
                            AnimatedVisibility(visible = expanded) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    PduBreakoutRows(cardKey, smsRows, expandedSmscRows, copiedKeys, ::triggerCopy) { activeInfo = it }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            buildColorCodedHex(decodedSms.rawHex, decodedSms.sections, decodedSms.slices),
                                            fontFamily = FontFamily.Monospace,
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.weight(1f).clickable { triggerCopy("$cardKey:hex", "SMS-DELIVER PDU", entry.rawPduHex) }
                                        )
                                        CopyStatusIcon(
                                            copied = copiedKeys["$cardKey:hex"] == true,
                                            desc = "Copy RAW PDU",
                                            onClick = { triggerCopy("$cardKey:hex", "SMS-DELIVER PDU", entry.rawPduHex) }
                                        )
                                    }
                                    Text(
                                        buildColorCodedLabeledValue("Timestamp", entry.timestampMs.toString(), Color(0xFF90A4AE)),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                        }
                    }
                }

                is UnifiedLabItem.Mms -> {
                    val ev = item.event
                    val decodedMms = remember(ev.rawHex) {
                        ev.rawHex.takeIf { it.isNotBlank() }?.let { MmsHeaderDecoder.decodeHex(it) }
                    }
                    val mmsRows = remember(ev, decodedMms) {
                        buildList {
                            if (decodedMms != null && decodedMms.sections.isNotEmpty()) {
                                decodedMms.sections.forEach { sec ->
                                    val slice = decodedMms.slices[sec.label].orEmpty().ifBlank { "—" }
                                    val spec = PduFieldCatalog.incomingMmsSpecs.firstOrNull { it.key == sec.label }
                                        ?: PduFieldSpec(
                                            key = sec.label,
                                            title = sec.label,
                                            hexSlice = slice,
                                            sampleValue = sec.value.take(32),
                                            description = "Decoded from raw MMS/WAP-WSP header bytes.",
                                            specRef = "OMA-WAP-209 / WSP",
                                            color = sec.color
                                        )
                                    add(PduRowData(sec.label, slice, sec.value, sec.color, spec))
                                }
                            } else {
                                val specs = PduFieldCatalog.incomingMmsSpecs
                                fun fallbackSpec(
                                    index: Int,
                                    key: String,
                                    title: String,
                                    slice: String,
                                    sample: String,
                                    color: PduSectionColor
                                ) = specs.getOrNull(index) ?: PduFieldSpec(
                                    key = key,
                                    title = title,
                                    hexSlice = slice,
                                    sampleValue = sample,
                                    description = "Fallback MMS header field.",
                                    specRef = "OMA-WAP-209 / WSP",
                                    color = color
                                )

                                add(PduRowData("X-Mms-Message-Type", "0x8C", ev.messageType, PduSectionColor.MAGENTA, fallbackSpec(0, "X-Mms-Message-Type", "MMS Message Type", "0x8C", ev.messageType, PduSectionColor.MAGENTA)))
                                add(PduRowData("X-Mms-Transaction-Id", "TEXT", ev.transactionId.ifBlank { "—" }, PduSectionColor.BLUE, fallbackSpec(1, "X-Mms-Transaction-Id", "Transaction ID", "TEXT", ev.transactionId.ifBlank { "—" }, PduSectionColor.BLUE)))
                                add(PduRowData("From", "ADDR", ev.from.ifBlank { "—" }, PduSectionColor.AMBER, fallbackSpec(3, "From", "Originator Address", "ADDR", ev.from.ifBlank { "—" }, PduSectionColor.AMBER)))
                                add(PduRowData("X-Mms-Message-Size", "${ev.sizeBytes}B", "${ev.sizeBytes} bytes", PduSectionColor.EMERALD, fallbackSpec(4, "X-Mms-Message-Size", "Message Size", "${ev.sizeBytes}B", "${ev.sizeBytes} bytes", PduSectionColor.EMERALD)))
                                if (ev.contentLocation.isNotBlank()) {
                                    add(PduRowData("X-Mms-Content-Location", "URI", ev.contentLocation, PduSectionColor.CRIMSON, fallbackSpec(5, "X-Mms-Content-Location", "Content Location", "URI", ev.contentLocation, PduSectionColor.CRIMSON)))
                                }
                            }
                        }
                    }

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, Color(0xFFEA80FC).copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                    Checkbox(checked = selected[cardKey] == true, onCheckedChange = { selected[cardKey] = it })
                                    Column(modifier = Modifier.clickable { expandedCards[cardKey] = !expanded }) {
                                        Text(
                                            buildAnnotatedString {
                                                withStyle(SpanStyle(color = Color(0xFFEA80FC), fontWeight = FontWeight.SemiBold)) { append(ev.messageType) }
                                                withStyle(SpanStyle(color = Color(0xFF78909C))) { append(" • ") }
                                                withStyle(SpanStyle(color = Color(0xFF00E676), fontWeight = FontWeight.SemiBold)) { append("${ev.sizeBytes} bytes") }
                                            },
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                        if (ev.transactionId.isNotBlank() || ev.from.isNotBlank()) {
                                            Text(
                                                buildAnnotatedString {
                                                    if (ev.from.isNotBlank()) {
                                                        withStyle(SpanStyle(color = Color(0xFF90A4AE))) { append("From: ") }
                                                        withStyle(SpanStyle(color = Color(0xFFFFCA28))) { append(ev.from) }
                                                    }
                                                    if (ev.from.isNotBlank() && ev.transactionId.isNotBlank()) {
                                                        withStyle(SpanStyle(color = Color(0xFF78909C))) { append(" • ") }
                                                    }
                                                    if (ev.transactionId.isNotBlank()) {
                                                        withStyle(SpanStyle(color = Color(0xFF90A4AE))) { append("TxID: ") }
                                                        withStyle(SpanStyle(color = Color(0xFF64B5F6))) { append(ev.transactionId) }
                                                    }
                                                },
                                                style = MaterialTheme.typography.labelSmall
                                            )
                                        }
                                    }
                                }
                                CardTimestamp(ev.timestampMs)
                                StatusPill("WAP-PUSH", Color(0xFF64B5F6))
                                CopyStatusIcon(
                                    copied = copiedKeys["$cardKey:copy"] == true,
                                    desc = "Copy MMS",
                                    onClick = { triggerCopy("$cardKey:copy", "MMS Event", formatMmsTsv(ev)) }
                                )
                                IconButton(onClick = { IncomingCaptureStore.deleteMmsEvent(ev.id) }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Outlined.Delete, contentDescription = "Delete MMS", modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = { expandedCards[cardKey] = !expanded }, modifier = Modifier.size(32.dp)) {
                                    Icon(
                                        imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                        contentDescription = if (expanded) "Collapse" else "Expand"
                                    )
                                }
                            }
                            AnimatedVisibility(visible = expanded) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    PduBreakoutRows(cardKey, mmsRows, expandedSmscRows, copiedKeys, ::triggerCopy) { activeInfo = it }
                                    if (decodedMms != null && decodedMms.rawHex.isNotBlank()) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                buildColorCodedHex(decodedMms.rawHex, decodedMms.sections, decodedMms.slices),
                                                fontFamily = FontFamily.Monospace,
                                                style = MaterialTheme.typography.labelSmall,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clickable { triggerCopy("$cardKey:hex", "MMS HEX", decodedMms.rawHex) }
                                            )
                                            CopyStatusIcon(
                                                copied = copiedKeys["$cardKey:hex"] == true,
                                                desc = "Copy MMS HEX",
                                                onClick = { triggerCopy("$cardKey:hex", "MMS HEX", decodedMms.rawHex) }
                                            )
                                        }
                                    } else if (ev.rawHex.isNotBlank()) {
                                        Text(
                                            ev.rawHex,
                                            fontFamily = FontFamily.Monospace,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0xFF00E5FF),
                                            modifier = Modifier.clickable { triggerCopy("$cardKey:hex", "MMS HEX", ev.rawHex) }
                                        )
                                    }
                                    Text(
                                        buildColorCodedLabeledValue("Timestamp", ev.timestampMs.toString(), Color(0xFF90A4AE)),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                        }
                    }
                }

                is UnifiedLabItem.Cell -> {
                    val log = item.log
                    val accent = broadcastAccentColor(log.channel, log.action)
                    val pillText = if (log.channel == BroadcastChannel.SYSTEM_TELEMETRY) "SYS-TEL" else "CELL-CB"
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(12.dp)),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                    Checkbox(checked = selected[cardKey] == true, onCheckedChange = { selected[cardKey] = it })
                                    Column(modifier = Modifier.clickable { expandedCards[cardKey] = !expanded }) {
                                        Text(
                                            buildAnnotatedString {
                                                withStyle(SpanStyle(color = accent, fontWeight = FontWeight.Bold)) { append(log.channel.name) }
                                                withStyle(SpanStyle(color = Color(0xFF78909C))) { append(" • ") }
                                                val actionColor = when {
                                                    log.action.contains("PING_PONG") -> Color(0xFFFF5252)
                                                    log.action == "SERVING_CELL" -> Color(0xFF00E676)
                                                    log.channel == BroadcastChannel.SYSTEM_TELEMETRY -> Color(0xFFFFCA28)
                                                    else -> Color(0xFF40C4FF)
                                                }
                                                withStyle(SpanStyle(color = actionColor, fontWeight = FontWeight.SemiBold)) { append(log.action) }
                                            },
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                        Text(
                                            buildColorCodedCellDetail(log.detail.ifBlank { log.channel.label }),
                                            style = MaterialTheme.typography.bodySmall,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                }
                                CardTimestamp(log.timestampMs)
                                StatusPill(pillText, accent)
                                CopyStatusIcon(
                                    copied = copiedKeys["$cardKey:copy"] == true,
                                    desc = "Copy cell broadcast",
                                    onClick = { triggerCopy("$cardKey:copy", "Cell Broadcast", formatCellTsv(log)) }
                                )
                                IconButton(onClick = { expandedCards[cardKey] = !expanded }, modifier = Modifier.size(32.dp)) {
                                    Icon(
                                        imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                        contentDescription = if (expanded) "Collapse" else "Expand"
                                    )
                                }
                            }
                            AnimatedVisibility(visible = expanded) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        buildColorCodedLabeledValue("Channel", log.channel.label, accent),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    Text(
                                        buildColorCodedLabeledValue(
                                            "Action",
                                            log.action,
                                            if (log.action.contains("PING_PONG")) Color(0xFFFF5252) else accent
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    Text(
                                        buildAnnotatedString {
                                            withStyle(SpanStyle(color = Color(0xFF90A4AE), fontWeight = FontWeight.Medium)) {
                                                append("Detail: ")
                                            }
                                            append(buildColorCodedCellDetail(log.detail.ifBlank { "—" }))
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    Text(
                                        buildAnnotatedString {
                                            withStyle(SpanStyle(color = Color(0xFF90A4AE), fontWeight = FontWeight.Medium)) {
                                                append("Summary: ")
                                            }
                                            append(buildColorCodedSummary(log))
                                        },
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    val lat = log.meta["gpsLat"]
                                    val lon = log.meta["gpsLon"]
                                    if (lat != null && lon != null) {
                                        val acc = log.meta["gpsAccM"]?.let { "±${it}m" } ?: ""
                                        val age = log.meta["gpsAgeS"]?.let { "${it}s ago" } ?: ""
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                "Device GPS (approx): $lat, $lon $acc $age".trim(),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontFamily = FontFamily.Monospace,
                                                color = Color(0xFF00E676),
                                                modifier = Modifier.weight(1f)
                                            )
                                            TextButton(onClick = {
                                                val uri = Uri.parse("geo:$lat,$lon?q=$lat,$lon(Device+at+Handover)")
                                                runCatching {
                                                    context.startActivity(
                                                        Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                    )
                                                }.onFailure {
                                                    Toast.makeText(context, "No map app found", Toast.LENGTH_SHORT).show()
                                                }
                                            }) {
                                                Text("Open Map")
                                            }
                                        }
                                    }
                                    if (log.meta.isNotEmpty()) {
                                        Text(
                                            buildAnnotatedString {
                                                withStyle(SpanStyle(color = Color(0xFF90A4AE), fontWeight = FontWeight.Medium)) {
                                                    append("Meta: ")
                                                }
                                                append(buildColorCodedMeta(log.meta))
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                    Text(
                                        buildColorCodedLabeledValue("Timestamp", log.timestampMs.toString(), Color(0xFF90A4AE)),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun GnssRadarScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val radarSnapshot by GnssRadarTracker.snapshot.collectAsState()
    val copiedKeys = remember { mutableStateMapOf<String, Boolean>() }
    var selectedConstellation by rememberSaveable { mutableStateOf<String?>(null) }
    var quickFilter by rememberSaveable { mutableStateOf(GnssQuickFilter.ALL) }
    
    LaunchedEffect(Unit) {
        if (!radarSnapshot.active) {
            GnssRadarTracker.start(context)
        }
    }

    val activeCopyKey = copiedKeys.entries.firstOrNull { it.value }?.key
    LaunchedEffect(activeCopyKey) {
        if (activeCopyKey != null) {
            delay(1800)
            copiedKeys[activeCopyKey] = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OfflineGnssRadarCard(
            snapshot = radarSnapshot,
            copied = copiedKeys["gnss_radar_copy"] == true,
            copiedKeys = copiedKeys,
            selectedConstellation = selectedConstellation,
            onSelectConstellation = { selectedConstellation = it },
            quickFilter = quickFilter,
            onSelectQuickFilter = { quickFilter = it },
            onToggleListen = {
                if (radarSnapshot.active) GnssRadarTracker.stop() else GnssRadarTracker.start(context)
            },
            onResetAlerts = { GnssRadarTracker.resetAlertHistory() },
            onCopy = {
                if (copyWithToast(
                        context,
                        "GNSS Radar",
                        formatGnssRadarTsv(radarSnapshot, selectedConstellation)
                    )
                ) {
                    copiedKeys["gnss_radar_copy"] = true
                }
            }
        )
    }
}