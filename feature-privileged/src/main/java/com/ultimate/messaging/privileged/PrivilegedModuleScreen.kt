package com.ultimate.messaging.privileged

import android.content.Intent
import android.widget.Toast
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
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
fun PrivilegedModuleScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var installed by remember { mutableStateOf(PrivilegedBridge.isShizukuInstalled(context)) }
    var snapshot by remember { mutableStateOf<PrivilegeSnapshot?>(null) }
    var statusText by remember {
        mutableStateOf(
            if (installed) "Shizuku: Installed (probing binder...)"
            else "Shizuku: Not installed • Root: Not checked"
        )
    }
    var diagOutput by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    fun refreshProbe(checkRoot: Boolean) {
        scope.launch {
            busy = true
            val result = PrivilegedBridge.probe(context, checkRoot = checkRoot)
            snapshot = result
            installed = result.shizukuInstalled
            statusText = result.detail
            busy = false
        }
    }

    LaunchedEffect(Unit) {
        refreshProbe(checkRoot = false)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Shizuku & Root", style = MaterialTheme.typography.headlineSmall)
        Text(statusText, style = MaterialTheme.typography.bodyMedium)

        snapshot?.let { snap ->
            Text(
                "Active mode: ${snap.activeMode.name}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = !busy,
                onClick = {
                    val launch = context.packageManager.getLaunchIntentForPackage(PrivilegedBridge.SHIZUKU_PACKAGE)
                    if (launch != null) {
                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(launch)
                        statusText = if (installed) {
                            "Opened Shizuku service manager"
                        } else {
                            "Opened Shizuku app to start/allow service"
                        }
                    } else {
                        Toast.makeText(context, "Shizuku app not installed :(", Toast.LENGTH_SHORT).show()
                        statusText = "Shizuku: Not installed"
                    }
                }
            ) {
                Text(if (installed) "Open Shizuku" else "Start / Open Shizuku")
            }

            OutlinedButton(
                enabled = !busy,
                onClick = {
                    scope.launch {
                        busy = true
                        val result = PrivilegedBridge.probe(context, checkRoot = true)
                        snapshot = result
                        installed = result.shizukuInstalled
                        statusText = if (result.rootAvailable) {
                            "Root (su): Available :)"
                        } else {
                            "Root (su): Not granted :("
                        }
                        Toast.makeText(context, statusText, Toast.LENGTH_SHORT).show()
                        busy = false
                    }
                }
            ) {
                Text("Check Root")
            }
        }

        if (snapshot?.rootAvailable == true) {
            OutlinedButton(
                enabled = !busy,
                onClick = {
                    scope.launch {
                        busy = true
                        val res = PrivilegedBridge.runRootShell("dumpsys isms | head -n 40")
                        diagOutput = res.fold(
                            onSuccess = { it.ifBlank { "(empty output)" } },
                            onFailure = { "Error: ${it.message}" }
                        )
                        busy = false
                    }
                }
            ) {
                Text("Snapshot isms (su)")
            }
        }

        if (diagOutput.isNotBlank()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Text(
                    text = diagOutput,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }
    }
}