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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.ultimate.messaging.pdu.DeliveryReportStore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun MessagesScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var isDefault by remember { mutableStateOf(isDefaultSmsApp(context)) }
    var hasSmsPerms by remember { mutableStateOf(hasSmsPermissions(context)) }
    val activeSims = remember(hasSmsPerms) { SimManager.getActiveSims(context) }

    var selectedSimIndex by remember { mutableIntStateOf(0) }
    val folders = listOf("Inbox", "Outbox", "Sent", "Trash")
    var selectedFolder by remember { mutableIntStateOf(0) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var messages by remember { mutableStateOf<List<SmsRecord>>(emptyList()) }

    var showComposer by remember { mutableStateOf(false) }
    var recipient by remember { mutableStateOf("") }
    var messageBody by remember { mutableStateOf("") }
    var requestReport by remember { mutableStateOf(true) }

    val currentSubId = activeSims.getOrNull(selectedSimIndex)?.subscriptionId ?: -1
    val capturedReports by DeliveryReportStore.reports.collectAsState()

    LaunchedEffect(selectedFolder, currentSubId, hasSmsPerms, refreshTick) {
        messages = if (hasSmsPerms) {
            SmsRepository.loadFolder(context, selectedFolder, currentSubId)
        } else {
            emptyList()
        }
    }

    val roleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        isDefault = isDefaultSmsApp(context)
        hasSmsPerms = hasSmsPermissions(context)
        refreshTick++
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasSmsPerms = hasSmsPermissions(context)
        refreshTick++
    }

    if (showComposer) {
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
                        selectedFolder = 2 // Jump to Sent
                        refreshTick++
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

    val dateFmt = remember { SimpleDateFormat("dd MMM HH:mm:ss", Locale.getDefault()) }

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
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Messages", style = MaterialTheme.typography.headlineSmall)
                IconButton(onClick = { refreshTick++ }) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "Refresh")
                }
            }

            if (!isDefault || !hasSmsPerms) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            val rm = context.getSystemService(RoleManager::class.java)
                            val intent = rm?.createRequestRoleIntent(RoleManager.ROLE_SMS)
                            if (intent != null) roleLauncher.launch(intent)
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
                    OutlinedButton(onClick = {
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", context.packageName, null)
                        }
                        context.startActivity(intent)
                    }) { Text("App Info") }
                }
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

            if (messages.isEmpty()) {
                Text(
                    "No messages in ${folders[selectedFolder]} yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 16.dp)
                )
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(messages, key = { "${it.id}_${it.dateMs}" }) { msg ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    val badge = if (selectedFolder == 2) {
                                        capturedReports.firstOrNull { r ->
                                            val a = msg.address.filter { it.isDigit() }.takeLast(10)
                                            val b = r.destination.filter { it.isDigit() }.takeLast(10)
                                            a.isNotEmpty() && a == b
                                        }?.statusBadge ?: if (msg.status == 0) "0x00" else null
                                    } else null
                                    Text(
                                        buildString {
                                            append("${msg.address} • ${dateFmt.format(Date(msg.dateMs))}")
                                            if (badge != null) append(" • $badge")
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(msg.body, style = MaterialTheme.typography.bodyMedium)
                                }
                                IconButton(onClick = {
                                    if (selectedFolder != 3) {
                                        SmsRepository.moveToTrash(context, msg, selectedFolder)
                                    } else {
                                        SmsRepository.deletePermanently(context, msg)
                                    }
                                    refreshTick++
                                }) {
                                    Icon(Icons.Outlined.Delete, contentDescription = if (selectedFolder != 3) "Move to Trash" else "Delete permanently")
                                }
                            }
                        }
                    }
                }
            }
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
