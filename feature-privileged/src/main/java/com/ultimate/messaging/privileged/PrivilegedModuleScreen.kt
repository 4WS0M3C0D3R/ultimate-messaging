package com.ultimate.messaging.privileged

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch

@Composable
fun PrivilegedModuleScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    val initialCfg = remember { WirelessAdbClient.loadConfig(context) }
    val busConfig by WirelessAdbBus.config.collectAsState()
    val latestPairing by WirelessAdbBus.latestPairingEndpoint.collectAsState()
    val latestConnect by WirelessAdbBus.latestConnectEndpoint.collectAsState()

    var host by remember { mutableStateOf(initialCfg.host) }
    var connectPortText by remember { mutableStateOf(initialCfg.connectPort.toString()) }
    var pairingPortText by remember { mutableStateOf(initialCfg.pairingPort.toString()) }
    var pairingCode by remember { mutableStateOf("") }
    var pairingPortLockedByUser by remember { mutableStateOf(false) }
    var keepPairedNotification by remember {
        mutableStateOf(WirelessAdbPairingNotifier.isKeepPairedNotificationEnabled(context))
    }
    var snapshot by remember { mutableStateOf<PrivilegeSnapshot?>(null) }
    var statusText by remember { mutableStateOf("Wireless ADB: Probing... • Root: Not checked") }
    var busy by remember { mutableStateOf(false) }

    // Terminal state
    var transport by remember { mutableStateOf(ShellTransport.AUTO) }
    var forceLocalShell by remember { mutableStateOf(false) }
    var commandInput by remember { mutableStateOf("id") }
    var terminalOutput by remember { mutableStateOf("") }
    var commandHistory by remember { mutableStateOf(listOf<String>()) }
    var historyIndex by remember { mutableStateOf(-1) }
    val diagEnabled by AdbDiagLog.enabled.collectAsState()
    val diagLines by AdbDiagLog.lines.collectAsState()
    val consoleScrollState = rememberScrollState()
    val combinedConsole = remember(diagEnabled, diagLines, terminalOutput) {
        buildList {
            if (diagEnabled && diagLines.isNotEmpty()) add(diagLines.joinToString("\n"))
            if (terminalOutput.isNotBlank()) add(terminalOutput)
        }.joinToString("\n\n---\n\n")
    }
    LaunchedEffect(combinedConsole) {
        if (combinedConsole.isNotBlank()) {
            consoleScrollState.animateScrollTo(consoleScrollState.maxValue)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            WirelessAdbDiscoveryService.start(context)
        }
    }

    fun ensureDiscoveryServiceStarted() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        WirelessAdbDiscoveryService.start(context)
    }

    fun appendTerminal(line: String) {
        terminalOutput = if (terminalOutput.isBlank()) line else "$terminalOutput\n\n$line"
    }
  
    suspend fun autoGrantDiagnosticsPermissions() {
        val pkg = context.packageName
        val grantCmd = "pm grant $pkg android.permission.READ_LOGS && pm grant $pkg android.permission.DUMP"
        val res = WirelessAdbClient.execShell(context, grantCmd)
        res.fold(
            onSuccess = {
                AdbDiagLog.log("PERM_GRANT_OK", "Granted READ_LOGS & DUMP to $pkg")
                appendTerminal("[PERM] Granted READ_LOGS & DUMP to $pkg")
            },
            onFailure = { err ->
                AdbDiagLog.log("PERM_GRANT_ERR", "Failed to grant READ_LOGS/DUMP", err)
            }
        )
    }

    fun refreshProbe(checkRoot: Boolean) {
        scope.launch {
            busy = true
            val result = PrivilegedBridge.probe(context, checkRoot = checkRoot)
            snapshot = result
            statusText = result.detail
            busy = false
        }
    }

    fun executeCommand(cmd: String) {
        val trimmed = cmd.trim()
        if (busy || trimmed.isBlank()) return
        commandHistory = (commandHistory.filterNot { it == trimmed } + trimmed).takeLast(50)
        historyIndex = -1
        commandInput = ""
  
        if (trimmed == "lsh" || trimmed.startsWith("lsh ")) {
            val localCmd = trimmed.removePrefix("lsh").trim().ifEmpty { "id" }
            val localRes = AdbDiagLog.execLocalShell(localCmd, context.filesDir)
            appendTerminal(
                localRes.fold(
                    onSuccess = { "lsh> $localCmd\n${it.ifBlank { "(empty output)" }}" },
                    onFailure = { "lsh> $localCmd\n[ERROR] ${it.message}" }
                )
            )
            return
        }
  
        if (forceLocalShell) {
            val localRes = AdbDiagLog.execLocalShell(trimmed, context.filesDir)
            appendTerminal(
                localRes.fold(
                    onSuccess = { "[LOCAL] $ $trimmed\n${it.ifBlank { "(empty output)" }}" },
                    onFailure = { "[LOCAL] $ $trimmed\n[ERROR] ${it.message}" }
                )
            )
            return
        }
  
        scope.launch {
            busy = true
            var usedLocalFallback = false
            val res = when (transport) {
                ShellTransport.AUTO -> {
                    val primary = PrivilegedBridge.runShell(context, trimmed, transport = transport)
                    if (primary.isSuccess) {
                        primary
                    } else {
                        val errMsg = primary.exceptionOrNull()?.message ?: "privileged shell failed"
                        AdbDiagLog.log("SHELL_FALLBACK", "AUTO -> /system/bin/sh ($errMsg)")
                        usedLocalFallback = true
                        AdbDiagLog.execLocalShell(trimmed, context.filesDir)
                    }
                }
                else -> PrivilegedBridge.runShell(context, trimmed, transport = transport)
            }
            val outPrompt = when {
                usedLocalFallback -> "auto[lsh]>"
                transport.name.equals("ROOT", ignoreCase = true) ||
                    transport.name.equals("SU", ignoreCase = true) -> "su>"
                else -> "${transport.name.lowercase()}>"
            }
            val block = res.fold(
                onSuccess = { out -> "$outPrompt $trimmed\n${out.ifBlank { "(empty output)" }}" },
                onFailure = { err -> "$outPrompt $trimmed\n[ERROR] ${err.message}" }
            )
            appendTerminal(block)
            busy = false
        }
    }

    LaunchedEffect(Unit) {
        AdbDiagLog.init(context)
        ensureDiscoveryServiceStarted()
        refreshProbe(checkRoot = false)
    }

    LaunchedEffect(busConfig) {
        if (busConfig.host.isNotBlank()) host = busConfig.host
        if (busConfig.connectPort in 1..65535) connectPortText = busConfig.connectPort.toString()
        if (busConfig.pairingPort in 1..65535 && !pairingPortLockedByUser) {
            pairingPortText = busConfig.pairingPort.toString()
        }
    }

    LaunchedEffect(latestPairing) {
        latestPairing?.let { ep ->
            if (ep.host.isNotBlank()) host = ep.host
            if (ep.port in 1..65535 && !pairingPortLockedByUser) {
                pairingPortText = ep.port.toString()
            }
        }
    }

    LaunchedEffect(latestConnect) {
        latestConnect?.let { ep ->
            if (ep.host.isNotBlank()) host = ep.host
            if (ep.port in 1..65535) {
                connectPortText = ep.port.toString()
            }
        }
    }

    LaunchedEffect(Unit) {
        WirelessAdbBus.endpoints.collect { endpoint ->
            if (endpoint.host.isNotBlank()) host = endpoint.host
            val type = endpoint.serviceType.trim().trim('.').lowercase()
            when {
                (type.contains("_adb-tls-pairing._tcp") || type.contains("pairing")) &&
                    endpoint.port in 1..65535 -> {
                    pairingPortLockedByUser = false
                    pairingPortText = endpoint.port.toString()
                    AdbDiagLog.log("MDNS_PAIR", "${endpoint.host}:${endpoint.port} type=${endpoint.serviceType}")
                }
                (type.contains("_adb-tls-connect._tcp") || type.contains("connect")) &&
                    endpoint.port in 1..65535 -> {
                    connectPortText = endpoint.port.toString()
                    AdbDiagLog.log("MDNS_CONN", "${endpoint.host}:${endpoint.port} type=${endpoint.serviceType}")
                }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Ultimate WL-ADB & Root", style = MaterialTheme.typography.headlineSmall)
        Text(statusText, style = MaterialTheme.typography.bodyMedium)

        snapshot?.let { snap ->
            Text(
                "Active mode: ${snap.activeMode.name} • paired:${busConfig.paired} • mDNS pair:${pairingPortText.ifBlank { "—" }} / conn:${connectPortText.ifBlank { "—" }}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        OutlinedTextField(
            value = host,
            onValueChange = { value ->
                host = value
                val pPort = pairingPortText.toIntOrNull()
                val cPort = connectPortText.toIntOrNull()
                if (value.isNotBlank() && pPort != null && cPort != null) {
                    WirelessAdbClient.updateConfig(context) {
                        it.copy(host = value, pairingPort = pPort, connectPort = cPort)
                    }
                }
            },
            label = { Text("ADB Host") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = pairingPortText,
                onValueChange = { raw ->
                    val digits = raw.filter(Char::isDigit)
                    pairingPortText = digits
                    pairingPortLockedByUser = digits.isNotEmpty()
                    digits.toIntOrNull()?.let { pPort ->
                        WirelessAdbClient.updateConfig(context) { it.copy(pairingPort = pPort) }
                    }
                },
                label = { Text("Pair Port") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = connectPortText,
                onValueChange = { raw ->
                    val digits = raw.filter(Char::isDigit)
                    connectPortText = digits
                    digits.toIntOrNull()?.let { cPort ->
                        WirelessAdbClient.updateConfig(context) { it.copy(connectPort = cPort) }
                    }
                },
                label = { Text("Connect Port") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
        }
        OutlinedTextField(
            value = pairingCode,
            onValueChange = { pairingCode = it.filter(Char::isDigit).take(6) },
            label = { Text("6-Digit Pairing Code") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    val next = !keepPairedNotification
                    keepPairedNotification = next
                    WirelessAdbPairingNotifier.setKeepPairedNotificationEnabled(context, next)
                }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = keepPairedNotification,
                onCheckedChange = { checked ->
                    keepPairedNotification = checked
                    WirelessAdbPairingNotifier.setKeepPairedNotificationEnabled(context, checked)
                }
            )
            Text("Keep 'Paired' notification after success")
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { AdbDiagLog.setEnabled(!diagEnabled) }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = diagEnabled,
                onCheckedChange = { checked -> AdbDiagLog.setEnabled(checked) }
            )
            Text("Show debug info")
        }

        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                enabled = !busy,
                onClick = {
                    scope.launch {
                        busy = true
                        val pPort = pairingPortText.toIntOrNull() ?: 37099
                        val cPort = connectPortText.toIntOrNull() ?: 5555
                        AdbDiagLog.log("UI_PAIR", "host=$host pairPort=$pPort connPort=$cPort")
                        val res = WirelessAdbClient.pair(
                            context = context,
                            host = host,
                            pairingPort = pPort,
                            connectPort = cPort,
                            pairingCode = pairingCode
                        )
                        val msg = res.fold(
                               onSuccess = {
                                AdbDiagLog.log("UI_PAIR_OK", it)
                                autoGrantDiagnosticsPermissions()
                                it
                            },
                            onFailure = {
                                AdbDiagLog.log("UI_PAIR_FAIL", "host=$host pairPort=$pPort", it)
                                "Pair failed: ${it.message}"
                            }
                        )
                        statusText = msg
                        appendTerminal("[PAIR] $msg")
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        busy = false
                    }
                }
            ) { Text("Pair ADB") }

            OutlinedButton(
                enabled = !busy,
                onClick = {
                    scope.launch {
                        busy = true
                        val cPort = connectPortText.toIntOrNull() ?: 5555
                        val pPort = pairingPortText.toIntOrNull() ?: 37099
                        WirelessAdbClient.updateConfig(context) {
                            it.copy(host = host, connectPort = cPort, pairingPort = pPort)
                        }
                        AdbDiagLog.log("CONN_TRY", "host=$host connPort=$cPort")
                        val res = WirelessAdbClient.execShell(context, "id")
                        if (res.isSuccess) {
                            autoGrantDiagnosticsPermissions()
                        }
                        val msg = res.fold(
                            onSuccess = { out ->
                                AdbDiagLog.log("CONN_OK", "host=$host connPort=$cPort out=${out.take(240)}")
                                "Connected ($host:$cPort): $out"
                            },
                            onFailure = { err ->
                                AdbDiagLog.log("CONN_ERR", "host=$host connPort=$cPort", err)
                                "Connect failed: ${err.message}"
                            }
                        )
                        statusText = msg
                        appendTerminal("[CONN] $msg")
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        busy = false
                    }
                }
            ) { Text("Connect ADB") }

            OutlinedButton(
                enabled = !busy && host.isNotBlank() && (pairingPortText.toIntOrNull() ?: -1) > 0,
                onClick = {
                    pairingPortLockedByUser = false
                    WirelessAdbPairingNotifier.showPairingPrompt(
                        context = context,
                        host = host,
                        port = pairingPortText.toInt()
                    )
                }
            ) { Text("Notify PIN") }

            OutlinedButton(
                enabled = !busy,
                onClick = {
                    val cPort = connectPortText.toIntOrNull() ?: 5555
                    val pPort = pairingPortText.toIntOrNull() ?: 37099
                    WirelessAdbClient.updateConfig(context) {
                        it.copy(host = host, connectPort = cPort, pairingPort = pPort)
                    }
                    refreshProbe(checkRoot = true)
                }
            ) { Text("Probe / Root") }

            OutlinedButton(
                enabled = !busy,
                onClick = {
                    scope.launch {
                        busy = true
                        val result = PrivilegedBridge.probe(context, checkRoot = true)
                        snapshot = result
                        statusText = if (result.rootAvailable) {
                            "Root (su): Available :)"
                        } else {
                            "Root (su): Not granted :("
                        }
                        Toast.makeText(context, statusText, Toast.LENGTH_SHORT).show()
                        busy = false
                    }
                }
            ) { Text("Check Root") }

            OutlinedButton(
                enabled = !busy,
                onClick = {
                    WirelessAdbClient.resetKeyAndPairing(context)
                    pairingCode = ""
                    statusText = "Cleared ADB TLS key; pair again"
                    appendTerminal("[KEY] Cleared ultimate_adb_tls_key and paired=false")
                }
            ) { Text("Reset Key") }
        }

        HorizontalDivider()
        Text("Command Terminal", style = MaterialTheme.typography.titleMedium)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ShellTransport.entries.forEach { mode ->
                FilterChip(
                    selected = transport == mode,
                    onClick = { transport = mode },
                    label = { Text(mode.name) }
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                "id",
                "pwd && ls -la",
                "logcat -b radio -d -t 40",
                "dumpsys telephony.registry | head -n 40",
                "dumpsys isms | head -n 40"
            ).forEach { preset ->
                FilterChip(
                    selected = commandInput == preset,
                    onClick = { commandInput = preset },
                    label = { Text(preset, fontFamily = FontFamily.Monospace) }
                )
            }
        }

        val isLocalMode = forceLocalShell || commandInput.trimStart().let {
            it == "lsh" || it.startsWith("lsh ")
        }
        val promptLabel = when {
            isLocalMode -> "lsh>"
            transport.name.equals("ROOT", ignoreCase = true) ||
                transport.name.equals("SU", ignoreCase = true) -> "su>"
            else -> "${transport.name.lowercase()}>"
        }

        OutlinedTextField(
            value = commandInput,
            onValueChange = { commandInput = it },
            label = { Text(promptLabel) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { executeCommand(commandInput) }),
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                enabled = !busy && commandInput.isNotBlank(),
                onClick = { executeCommand(commandInput) }
            ) { Text("Run") }
  
            OutlinedButton(
                enabled = commandHistory.isNotEmpty(),
                onClick = {
                    historyIndex = if (historyIndex == -1) {
                        commandHistory.lastIndex
                    } else {
                        (historyIndex - 1).coerceAtLeast(0)
                    }
                    commandInput = commandHistory[historyIndex]
                }
            ) { Text("↑") }
  
            OutlinedButton(
                enabled = historyIndex != -1,
                onClick = {
                    if (historyIndex < commandHistory.lastIndex) {
                        historyIndex += 1
                        commandInput = commandHistory[historyIndex]
                    } else {
                        historyIndex = -1
                        commandInput = ""
                    }
                }
            ) { Text("↓") }
  
            OutlinedButton(
                enabled = combinedConsole.isNotBlank(),
                onClick = {
                    terminalOutput = ""
                    AdbDiagLog.clear()
                }
            ) { Text("Clear") }
  
            FilterChip(
                selected = forceLocalShell,
                onClick = { forceLocalShell = !forceLocalShell },
                label = { Text("lsh") }
            )

            IconButton(
                enabled = combinedConsole.isNotBlank(),
                onClick = {
                    clipboardManager.setText(AnnotatedString(combinedConsole))
                    Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                }
            ) {
                Icon(
                    imageVector = Icons.Filled.ContentCopy,
                    contentDescription = "Copy"
                )
            }
        }

        if (combinedConsole.isNotBlank()) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 180.dp, max = 360.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(consoleScrollState)
                        .padding(12.dp)
                ) {
                    Text(
                        text = combinedConsole,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
    }
}