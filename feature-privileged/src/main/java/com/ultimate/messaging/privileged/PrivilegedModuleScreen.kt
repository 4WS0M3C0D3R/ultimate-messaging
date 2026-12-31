package com.ultimate.messaging.privileged

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun PrivilegedModuleScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    val initialCfg = remember { WirelessAdbClient.loadConfig(context) }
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
    var commandInput by remember { mutableStateOf("id") }
    var terminalOutput by remember { mutableStateOf("") }
    val diagEnabled by AdbDiagLog.enabled.collectAsState()
    val diagLines by AdbDiagLog.lines.collectAsState()
    val combinedConsole = remember(diagLines, terminalOutput) {
        buildList {
            if (diagLines.isNotEmpty()) add(diagLines.joinToString("\n"))
            if (terminalOutput.isNotBlank()) add(terminalOutput)
        }.joinToString("\n\n---\n\n")
    }

    fun appendTerminal(line: String) {
        terminalOutput = if (terminalOutput.isBlank()) line else "$terminalOutput\n\n$line"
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
        if (trimmed.isBlank()) return
        scope.launch {
            busy = true
            val res = PrivilegedBridge.runShell(context, trimmed, transport = transport)
            val block = res.fold(
                onSuccess = { out -> "[${transport.name}] $ $trimmed\n${out.ifBlank { "(empty output)" }}" },
                onFailure = { err -> "[${transport.name}] $ $trimmed\n[ERROR] ${err.message}" }
            )
            appendTerminal(block)
            busy = false
        }
    }

    LaunchedEffect(Unit) {
        AdbDiagLog.init(context)
        refreshProbe(checkRoot = false)
    }

    LaunchedEffect(context) {
        var lastCfg = WirelessAdbClient.loadConfig(context)
        while (true) {
            val cfg = WirelessAdbClient.loadConfig(context)
            if (cfg != lastCfg) {
                if (cfg.host.isNotBlank()) host = cfg.host
                if (cfg.pairingPort in 1..65535 && !pairingPortLockedByUser) {
                    pairingPortText = cfg.pairingPort.toString()
                }
                if (cfg.connectPort in 1..65535) {
                    connectPortText = cfg.connectPort.toString()
                }
                lastCfg = cfg
            }
            delay(1_000L)
        }
    }

    DisposableEffect(context) {
        val discovery = WirelessAdbDiscovery(context) { endpoint ->
            if (endpoint.host.isNotBlank()) host = endpoint.host
            val type = endpoint.serviceType.trim().trim('.').lowercase()
            when {
                (type.contains("_adb-tls-pairing._tcp") || type.contains("pairing")) &&
                    endpoint.port in 1..65535 -> {
                    if (!pairingPortLockedByUser) {
                        pairingPortText = endpoint.port.toString()
                    }
                    AdbDiagLog.log("MDNS_PAIR", "${endpoint.host}:${endpoint.port} type=${endpoint.serviceType}")
                }
                (type.contains("_adb-tls-connect._tcp") || type.contains("connect")) &&
                    endpoint.port in 1..65535 -> {
                    connectPortText = endpoint.port.toString()
                    AdbDiagLog.log("MDNS_CONN", "${endpoint.host}:${endpoint.port} type=${endpoint.serviceType}")
                }
            }
        }
        discovery.start()
        onDispose { discovery.stop() }
    }

    LaunchedEffect(host, pairingPortText, connectPortText) {
        val pPort = pairingPortText.toIntOrNull()
        val cPort = connectPortText.toIntOrNull()
        if (host.isNotBlank() && pPort != null && cPort != null) {
            WirelessAdbClient.saveConfig(
                context,
                WirelessAdbConfig(
                    host = host,
                    connectPort = cPort,
                    pairingPort = pPort,
                    paired = snapshot?.wirelessAdbPaired == true
                )
            )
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
                "Active mode: ${snap.activeMode.name} • mDNS pair:${pairingPortText.ifBlank { "—" }} / conn:${connectPortText.ifBlank { "—" }}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        OutlinedTextField(
            value = host,
            onValueChange = { host = it },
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
                },
                label = { Text("Pair Port") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = connectPortText,
                onValueChange = { connectPortText = it.filter(Char::isDigit) },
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
                        val currentCfg = WirelessAdbClient.loadConfig(context)
                        WirelessAdbClient.saveConfig(
                            context,
                            WirelessAdbConfig(
                                host = host,
                                connectPort = cPort,
                                pairingPort = pPort,
                                paired = currentCfg.paired || snapshot?.wirelessAdbPaired == true
                            )
                        )
                        AdbDiagLog.log("CONN_TRY", "host=$host connPort=$cPort")
                        val res = WirelessAdbClient.execShell(context, "id")
                        val msg = res.fold(
                            onSuccess = { out ->
                                AdbDiagLog.log("CONN_OK", "host=$host connPort=$cPort out=${out.take(80)}")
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
                    val currentCfg = WirelessAdbClient.loadConfig(context)
                    WirelessAdbClient.saveConfig(
                        context,
                        WirelessAdbConfig(
                            host = host,
                            connectPort = connectPortText.toIntOrNull() ?: 5555,
                            pairingPort = pairingPortText.toIntOrNull() ?: 37099,
                            paired = currentCfg.paired || snapshot?.wirelessAdbPaired == true
                        )
                    )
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

        OutlinedTextField(
            value = commandInput,
            onValueChange = { commandInput = it },
            label = { Text("Shell command") },
            singleLine = true,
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
                enabled = combinedConsole.isNotBlank(),
                onClick = {
                    terminalOutput = ""
                    AdbDiagLog.clear()
                }
            ) { Text("Clear") }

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
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Text(
                    text = combinedConsole,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }
    }
}