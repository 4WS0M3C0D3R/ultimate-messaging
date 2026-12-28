package com.ultimate.messaging.lab

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Info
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.ultimate.messaging.pdu.DeliveryReportStore
import com.ultimate.messaging.pdu.IncomingCaptureStore
import com.ultimate.messaging.pdu.PduSection
import com.ultimate.messaging.pdu.PduSectionColor
import com.ultimate.messaging.pdu.SmsDeliverDecoder
import com.ultimate.messaging.pdu.StatusReportDecoder
import kotlinx.coroutines.delay

private enum class ExportFormat { TSV, JSON }
private enum class LabFilter { ALL, DECODED, PENDING }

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

private fun buildColorCodedHex(rawHex: String): AnnotatedString {
    val clean = rawHex.replace(Regex("[^0-9A-Fa-f]"), "").uppercase()
    if (clean.isEmpty()) return AnnotatedString("NO_RAW_PDU")
    val decoded = StatusReportDecoder.decodeHex(clean)
    return buildColorCodedHex(clean, decoded.sections, decoded.rawSlices)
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
private fun FieldReferenceSection(
    title: String,
    specs: List<PduFieldSpec>,
    copiedKeys: MutableMap<String, Boolean>,
    onCopy: (String, String, String) -> Unit,
    onInfo: (PduFieldSpec) -> Unit
) {
    var expanded by remember(title) { mutableStateOf(true) }
    val sectionKey = "ref_${title.replace(" ", "_")}"
    val tableText = remember(specs) {
        buildString {
            appendLine("Field\tSize/Type\tSample\tSpec")
            specs.forEach {
                appendLine("${it.key}\t${it.hexSlice}\t${it.sampleValue}\t${it.specRef}")
            }
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "$title (${specs.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                CopyStatusIcon(
                    copied = copiedKeys["$sectionKey:table"] == true,
                    desc = "Copy table",
                    onClick = { onCopy("$sectionKey:table", title, tableText) }
                )
                IconButton(onClick = { expanded = !expanded }, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = if (expanded) "Collapse" else "Expand"
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(6.dp))
                            .padding(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Field", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(0.32f))
                        Text("Size / Type", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(0.28f))
                        Text("Sample", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(0.26f))
                        Text("Row", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(0.14f))
                    }

                    specs.forEachIndexed { idx, spec ->
                        val rowKey = "$sectionKey:r$idx"
                        val tint = spec.color.toComposeColor()
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(Modifier.weight(0.32f), verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(tint)
                                )
                                Text(
                                    spec.key,
                                    color = tint,
                                    fontWeight = FontWeight.SemiBold,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(start = 6.dp).weight(1f, false)
                                )
                                IconButton(onClick = { onInfo(spec) }, modifier = Modifier.size(24.dp)) {
                                    Icon(Icons.Outlined.Info, contentDescription = "Info", modifier = Modifier.size(15.dp))
                                }
                            }
                            Text(
                                spec.hexSlice,
                                color = tint,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.weight(0.28f).clickable { onCopy("$rowKey:s", "${spec.key} Type", spec.hexSlice) }
                            )
                            Text(
                                spec.sampleValue.ifBlank { "—" },
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(0.26f).clickable { onCopy("$rowKey:v", spec.key, spec.sampleValue) }
                            )
                            CopyStatusIcon(
                                copied = copiedKeys["$rowKey:all"] == true,
                                desc = "Copy row",
                                onClick = { onCopy("$rowKey:all", "Row", "${spec.key}\t${spec.hexSlice}\t${spec.sampleValue}\t${spec.description}") },
                                modifier = Modifier.weight(0.14f)
                            )
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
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
            remember(row.pduSlice, row.decodedValue) { bestSmscDecode(row.pduSlice, row.decodedValue) }
        } else null
        val smscExpanded = expandedSmscRows[rowKey] == true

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
                    "${row.decodedValue} ${if (smscExpanded) "▲" else "▼"}"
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
                onClick = { onCopy("$rowKey:all", "Row", "${row.field}\t${row.pduSlice}\t${row.decodedValue}") },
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

private fun formatStatusReportTsv(entry: com.ultimate.messaging.pdu.DeliveryReportRecord): String {
    val telemetry = analyzeTextTelemetry(entry.messageBody)
    val hex = entry.rawPduHex
    return if (!hex.isNullOrBlank()) {
        val r = StatusReportDecoder.decodeHex(hex)
        val sentHex = textToPduHex(entry.messageBody)
        buildString {
            appendLine("To: ${entry.destination} | ${r.statusLabel} | MsgRef ${r.messageRef} | PDU ${r.rawHex.length / 2}B | ${telemetry.encodingHint} ${telemetry.charCount}ch/${telemetry.segmentEstimate}seg")
            if (entry.messageBody.isNotBlank()) appendLine("SENT_TEXT\tUTF8:$sentHex\t${entry.messageBody}")
            r.sections.forEach { sec ->
                val slice = r.rawSlices[sec.label] ?: PduFieldCatalog.sliceFor(sec.label, r.rawHex)
                appendLine("${sec.label}\t$slice\t${sec.value}")
            }
            append("RAW_PDU\t${r.rawHex}")
        }
    } else {
        val sentHex = textToPduHex(entry.messageBody)
        "To: ${entry.destination}\nMETA\t${telemetry.encodingHint} ${telemetry.charCount}ch/${telemetry.segmentEstimate}seg\nSENT_TEXT\tUTF8:$sentHex\t${entry.messageBody}\nStatus: Pending PDU callback"
    }
}

private fun formatStatusReportJson(entry: com.ultimate.messaging.pdu.DeliveryReportRecord): String {
    val telemetry = analyzeTextTelemetry(entry.messageBody)
    val hex = entry.rawPduHex
    val sentHex = textToPduHex(entry.messageBody)
    return if (!hex.isNullOrBlank()) {
        val r = StatusReportDecoder.decodeHex(hex)
        val fieldsJson = r.sections.joinToString(prefix = "[", postfix = "]") { sec ->
            val slice = r.rawSlices[sec.label] ?: PduFieldCatalog.sliceFor(sec.label, r.rawHex)
            "{\"field\":${escapeJson(sec.label)},\"slice\":${escapeJson(slice)},\"value\":${escapeJson(sec.value)}}"
        }
        "{\"id\":${entry.id},\"to\":${escapeJson(entry.destination)},\"sentText\":${escapeJson(entry.messageBody)},\"sentTextPduHex\":${escapeJson(sentHex)},\"charCount\":${telemetry.charCount},\"encodingHint\":${escapeJson(telemetry.encodingHint)},\"segmentEstimate\":${telemetry.segmentEstimate},\"pduBytes\":${r.rawHex.length / 2},\"status\":${escapeJson(r.statusLabel)},\"msgRef\":${r.messageRef},\"rawPdu\":${escapeJson(r.rawHex)},\"fields\":$fieldsJson}"
    } else {
        "{\"id\":${entry.id},\"to\":${escapeJson(entry.destination)},\"sentText\":${escapeJson(entry.messageBody)},\"sentTextPduHex\":${escapeJson(sentHex)},\"charCount\":${telemetry.charCount},\"encodingHint\":${escapeJson(telemetry.encodingHint)},\"segmentEstimate\":${telemetry.segmentEstimate},\"status\":\"PENDING\"}"
    }
}

private fun formatSmsDeliverTsv(item: com.ultimate.messaging.pdu.CapturedSmsDeliver): String {
    val t = analyzeTextTelemetry(item.body)
    val d = SmsDeliverDecoder.decodeHex(item.rawPduHex)
    return buildString {
        appendLine("From: ${item.originator} | SIM:${item.subscriptionId} | PDU ${item.rawPduHex.length / 2}B | ${t.encodingHint} ${t.charCount}ch/${t.segmentEstimate}seg")
        if (item.body.isNotBlank()) appendLine("BODY\tTEXT:${item.body.length}ch\t${item.body}")
        d.sections.forEach { sec ->
            appendLine("${sec.label}\t${d.slices[sec.label].orEmpty()}\t${sec.value}")
        }
        append("RAW_PDU\t${d.rawHex}")
    }
}

private fun formatSmsDeliverJson(item: com.ultimate.messaging.pdu.CapturedSmsDeliver): String {
    val t = analyzeTextTelemetry(item.body)
    val d = SmsDeliverDecoder.decodeHex(item.rawPduHex)
    val fieldsJson = d.sections.joinToString(prefix = "[", postfix = "]") { sec ->
        "{\"field\":${escapeJson(sec.label)},\"slice\":${escapeJson(d.slices[sec.label].orEmpty())},\"value\":${escapeJson(sec.value)}}"
    }
    return "{\"id\":${item.id},\"origin\":${escapeJson(item.originator)},\"subId\":${item.subscriptionId},\"pduBytes\":${item.rawPduHex.length / 2},\"encodingHint\":${escapeJson(t.encodingHint)},\"segmentEstimate\":${t.segmentEstimate},\"body\":${escapeJson(item.body)},\"pdu\":${escapeJson(d.rawHex)},\"fields\":$fieldsJson}"
}

private fun formatMmsTsv(ev: com.ultimate.messaging.pdu.CapturedMmsEvent): String =
    "${ev.id}\t${ev.messageType}\t${ev.transactionId}\t${ev.from}\t${ev.sizeBytes}\t${ev.contentLocation}\t${ev.rawHex}"

private fun formatMmsJson(ev: com.ultimate.messaging.pdu.CapturedMmsEvent): String =
    "{\"id\":${ev.id},\"type\":${escapeJson(ev.messageType)},\"txId\":${escapeJson(ev.transactionId)},\"from\":${escapeJson(ev.from)},\"size\":${ev.sizeBytes},\"url\":${escapeJson(ev.contentLocation)},\"rawHex\":${escapeJson(ev.rawHex)}}"

@Composable
fun DeliveryLabScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val captured by DeliveryReportStore.reports.collectAsState()
    val smsDelivers by IncomingCaptureStore.smsDelivers.collectAsState()
    val mmsEvents by IncomingCaptureStore.mmsEvents.collectAsState()

    val selected = remember { mutableStateMapOf<Long, Boolean>() }
    val expandedCards = remember { mutableStateMapOf<String, Boolean>() }
    val copiedKeys = remember { mutableStateMapOf<String, Boolean>() }
    val expandedSmscRows = remember { mutableStateMapOf<String, Boolean>() }
    var activeInfo by remember { mutableStateOf<PduFieldSpec?>(null) }
    var protocol by remember { mutableStateOf(LabProtocol.ALL) }
    var filter by remember { mutableStateOf(LabFilter.ALL) }
    var exportFormat by remember { mutableStateOf(ExportFormat.TSV) }
    var showHexInjector by remember { mutableStateOf(false) }
    var hexInput by remember { mutableStateOf("") }
    var hexDest by remember { mutableStateOf("+91") }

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

    val filteredReports = remember(captured, filter) {
        when (filter) {
            LabFilter.ALL -> captured
            LabFilter.DECODED -> captured.filter { !it.rawPduHex.isNullOrBlank() }
            LabFilter.PENDING -> captured.filter { it.rawPduHex.isNullOrBlank() }
        }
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
                        LabProtocol.ALL,
                        LabProtocol.STATUS_REPORT -> DeliveryReportStore.recordDeliveryPdu(hexDest, "Manual PDU", clean)
                        LabProtocol.SMS_DELIVER -> IncomingCaptureStore.recordSmsDeliver(hexDest, "Manual PDU", -1, clean)
                        LabProtocol.MMS -> IncomingCaptureStore.recordMmsEvent("manual-wap", "", hexDest, "", clean.length / 2, -1, clean)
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
                    "SR: ${captured.size} • SMS-DELIVER: ${smsDelivers.size} • MMS: ${mmsEvents.size}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { showHexInjector = true }) { Text("Hex") }
                IconButton(onClick = {
                    when (protocol) {
                        LabProtocol.ALL -> {
                            DeliveryReportStore.clearAll()
                            IncomingCaptureStore.clearSmsDelivers()
                            IncomingCaptureStore.clearMmsEvents()
                        }
                        LabProtocol.STATUS_REPORT -> DeliveryReportStore.clearAll()
                        LabProtocol.SMS_DELIVER -> IncomingCaptureStore.clearSmsDelivers()
                        LabProtocol.MMS -> IncomingCaptureStore.clearMmsEvents()
                    }
                    selected.clear()
                    Toast.makeText(context, "Cleared ${protocol.label}", Toast.LENGTH_SHORT).show()
                }) {
                    Icon(Icons.Outlined.DeleteSweep, contentDescription = "Clear tab")
                }
                Button(
                    enabled = when (protocol) {
                        LabProtocol.ALL -> captured.isNotEmpty() || smsDelivers.isNotEmpty() || mmsEvents.isNotEmpty()
                        LabProtocol.STATUS_REPORT -> captured.isNotEmpty()
                        LabProtocol.SMS_DELIVER -> smsDelivers.isNotEmpty() || PduFieldCatalog.incomingSmsDeliverSpecs.isNotEmpty()
                        LabProtocol.MMS -> mmsEvents.isNotEmpty() || PduFieldCatalog.incomingMmsSpecs.isNotEmpty()
                    },
                    onClick = {
                        val exportText = when (protocol) {
                            LabProtocol.ALL -> {
                                when (exportFormat) {
                                    ExportFormat.TSV -> buildString {
                                        appendLine("=== STATUS_REPORT (${captured.size}) ===")
                                        if (captured.isNotEmpty()) appendLine(captured.joinToString("\n\n", transform = ::formatStatusReportTsv))
                                        appendLine("\n=== SMS_DELIVER (${smsDelivers.size}) ===")
                                        if (smsDelivers.isNotEmpty()) appendLine(smsDelivers.joinToString("\n\n", transform = ::formatSmsDeliverTsv))
                                        appendLine("\n=== MMS (${mmsEvents.size}) ===")
                                        if (mmsEvents.isNotEmpty()) append(mmsEvents.joinToString("\n", transform = ::formatMmsTsv))
                                    }
                                    ExportFormat.JSON -> {
                                        val srJson = captured.joinToString(prefix = "[", postfix = "]", separator = ",", transform = ::formatStatusReportJson)
                                        val smsJson = smsDelivers.joinToString(prefix = "[", postfix = "]", separator = ",", transform = ::formatSmsDeliverJson)
                                        val mmsJson = mmsEvents.joinToString(prefix = "[", postfix = "]", separator = ",", transform = ::formatMmsJson)
                                        "{\n  \"statusReports\": $srJson,\n  \"smsDelivers\": $smsJson,\n  \"mmsEvents\": $mmsJson\n}"
                                    }
                                }
                            }
                            LabProtocol.STATUS_REPORT -> {
                                val chosen = captured.filter { selected[it.id] == true }
                                val targetList = if (chosen.isNotEmpty()) chosen else filteredReports
                                when (exportFormat) {
                                    ExportFormat.TSV -> targetList.joinToString("\n\n", transform = ::formatStatusReportTsv)
                                    ExportFormat.JSON -> targetList.joinToString(prefix = "[\n", postfix = "\n]", separator = ",\n", transform = ::formatStatusReportJson)
                                }
                            }
                            LabProtocol.SMS_DELIVER -> {
                                if (smsDelivers.isNotEmpty()) {
                                    when (exportFormat) {
                                        ExportFormat.TSV -> smsDelivers.joinToString("\n\n", transform = ::formatSmsDeliverTsv)
                                        ExportFormat.JSON -> smsDelivers.joinToString(prefix = "[\n", postfix = "\n]", separator = ",\n", transform = ::formatSmsDeliverJson)
                                    }
                                } else {
                                    PduFieldCatalog.incomingSmsDeliverSpecs.joinToString("\n") {
                                        "${it.key}\t${it.hexSlice}\t${it.sampleValue}\t${it.specRef}"
                                    }
                                }
                            }
                            LabProtocol.MMS -> {
                                if (mmsEvents.isNotEmpty()) {
                                    when (exportFormat) {
                                        ExportFormat.TSV -> mmsEvents.joinToString("\n", transform = ::formatMmsTsv)
                                        ExportFormat.JSON -> mmsEvents.joinToString(prefix = "[\n", postfix = "\n]", separator = ",\n", transform = ::formatMmsJson)
                                    }
                                } else {
                                    PduFieldCatalog.incomingMmsSpecs.joinToString("\n") {
                                        "${it.key}\t${it.hexSlice}\t${it.sampleValue}\t${it.specRef}"
                                    }
                                }
                            }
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
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            StatusPill("0x00 DELIV", Color(0xFF00E676))
            StatusPill("0x20 TEMP", Color(0xFFFFB300))
            StatusPill("0x40+ FAIL", Color(0xFFFF5252))
            StatusPill("SMSC/DT", Color(0xFF00E5FF))
            StatusPill("TP-RA", Color(0xFFFFCA28))
            StatusPill("TP-MR", Color(0xFFEA80FC))
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LabProtocol.entries.forEach { item ->
                FilterChip(
                    selected = protocol == item,
                    onClick = { protocol = item },
                    label = { Text(item.label) }
                )
            }
        }

        when (protocol) {
            LabProtocol.ALL -> {
                Text(
                    "Unified feed • SR: ${captured.size} • SMS-DELIVER: ${smsDelivers.size} • MMS: ${mmsEvents.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (captured.isNotEmpty()) {
                    Text("Status Reports (${captured.size})", style = MaterialTheme.typography.titleMedium)
                    captured.forEach { entry ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("To: ${entry.destination}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                    StatusPill(entry.statusBadge, statusBadgeColor(entry.statusCode))
                                }
                                if (entry.messageBody.isNotBlank()) Text(entry.messageBody, style = MaterialTheme.typography.bodySmall)
                                entry.rawPduHex?.takeIf { it.isNotBlank() }?.let { hex ->
                                    Text(
                                        buildColorCodedHex(hex),
                                        fontFamily = FontFamily.Monospace,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.clickable { triggerCopy("all_sr_${entry.id}:hex", "SR PDU", hex) }
                                    )
                                }
                            }
                        }
                    }
                }

                if (smsDelivers.isNotEmpty()) {
                    Text("SMS-DELIVER (${smsDelivers.size})", style = MaterialTheme.typography.titleMedium)
                    smsDelivers.forEach { item ->
                        val decodedSms = remember(item.rawPduHex) { SmsDeliverDecoder.decodeHex(item.rawPduHex) }
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("From: ${item.originator} • SIM ${item.subscriptionId}", style = MaterialTheme.typography.titleSmall, color = Color(0xFFFFCA28), modifier = Modifier.weight(1f))
                                    StatusPill("SMS-DELIVER", Color(0xFF00E5FF))
                                }
                                if (item.body.isNotBlank()) Text(item.body, style = MaterialTheme.typography.bodySmall)
                                if (item.rawPduHex.isNotBlank()) {
                                    Text(
                                        buildColorCodedHex(decodedSms.rawHex, decodedSms.sections, decodedSms.slices),
                                        fontFamily = FontFamily.Monospace,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.clickable { triggerCopy("all_sms_${item.id}:hex", "SMS PDU", item.rawPduHex) }
                                    )
                                }
                            }
                        }
                    }
                }

                if (mmsEvents.isNotEmpty()) {
                    Text("MMS / WAP (${mmsEvents.size})", style = MaterialTheme.typography.titleMedium)
                    mmsEvents.forEach { ev ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("${ev.messageType} • ${ev.sizeBytes} bytes", style = MaterialTheme.typography.titleSmall, color = Color(0xFFEA80FC), modifier = Modifier.weight(1f))
                                    StatusPill("WAP-PUSH", Color(0xFF64B5F6))
                                }
                                if (ev.from.isNotBlank()) Text("From: ${ev.from}", style = MaterialTheme.typography.bodySmall)
                                if (ev.transactionId.isNotBlank()) Text("TxID: ${ev.transactionId}", style = MaterialTheme.typography.bodySmall)
                                if (ev.contentLocation.isNotBlank()) Text("URL: ${ev.contentLocation}", style = MaterialTheme.typography.bodySmall, color = Color(0xFFFF5252))
                                if (ev.rawHex.isNotBlank()) {
                                    Text(
                                        ev.rawHex,
                                        fontFamily = FontFamily.Monospace,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.clickable { triggerCopy("all_mms_${ev.id}:hex", "MMS HEX", ev.rawHex) }
                                    )
                                }
                            }
                        }
                    }
                }

                if (captured.isEmpty() && smsDelivers.isEmpty() && mmsEvents.isEmpty()) {
                    Text(
                        "No captures recorded yet across Status Report, SMS-DELIVER, or MMS.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            LabProtocol.SMS_DELIVER -> {
                if (smsDelivers.isNotEmpty()) {
                    smsDelivers.forEach { item ->
                        val key = "sms_${item.id}"
                        val expanded = expandedCards[key] ?: true
                        val telemetry = remember(item.body) { analyzeTextTelemetry(item.body) }
                        val decodedSms = remember(item.rawPduHex) { SmsDeliverDecoder.decodeHex(item.rawPduHex) }
                        val smsRows = remember(decodedSms, item.body, telemetry) {
                            buildList {
                                if (item.body.isNotBlank()) {
                                    add(
                                        PduRowData(
                                            field = "BODY",
                                            pduSlice = "TEXT:${item.body.length}ch",
                                            decodedValue = item.body,
                                            colorTag = PduSectionColor.MAGENTA,
                                            spec = PduFieldSpec(
                                                key = "BODY",
                                                title = "Decoded Message Body",
                                                hexSlice = "${telemetry.encodingHint} (${telemetry.charCount} chars)",
                                                sampleValue = item.body.take(32),
                                                description = "Captured SMS-DELIVER payload text.",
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
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().clickable { expandedCards[key] = !expanded },
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("From: ${item.originator} • SIM ${item.subscriptionId}", style = MaterialTheme.typography.titleSmall, color = Color(0xFFFFCA28))
                                        Text(
                                            "${item.rawPduHex.length / 2} B • ${telemetry.encodingHint} • ${telemetry.charCount} chars • ~${telemetry.segmentEstimate} seg",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    StatusPill("SMS-DELIVER", Color(0xFF00E5FF))
                                    CopyStatusIcon(
                                        copied = copiedKeys["$key:copy"] == true,
                                        desc = "Copy SMS-DELIVER",
                                        onClick = { triggerCopy("$key:copy", "SMS-DELIVER", formatSmsDeliverTsv(item)) }
                                    )
                                    IconButton(onClick = { expandedCards[key] = !expanded }, modifier = Modifier.size(32.dp)) {
                                        Icon(
                                            imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                            contentDescription = if (expanded) "Collapse" else "Expand"
                                        )
                                    }
                                }
                                AnimatedVisibility(visible = expanded) {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        PduBreakoutRows(
                                            cardKey = key,
                                            rows = smsRows,
                                            expandedSmscRows = expandedSmscRows,
                                            copiedKeys = copiedKeys,
                                            onCopy = ::triggerCopy,
                                            onInfo = { activeInfo = it }
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                buildColorCodedHex(decodedSms.rawHex, decodedSms.sections, decodedSms.slices),
                                                fontFamily = FontFamily.Monospace,
                                                style = MaterialTheme.typography.labelSmall,
                                                modifier = Modifier.weight(1f).clickable { triggerCopy("$key:hex", "SMS-DELIVER PDU", item.rawPduHex) }
                                            )
                                            CopyStatusIcon(
                                                copied = copiedKeys["$key:hex"] == true,
                                                desc = "Copy RAW PDU",
                                                onClick = { triggerCopy("$key:hex", "SMS-DELIVER PDU", item.rawPduHex) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                FieldReferenceSection(
                    title = "Incoming SMS (SMS-DELIVER) PDU Fields",
                    specs = PduFieldCatalog.incomingSmsDeliverSpecs,
                    copiedKeys = copiedKeys,
                    onCopy = ::triggerCopy,
                    onInfo = { activeInfo = it }
                )
            }
            LabProtocol.MMS -> {
                if (mmsEvents.isNotEmpty()) {
                    mmsEvents.forEach { ev ->
                        val key = "mms_${ev.id}"
                        val expanded = expandedCards[key] ?: true
                        val mmsRows = remember(ev) {
                            buildList {
                                add(PduRowData("X-Mms-Message-Type", "0x8C", ev.messageType, PduSectionColor.MAGENTA, PduFieldCatalog.incomingMmsSpecs[0]))
                                add(PduRowData("X-Mms-Transaction-Id", "TEXT", ev.transactionId.ifBlank { "—" }, PduSectionColor.BLUE, PduFieldCatalog.incomingMmsSpecs[1]))
                                add(PduRowData("From", "ADDR", ev.from.ifBlank { "—" }, PduSectionColor.AMBER, PduFieldCatalog.incomingMmsSpecs[3]))
                                add(PduRowData("X-Mms-Message-Size", "${ev.sizeBytes}B", "${ev.sizeBytes} bytes", PduSectionColor.EMERALD, PduFieldCatalog.incomingMmsSpecs[4]))
                                if (ev.contentLocation.isNotBlank()) {
                                    add(PduRowData("X-Mms-Content-Location", "URI", ev.contentLocation, PduSectionColor.CRIMSON, PduFieldCatalog.incomingMmsSpecs[5]))
                                }
                            }
                        }
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().clickable { expandedCards[key] = !expanded },
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("${ev.messageType} • ${ev.sizeBytes} bytes", style = MaterialTheme.typography.titleSmall, color = Color(0xFFEA80FC), modifier = Modifier.weight(1f))
                                    StatusPill("WAP-PUSH", Color(0xFF64B5F6))
                                    CopyStatusIcon(
                                        copied = copiedKeys["$key:copy"] == true,
                                        desc = "Copy MMS",
                                        onClick = { triggerCopy("$key:copy", "MMS Event", formatMmsTsv(ev)) }
                                    )
                                    IconButton(onClick = { expandedCards[key] = !expanded }, modifier = Modifier.size(32.dp)) {
                                        Icon(
                                            imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                            contentDescription = if (expanded) "Collapse" else "Expand"
                                        )
                                    }
                                }
                                AnimatedVisibility(visible = expanded) {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        PduBreakoutRows(
                                            cardKey = key,
                                            rows = mmsRows,
                                            expandedSmscRows = expandedSmscRows,
                                            copiedKeys = copiedKeys,
                                            onCopy = ::triggerCopy,
                                            onInfo = { activeInfo = it }
                                        )
                                        if (ev.rawHex.isNotBlank()) {
                                            Text(
                                                ev.rawHex,
                                                fontFamily = FontFamily.Monospace,
                                                style = MaterialTheme.typography.labelSmall,
                                                modifier = Modifier.clickable { triggerCopy("$key:hex", "MMS HEX", ev.rawHex) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                FieldReferenceSection(
                    title = "Incoming MMS (M-Notification.ind / M-Retrieve.conf / M-Delivery.ind)",
                    specs = PduFieldCatalog.incomingMmsSpecs,
                    copiedKeys = copiedKeys,
                    onCopy = ::triggerCopy,
                    onInfo = { activeInfo = it }
                )
            }
            LabProtocol.STATUS_REPORT -> {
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
                    OutlinedButton(
                        onClick = {
                            val allSelected = filteredReports.isNotEmpty() && filteredReports.all { selected[it.id] == true }
                            filteredReports.forEach { selected[it.id] = !allSelected }
                        }
                    ) { Text("Toggle All") }
                    OutlinedButton(
                        onClick = {
                            val anyExpanded = filteredReports.any { expandedCards["r_${it.id}"] ?: true }
                            filteredReports.forEach { expandedCards["r_${it.id}"] = !anyExpanded }
                        }
                    ) { Text("Expand/Collapse") }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                }

                if (filteredReports.isEmpty()) {
                    Text(
                        "No delivery reports match the current filter. Send an SMS with Request Delivery Report enabled or tap Hex to decode a raw PDU.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                filteredReports.forEach { entry ->
                    val cardKey = "r_${entry.id}"
                    val expanded = expandedCards[cardKey] ?: true
                    val rawHex = entry.rawPduHex
                    val badgeColor = statusBadgeColor(entry.statusCode)
                    val telemetry = remember(entry.messageBody) { analyzeTextTelemetry(entry.messageBody) }

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, badgeColor.copy(alpha = 0.55f), RoundedCornerShape(12.dp)),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (rawHex.isNullOrBlank()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                        Checkbox(checked = selected[entry.id] == true, onCheckedChange = { selected[entry.id] = it })
                                        Column {
                                            Text("To: ${entry.destination}", style = MaterialTheme.typography.titleSmall)
                                            Text(
                                                "${telemetry.encodingHint} • ${telemetry.charCount} chars • ~${telemetry.segmentEstimate} seg",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            if (entry.messageBody.isNotBlank()) Text("Sent: ${entry.messageBody}", style = MaterialTheme.typography.bodySmall)
                                            Text("Sent • Awaiting SMS-STATUS-REPORT PDU", style = MaterialTheme.typography.bodySmall, color = Color(0xFFFFCA28))
                                        }
                                    }
                                    StatusPill(entry.statusBadge, badgeColor)
                                    CopyStatusIcon(
                                        copied = copiedKeys["$cardKey:pending"] == true,
                                        desc = "Copy",
                                        onClick = {
                                            triggerCopy(
                                                "$cardKey:pending",
                                                "Sent Record",
                                                "To: ${entry.destination}\nBody: ${entry.messageBody}"
                                            )
                                        }
                                    )
                                }
                            } else {
                                val decoded = remember(rawHex) { StatusReportDecoder.decodeHex(rawHex) }
                                val sentHex = remember(entry.messageBody) { textToPduHex(entry.messageBody) }
                                val rows = remember(rawHex, decoded, entry.messageBody, sentHex) {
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
                                                        description = "Full text recorded at send time (${telemetry.charCount} chars, ${telemetry.encodingHint}, ~${telemetry.segmentEstimate} SMS segment(s), limit ${telemetry.perPartLimit}/part).",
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
                                val fullTableText = remember(rows, decoded, entry.messageBody, sentHex) {
                                    buildString {
                                        appendLine("Field\tPDU Slice\tDecoded\tStatus")
                                        rows.forEach {
                                            val exportSlice = if (it.field == "SENT_TEXT") "UTF8:$sentHex" else it.pduSlice
                                            appendLine("${it.field}\t$exportSlice\t${it.decodedValue}\t${decoded.statusLabel}")
                                        }
                                        append("RAW_PDU\t${decoded.rawHex}\t${decoded.statusLabel}")
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                        Checkbox(checked = selected[entry.id] == true, onCheckedChange = { selected[entry.id] = it })
                                        Column(modifier = Modifier.clickable { expandedCards[cardKey] = !expanded }) {
                                            Text(
                                                "${decoded.statusLabel} • MsgRef ${decoded.messageRef}",
                                                style = MaterialTheme.typography.titleMedium,
                                                color = badgeColor
                                            )
                                            Text(
                                                "To: ${entry.destination} • PDU ${decoded.rawHex.length / 2}B • ${telemetry.encodingHint} ${telemetry.charCount}ch/${telemetry.segmentEstimate}seg",
                                                style = MaterialTheme.typography.labelSmall
                                            )
                                            if (entry.messageBody.isNotBlank()) Text("Sent: ${entry.messageBody}", style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                    StatusPill(entry.statusBadge, badgeColor)
                                    CopyStatusIcon(
                                        copied = copiedKeys["$cardKey:table"] == true,
                                        desc = "Copy table",
                                        onClick = { triggerCopy("$cardKey:table", "Full Table", fullTableText) }
                                    )
                                    IconButton(onClick = { expandedCards[cardKey] = !expanded }, modifier = Modifier.size(32.dp)) {
                                        Icon(
                                            imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                            contentDescription = if (expanded) "Collapse" else "Expand"
                                        )
                                    }
                                }

                                AnimatedVisibility(visible = expanded) {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        PduBreakoutRows(
                                            cardKey = cardKey,
                                            rows = rows,
                                            expandedSmscRows = expandedSmscRows,
                                            copiedKeys = copiedKeys,
                                            onCopy = ::triggerCopy,
                                            onInfo = { activeInfo = it }
                                        )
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
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}