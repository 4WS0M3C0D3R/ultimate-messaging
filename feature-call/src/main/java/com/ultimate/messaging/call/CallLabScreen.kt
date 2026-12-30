package com.ultimate.messaging.call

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
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private fun copyText(context: Context, label: String, text: String) {
    try {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, "COPIED :)", Toast.LENGTH_SHORT).show()
    } catch (_: Exception) {
        Toast.makeText(context, "SORRY :(", Toast.LENGTH_SHORT).show()
    }
}

private fun directionColor(dir: CallDirection): Color = when (dir) {
    CallDirection.INCOMING -> Color(0xFF00E5FF)
    CallDirection.OUTGOING -> Color(0xFF00E676)
    CallDirection.MISSED, CallDirection.REJECTED, CallDirection.BLOCKED -> Color(0xFFFF5252)
    else -> Color(0xFFFFCA28)
}

@Composable
private fun rfMetricColor(cell: CellTowerSnapshot, defaultColor: Color): Color {
    val dbm = cell.rsrpOrDbm ?: return defaultColor
    return when {
        dbm >= -95 -> Color(0xFF00E676)
        dbm >= -110 -> Color(0xFFFFCA28)
        else -> Color(0xFFFF5252)
    }
}

@Composable
private fun CallPill(text: String, color: Color) {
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
fun CallLabScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val records by CallCaptureStore.records.collectAsState()
    var filter by remember { mutableStateOf(CallLabFilter.ALL) }
    val netCtx = remember(records.size) { LocalRfCollector.captureNetworkContext(context) }
    var exportFormat by remember { mutableStateOf(CallExportFormat.TSV) }
    val expandedCards = remember { mutableStateMapOf<Long, Boolean>() }
    val expandedRf = remember { mutableStateMapOf<Long, Boolean>() }
    val expandedTrace = remember { mutableStateMapOf<Long, Boolean>() }

    var showTraceDialog by remember { mutableStateOf(false) }
    var traceInput by remember { mutableStateOf("") }
    var traceHandle by remember { mutableStateOf("+91") }

    val filtered = remember(records, filter) {
        when (filter) {
            CallLabFilter.ALL -> records
            CallLabFilter.INCOMING -> records.filter { it.direction == CallDirection.INCOMING }
            CallLabFilter.OUTGOING -> records.filter { it.direction == CallDirection.OUTGOING }
            CallLabFilter.FAILED -> records.filter {
                it.direction in setOf(CallDirection.MISSED, CallDirection.REJECTED, CallDirection.BLOCKED)
            }
            CallLabFilter.WITH_RF -> records.filter { it.rfSnapshots.isNotEmpty() }
            CallLabFilter.PRIVILEGED -> records.filter { it.radioTraceLines.isNotEmpty() }
        }
    }

    if (showTraceDialog) {
        AlertDialog(
            onDismissRequest = { showTraceDialog = false },
            title = { Text("Paste SIP / Q.850 / Modem Trace") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = traceHandle,
                        onValueChange = { traceHandle = it },
                        label = { Text("Handle / Number") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = traceInput,
                        onValueChange = { traceInput = it },
                        label = { Text("Raw Trace / Cause Code") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val cause = CauseCodeDecoder.decodeManualTrace(traceInput)
                    val rf = LocalRfCollector.captureSnapshot(context, "MANUAL")
                    CallCaptureStore.addRecord(
                        CallTelemetryRecord(
                            id = 0L,
                            source = "MANUAL_TRACE",
                            direction = CallDirection.UNKNOWN,
                            handle = traceHandle,
                            normalizedNumber = traceHandle.replace(Regex("[^+0-9]"), ""),
                            timing = CallTiming(initiatedMs = System.currentTimeMillis()),
                            disconnectCause = cause,
                            rfSnapshots = rf,
                            rawTrace = traceInput
                        )
                    )
                    traceInput = ""
                    showTraceDialog = false
                }) { Text("Decode & Add") }
            },
            dismissButton = { TextButton(onClick = { showTraceDialog = false }) { Text("Cancel") } }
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
                Text("Call & RF Lab", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Records: ${records.size} • Local Serving RF + Cause Decoder",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = { CallCaptureStore.clearAll() }) {
                Icon(Icons.Outlined.DeleteSweep, contentDescription = "Clear")
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(onClick = {
                val imported = CallLogImporter.importRecent(context, 40)
                CallCaptureStore.addAllDeduped(imported)
                Toast.makeText(context, "Imported ${imported.size} call log entries", Toast.LENGTH_SHORT).show()
            }) { Text("Sync CallLog") }

            OutlinedButton(onClick = {
                scope.launch {
                    val (rf, combinedTrace) = withContext(Dispatchers.IO) {
                        val snapshot = LocalRfCollector.captureSnapshot(context, "LIVE")
                        val trace = PrivilegedRadioParser.captureIncomingCallTrace(context, 120)
                        snapshot to trace
                    }
                    CallCaptureStore.addRecord(
                        CallTelemetryRecord(
                            id = 0L,
                            source = "LIVE",
                            direction = CallDirection.UNKNOWN,
                            handle = "LOCAL_RF_SNAPSHOT",
                            normalizedNumber = "",
                            timing = CallTiming(initiatedMs = System.currentTimeMillis()),
                            rfSnapshots = rf,
                            radioTraceLines = combinedTrace
                        )
                    )
                    Toast.makeText(
                        context,
                        "Captured ${rf.size} cell(s), ${combinedTrace.size} log lines",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }) { Text("Snapshot RF") }


            OutlinedButton(onClick = { showTraceDialog = true }) { Text("Trace") }

            Button(
                enabled = filtered.isNotEmpty(),
                onClick = {
                    val out = when (exportFormat) {
                        CallExportFormat.TSV -> buildString {
                            appendLine("ID\tSource\tDirection\tHandle\tMeta\tTalkSec\tCause\tRF_Count\tPrimary_Tower_Key\tRSRP_dBm\tSINR")
                            filtered.forEach { r ->
                                val top = r.rfSnapshots.firstOrNull()
                                val talkSec = r.timing.talkDurationMs?.div(1000) ?: 0L
                                appendLine("${r.id}\t${r.source}\t${r.direction}\t${r.handle}\t${r.carrierName}\t${talkSec}\t${r.disconnectCause?.rawCode.orEmpty()}\t${r.rfSnapshots.size}\t${top?.towerKey.orEmpty()}\t${top?.rsrpOrDbm ?: ""}\t${top?.sinrDb ?: top?.sinrOrCqi ?: ""}")
                            }
                        }
                        CallExportFormat.JSON -> filtered.joinToString(prefix = "[\n", postfix = "\n]", separator = ",\n") { r ->
                            val key = r.rfSnapshots.firstOrNull()?.towerKey.orEmpty()
                            "{\"id\":${r.id},\"source\":\"${r.source}\",\"dir\":\"${r.direction}\",\"handle\":\"${r.handle}\",\"cause\":\"${r.disconnectCause?.rawCode.orEmpty()}\",\"rfCount\":${r.rfSnapshots.size},\"primaryTower\":\"$key\"}"
                        }
                    }
                    copyText(context, "Call Lab Export", out)
                }
            ) { Text("Export ${exportFormat.name}") }
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CallLabFilter.entries.forEach { f ->
                FilterChip(
                    selected = filter == f,
                    onClick = { filter = f },
                    label = { Text(f.name) }
                )
            }
            CallExportFormat.entries.forEach { fmt ->
                FilterChip(
                    selected = exportFormat == fmt,
                    onClick = { exportFormat = fmt },
                    label = { Text(fmt.name) }
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF00E5FF).copy(alpha = 0.08f), RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "NET: ${netCtx.activeTransport}" +
                    (if (netCtx.interfaceName.isNotBlank()) " (${netCtx.interfaceName})" else "") +
                    (if (netCtx.operatorMccMnc.isNotBlank()) " • ${netCtx.operatorMccMnc}" else "") +
                    (if (netCtx.isRoaming) " • ROAM" else "") +
                    (if (netCtx.dnsServers.isNotEmpty()) " • DNS:${netCtx.dnsServers.first()}" else ""),
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = Color(0xFF00E5FF),
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = {
                    copyText(
                        context,
                        "Network Context",
                        "transport=${netCtx.activeTransport} iface=${netCtx.interfaceName} " +
                            "mccMnc=${netCtx.operatorMccMnc} roaming=${netCtx.isRoaming} " +
                            "metered=${netCtx.isMetered} dns=${netCtx.dnsServers.joinToString(",")}"
                    )
                },
                modifier = Modifier.size(24.dp)
            ) {
                Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy Net", modifier = Modifier.size(14.dp))
            }
        }

        if (filtered.isEmpty()) {
            Text(
                "No call telemetry records yet. Tap Sync CallLog, Snapshot RF (captures your local serving & neighboring towers), or Trace to decode a Q.850/SIP code.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        filtered.forEach { rec ->
            val tint = directionColor(rec.direction)
            val isExpanded = expandedCards[rec.id] ?: true
            val isRfOpen = expandedRf[rec.id] == true
            val isTraceOpen = expandedTrace[rec.id] == true

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, tint.copy(alpha = 0.55f), RoundedCornerShape(12.dp)),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { expandedCards[rec.id] = !isExpanded },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(rec.handle, style = MaterialTheme.typography.titleMedium, color = tint)
                            Text(
                                "${rec.source} • Pres: ${rec.presentation}" +
                                    if (rec.features.isNotEmpty()) " • ${rec.features.joinToString("/")}" else "",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        CallPill(rec.direction.name, tint)
                        IconButton(onClick = { expandedCards[rec.id] = !isExpanded }, modifier = Modifier.size(32.dp)) {
                            Icon(
                                imageVector = if (isExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                contentDescription = "Toggle"
                            )
                        }
                    }

                    AnimatedVisibility(visible = isExpanded) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            val metaParts = buildList {
                                if (rec.carrierName.isNotBlank()) add(rec.carrierName)
                                if (rec.simSlotIndex >= 0) add("SIM ${rec.simSlotIndex + 1}")
                                if (rec.bearerType.isNotBlank()) add(rec.bearerType)
                                if (rec.networkOperatorMccMnc.isNotBlank()) add(rec.networkOperatorMccMnc)
                                if (rec.isRoaming) add("ROAMING")
                                if (rec.geocodedLocation.isNotBlank()) add(rec.geocodedLocation)
                            }
                            if (metaParts.isNotEmpty()) {
                                Text(
                                    "Meta: ${metaParts.joinToString(" • ")}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (rec.isRoaming) Color(0xFFFFCA28) else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            rec.timing.initiatedMs?.let { ts ->
                                val fmt = java.text.DateFormat.getDateTimeInstance(
                                    java.text.DateFormat.SHORT,
                                    java.text.DateFormat.MEDIUM
                                ).format(java.util.Date(ts))
                                Text(
                                    "Time: $fmt",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            val timings = buildList {
                                rec.timing.postDialDelayMs?.let { add("PDD: ${it}ms") }
                                rec.timing.ringToAnswerMs?.let { add("Ring→Ans: ${it}ms") }
                                rec.timing.talkDurationMs?.let { add("Talk: ${it / 1000}s") }
                            }
                            if (timings.isNotEmpty()) {
                                Text(timings.joinToString(" • "), style = MaterialTheme.typography.bodySmall, color = tint)
                            }
                            rec.disconnectCause?.let { c ->
                                HorizontalDivider()
                                Text("Cause: ${c.rawCode} (${c.standard}) — ${c.label}", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall, color = Color(0xFFFFCA28))
                                Text(c.description, style = MaterialTheme.typography.labelSmall)
                            }

                            if (rec.rfSnapshots.isNotEmpty()) {
                                HorizontalDivider()
                                Row(
                                    modifier = Modifier.fillMaxWidth().clickable { expandedRf[rec.id] = !isRfOpen },
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        "Local Serving & Neighbor RF (${rec.rfSnapshots.size}) ${if (isRfOpen) "▲" else "▼"}",
                                        color = Color(0xFF00E5FF),
                                        fontWeight = FontWeight.SemiBold,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                AnimatedVisibility(visible = isRfOpen) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(Color(0xFF00E5FF).copy(alpha = 0.08f), RoundedCornerShape(8.dp))
                                            .padding(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        rec.rfSnapshots.forEach { cell ->
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        "${if (cell.isRegistered) "[SERVING]" else "[NEIGHBOR]"} ${cell.towerKey}",
                                                        fontFamily = FontFamily.Monospace,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = if (cell.isRegistered) Color(0xFF00E676) else MaterialTheme.colorScheme.onSurface
                                                    )
                                                    val baseMetricColor = if (cell.isRegistered) Color(0xFF00E676) else MaterialTheme.colorScheme.onSurfaceVariant
                                                    Text(
                                                        "RSRP/dBm: ${cell.rsrpOrDbm ?: "—"} | RSRQ: ${cell.rsrq ?: "—"} | SINR/CQI: ${cell.sinrDb ?: cell.sinrOrCqi ?: "—"} | Bars: ${cell.levelBars ?: "—"} | ARFCN: ${cell.arfcn.ifBlank { "—" }} | TA: ${cell.timingAdvance ?: "—"}",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = rfMetricColor(cell, baseMetricColor)
                                                    )
                                                }
                                                IconButton(
                                                    onClick = { copyText(context, "Tower Key", cell.towerKey) },
                                                    modifier = Modifier.size(28.dp)
                                                ) {
                                                    Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy Tower Key", modifier = Modifier.size(16.dp))
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            if (rec.radioTraceLines.isNotEmpty() || rec.rawTrace.isNotBlank()) {
                                HorizontalDivider()
                                Text(
                                    "Radio / Trace Lines (${rec.radioTraceLines.size + if (rec.rawTrace.isNotBlank()) 1 else 0}) ${if (isTraceOpen) "▲" else "▼"}",
                                    color = Color(0xFFEA80FC),
                                    fontWeight = FontWeight.SemiBold,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.clickable { expandedTrace[rec.id] = !isTraceOpen }
                                )
                                AnimatedVisibility(visible = isTraceOpen) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(Color(0xFFEA80FC).copy(alpha = 0.08f), RoundedCornerShape(8.dp))
                                            .padding(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        if (rec.rawTrace.isNotBlank()) {
                                            Text(rec.rawTrace, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                                        }
                                        rec.radioTraceLines.forEach { line ->
                                            Text(line, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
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