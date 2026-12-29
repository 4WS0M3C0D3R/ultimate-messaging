package com.ultimate.messaging.specialsms

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpecialSmsScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val history by SpecialSmsDispatcher.history.collectAsState()

    var selectedType by remember { mutableStateOf(SpecialSmsType.FLASH_CLASS_0) }
    var typeMenuExpanded by remember { mutableStateOf(false) }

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

    // Cell Broadcast lab metadata
    var cbChannelText by remember { mutableStateOf("") }
    var cbSerialHex by remember { mutableStateOf("1000") }
    var cbGeoScopeText by remember { mutableStateOf("0") }

    // UX modes: scoped by default, unrestricted toggle reveals everything
    var noRestrictions by remember { mutableStateOf(false) }
    var showRawHex by remember { mutableStateOf(false) }
    var lastStatus by remember { mutableStateOf("") }

    fun applyTypeDefaults(t: SpecialSmsType) {
        selectedType = t
        pidHex = "%02X".format(t.defaultPid)
        dcsHex = "%02X".format(t.defaultDcs)
        destPortText = t.defaultPort?.toString().orEmpty()
        cbChannelText = t.defaultCbChannel?.toString().orEmpty()
        //useBinaryApi = t.supportsRadioSend && (
        useBinaryApi = (
            t == SpecialSmsType.PORT_8BIT_DATA ||
                t == SpecialSmsType.PORT_16BIT_DATA ||
                t.category == SpecialTransportCategory.WAP_PUSH ||
                t.category == SpecialTransportCategory.MMS_PROBES
            )
        when (t) {
            SpecialSmsType.HUSHSMS_MMS_PING -> {
                mmsKind = MmsMessageKind.PING_SYNTHETIC
                includeCustomCancelTag = true
                if (mmsCancelId.isBlank()) mmsCancelId = "1234"
            }
            SpecialSmsType.MMS_NOTIFY_RESP_IND -> mmsKind = MmsMessageKind.NOTIFY_RESP_IND
            SpecialSmsType.MMS_SEND_CONF -> mmsKind = MmsMessageKind.SEND_CONF
            SpecialSmsType.MMS_RETRIEVE_CONF -> mmsKind = MmsMessageKind.RETRIEVE_CONF
            SpecialSmsType.MMS_ACKNOWLEDGE_IND -> mmsKind = MmsMessageKind.ACKNOWLEDGE_IND
            SpecialSmsType.MMS_DELIVERY_IND -> mmsKind = MmsMessageKind.DELIVERY_IND
            SpecialSmsType.MMS_READ_ORIG_IND -> mmsKind = MmsMessageKind.READ_ORIG_IND
            SpecialSmsType.MMS_SEND_REQ_HDR -> mmsKind = MmsMessageKind.SEND_REQ
            SpecialSmsType.MMS_NOTIFICATION_IND -> mmsKind = MmsMessageKind.NOTIFICATION_IND
            else -> Unit
        }
    }

    val isLoopback = selectedType == SpecialSmsType.LAB_LOOPBACK_MMS
    val isCellBroadcast = selectedType.category == SpecialTransportCategory.CELL_BROADCAST
    //val showAddressFields = noRestrictions || (!isLoopback && !isCellBroadcast)
    val showAddressFields = noRestrictions || !isLoopback
    val showCbFields = noRestrictions || isCellBroadcast
    val showTextBody = noRestrictions || (
        selectedType.category == SpecialTransportCategory.SMS_CLASS_PID ||
            selectedType.category == SpecialTransportCategory.CELL_BROADCAST ||
            selectedType == SpecialSmsType.CONCAT_8BIT ||
            selectedType == SpecialSmsType.CONCAT_16BIT ||
            selectedType == SpecialSmsType.WAP_PUSH_SI ||
            selectedType == SpecialSmsType.CUSTOM_RAW
        )
    val showPortFields = noRestrictions || (
        selectedType.category == SpecialTransportCategory.SMS_INDICATORS ||
            selectedType.category == SpecialTransportCategory.WAP_PUSH ||
            selectedType == SpecialSmsType.CUSTOM_RAW
        )
    val showMmsBuilder = noRestrictions || (
        selectedType.category == SpecialTransportCategory.MMS_PROBES ||
            isLoopback
        )
    val showWspBuilder = noRestrictions || (
        selectedType.category == SpecialTransportCategory.WAP_PUSH ||
            selectedType.category == SpecialTransportCategory.MMS_PROBES
        )
    val show3gppFlags = noRestrictions || (
        selectedType.category == SpecialTransportCategory.SMS_CLASS_PID ||
            selectedType.category == SpecialTransportCategory.SMS_INDICATORS ||
            selectedType == SpecialSmsType.CUSTOM_RAW
        )
    val showRawHexField = noRestrictions || showRawHex || selectedType == SpecialSmsType.CUSTOM_RAW || isLoopback || isCellBroadcast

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
        mmsFrom = mmsFrom,
        cbChannelId = cbChannelText.toIntOrNull(),
        cbSerialNumber = cbSerialHex.toIntOrNull(16) ?: 0x1000,
        cbGeoScope = cbGeoScopeText.toIntOrNull() ?: 0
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
            Column(modifier = Modifier.weight(1f)) {
                Text("Special SMS", style = MaterialTheme.typography.headlineSmall)
                Text(
                    if (noRestrictions) "Unrestricted mode: all fields unlocked"
                    else "${selectedType.category.label} • scoped controls",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (noRestrictions) Color(0xFFFFCA28) else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (history.isNotEmpty()) {
                IconButton(onClick = { SpecialSmsDispatcher.clearHistory() }) {
                    Icon(Icons.Outlined.DeleteSweep, contentDescription = "Clear history")
                }
            }
        }

        // Dropdown Type Selector
        ExposedDropdownMenuBox(
            expanded = typeMenuExpanded,
            onExpandedChange = { typeMenuExpanded = it }
        ) {
            OutlinedTextField(
                value = "${selectedType.label} (${selectedType.category.label})",
                onValueChange = {},
                readOnly = true,
                label = { Text("Message / Probe Type") },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = typeMenuExpanded) },
                modifier = Modifier
                    .menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled = true)
                    .fillMaxWidth()
            )
            ExposedDropdownMenu(
                expanded = typeMenuExpanded,
                onDismissRequest = { typeMenuExpanded = false }
            ) {
                SpecialSmsType.entries.forEach { t ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(t.label, fontWeight = FontWeight.SemiBold)
                                Text(
                                    t.category.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        onClick = {
                            typeMenuExpanded = false
                            applyTypeDefaults(t)
                        }
                    )
                }
            }
        }

        Text(
            selectedType.description,
            style = MaterialTheme.typography.bodySmall,
            color = if (selectedType.isSyntheticProbe) Color(0xFFFFCA28) else MaterialTheme.colorScheme.primary
        )

        // Quick Presets
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(onClick = {
                applyTypeDefaults(SpecialSmsType.MMS_NOTIFICATION_IND)
                mmsTransactionId = "TX-${(1000..9999).random()}"
                mmsVersionHex = "93"
                mmsCancelId = ""
                includeCustomCancelTag = false
                wrapInWspPush = true
                destPortText = "2948"
            }) {
                Text("Standard MMSN")
            }
            OutlinedButton(onClick = {
                val preset = currentRequest.asHushSmsPingPreset()
                applyTypeDefaults(preset.type)
                mmsTransactionId = preset.mmsTransactionId
                mmsVersionHex = "%02X".format(preset.mmsVersionByte)
                mmsCancelId = preset.mmsCancelId
                includeCustomCancelTag = preset.includeCustomCancelTag
                mmsContentLocation = ""
                destPortText = "2948"
            }) {
                Text("HushSMS Ping")
            }
            OutlinedButton(onClick = {
                applyTypeDefaults(SpecialSmsType.CBS_WEATHER_ALERT)
            }) {
                Text("CBS Weather")
            }
            OutlinedButton(onClick = {
                applyTypeDefaults(SpecialSmsType.LAB_LOOPBACK_MMS)
                useBinaryApi = false
                destPortText = ""
            }) {
                Text("Lab Loopback")
            }
        }

        ToggleRow(
            label = "No Restrictions (Show All Fields)",
            checked = noRestrictions,
            onCheckedChange = { noRestrictions = it }
        )

        if (showAddressFields) {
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
                    label = { Text("SMSC (optional)") },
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
        }

        AnimatedVisibility(visible = showCbFields) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Cell Broadcast Metadata (Lab / RX)", style = MaterialTheme.typography.labelLarge, color = Color(0xFFFFCA28))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = cbChannelText,
                        onValueChange = { cbChannelText = it },
                        label = { Text("Channel ID") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = cbSerialHex,
                        onValueChange = { cbSerialHex = it.take(4) },
                        label = { Text("Serial (hex)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = cbGeoScopeText,
                        onValueChange = { cbGeoScopeText = it },
                        label = { Text("GeoScope") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(0.8f)
                    )
                }
            }
        }

        if (showTextBody) {
            OutlinedTextField(
                value = body,
                onValueChange = { body = it },
                label = { Text("Text Body (${body.length} chars)") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (showPortFields) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                label = { Text("UDH Hex (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        AnimatedVisibility(visible = showMmsBuilder) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("MMS Header Fields", style = MaterialTheme.typography.labelLarge, color = Color(0xFFFFCA28))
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
                        label = { Text("Cancel-Id (0xBE)") },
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
                if (isLoopback || noRestrictions) {
                    OutlinedTextField(
                        value = mmsFrom,
                        onValueChange = { mmsFrom = it },
                        label = { Text("From (loopback metadata)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                ToggleRow("Include 0xBE Tag", includeCustomCancelTag) { includeCustomCancelTag = it }
            }
        }

        AnimatedVisibility(visible = showWspBuilder) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("WSP Push Wrapper", style = MaterialTheme.typography.labelLarge, color = Color(0xFF00E5FF))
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
                ToggleRow("Wrap in WSP Push (0x06)", wrapInWspPush) { wrapInWspPush = it }
            }
        }

        AnimatedVisibility(visible = show3gppFlags) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Outlined.Tune, contentDescription = null, tint = Color(0xFF00E5FF))
                    Text("3GPP Header & Transport", style = MaterialTheme.typography.labelLarge, color = Color(0xFF00E5FF))
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = pidHex,
                        onValueChange = { pidHex = it.take(2) },
                        label = { Text("TP-PID") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = dcsHex,
                        onValueChange = { dcsHex = it.take(2) },
                        label = { Text("TP-DCS") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Text("Validity Period", style = MaterialTheme.typography.labelMedium)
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
                ToggleRow("Request Status Report (SRR)", requestStatusReport) { requestStatusReport = it }
                ToggleRow("Reject Duplicates (RD)", rejectDuplicates) { rejectDuplicates = it }
                ToggleRow("Reply Path (RP)", replyPath) { replyPath = it }
                ToggleRow("Binary Data API (sendDataMessage)", useBinaryApi) { useBinaryApi = it }
                if (selectedType.category == SpecialTransportCategory.SMS_CLASS_PID || noRestrictions) {
                    ToggleRow("Multipart SMS", isMultipart) { isMultipart = it }
                }
            }
        }

        if (!showRawHexField) {
            OutlinedButton(onClick = { showRawHex = true }, modifier = Modifier.fillMaxWidth()) {
                Text("Override with Raw Hex Payload")
            }
        } else {
            OutlinedTextField(
                value = rawHexPayload,
                onValueChange = { rawHexPayload = it },
                label = { Text("Raw Hex Payload Override") },
                placeholder = { Text("8C829831323334008D93") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (diagnostics.isNotEmpty()) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, Color(0xFFFFCA28).copy(alpha = 0.6f), RoundedCornerShape(10.dp)),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF2B2410))
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = Color(0xFFFFCA28))
                        Text(
                            "Notes (${diagnostics.size}) — non-blocking",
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
                    Text("PDU & Payload Preview", style = MaterialTheme.typography.labelMedium, color = Color(0xFF00E5FF))
                    IconButton(onClick = { copyToClip(context, "Payload Hex", payloadHex) }) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy Payload Hex")
                    }
                }
                Text(pduPreview, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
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

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                modifier = Modifier.weight(1f),
                onClick = {
                    val result = SpecialSmsDispatcher.send(context, currentRequest)
                    lastStatus = result
                    Toast.makeText(context, result, Toast.LENGTH_SHORT).show()
                }
            ) {
                Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = null)
                Text(
                    when {
                        isLoopback -> "  Inject Loopback MMS"
                        //isCellBroadcast -> "  Log CBS Fixture"
                        else -> "  Dispatch Special SMS"
                    }
                )
            }
            OutlinedButton(onClick = { copyToClip(context, "Payload Hex", payloadHex) }) {
                Text("Copy Hex")
            }
        }

        if (lastStatus.isNotBlank()) {
            Text(
                lastStatus,
                style = MaterialTheme.typography.bodySmall,
                color = if (
                    lastStatus.startsWith("SENT") ||
                    lastStatus.startsWith("INJECTED") ||
                    lastStatus.startsWith("LOGGED")
                ) {
                    Color(0xFF00E676)
                } else {
                    Color(0xFFFF5252)
                },
                fontWeight = FontWeight.SemiBold
            )
        }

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
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "${entry.typeLabel} → ${entry.destination}",
                                modifier = Modifier.weight(1f),
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1
                            )
                            Text(
                                java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
                                    .format(java.util.Date(entry.timestampMs)),
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                softWrap = false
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
private fun ToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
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