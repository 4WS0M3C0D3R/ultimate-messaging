package com.ultimate.messaging.specialsms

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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Send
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

private fun copyToClip(context: Context, label: String, text: String) {
    try {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, "COPIED :)", Toast.LENGTH_SHORT).show()
    } catch (_: Exception) {
        Toast.makeText(context, "COPY FAILED", Toast.LENGTH_SHORT).show()
    }
}

@Composable
fun SpecialSmsScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val history by SpecialSmsDispatcher.history.collectAsState()

    var selectedType by remember { mutableStateOf(SpecialSmsType.FLASH_CLASS_0) }
    var destination by remember { mutableStateOf("") }
    var smscAddress by remember { mutableStateOf("") }
    var subIdText by remember { mutableStateOf("-1") }
    var body by remember { mutableStateOf("") }
    var rawHexPayload by remember { mutableStateOf("") }
    var destPortText by remember { mutableStateOf("") }
    var srcPortText by remember { mutableStateOf("") }
    var pidHex by remember { mutableStateOf("00") }
    var dcsHex by remember { mutableStateOf("10") }
    var udhHex by remember { mutableStateOf("") }
    var encoding by remember { mutableStateOf(SmsEncoding.GSM_7BIT) }
    var validity by remember { mutableStateOf(ValidityPeriodPreset.NONE) }
    var requestStatusReport by remember { mutableStateOf(true) }
    var rejectDuplicates by remember { mutableStateOf(false) }
    var replyPath by remember { mutableStateOf(false) }
    var useBinaryApi by remember { mutableStateOf(false) }
    var isMultipart by remember { mutableStateOf(false) }
    var showAdvanced by remember { mutableStateOf(true) }
    var lastStatus by remember { mutableStateOf("") }

    val currentRequest = SpecialSmsRequest(
        type = selectedType,
        destination = destination,
        smscAddress = smscAddress,
        subscriptionId = subIdText.toIntOrNull() ?: -1,
        body = body,
        rawHexPayload = rawHexPayload,
        destPort = destPortText.toIntOrNull(),
        srcPort = srcPortText.toIntOrNull(),
        pid = pidHex.toIntOrNull(16) ?: selectedType.defaultPid,
        dcs = dcsHex.toIntOrNull(16) ?: selectedType.defaultDcs,
        encoding = encoding,
        validityPeriod = validity,
        requestStatusReport = requestStatusReport,
        rejectDuplicates = rejectDuplicates,
        replyPath = replyPath,
        udhHex = udhHex,
        useBinaryDataApi = useBinaryApi,
        isMultipart = isMultipart
    )

    val pduPreview = remember(currentRequest) {
        SpecialSmsDispatcher.buildPduPreview(currentRequest)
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
                Text("Special SMS", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "All 3GPP TS 23.040 & SmsManager inputs",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (history.isNotEmpty()) {
                IconButton(onClick = { SpecialSmsDispatcher.clearHistory() }) {
                    Icon(Icons.Outlined.DeleteSweep, contentDescription = "Clear history")
                }
            }
        }

        // SMS Type presets
        Text("Message Type", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SpecialSmsType.entries.forEach { t ->
                FilterChip(
                    selected = selectedType == t,
                    onClick = {
                        selectedType = t
                        pidHex = "%02X".format(t.defaultPid)
                        dcsHex = "%02X".format(t.defaultDcs)
                        destPortText = t.defaultPort?.toString().orEmpty()
                        useBinaryApi = (t == SpecialSmsType.PORT_16BIT_DATA || t == SpecialSmsType.WAP_PUSH)
                    },
                    label = { Text(t.label) }
                )
            }
        }
        Text(
            selectedType.description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary
        )

        // Core addressing
        OutlinedTextField(
            value = destination,
            onValueChange = { destination = it },
            label = { Text("Destination Number (TP-DA)") },
            placeholder = { Text("+919876543210") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            modifier = Modifier.fillMaxWidth()
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = smscAddress,
                onValueChange = { smscAddress = it },
                label = { Text("SMSC (blank = default)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                modifier = Modifier.weight(1.4f)
            )
            OutlinedTextField(
                value = subIdText,
                onValueChange = { subIdText = it },
                label = { Text("SIM subId") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(0.6f)
            )
        }

        // Payload
        OutlinedTextField(
            value = body,
            onValueChange = { body = it },
            label = { Text("Text Message Body (${body.length} chars)") },
            minLines = 2,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = rawHexPayload,
            onValueChange = { rawHexPayload = it },
            label = { Text("Raw Hex Payload (optional, overrides body for binary)") },
            placeholder = { Text("48656C6C6F") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        // Collapsible Advanced 3GPP Controls
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { showAdvanced = !showAdvanced }
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "3GPP Header Fields (PID / DCS / UDH / Ports / Flags) ${if (showAdvanced) "▲" else "▼"}",
                style = MaterialTheme.typography.labelLarge,
                color = Color(0xFF00E5FF)
            )
        }

        AnimatedVisibility(visible = showAdvanced) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = pidHex,
                        onValueChange = { pidHex = it.take(2) },
                        label = { Text("TP-PID (hex)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = dcsHex,
                        onValueChange = { dcsHex = it.take(2) },
                        label = { Text("TP-DCS (hex)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = destPortText,
                        onValueChange = { destPortText = it },
                        label = { Text("Dst Port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = srcPortText,
                        onValueChange = { srcPortText = it },
                        label = { Text("Src Port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }

                OutlinedTextField(
                    value = udhHex,
                    onValueChange = { udhHex = it },
                    label = { Text("UDH Hex (optional, e.g. 050003CC0201)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text("Encoding", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SmsEncoding.entries.forEach { enc ->
                        FilterChip(
                            selected = encoding == enc,
                            onClick = { encoding = enc },
                            label = { Text(enc.label) }
                        )
                    }
                }

                Text("Validity Period (TP-VP)", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ValidityPeriodPreset.entries.forEach { vp ->
                        FilterChip(
                            selected = validity == vp,
                            onClick = { validity = vp },
                            label = { Text(vp.label) }
                        )
                    }
                }

                ToggleRow("Request Status Report (TP-SRR)", requestStatusReport) { requestStatusReport = it }
                ToggleRow("Reject Duplicates (TP-RD)", rejectDuplicates) { rejectDuplicates = it }
                ToggleRow("Reply Path (TP-RP)", replyPath) { replyPath = it }
                ToggleRow("Use Binary Data API (sendDataMessage)", useBinaryApi) { useBinaryApi = it }
                ToggleRow("Multipart (sendMultipartTextMessage)", isMultipart) { isMultipart = it }
            }
        }

        // PDU Preview Card
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Color(0xFF00E5FF).copy(alpha = 0.5f), RoundedCornerShape(10.dp)),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
        ) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("PDU Header Preview", style = MaterialTheme.typography.labelMedium, color = Color(0xFF00E5FF))
                    IconButton(onClick = { copyToClip(context, "PDU Preview", pduPreview) }) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy PDU Preview")
                    }
                }
                Text(
                    pduPreview,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }

        // Send Actions
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                modifier = Modifier.weight(1f),
                onClick = {
                    val result = SpecialSmsDispatcher.send(context, currentRequest)
                    lastStatus = result
                    Toast.makeText(context, result, Toast.LENGTH_SHORT).show()
                }
            ) {
                Icon(Icons.Outlined.Send, contentDescription = null)
                Text("  Dispatch Special SMS")
            }
            OutlinedButton(onClick = { copyToClip(context, "PDU Preview", pduPreview) }) {
                Text("Copy Hex")
            }
        }

        if (lastStatus.isNotBlank()) {
            Text(
                lastStatus,
                style = MaterialTheme.typography.bodySmall,
                color = if (lastStatus.startsWith("SENT")) Color(0xFF00E676) else Color(0xFFFF5252),
                fontWeight = FontWeight.SemiBold
            )
        }

        // Recent History
        if (history.isNotEmpty()) {
            HorizontalDivider()
            Text("Dispatch History (${history.size})", style = MaterialTheme.typography.titleSmall)
            history.forEach { entry ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${entry.typeLabel} → ${entry.destination}", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
                        Text(entry.summary, style = MaterialTheme.typography.labelSmall, color = Color(0xFFFFCA28))
                        Text(entry.pduPreviewHex, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}