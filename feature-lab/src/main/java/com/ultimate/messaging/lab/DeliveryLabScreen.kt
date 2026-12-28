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
import androidx.compose.material.icons.outlined.DeleteOutline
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
import com.ultimate.messaging.pdu.PduSectionColor
import com.ultimate.messaging.pdu.StatusReportDecoder
import kotlinx.coroutines.delay

private enum class ExportFormat { TSV, JSON }

private sealed class LabCaptureItem(
    val key: String,
    val rawId: Long,
    val protocol: LabProtocol,
    val typeBadge: String,
    val typeColor: Color,
    val statusBadge: String,
    val statusColor: Color
) {
    data class StatusReport(
        val id: Long,
        val destination: String,
        val messageBody: String,
        val rawPduHex: String?,
        val statusCode: Int?,
        val badgeText: String
    ) : LabCaptureItem(
        key = "sr_$id",
        rawId = id,
        protocol = LabProtocol.STATUS_REPORT,
        typeBadge = if (rawPduHex.isNullOrBlank()) "SMS SENT" else "STATUS REPORT",
        typeColor = if (rawPduHex.isNullOrBlank()) Color(0xFFFFCA28) else Color(0xFF00E676),
        statusBadge = if (rawPduHex.isNullOrBlank()) "WAITING" else badgeText,
        statusColor = statusBadgeColor(statusCode)
    )

    data class SmsDeliver(
        val id: Long,
        val originator: String,
        val body: String,
        val subscriptionId: Int,
        val rawPduHex: String
    ) : LabCaptureItem(
        key = "sms_$id",
        rawId = id,
        protocol = LabProtocol.SMS_DELIVER,
        typeBadge = "SMS-DELIVER",
        typeColor = Color(0xFF00E5FF),
        statusBadge = if (rawPduHex.isNotBlank()) "DECODED" else "PARTIAL",
        statusColor = if (rawPduHex.isNotBlank()) Color(0xFF00E676) else Color(0xFFFFB300)
    )

    data class MmsEvent(
        val id: Long,
        val messageType: String,
        val transactionId: String,
        val contentLocation: String,
        val sizeBytes: Long
    ) : LabCaptureItem(
        key = "mms_$id",
        rawId = id,
        protocol = LabProtocol.MMS,
        typeBadge = "MMS / WAP",
        typeColor = Color(0xFFEA80FC),
        statusBadge = if (messageType.contains("notification", ignoreCase = true)) "WAITING" else "WAP-PUSH",
        statusColor = if (messageType.contains("notification", ignoreCase = true)) Color(0xFFFFCA28) else Color(0xFF64B5F6)
    )
}

private fun statusBadgeColor(code: Int?): Color = when {
    code == null -> Color(0xFFFFCA28)
    code == 0x00 || code in 0x01..0x1F -> Color(0xFF00E676)
    code in 0x20..0x2F -> Color(0xFFFFB300)
    code in 0x40..0x6F -> Color(0xFFFF5252)
    else -> Color(0xFF90A4AE)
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

private fun copyWithToast(context: Context, label: String, text: String): Boolean = try {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "COPIED :)", Toast.LENGTH_SHORT).show()
    true
} catch (_: Exception) {
    Toast.makeText(context, "SORRY :(", Toast.LENGTH_SHORT).show()
    false
}

