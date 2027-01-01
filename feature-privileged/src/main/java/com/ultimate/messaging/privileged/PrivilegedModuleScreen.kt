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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch

private val ANSI_SGR_REGEX = Regex("""\u001B\[([0-9;]*)m""")

private fun ansiColor(code: Int): Color? = when (code) {
    30 -> Color(0xFF455A64)
    31, 91 -> Color(0xFFFF5252)
    32, 92 -> Color(0xFF00E676)
    33, 93 -> Color(0xFFFFCA28)
    34, 94 -> Color(0xFF64B5F6)
    35, 95 -> Color(0xFFEA80FC)
    36, 96 -> Color(0xFF00E5FF)
    37, 97 -> Color(0xFFECEFF1)
    else -> null
}

private fun renderConsoleEntry(entry: AdbDiagLog.ConsoleEntry): AnnotatedString = buildAnnotatedString {
    val tagColor = when (entry.kind) {
        AdbDiagLog.ConsoleKind.LOG_ERR, AdbDiagLog.ConsoleKind.CMD_ERR -> Color(0xFFFF5252)
        AdbDiagLog.ConsoleKind.LOG_WARN, AdbDiagLog.ConsoleKind.PAIR -> Color(0xFFFFCA28)
        AdbDiagLog.ConsoleKind.TLS, AdbDiagLog.ConsoleKind.NATIVE -> Color(0xFF00E5FF)
        AdbDiagLog.ConsoleKind.MDNS -> Color(0xFF64B5F6)
        AdbDiagLog.ConsoleKind.CMD_IN -> Color(0xFF00E676)
        else -> Color(0xFF90A4AE)
    }
    withStyle(SpanStyle(color = Color(0xFF78909C))) {
        append("[${entry.tag}] ")
    }
    entry.prompt?.let { p ->
        val pColor = when {
            p.startsWith("root") -> Color(0xFFFF5252)
            p.startsWith("adb") -> Color(0xFF00E5FF)
            else -> Color(0xFF00E676)
        }
        withStyle(SpanStyle(color = pColor, fontWeight = FontWeight.Bold)) { append("$p ") }
    }
    if (!entry.isAnsi) {
        withStyle(SpanStyle(color = tagColor)) { append(entry.text) }
        return@buildAnnotatedString
    }
    var cursor = 0
    var activeColor = tagColor
    for (m in ANSI_SGR_REGEX.findAll(entry.text)) {
        if (m.range.first > cursor) {
            withStyle(SpanStyle(color = activeColor)) { append(entry.text.substring(cursor, m.range.first)) }
        }
        val codes = m.groupValues[1].split(';').mapNotNull { it.toIntOrNull() }
        if (codes.isEmpty() || 0 in codes) activeColor = tagColor
        else codes.forEach { ansiColor(it)?.let { c -> activeColor = c } }
        cursor = m.range.last + 1
    }
    if (cursor < entry.text.length) {
        withStyle(SpanStyle(color = activeColor)) { append(entry.text.substring(cursor)) }
    }
}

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
    var showLogsInConsole by remember { mutableStateOf(true) }
    var commandInput by remember { mutableStateOf("id") }
    var commandHistory by remember { mutableStateOf(listOf<String>()) }
    var historyIndex by remember { mutableStateOf(-1) }
    val diagEnabled by AdbDiagLog.enabled.collectAsState()
    val entries by AdbDiagLog.entries.collectAsState()
    val visibleEntries = remember(diagEnabled, showLogsInConsole, entries) {
        if (!diagEnabled) emptyList()
        else if (showLogsInConsole) entries
        else entries.filter {
            it.kind == AdbDiagLog.ConsoleKind.CMD_IN ||
                it.kind == AdbDiagLog.ConsoleKind.CMD_OUT ||
                it.kind == AdbDiagLog.ConsoleKind.CMD_ERR
        }
    }
    val consoleScrollState = rememberScrollState()
    LaunchedEffect(visibleEntries.size, visibleEntries.lastOrNull()?.seq) {
        if (visibleEntries.isNotEmpty()) {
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

    suspend fun autoGrantDiagnosticsPermissions() {
        val pkg = context.packageName
        val grantCmd = "pm grant $pkg android.permission.READ_LOGS && pm grant $pkg android.permission.DUMP"
        val res = WirelessAdbClient.execShell(context, grantCmd)
        res.fold(
            onSuccess = {
                AdbDiagLog.log("PERM_GRANT_OK", "Granted READ_LOGS & DUMP to $pkg")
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
            localRes.fold(
                onSuccess = { AdbDiagLog.appendCommand("lsh>", localCmd, it) },
                onFailure = { AdbDiagLog.appendCommand("lsh>", localCmd, "[ERROR] ${it.message}", isError = true) }
            )
            return
        }

        if (forceLocalShell) {
            val localRes = AdbDiagLog.execLocalShell(trimmed, context.filesDir)
            localRes.fold(
                onSuccess = { AdbDiagLog.appendCommand("lsh>", trimmed, it) },
                onFailure = { AdbDiagLog.appendCommand("lsh>", trimmed, "[ERROR] ${it.message}", isError = true) }
            )
            return
        }

        scope.launch {
            busy = true
            val sessionRes = PrivilegedBridge.runShellSession(context, trimmed, transport = transport)
            if (sessionRes.isSuccess) {
                val s = sessionRes.getOrThrow()
                AdbDiagLog.appendCommand(s.prompt, trimmed, s.output)
            } else if (transport == ShellTransport.AUTO) {
                val errMsg = sessionRes.exceptionOrNull()?.message ?: "privileged shell failed"
                AdbDiagLog.log("SHELL_FALLBACK", "AUTO -> /system/bin/sh ($errMsg)")
                val localRes = AdbDiagLog.execLocalShell(trimmed, context.filesDir)
                localRes.fold(
                    onSuccess = { AdbDiagLog.appendCommand("auto[lsh]>", trimmed, it) },
                    onFailure = { AdbDiagLog.appendCommand("auto[lsh]>", trimmed, "[ERROR] ${it.message}", isError = true) }
                )
            } else {
                val prompt = when (transport) {
                    ShellTransport.ROOT_SU -> "root#"
                    ShellTransport.WIRELESS_ADB -> "adb>"
                    ShellTransport.AUTO -> "auto>"
                }
                val errMsg = sessionRes.exceptionOrNull()?.message ?: "shell failed"
                AdbDiagLog.appendCommand(prompt, trimmed, "[ERROR] $errMsg", isError = true)
            }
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
                    AdbDiagLog.log("KEY_RESET", "Cleared ultimate_adb_tls_key and paired=false")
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
                transport.name.equals("SU", ignoreCase = true) -> "root#"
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
            modifier = Modifier.horizontalScroll(rememberScrollState()),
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
                enabled = visibleEntries.isNotEmpty(),
                onClick = { AdbDiagLog.clear() }
            ) { Text("Clear") }

            FilterChip(
                selected = forceLocalShell,
                onClick = { forceLocalShell = !forceLocalShell },
                label = { Text("lsh") }
            )

            FilterChip(
                selected = showLogsInConsole,
                onClick = { showLogsInConsole = !showLogsInConsole },
                label = { Text("Logs") }
            )

            IconButton(
                enabled = visibleEntries.isNotEmpty(),
                onClick = {
                    val copiedText = visibleEntries.joinToString("\n") { entry ->
                        "[${entry.tag}] ${entry.prompt?.plus(" ") ?: ""}${entry.text}"
                    }
                    clipboardManager.setText(AnnotatedString(copiedText))
                    Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                }
            ) {
                Icon(
                    imageVector = Icons.Filled.ContentCopy,
                    contentDescription = "Copy"
                )
            }
        }

        if (visibleEntries.isNotEmpty()) {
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
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    visibleEntries.forEach { entry ->
                        val annotated = remember(entry.seq) { renderConsoleEntry(entry) }
                        Text(
                            text = annotated,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }
        }
    }
}