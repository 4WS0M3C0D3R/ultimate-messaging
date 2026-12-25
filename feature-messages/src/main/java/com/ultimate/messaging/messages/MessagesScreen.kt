package com.ultimate.messaging.messages

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

@Composable
fun MessagesScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var isDefault by remember { mutableStateOf(isDefaultSmsApp(context)) }
    var hasSmsPerms by remember { mutableStateOf(hasSmsPermissions(context)) }
    val activeSims = remember(hasSmsPerms) { SimManager.getActiveSims(context) }

    var selectedSimIndex by remember { mutableIntStateOf(0) }
    val folders = listOf("Inbox", "Outbox", "Sent", "Trash")
    var selectedFolder by remember { mutableIntStateOf(0) }

    var showComposer by remember { mutableStateOf(false) }
    var recipient by remember { mutableStateOf("") }
    var messageBody by remember { mutableStateOf("") }
    var requestReport by remember { mutableStateOf(true) }

    val roleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        isDefault = isDefaultSmsApp(context)
        hasSmsPerms = hasSmsPermissions(context)
        Toast.makeText(
            context,
            if (isDefault) "Default SMS set :)" else "Default SMS not granted :(",
            Toast.LENGTH_SHORT
        ).show()
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasSmsPerms = hasSmsPermissions(context)
        Toast.makeText(
            context,
            if (hasSmsPerms) "SMS permissions granted :)" else "Allow Restricted Settings in App Info :(",
            Toast.LENGTH_SHORT
        ).show()
    }

    if (showComposer) {
        val currentSubId = activeSims.getOrNull(selectedSimIndex)?.subscriptionId ?: -1
        AlertDialog(
            onDismissRequest = { showComposer = false },
            title = { Text("New SMS / MMS") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = recipient,
                        onValueChange = { recipient = it },
                        label = { Text("To (e.g. +9198...)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = messageBody,
                        onValueChange = { messageBody = it },
                        label = { Text("Message") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = requestReport, onCheckedChange = { requestReport = it })
                        Text("Request Delivery Report (PDU Lab)")
                    }
                    TextButton(onClick = {
                        val mmsIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("mmsto:${recipient.trim()}")).apply {
                            putExtra("sms_body", messageBody)
                        }
                        runCatching { context.startActivity(mmsIntent) }.onFailure {
                            Toast.makeText(context, "SORRY :(", Toast.LENGTH_SHORT).show()
                        }
                    }) {
                        Text("Open MMS Attachment Intent")
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (recipient.isBlank() || messageBody.isBlank()) {
                        Toast.makeText(context, "SORRY :(", Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    val res = SmsSender.sendSms(
                        context = context,
                        destination = recipient.trim(),
                        body = messageBody,
                        subscriptionId = currentSubId,
                        requestDeliveryReport = requestReport
                    )
                    res.onSuccess {
                        Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
                        recipient = ""
                        messageBody = ""
                        showComposer = false
                    }.onFailure { err ->
                        Toast.makeText(context, "Send failed: ${err.message ?: "error"}", Toast.LENGTH_SHORT).show()
                    }
                }) {
                    Text("Send SMS")
                }
            },
            dismissButton = {
                TextButton(onClick = { showComposer = false }) { Text("Cancel") }
            }
        )
    }

    Scaffold(
        modifier = modifier,
        floatingActionButton = {
            FloatingActionButton(onClick = { showComposer = true }) {
                Icon(Icons.Outlined.Edit, contentDescription = "Compose SMS/MMS")
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(innerPadding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Messages", style = MaterialTheme.typography.headlineSmall)

            if (!isDefault || !hasSmsPerms) {
                Text(
                    text = if (!isDefault) "Not set as default SMS app yet."
                    else "SMS Permissions missing (check Restricted Settings in App Info).",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            val rm = context.getSystemService(RoleManager::class.java)
                            val intent = rm?.createRequestRoleIntent(RoleManager.ROLE_SMS)
                            if (intent != null) roleLauncher.launch(intent)
                            else Toast.makeText(context, "SORRY :(", Toast.LENGTH_SHORT).show()
                        }
                    }) { Text("Set Default SMS") }
                    OutlinedButton(onClick = {
                        permissionLauncher.launch(
                            arrayOf(
                                Manifest.permission.READ_SMS,
                                Manifest.permission.RECEIVE_SMS,
                                Manifest.permission.SEND_SMS,
                                Manifest.permission.RECEIVE_MMS,
                                Manifest.permission.RECEIVE_WAP_PUSH,
                                Manifest.permission.READ_PHONE_STATE
                            )
                        )
                    }) { Text("Allow SMS") }
                }
                OutlinedButton(onClick = {
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.fromParts("package", context.packageName, null)
                    }
                    context.startActivity(intent)
                }) { Text("Open App Info") }
            }

            if (activeSims.size > 1) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    activeSims.forEachIndexed { index, sim ->
                        FilterChip(
                            selected = selectedSimIndex == index,
                            onClick = { selectedSimIndex = index },
                            label = { Text("SIM ${sim.slotIndex + 1} · ${sim.displayName}") }
                        )
                    }
                }
            }

            TabRow(selectedTabIndex = selectedFolder, modifier = Modifier.fillMaxWidth()) {
                folders.forEachIndexed { index, label ->
                    Tab(
                        selected = selectedFolder == index,
                        onClick = { selectedFolder = index },
                        text = { Text(label) }
                    )
                }
            }

            val simLabel = if (activeSims.size > 1) {
                val sim = activeSims.getOrNull(selectedSimIndex)
                "SIM ${(sim?.slotIndex ?: 0) + 1} (subId=${sim?.subscriptionId ?: -1})"
            } else "Single SIM"

            Text("Viewing ${folders[selectedFolder]} • $simLabel", style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private fun isDefaultSmsApp(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        context.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_SMS) == true
    } else false
}

private fun hasSmsPermissions(context: Context): Boolean {
    return ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) ==
        PackageManager.PERMISSION_GRANTED &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) ==
        PackageManager.PERMISSION_GRANTED &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) ==
        PackageManager.PERMISSION_GRANTED
}