private fun buildColorCodedHex(rawHex: String): AnnotatedString {
    val clean = rawHex.replace(Regex("[^0-9A-Fa-f]"), "").uppercase()
    if (clean.isEmpty()) return AnnotatedString("NO_RAW_PDU")
    return buildAnnotatedString {
        fun appendSlice(start: Int, len: Int, color: Color) {
            if (start >= clean.length || len <= 0) return
            val end = (start + len).coerceAtMost(clean.length)
            withStyle(SpanStyle(color = color, fontWeight = FontWeight.SemiBold)) {
                append(clean.substring(start, end))
            }
        }
        appendSlice(0, 6, PduSectionColor.CYAN.toComposeColor())
        appendSlice(6, 2, PduSectionColor.BLUE.toComposeColor())
        appendSlice(8, 2, PduSectionColor.MAGENTA.toComposeColor())
        appendSlice(10, 14, PduSectionColor.AMBER.toComposeColor())
        appendSlice(24, 14, PduSectionColor.BLUE.toComposeColor())
        appendSlice(38, 14, PduSectionColor.CYAN.toComposeColor())
        if (clean.length > 52) {
            appendSlice(52, clean.length - 54, PduSectionColor.MUTED.toComposeColor())
            appendSlice((clean.length - 2).coerceAtLeast(52), 2, PduSectionColor.EMERALD.toComposeColor())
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
fun DeliveryLabScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val captured by DeliveryReportStore.reports.collectAsState()
    val smsDelivers by IncomingCaptureStore.smsDelivers.collectAsState()
    val mmsEvents by IncomingCaptureStore.mmsEvents.collectAsState()

    val selected = remember { mutableStateMapOf<String, Boolean>() }
    val expandedCards = remember { mutableStateMapOf<String, Boolean>() }
    val copiedKeys = remember { mutableStateMapOf<String, Boolean>() }
    var activeInfo by remember { mutableStateOf<PduFieldSpec?>(null) }
    var filter by remember { mutableStateOf(LabProtocol.ALL) }
    var exportFormat by remember { mutableStateOf(ExportFormat.TSV) }
    var showHexInjector by remember { mutableStateOf(false) }
    var injectTarget by remember { mutableStateOf(LabProtocol.STATUS_REPORT) }
    var hexInput by remember { mutableStateOf("") }
    var hexDest by remember { mutableStateOf("+91") }

    val allItems = remember(captured, smsDelivers, mmsEvents) {
        buildList {
            captured.forEach {
                add(
                    LabCaptureItem.StatusReport(
                        id = it.id,
                        destination = it.destination,
                        messageBody = it.messageBody,
                        rawPduHex = it.rawPduHex,
                        statusCode = it.statusCode,
                        badgeText = it.statusBadge
                    )
                )
            }
            smsDelivers.forEach {
                add(
                    LabCaptureItem.SmsDeliver(
                        id = it.id,
                        originator = it.originator,
                        body = it.body,
                        subscriptionId = it.subscriptionId,
                        rawPduHex = it.rawPduHex
                    )
                )
            }
            mmsEvents.forEach {
                add(
                    LabCaptureItem.MmsEvent(
                        id = it.id,
                        messageType = it.messageType,
                        transactionId = it.transactionId,
                        contentLocation = it.contentLocation,
                        sizeBytes = it.sizeBytes
                    )
                )
            }
        }
    }

    val visibleItems = remember(allItems, filter) {
        if (filter == LabProtocol.ALL) allItems else allItems.filter { it.protocol == filter }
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

    fun deleteItem(item: LabCaptureItem) {
        when (item) {
            is LabCaptureItem.StatusReport -> DeliveryReportStore.delete(item.rawId)
            is LabCaptureItem.SmsDeliver -> IncomingCaptureStore.deleteSmsDeliver(item.rawId)
            is LabCaptureItem.MmsEvent -> IncomingCaptureStore.deleteMmsEvent(item.rawId)
        }
        selected.remove(item.key)
        expandedCards.remove(item.key)
        Toast.makeText(context, "Deleted ${item.typeBadge}", Toast.LENGTH_SHORT).show()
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
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(LabProtocol.STATUS_REPORT, LabProtocol.SMS_DELIVER, LabProtocol.MMS).forEach { target ->
                            FilterChip(
                                selected = injectTarget == target,
                                onClick = { injectTarget = target },
                                label = { Text(target.label) }
                            )
                        }
                    }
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
                    when (injectTarget) {
                        LabProtocol.STATUS_REPORT -> DeliveryReportStore.recordDeliveryPdu(hexDest, "Manual PDU", clean)
                        LabProtocol.SMS_DELIVER -> IncomingCaptureStore.recordSmsDeliver(hexDest, "Manual PDU", -1, clean)
                        LabProtocol.MMS -> IncomingCaptureStore.recordMmsEvent("manual-wap", "", hexDest, "", (clean.length / 2).toLong(), -1, clean)
                        else -> Unit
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
                    "SR/Sent: ${captured.size} • SMS-DELIVER: ${smsDelivers.size} • MMS: ${mmsEvents.size}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { showHexInjector = true }) { Text("Hex") }
                IconButton(onClick = {
                    when (filter) {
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
                    Toast.makeText(context, "Cleared ${filter.label}", Toast.LENGTH_SHORT).show()
                }) {
                    Icon(Icons.Outlined.DeleteSweep, contentDescription = "Clear filtered")
                }
                Button(
                    enabled = visibleItems.isNotEmpty(),
                    onClick = {
                        val chosen = visibleItems.filter { selected[it.key] == true }
                        val targetList = if (chosen.isNotEmpty()) chosen else visibleItems
                        val exportText = targetList.joinToString("\n") { item ->
                            when (item) {
                                is LabCaptureItem.StatusReport -> "${item.typeBadge}\t${item.destination}\t${item.statusBadge}\t${item.rawPduHex.orEmpty()}\t${item.messageBody}"
                                is LabCaptureItem.SmsDeliver -> "${item.typeBadge}\t${item.originator}\tSIM:${item.subscriptionId}\t${item.rawPduHex}\t${item.body}"
                                is LabCaptureItem.MmsEvent -> "${item.typeBadge}\t${item.messageType}\t${item.transactionId}\t${item.sizeBytes}\t${item.contentLocation}"
                            }
                        }
                        triggerCopy("export_${filter.name}", "Export (${exportFormat.name})", exportText)
                    }
                ) {
                    Text("Export")
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LabProtocol.entries.forEach { item ->
                FilterChip(
                    selected = filter == item,
                    onClick = { filter = item },
                    label = { Text(item.label) }
                )
            }
            OutlinedButton(onClick = {
                val allSelected = visibleItems.isNotEmpty() && visibleItems.all { selected[it.key] == true }
                visibleItems.forEach { selected[it.key] = !allSelected }
            }) { Text("Toggle All") }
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

        if (visibleItems.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("No captures yet for ${filter.label}", style = MaterialTheme.typography.titleSmall)
                    OutlinedButton(onClick = {
                        DeliveryReportStore.recordDeliveryPdu("+918527212443", "hi test", PduFieldCatalog.sampleStatusReportHex)
                    }) {
                        Text("Load Sample Status Report")
                    }
                }
            }
        }

        visibleItems.forEach { item ->
            val expanded = expandedCards[item.key] ?: false
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, item.typeColor.copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Compact informative header
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { expandedCards[item.key] = !expanded },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = selected[item.key] == true,
                                onCheckedChange = { selected[item.key] = it }
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    StatusPill(item.typeBadge, item.typeColor)
                                    StatusPill(item.statusBadge, item.statusColor)
                                }
                                when (item) {
                                    is LabCaptureItem.StatusReport -> Text("To: ${item.destination}", style = MaterialTheme.typography.bodySmall)
                                    is LabCaptureItem.SmsDeliver -> Text("From: ${item.originator} • SIM ${item.subscriptionId}", style = MaterialTheme.typography.bodySmall)
                                    is LabCaptureItem.MmsEvent -> Text("${item.messageType} • ${item.sizeBytes}B", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                        CopyStatusIcon(
                            copied = copiedKeys["${item.key}:copy"] == true,
                            desc = "Copy item",
                            onClick = {
                                val text = when (item) {
                                    is LabCaptureItem.StatusReport -> "To: ${item.destination}\n${item.messageBody}\n${item.rawPduHex.orEmpty()}"
                                    is LabCaptureItem.SmsDeliver -> "From: ${item.originator}\n${item.body}\n${item.rawPduHex}"
                                    is LabCaptureItem.MmsEvent -> "${item.messageType}\nTxID: ${item.transactionId}\nURL: ${item.contentLocation}"
                                }
                                triggerCopy("${item.key}:copy", item.typeBadge, text)
                            }
                        )
                        IconButton(onClick = { deleteItem(item) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete item", tint = Color(0xFFFF5252), modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = { expandedCards[item.key] = !expanded }, modifier = Modifier.size(32.dp)) {
                            Icon(
                                imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                contentDescription = if (expanded) "Collapse" else "Expand"
                            )
                        }
                    }

                    // Detailed breakout inside body
                    AnimatedVisibility(visible = expanded) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            HorizontalDivider()
                            when (item) {
                                is LabCaptureItem.StatusReport -> {
                                    if (item.messageBody.isNotBlank()) {
                                        Text("Sent: ${item.messageBody}", style = MaterialTheme.typography.bodySmall)
                                    }
                                    val hex = item.rawPduHex
                                    if (hex.isNullOrBlank()) {
                                        Text("Awaiting SMS-STATUS-REPORT PDU callback.", style = MaterialTheme.typography.bodySmall, color = Color(0xFFFFCA28))
                                    } else {
                                        val decoded = remember(hex) { StatusReportDecoder.decodeHex(hex) }
                                        decoded.sections.forEach { sec ->
                                            val spec = PduFieldCatalog.specFor(sec.label, decoded.rawHex)
                                            val tint = sec.color.toComposeColor()
                                            Row(
                                                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(sec.label, color = tint, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(0.32f))
                                                Text(PduFieldCatalog.sliceFor(sec.label, decoded.rawHex), color = tint, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(0.26f))
                                                Text(sec.value, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(0.34f))
                                                IconButton(onClick = { activeInfo = spec }, modifier = Modifier.size(22.dp)) {
                                                    Icon(Icons.Outlined.Info, contentDescription = "Info", modifier = Modifier.size(14.dp))
                                                }
                                            }
                                        }
                                        Text(
                                            buildColorCodedHex(decoded.rawHex),
                                            fontFamily = FontFamily.Monospace,
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.clickable { triggerCopy("${item.key}:hex", "RAW PDU", decoded.rawHex) }
                                        )
                                    }
                                }
                                is LabCaptureItem.SmsDeliver -> {
                                    Text(item.body, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        buildColorCodedHex(item.rawPduHex),
                                        fontFamily = FontFamily.Monospace,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.clickable { triggerCopy("${item.key}:hex", "SMS-DELIVER PDU", item.rawPduHex) }
                                    )
                                }
                                is LabCaptureItem.MmsEvent -> {
                                    if (item.transactionId.isNotBlank()) Text("TxID: ${item.transactionId}", style = MaterialTheme.typography.bodySmall)
                                    if (item.contentLocation.isNotBlank()) Text("URL: ${item.contentLocation}", style = MaterialTheme.typography.bodySmall, color = Color(0xFFFF5252))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}