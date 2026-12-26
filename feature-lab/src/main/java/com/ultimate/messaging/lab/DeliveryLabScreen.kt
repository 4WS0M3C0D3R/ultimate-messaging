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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ultimate.messaging.pdu.DeliveryReportStore
import com.ultimate.messaging.pdu.IncomingCaptureStore
import com.ultimate.messaging.pdu.PduSectionColor
import com.ultimate.messaging.pdu.StatusReportDecoder
import kotlinx.coroutines.delay

private enum class ExportFormat { TSV, JSON }
private enum class LabFilter { ALL, DECODED, PENDING }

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
    PduSectionColor.CYAN -> Color(0xFF00BCD4)
    PduSectionColor.BLUE -> Color(0xFF448AFF)
    PduSectionColor.MAGENTA -> Color(0xFFE040FB)
    PduSectionColor.AMBER -> Color(0xFFFFB300)
    PduSectionColor.EMERALD -> Color(0xFF00E676)
    PduSectionColor.CRIMSON -> Color(0xFFFF5252)
    PduSectionColor.MUTED -> Color(0xFF90A4AE)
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
            else -> append(ch)
        }
    }
    append('"')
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
    val sectionKey = "ref_${title.replace(" ", "_")}"
    val tableText = remember(specs) {
        buildString {
            appendLine("Field\tSize/Type\tSample\tSpec")
            specs.forEach {
                appendLine("${it.key}\t${it.hexSlice}\t${it.sampleValue}\t${it.specRef}")
            }
        }
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                CopyStatusIcon(
                    copied = copiedKeys["$sectionKey:table"] == true,
                    desc = "Copy table",
                    onClick = { onCopy("$sectionKey:table", title, tableText) }
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant)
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
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(Modifier.weight(0.32f), verticalAlignment = Alignment.CenterVertically) {
                        Text(spec.key, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f, false))
                        IconButton(onClick = { onInfo(spec) }, modifier = Modifier.size(24.dp)) {
                            Icon(Icons.Outlined.Info, contentDescription = "Info", modifier = Modifier.size(15.dp))
                        }
                    }
                    Text(
                        spec.hexSlice,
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

@Composable
fun DeliveryLabScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val captured by DeliveryReportStore.reports.collectAsState()
    val smsDelivers by IncomingCaptureStore.smsDelivers.collectAsState()
    val mmsEvents by IncomingCaptureStore.mmsEvents.collectAsState()

    val selected = remember { mutableStateMapOf<Long, Boolean>() }
    val copiedKeys = remember { mutableStateMapOf<String, Boolean>() }
    var activeInfo by remember { mutableStateOf<PduFieldSpec?>(null) }
    var protocol by remember { mutableStateOf(LabProtocol.STATUS_REPORT) }
    var filter by remember { mutableStateOf(LabFilter.ALL) }
    var exportFormat by remember { mutableStateOf(ExportFormat.TSV) }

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
        AlertDialog(
            onDismissRequest = { activeInfo = null },
            title = { Text("${spec.key} — ${spec.title}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("PDU Slice / Type: ${spec.hexSlice}", fontFamily = FontFamily.Monospace)
                    Text(spec.description)
                    Text(spec.specRef, style = MaterialTheme.typography.labelSmall)
                }
            },
            confirmButton = { TextButton(onClick = { activeInfo = null }) { Text("Close") } }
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
            Button(
                enabled = when (protocol) {
                    LabProtocol.STATUS_REPORT -> captured.isNotEmpty()
                    LabProtocol.SMS_DELIVER -> smsDelivers.isNotEmpty() || PduFieldCatalog.incomingSmsDeliverSpecs.isNotEmpty()
                    LabProtocol.MMS -> mmsEvents.isNotEmpty() || PduFieldCatalog.incomingMmsSpecs.isNotEmpty()
                },
                onClick = {
                    val exportText = when (protocol) {
                        LabProtocol.STATUS_REPORT -> {
                            val chosen = captured.filter { selected[it.id] == true }
                            if (chosen.isEmpty()) {
                                Toast.makeText(context, "Select at least one report", Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            when (exportFormat) {
                                ExportFormat.TSV -> chosen.joinToString("\n\n") { entry ->
                                    val hex = entry.rawPduHex
                                    if (!hex.isNullOrBlank()) {
                                        val r = StatusReportDecoder.decodeHex(hex)
                                        buildString {
                                            appendLine("To: ${entry.destination} | ${r.statusLabel} | MsgRef ${r.messageRef}")
                                            r.sections.forEach {
                                                appendLine("${it.label}\t${PduFieldCatalog.sliceFor(it.label, r.rawHex)}\t${it.value}")
                                            }
                                            append("RAW_PDU\t${r.rawHex}")
                                        }
                                    } else {
                                        "To: ${entry.destination}\nBody: ${entry.messageBody}\nStatus: Pending PDU callback"
                                    }
                                }
                                ExportFormat.JSON -> chosen.joinToString(prefix = "[\n", postfix = "\n]", separator = ",\n") { entry ->
                                    val hex = entry.rawPduHex
                                    if (!hex.isNullOrBlank()) {
                                        val r = StatusReportDecoder.decodeHex(hex)
                                        val fieldsJson = r.sections.joinToString(prefix = "[", postfix = "]") { sec ->
                                            val slice = PduFieldCatalog.sliceFor(sec.label, r.rawHex)
                                            "{\"field\":${escapeJson(sec.label)},\"slice\":${escapeJson(slice)},\"value\":${escapeJson(sec.value)}}"
                                        }
                                        "{\"id\":${entry.id},\"to\":${escapeJson(entry.destination)},\"status\":${escapeJson(r.statusLabel)},\"msgRef\":${r.messageRef},\"rawPdu\":${escapeJson(r.rawHex)},\"fields\":$fieldsJson}"
                                    } else {
                                        "{\"id\":${entry.id},\"to\":${escapeJson(entry.destination)},\"body\":${escapeJson(entry.messageBody)},\"status\":\"PENDING\"}"
                                    }
                                }
                            }
                        }
                        LabProtocol.SMS_DELIVER -> {
                            if (smsDelivers.isNotEmpty()) {
                                when (exportFormat) {
                                    ExportFormat.TSV -> smsDelivers.joinToString("\n") {
                                        "${it.id}\t${it.originator}\t${it.subscriptionId}\t${it.rawPduHex}\t${it.body}"
                                    }
                                    ExportFormat.JSON -> smsDelivers.joinToString(prefix = "[\n", postfix = "\n]", separator = ",\n") {
                                        "{\"id\":${it.id},\"origin\":${escapeJson(it.originator)},\"subId\":${it.subscriptionId},\"pdu\":${escapeJson(it.rawPduHex)},\"body\":${escapeJson(it.body)}}"
                                    }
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
                                    ExportFormat.TSV -> mmsEvents.joinToString("\n") {
                                        "${it.id}\t${it.messageType}\t${it.transactionId}\t${it.sizeBytes}\t${it.contentLocation}"
                                    }
                                    ExportFormat.JSON -> mmsEvents.joinToString(prefix = "[\n", postfix = "\n]", separator = ",\n") {
                                        "{\"id\":${it.id},\"type\":${escapeJson(it.messageType)},\"txId\":${escapeJson(it.transactionId)},\"size\":${it.sizeBytes},\"url\":${escapeJson(it.contentLocation)}}"
                                    }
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

        Row(
            modifier = Modifier.fillMaxWidth(),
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
            LabProtocol.SMS_DELIVER -> {
                if (smsDelivers.isNotEmpty()) {
                    smsDelivers.forEach { item ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("From: ${item.originator} • SIM ${item.subscriptionId}", style = MaterialTheme.typography.titleSmall)
                                Text(item.body, style = MaterialTheme.typography.bodyMedium)
                                Text(item.rawPduHex.ifBlank { "NO_RAW_PDU" }, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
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
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("${ev.messageType} • ${ev.sizeBytes} bytes", style = MaterialTheme.typography.titleSmall)
                                if (ev.transactionId.isNotBlank()) Text("TxID: ${ev.transactionId}", style = MaterialTheme.typography.bodySmall)
                                if (ev.contentLocation.isNotBlank()) Text("URL: ${ev.contentLocation}", style = MaterialTheme.typography.bodySmall)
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
                    modifier = Modifier.fillMaxWidth(),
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
                    ) {
                        Text("Toggle All")
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExportFormat.entries.forEach { fmt ->
                        FilterChip(
                            selected = exportFormat == fmt,
                            onClick = { exportFormat = fmt },
                            label = { Text(fmt.name) }
                        )
                    }
                }

                if (filteredReports.isEmpty()) {
                    Text(
                        "No delivery reports match the current filter. Send an SMS with Request Delivery Report enabled to inspect live PDUs.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                filteredReports.forEach { entry ->
                    val cardKey = "r_${entry.id}"
                    val rawHex = entry.rawPduHex

                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (rawHex.isNullOrBlank()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                        Checkbox(
                                            checked = selected[entry.id] == true,
                                            onCheckedChange = { selected[entry.id] = it }
                                        )
                                        Column {
                                            Text("To: ${entry.destination}", style = MaterialTheme.typography.titleSmall)
                                            Text("Sent • Awaiting SMS-STATUS-REPORT PDU", style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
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
                                val rows = remember(rawHex, decoded) {
                                    decoded.sections.map { sec ->
                                        PduRowData(
                                            field = sec.label,
                                            pduSlice = PduFieldCatalog.sliceFor(sec.label, decoded.rawHex),
                                            decodedValue = sec.value,
                                            colorTag = sec.color,
                                            spec = PduFieldCatalog.specFor(sec.label, decoded.rawHex)
                                        )
                                    }
                                }
                                val fullTableText = remember(rows, decoded) {
                                    buildString {
                                        appendLine("Field\tPDU Slice\tDecoded\tStatus")
                                        rows.forEach {
                                            appendLine("${it.field}\t${it.pduSlice}\t${it.decodedValue}\t${decoded.statusLabel}")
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
                                        Checkbox(
                                            checked = selected[entry.id] == true,
                                            onCheckedChange = { selected[entry.id] = it }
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
                                        desc = "Copy table",
                                        onClick = { triggerCopy("$cardKey:table", "Full Table", fullTableText) }
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant).padding(6.dp),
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
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(Modifier.weight(0.26f), verticalAlignment = Alignment.CenterVertically) {
                                            Text(row.field, color = tint, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f, false))
                                            IconButton(onClick = { activeInfo = row.spec }, modifier = Modifier.size(24.dp)) {
                                                Icon(Icons.Outlined.Info, contentDescription = "Info", modifier = Modifier.size(15.dp))
                                            }
                                        }
                                        Text(
                                            row.pduSlice,
                                            color = tint,
                                            fontFamily = FontFamily.Monospace,
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.weight(0.24f).clickable { triggerCopy("$rowKey:p", "${row.field} PDU", row.pduSlice) }
                                        )
                                        Text(
                                            row.decodedValue,
                                            style = MaterialTheme.typography.bodySmall,
                                            modifier = Modifier.weight(0.36f).clickable { triggerCopy("$rowKey:v", row.field, row.decodedValue) }
                                        )
                                        CopyStatusIcon(
                                            copied = copiedKeys["$rowKey:all"] == true,
                                            desc = "Copy row",
                                            onClick = { triggerCopy("$rowKey:all", "Row", "${row.field}\t${row.pduSlice}\t${row.decodedValue}") },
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

private data class PduRowData(
    val field: String,
    val pduSlice: String,
    val decodedValue: String,
    val colorTag: PduSectionColor,
    val spec: PduFieldSpec
)
