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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ultimate.messaging.pdu.PduSectionColor
import com.ultimate.messaging.pdu.StatusReportDecoder

private fun copyWithToast(context: Context, label: String, text: String) {
    try {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, "COPIED :)", Toast.LENGTH_SHORT).show()
    } catch (_: Exception) {
        Toast.makeText(context, "SORRY :(", Toast.LENGTH_SHORT).show()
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
                            r.sections.forEach { appendLine("${it.label}	${it.value}") }
                            append("RAW_PDU	${r.rawHex}")
                        }
                    }
                    copyWithToast(context, "Selected Reports", exportText)
                }
            }) {
                Text("Export Selected")
            }
        }

        reports.forEach { (idx, decoded) ->
            val rows = decoded.sections.map { Triple(it.label, it.value, it.color) }
            val fullTableText = buildString {
                appendLine("Field	Value	Status")
                rows.forEach { (k, v, _) -> appendLine("$k	$v	${decoded.statusLabel}") }
                append("RAW_PDU	${decoded.rawHex}	${decoded.statusLabel}")
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = selected[idx] == true,
                                onCheckedChange = { selected[idx] = it }
                            )
                            Text(
                                "${decoded.statusLabel} • MsgRef ${decoded.messageRef}",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.clickable {
                                    copyWithToast(context, "Header", "${decoded.statusLabel} • MsgRef ${decoded.messageRef}")
                                }
                            )
                        }
                        OutlinedButton(onClick = { copyWithToast(context, "Full Table", fullTableText) }) {
                            Text("Copy Table")
                        }
                    }

                    // Column header row (click column name to copy entire column)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            .padding(6.dp)
                    ) {
                        Text(
                            "Field",
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .weight(0.28f)
                                .clickable {
                                    copyWithToast(context, "Field Column", rows.joinToString("
") { it.first })
                                }
                        )
                        Text(
                            "Value",
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .weight(0.47f)
                                .clickable {
                                    copyWithToast(context, "Value Column", rows.joinToString("
") { it.second })
                                }
                        )
                        Text(
                            "Row",
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .weight(0.25f)
                                .clickable {
                                    copyWithToast(context, "Status Column", rows.joinToString("
") { decoded.statusLabel })
                                }
                        )
                    }

                    rows.forEach { (field, value, colorTag) ->
                        val tint = when (colorTag) {
                            PduSectionColor.CYAN -> Color(0xFF00BCD4)
                            PduSectionColor.BLUE -> Color(0xFF448AFF)
                            PduSectionColor.MAGENTA -> Color(0xFFE040FB)
                            PduSectionColor.AMBER -> Color(0xFFFFB300)
                            PduSectionColor.EMERALD -> Color(0xFF00E676)
                            PduSectionColor.CRIMSON -> Color(0xFFFF5252)
                            PduSectionColor.MUTED -> Color(0xFF90A4AE)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                field,
                                color = tint,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier
                                    .weight(0.28f)
                                    .clickable { copyWithToast(context, field, field) }
                            )
                            Text(
                                value,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier
                                    .weight(0.47f)
                                    .clickable { copyWithToast(context, field, value) }
                            )
                            OutlinedButton(
                                onClick = { copyWithToast(context, "Row", "$field: $value") },
                                modifier = Modifier.weight(0.25f)
                            ) {
                                Text("Copy", style = MaterialTheme.typography.labelSmall)
                            }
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
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier
                                .weight(1f)
                                .clickable { copyWithToast(context, "RAW PDU", decoded.rawHex) }
                        )
                        OutlinedButton(onClick = { copyWithToast(context, "RAW PDU", decoded.rawHex) }) {
                            Text("Copy Hex", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}
