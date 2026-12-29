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
import androidx.compose.material.icons.outlined.WarningAmber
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

    // MMS & WSP builder controls
    var mmsKind by remember { mutableStateOf(MmsMessageKind.NOTIFICATION_IND) }
    var mmsTransactionId by remember { mutableStateOf("1234") }
    var mmsVersionHex by remember { mutableStateOf("93") }
    var mmsCancelId by remember { mutableStateOf("") }
    var includeCustomCancelTag by remember { mutableStateOf(false) }
    var mmsContentLocation by remember { mutableStateOf("") }
    var mmsFrom by remember { mutableStateOf("") }
    var wrapInWspPush by remember { mutableStateOf(true) }
    var wspTidHex by remember { mutableStateOf("01") }
    var wspContentTypeHex by remember { mutableStateOf("B4") }

    var showAdvanced by remember { mutableStateOf(true) }
    var showMmsWspBuilder by remember { mutableStateOf(true) }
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
        pid = SpecialSmsDispatcher.parseHexByte(pidHex, selectedType.defaultPid),
        dcs = SpecialSmsDispatcher.parseHexByte(dcsHex, selectedType.defaultDcs),
        encoding = encoding,
        validityPeriod = validity,
        requestStatusReport = requestStatusReport,
        rejectDuplicates = rejectDuplicates,
        replyPath = replyPath,
        udhHex = udhHex,
        useBinaryDataApi = useBinaryApi,
        isMultipart = isMultipart,
        wrapInWspPush = wrapInWspPush,
        wspTransactionId = SpecialSmsDispatcher.parseHexByte(wspTidHex, 0x01),
        wspContentTypeCode = SpecialSmsDispatcher.parseHexByte(wspContentTypeHex, 0xB4),
        mmsKind = mmsKind,
        mmsTransactionId = mmsTransactionId,
        mmsVersionByte = SpecialSmsDispatcher.parseHexByte(mmsVersionHex, 0x93),
        mmsCancelId = mmsCancelId,
        includeCustomCancelTag = includeCustomCancelTag,
        mmsContentLocation = mmsContentLocation,
        mmsFrom = mmsFrom
    )

    val payloadHex = remember(currentRequest) {
        SpecialSmsDispatcher.bytesToHex(SpecialSmsDispatcher.buildBinaryPayload(currentRequest))
    }
    val pduPreview = remember(currentRequest) {
        SpecialSmsDispatcher.buildPduPreview(currentRequest)
    }
    val diagnostics = remember(currentRequest) {
        SpecialSmsDispatcher.buildDiagnostics(currentRequest)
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
                    "3GPP TS 23.040, WSP/MMS builder & SmsManager diagnostics",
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

        // Quick probe presets
        Text("Quick Presets", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(onClick = {
                selectedType = SpecialSmsType.MMS_NOTIFICATION_IND
                mmsKind = MmsMessageKind.NOTIFICATION_IND
                mmsTransactionId = "TX-${(1000..9999).random()}"
                mmsVersionHex = "93"
                mmsCancelId = ""
                includeCustomCancelTag = false
                wrapInWspPush = true
                useBinaryApi = true
                destPortText = "2948"
                pidHex = "%02X".format(selectedType.defaultPid)
                dcsHex = "%02X".format(selectedType.defaultDcs)
            }) {
                Text("Standard MMSN")
            }
            OutlinedButton(onClick = {
                val preset = currentRequest.asHushSmsPingPreset()
                selectedType = preset.type
                mmsKind = preset.mmsKind
                mmsTransactionId = preset.mmsTransactionId
                mmsVersionHex = "%02X".format(preset.mmsVersionByte)
                mmsCancelId = preset.mmsCancelId
                includeCustomCancelTag = preset.includeCustomCancelTag
                mmsContentLocation = ""
                useBinaryApi = true
                destPortText = "2948"
                pidHex = "%02X".format(selectedType.defaultPid)
                dcsHex = "%02X".format(selectedType.defaultDcs)
            }) {
                Text("HushSMS Ping Probe")
            }
            OutlinedButton(onClick = {
                selectedType = SpecialSmsType.LAB_LOOPBACK_MMS
                useBinaryApi = false
                destPortText = ""
            }) {
                Text("Lab Loopback")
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
                        useBinaryApi = (
                            t == SpecialSmsType.PORT_16BIT_DATA ||
                                t.category == SpecialTransportCategory.WAP_PUSH ||
                                t.category == SpecialTransportCategory.MMS_PROBES
                            )
                        if (t == SpecialSmsType.HUSHSMS_MMS_PING) {
                            mmsKind = MmsMessageKind.PING_SYNTHETIC
                            includeCustomCancelTag = true
                            if (mmsCancelId.isBlank()) mmsCancelId = "1234"
                        }
                    },
                    label = { Text(t.label) }
                )
            }
        }
        Text(
            selectedType.description,
            style = MaterialTheme.typography.bodySmall,
            color = if (selectedType.isSyntheticProbe) Color(0xFFFFCA28) else MaterialTheme.colorScheme.primary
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
            label = { Text("Raw Hex Payload (optional override)") },
            placeholder = { Text("8C829831323334008D93") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        // MMS & WSP Builder Section
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { showMmsWspBuilder = !showMmsWspBuilder }
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "MMS Header & WSP Push Builder ${if (showMmsWspBuilder) "▲" else "▼"}",
                style = MaterialTheme.typography.labelLarge,
                color = Color(0xFFFFCA28)
            )
        }

        AnimatedVisibility(visible = showMmsWspBuilder) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("MMS Message Type (0x8C)", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MmsMessageKind.entries.forEach { kind ->
                        FilterChip(
                            selected = mmsKind == kind,
                            onClick = { mmsKind = kind },
                            label = { Text(kind.label) }
                        )
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = mmsTransactionId,
                        onValueChange = { mmsTransactionId = it },
                        label = { Text("Transaction-Id (0x98)") },
                        singleLine = true,
                        modifier = Modifier.weight(1.2f)
                    )
                    OutlinedTextField(
                        value = mmsVersionHex,
                        onValueChange = { mmsVersionHex = it.take(2) },
                        label = { Text("Ver (0x8D)") },
                        singleLine = true,
                        modifier = Modifier.weight(0.8f)
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = mmsCancelId,
                        onValueChange = { mmsCancelId = it },
                        label = { Text("Custom Cancel-Id (0xBE)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = mmsContentLocation,
                        onValueChange = { mmsContentLocation = it },
                        label = { Text("Content-Location (0x83)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                OutlinedTextField(
                    value = mmsFrom,
                    onValueChange = { mmsFrom = it },
                    label = { Text("From (lab loopback metadata)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = wspTidHex,
                        onValueChange = { wspTidHex = it.take(2) },
                        label = { Text("WSP TID") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = wspContentTypeHex,
                        onValueChange = { wspContentTypeHex = it.take(2) },
                        label = { Text("WSP Type") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                ToggleRow("Include Non-Standard 0xBE Tag", includeCustomCancelTag) {
                    includeCustomCancelTag = it
                }
                ToggleRow("Wrap in WSP Push Header (0x06)", wrapInWspPush) {
                    wrapInWspPush = it
                }
            }
        }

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

        // Diagnostics Banner
        if (diagnostics.isNotEmpty()) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, Color(0xFFFFCA28).copy(alpha = 0.6f), RoundedCornerShape(10.dp)),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF2B2410))
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(
                            Icons.Outlined.WarningAmber,
                            contentDescription = null,
                            tint = Color(0xFFFFCA28)
                        )
                        Text(
                            "Diagnostics (${diagnostics.size})",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color(0xFFFFCA28),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    diagnostics.forEach { msg ->
                        Text("• $msg", style = MaterialTheme.typography.bodySmall, color = Color(0xFFFFE082))
                    }
                }
            }
        }

        // PDU Preview Card
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Color(0xFF00E5FF).copy(alpha = 0.5f), RoundedCornerShape(10.dp)),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
        ) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("PDU Header & Payload Preview", style = MaterialTheme.typography.labelMedium, color = Color(0xFF00E5FF))
                    IconButton(onClick = { copyToClip(context, "Payload Hex", payloadHex) }) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy Payload Hex")
                    }
                }
                Text(
                    pduPreview,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall
                )
                if (payloadHex.isNotBlank()) {
                    Text(
                        "HEX (${payloadHex.length / 2}B): $payloadHex",
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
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
            OutlinedButton(onClick = { copyToClip(context, "Payload Hex", payloadHex) }) {
                Text("Copy Hex")
            }
        }

        if (lastStatus.isNotBlank()) {
            Text(
                lastStatus,
                style = MaterialTheme.typography.bodySmall,
                color = if (lastStatus.startsWith("SENT") || lastStatus.startsWith("INJECTED")) {
                    Color(0xFF00E676)
                } else {
                    Color(0xFFFF5252)
                },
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
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "${entry.typeLabel} → ${entry.destination}",
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                entry.callbackStatus,
                                fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (entry.callbackStatus.startsWith("DELIVERED") || entry.callbackStatus == "SENT_OK") {
                                    Color(0xFF00E676)
                                } else {
                                    Color(0xFFFFCA28)
                                }
                            )
                        }
                        Text(entry.summary, style = MaterialTheme.typography.labelSmall, color = Color(0xFFFFCA28))
                        entry.warnings.forEach { w ->
                            Text("⚠ $w", style = MaterialTheme.typography.labelSmall, color = Color(0xFFFFE082))
                        }
                        Text(entry.pduPreviewHex, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                        if (entry.payloadHex.isNotBlank()) {
                            Text(
                                "PAYLOAD: ${entry.payloadHex}",
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        entry.deliveryPduHex?.let { rxHex ->
                            Text(
                                "DELIVERY PDU: $rxHex",
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF00E5FF)
                            )
                        }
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
        Switch(
            checked = enabled,
            onCheckedChange = { checked ->
                BroadcastPrefs.setEnabled(context, channel, checked)
                states = BroadcastPrefs.allStates(context)
                if (channel == BroadcastChannel.SYSTEM_TELEMETRY ||
                    channel == BroadcastChannel.CELL_TOWER_CHANGES
                ) {
                    BroadcastController.syncRuntimeReceivers(context)
                }
            }
        )
    }
}