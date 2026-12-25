package com.ultimate.messaging.lab

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ultimate.messaging.pdu.PduSectionColor
import com.ultimate.messaging.pdu.StatusReportDecoder

private fun copyWithToast(context: Context, label: String, text: String): Boolean {
    return try {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, "COPIED :)", Toast.LENGTH_SHORT).show()
        true
    } catch (_: Exception) {
        Toast.makeText(context, "SORRY :(", Toast.LENGTH_SHORT).show()
        false
    }
}

@Composable
private fun CopyStatusIcon(
    copied: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    IconButton(onClick = onClick, modifier = modifier.size(32.dp)) {
        Icon(
            imageVector = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
            contentDescription = contentDescription,
            tint = if (copied) Color(0xFF00E676) else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
fun DeliveryLabScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val samples = listOf(
        "0791198901506199065C0A814874770370622152812230226221528122402200",
        "079119890150619906580A810931170965622152813105226221528131052245"
    )
    val reports = remember { samples.mapIndexed { idx, hex -> idx to StatusReportDecoder.decodeHex(hex) } }
    val selected = remember { mutableStateMapOf<Int, Boolean>() }
    val copiedKeys = remember { mutableStateMapOf<String, Boolean>() }
    var activeInfo by remember { mutableStateOf<PduFieldSpec?>(null) }

    fun triggerCopy(key: String, label: String, text: String) {
        if (copyWithToast(context, label, text)) {
            copiedKeys[key] = true
        }
    }

    activeInfo?.let { spec ->
        AlertDialog(
            onDismissRequest = { activeInfo = null },
            title = { Text("${spec.key} — ${spec.title}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("PDU Slice: ${spec.hexSlice}", fontFamily = FontFamily.Monospace)
                    Text(spec.description)
                    Text(spec.specRef, style = MaterialTheme.typography.labelSmall)
                }
            },
            confirmButton = {
                TextButton(onClick = { activeInfo = null }) { Text("Close") }
            }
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
            Text("Delivery Report Lab", style = MaterialTheme.typography.headlineSmall)
            Button(onClick = {
                val chosen = reports.filter { selected[it.first] == true }
                if (chosen.isEmpty()) {
                    Toast.makeText(context, "SORRY :(", Toast.LENGTH_SHORT).show()
                } else {
                    val exportText = chosen.joinToString("

") { (idx, r) ->
                        buildString {
                            appendLine("Report #${idx + 1} | ${r.statusLabel} | MsgRef ${r.messageRef}")
                            r.sections.forEach { sec ->
                                val slice = PduFieldCatalog.sliceFor(sec.label, r.rawHex)
                                appendLine("${sec.label}	${slice}	${sec.value}")
                            }
                            append("RAW_PDU	${r.rawHex}")
                        }
                    }
                    triggerCopy("export_selected", "Selected Reports", exportText)
                }
            }) {
                Text("Export Selected")
            }
        }

        reports.forEach { (idx, decoded) ->
            val rows = decoded.sections.map { sec ->
                val slice = PduFieldCatalog.sliceFor(sec.label, decoded.rawHex)
                val spec = PduFieldCatalog.specFor(sec.label, decoded.rawHex)
                PduRowData(sec.label, slice, sec.value, sec.color, spec)
            }
            val fullTableText = buildString {
                appendLine("Field	PDU Slice	Decoded	Status")
                rows.forEach { appendLine("${it.field}	${it.pduSlice}	${it.decodedValue}	${decoded.statusLabel}") }
                append("RAW_PDU	${decoded.rawHex}	${decoded.statusLabel}")
            }
            val cardKey = "r$idx"

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Checkbox(
                                checked = selected[idx] == true,
                                onCheckedChange = { selected[idx] = it }
                            )
                            Text(
                                "${decoded.statusLabel} • MsgRef ${decoded.messageRef}",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.clickable {
                                    triggerCopy(
                                        "$cardKey:header",
                                        "Header",
                                        "${decoded.statusLabel} • MsgRef ${decoded.messageRef}"
                                    )
                                }
                            )
                        }
                        CopyStatusIcon(
                            copied = copiedKeys["$cardKey:table"] == true,
                            contentDescription = "Copy table",
                            onClick = { triggerCopy("$cardKey:table", "Full Table", fullTableText) }
                        )
                    }

                    // Column headers: click to copy entire column
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(0.26f)
                                .clickable {
                                    triggerCopy("$cardKey:col:field", "Field Column", rows.joinToString("
") { it.field })
                                },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Field", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                            CopyStatusIcon(
                                copied = copiedKeys["$cardKey:col:field"] == true,
                                contentDescription = "Copy Field column",
                                onClick = {
                                    triggerCopy("$cardKey:col:field", "Field Column", rows.joinToString("
") { it.field })
                                }
                            )
                        }
                        Row(
                            modifier = Modifier
                                .weight(0.24f)
                                .clickable {
                                    triggerCopy("$cardKey:col:pdu", "PDU Column", rows.joinToString("
") { it.pduSlice })
                                },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("PDU", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                            CopyStatusIcon(
                                copied = copiedKeys["$cardKey:col:pdu"] == true,
                                contentDescription = "Copy PDU column",
                                onClick = {
                                    triggerCopy("$cardKey:col:pdu", "PDU Column", rows.joinToString("
") { it.pduSlice })
                                }
                            )
                        }
                        Row(
                            modifier = Modifier
                                .weight(0.36f)
                                .clickable {
                                    triggerCopy("$cardKey:col:val", "Decoded Column", rows.joinToString("
") { it.decodedValue })
                                },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Decoded", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                            CopyStatusIcon(
                                copied = copiedKeys["$cardKey:col:val"] == true,
                                contentDescription = "Copy Decoded column",
                                onClick = {
                                    triggerCopy("$cardKey:col:val", "Decoded Column", rows.joinToString("
") { it.decodedValue })
                                }
                            )
                        }
                        Text(
                            "Row",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.weight(0.14f)
                        )
                    }

                    rows.forEachIndexed { rIdx, row ->
                        val tint = when (row.colorTag) {
                            PduSectionColor.CYAN -> Color(0xFF00BCD4)
                            PduSectionColor.BLUE -> Color(0xFF448AFF)
                            PduSectionColor.MAGENTA -> Color(0xFFE040FB)
                            PduSectionColor.AMBER -> Color(0xFFFFB300)
                            PduSectionColor.EMERALD -> Color(0xFF00E676)
                            PduSectionColor.CRIMSON -> Color(0xFFFF5252)
                            PduSectionColor.MUTED -> Color(0xFF90A4AE)
                        }
                        val rowKey = "$cardKey:r$rIdx"

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Field + Info icon
                            Row(
                                modifier = Modifier.weight(0.26f),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    row.field,
                                    color = tint,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier
                                        .weight(1f, fill = false)
                                        .clickable { triggerCopy("$rowKey:f", row.field, row.field) }
                                )
                                IconButton(
                                    onClick = { activeInfo = row.spec },
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Info,
                                        contentDescription = "PDU info for ${row.field}",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }

                            // Exact PDU hex slice (tap to copy)
                            Text(
                                row.pduSlice,
                                color = tint,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier
                                    .weight(0.24f)
                                    .padding(end = 4.dp)
                                    .clickable { triggerCopy("$rowKey:p", "${row.field} PDU", row.pduSlice) }
                            )

                            // Human-readable decoded value (tap to copy)
                            Text(
                                row.decodedValue,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier
                                    .weight(0.36f)
                                    .padding(end = 4.dp)
                                    .clickable { triggerCopy("$rowKey:v", row.field, row.decodedValue) }
                            )

                            // Row copy icon only
                            CopyStatusIcon(
                                copied = copiedKeys["$rowKey:all"] == true,
                                contentDescription = "Copy row",
                                onClick = {
                                    triggerCopy(
                                        "$rowKey:all",
                                        "Row",
                                        "${row.field}	${row.pduSlice}	${row.decodedValue}"
                                    )
                                },
                                modifier = Modifier.weight(0.14f)
                            )
                        }
                        HorizontalDivider()
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            decoded.rawHex,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier
                                .weight(1f)
                                .clickable { triggerCopy("$cardKey:hex", "RAW PDU", decoded.rawHex) }
                        )
                        CopyStatusIcon(
                            copied = copiedKeys["$cardKey:hex"] == true,
                            contentDescription = "Copy RAW PDU",
                            onClick = { triggerCopy("$cardKey:hex", "RAW PDU", decoded.rawHex) }
                        )
                    }
                }
            }
        }
    }
}

private data class PduRowData(
    val field: String,
    val pduSlice: String,
    val decodedValue: String,
    val colorTag: PduSectionColor,
    val spec: PduFieldSpec
)
