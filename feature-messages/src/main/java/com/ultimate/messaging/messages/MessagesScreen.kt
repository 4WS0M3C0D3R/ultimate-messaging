package com.ultimate.messaging.messages

import android.Manifest
import android.app.role.RoleManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Restore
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.ultimate.messaging.pdu.DeliveryReportStore
import com.ultimate.messaging.pdu.FeatureStealthPrefs
import com.ultimate.messaging.pdu.StealthTarget
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val ASCII_SMILEYS = listOf(":-)", ":-D", ";-)", ":-P", ":'(", ":-/")
private val UNICODE_EMOJIS = listOf(
    "😀", "😂", "😍", "👍", "🙏", "🎉", "❤️", "🔥", "😎", "🤔", "😢", "👌"
)

private val GSM_7BIT_CHARS = (
    "@£$¥èéùìòÇ\nØø\rÅåΔ_ΦΓΛΩΠΨΣΘΞÆæßÉ !\"#¤%&'()*+,-./0123456789:;<=>?" +
        "¡ABCDEFGHIJKLMNOPQRSTUVWXYZÄÖÑÜ§¿abcdefghijklmnopqrstuvwxyzäöñüà"
    ).toSet()

private fun estimateSmsEncoding(text: String): String {
    val units = text.codePointCount(0, text.length)
    if (units == 0) return "GSM-7 · 0/160"
    val isGsm7 = text.all { it in GSM_7BIT_CHARS }
    return if (isGsm7) {
        val parts = if (units <= 160) 1 else ((units + 152) / 153)
        "GSM-7 · $units units ($parts seg)"
    } else {
        val parts = if (units <= 70) 1 else ((units + 66) / 67)
        "UCS-2 · $units units ($parts seg)"
    }
}

private fun insertAtCursor(current: TextFieldValue, token: String): TextFieldValue {
    val start = current.selection.min.coerceIn(0, current.text.length)
    val end = current.selection.max.coerceIn(0, current.text.length)
    val updated = current.text.replaceRange(start, end, token)
    val cursor = start + token.length
    return TextFieldValue(text = updated, selection = TextRange(cursor))
}

private fun saveMmsPartToDownloads(context: Context, part: MmsPartInfo): Boolean {
    return runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, part.name)
                put(MediaStore.Downloads.MIME_TYPE, part.contentType.ifBlank { "application/octet-stream" })
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/UltimateMMS")
            }
            val dst = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return false
            context.contentResolver.openInputStream(part.contentUri)?.use { input ->
                context.contentResolver.openOutputStream(dst)?.use { output ->
                    input.copyTo(output, bufferSize = 16 * 1024)
                }
            } ?: return false
            true
        } else false
    }.getOrDefault(false)
}

@Composable
fun MessagesScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var isDefault by remember { mutableStateOf(isDefaultSmsApp(context)) }
    var hasSmsPerms by remember { mutableStateOf(hasSmsPermissions(context)) }
    val activeSims = remember(hasSmsPerms) { SimManager.getActiveSims(context) }

    var selectedSimIndex by remember { mutableIntStateOf(0) }
    val folders = listOf("Inbox", "Outbox", "Sent", "Trash")
    var selectedFolder by remember { mutableIntStateOf(0) }
    var trashSortOrder by remember { mutableStateOf(SmsRepository.getTrashSortOrder(context)) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var messages by remember { mutableStateOf<List<SmsRecord>>(emptyList()) }

    var showComposer by remember { mutableStateOf(false) }
    var recipient by remember { mutableStateOf("") }
    var messageField by remember { mutableStateOf(TextFieldValue("")) }
    var attachments by remember { mutableStateOf<List<MmsAttachment>>(emptyList()) }
    var requestReport by remember { mutableStateOf(true) }
    var smileyTab by remember { mutableIntStateOf(0) }

    var editingRecord by remember { mutableStateOf<SmsRecord?>(null) }
    var editBody by remember { mutableStateOf("") }

    var inspectedMms by remember { mutableStateOf<SmsRecord?>(null) }
    var inspectedParts by remember { mutableStateOf<List<MmsPartInfo>>(emptyList()) }
    var showBroadcastToggles by remember { mutableStateOf(false) }
    val currentSubId = activeSims.getOrNull(selectedSimIndex)?.subscriptionId ?: -1
    val capturedReports by DeliveryReportStore.reports.collectAsState()
    val hiddenTargets by FeatureStealthPrefs.hiddenTargetsFlow.collectAsState()
    val telemetryHidden = StealthTarget.BROADCAST_TELEMETRY.id in hiddenTargets

    LaunchedEffect(telemetryHidden) {
        if (telemetryHidden) showBroadcastToggles = false
    }

    LaunchedEffect(selectedFolder, currentSubId, hasSmsPerms, refreshTick, trashSortOrder) {
        isDefault = isDefaultSmsApp(context)
        hasSmsPerms = hasSmsPermissions(context)
        messages = runCatching {
            if (hasSmsPerms || selectedFolder == 3) {
                SmsRepository.loadFolder(context, selectedFolder, currentSubId, trashSortOrder)
            } else {
                emptyList()
            }
        }.getOrElse { emptyList() }
    }

    LaunchedEffect(inspectedMms) {
        inspectedParts = inspectedMms?.let { SmsRepository.queryMmsParts(context, it.id) }.orEmpty()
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

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            val resolved = uris.map { SmsRepository.resolveAttachment(context, it) }
            attachments = attachments + resolved
        }
    }

    inspectedMms?.let { targetMms ->
        AlertDialog(
            onDismissRequest = { inspectedMms = null },
            title = { Text("MMS Parts · ${targetMms.address}") },
            text = {
                if (inspectedParts.isEmpty()) {
                    Text("No parts found in provider.")
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(inspectedParts, key = { it.id }) { part ->
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text("${part.name} (${part.contentType})", fontWeight = FontWeight.Bold)
                                    if (part.text.isNotBlank()) Text(part.text)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        TextButton(onClick = {
                                            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                                                setDataAndType(part.contentUri, part.contentType.ifBlank { "*/*" })
                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            }
                                            runCatching { context.startActivity(viewIntent) }.onFailure {
                                                Toast.makeText(context, "No viewer for ${part.contentType}", Toast.LENGTH_SHORT).show()
                                            }
                                        }) { Text("Open") }
                                        TextButton(onClick = {
                                            val ok = saveMmsPartToDownloads(context, part)
                                            Toast.makeText(context, if (ok) "Saved to Downloads" else "Save failed", Toast.LENGTH_SHORT).show()
                                        }) { Text("Save") }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { inspectedMms = null }) { Text("Close") }
            }
        )
    }

    if (showComposer) {
        val totalBytes = attachments.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        val activeSmileys = if (smileyTab == 0) UNICODE_EMOJIS else ASCII_SMILEYS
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
                        value = messageField,
                        onValueChange = { messageField = it },
                        label = { Text("Message") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            estimateSmsEncoding(messageField.text),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            FilterChip(
                                selected = smileyTab == 0,
                                onClick = { smileyTab = 0 },
                                label = { Text("Emoji") }
                            )
                            FilterChip(
                                selected = smileyTab == 1,
                                onClick = { smileyTab = 1 },
                                label = { Text("ASCII") }
                            )
                        }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(activeSmileys) { token ->
                            FilterChip(
                                selected = false,
                                onClick = { messageField = insertAtCursor(messageField, token) },
                                label = { Text(token) }
                            )
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(onClick = { filePickerLauncher.launch(arrayOf("*/*")) }) {
                            Text("Attach Files")
                        }
                        if (attachments.isNotEmpty()) {
                            Text(
                                "${attachments.size} file(s) • ${totalBytes / 1024} KB",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                    if (attachments.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(attachments, key = { it.uri.toString() + it.displayName }) { att ->
                                FilterChip(
                                    selected = true,
                                    onClick = { attachments = attachments.filterNot { it === att } },
                                    label = { Text("${att.displayName} ×") }
                                )
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = requestReport, onCheckedChange = { requestReport = it })
                        Text("Request Delivery Report (PDU Lab)")
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            val body = messageField.text
                            if (recipient.isBlank() || (body.isBlank() && attachments.isEmpty())) {
                                Toast.makeText(context, "SORRY :(", Toast.LENGTH_SHORT).show()
                                return@TextButton
                            }
                            MmsSender.sendMms(
                                context = context,
                                destination = recipient.trim(),
                                body = body,
                                attachments = attachments,
                                subscriptionId = currentSubId
                            ).onSuccess { msg ->
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                recipient = ""
                                messageField = TextFieldValue("")
                                attachments = emptyList()
                                showComposer = false
                                selectedFolder = 1
                                refreshTick++
                            }.onFailure { err ->
                                Toast.makeText(context, "MMS failed: ${err.message ?: "error"}", Toast.LENGTH_SHORT).show()
                            }
                        }) {
                            Text("Send MMS")
                        }
                        TextButton(onClick = {
                            val mmsIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("mmsto:${recipient.trim()}")).apply {
                                putExtra("sms_body", messageField.text)
                            }
                            runCatching { context.startActivity(mmsIntent) }.onFailure {
                                Toast.makeText(context, "SORRY :(", Toast.LENGTH_SHORT).show()
                            }
                        }) {
                            Text("External Intent")
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val body = messageField.text
                    if (recipient.isBlank() || body.isBlank()) {
                        Toast.makeText(context, "SORRY :(", Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    FeatureStealthPrefs.checkAndUnhideIfMatched(context, body)
                    val res = SmsSender.sendSms(
                        context = context,
                        destination = recipient.trim(),
                        body = body,
                        subscriptionId = currentSubId,
                        requestDeliveryReport = requestReport
                    )
                    res.onSuccess {
                        Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
                        recipient = ""
                        messageField = TextFieldValue("")
                        attachments = emptyList()
                        showComposer = false
                        selectedFolder = 1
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

    editingRecord?.let { target ->
        AlertDialog(
            onDismissRequest = { editingRecord = null },
            title = { Text("Edit Message") },
            text = {
                OutlinedTextField(
                    value = editBody,
                    onValueChange = { editBody = it },
                    label = { Text("Message body") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    val ok = SmsRepository.editMessage(context, target, selectedFolder, editBody)
                    Toast.makeText(context, if (ok) "Updated :)" else "SORRY :(", Toast.LENGTH_SHORT).show()
                    editingRecord = null
                    refreshTick++
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { editingRecord = null }) { Text("Cancel") }
            }
        )
    }

    if (showBroadcastToggles && !telemetryHidden) {
        BroadcastTogglesDialog(onDismiss = { showBroadcastToggles = false })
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
                Row {
                    if (!telemetryHidden) {
                        IconButton(onClick = { showBroadcastToggles = true }) {
                            Icon(Icons.Outlined.Sensors, contentDescription = "Broadcast toggles")
                        }
                    }
                    IconButton(onClick = { refreshTick++ }) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh")
                    }
                }
            }

            if (!isDefault || !hasSmsPerms) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!isDefault) {
                        Button(onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                val rm = context.getSystemService(RoleManager::class.java)
                                val intent = rm?.createRequestRoleIntent(RoleManager.ROLE_SMS)
                                if (intent != null) roleLauncher.launch(intent)
                            }
                        }) { Text("Set Default SMS") }
                    }
                    if (!hasSmsPerms) {
                        OutlinedButton(onClick = {
                            val perms = mutableListOf(
                                Manifest.permission.READ_SMS,
                                Manifest.permission.RECEIVE_SMS,
                                Manifest.permission.SEND_SMS,
                                Manifest.permission.RECEIVE_MMS,
                                Manifest.permission.RECEIVE_WAP_PUSH,
                                Manifest.permission.READ_PHONE_STATE,
                                Manifest.permission.ACCESS_FINE_LOCATION
                            )
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                perms.add(Manifest.permission.READ_PHONE_NUMBERS)
                            }
                            permissionLauncher.launch(perms.toTypedArray())
                        }) { Text("Allow SMS") }
                    }
                    OutlinedButton(onClick = {
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", context.packageName, null)
                        }
                        context.startActivity(intent)
                    }) { Text("App Info") }
                }
            }

            if (activeSims.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    activeSims.forEachIndexed { index, sim ->
                        FilterChip(
                            selected = selectedSimIndex == index,
                            onClick = { selectedSimIndex = index },
                            label = { Text(sim.label) }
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

            if (selectedFolder == 3) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(TrashSortOrder.entries) { order ->
                        FilterChip(
                            selected = trashSortOrder == order,
                            onClick = {
                                trashSortOrder = order
                                SmsRepository.setTrashSortOrder(context, order)
                            },
                            label = { Text(order.label) }
                        )
                    }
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
                    itemsIndexed(
                        items = messages,
                        key = { idx, it ->
                            "${selectedFolder}_${trashSortOrder.name}_${idx}_${if (it.isMms) "M" else "S"}_${it.id}_${it.dateMs}"
                        }
                    ) { _, msg ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = msg.isMms && selectedFolder != 3) {
                                    inspectedMms = msg
                                }
                        ) {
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
                                            if (msg.isMms) append(" • [MMS ${msg.partCount}p]")
                                            if (badge != null) append(" • $badge")
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(msg.body, style = MaterialTheme.typography.bodyMedium)
                                }
                                Row {
                                    if (!msg.isMms || selectedFolder == 3) {
                                        IconButton(onClick = {
                                            editingRecord = msg
                                            editBody = msg.body
                                        }) {
                                            Icon(Icons.Outlined.Edit, contentDescription = "Edit message")
                                        }
                                    }
                                    if (selectedFolder == 3) {
                                        IconButton(onClick = {
                                            val ok = SmsRepository.restoreFromTrash(context, msg)
                                            Toast.makeText(context, if (ok) "Restored :)" else "SORRY :(", Toast.LENGTH_SHORT).show()
                                            refreshTick++
                                        }) {
                                            Icon(Icons.Outlined.Restore, contentDescription = "Restore")
                                        }
                                    }
                                    IconButton(onClick = {
                                        if (selectedFolder != 3) {
                                            SmsRepository.moveToTrash(context, msg, selectedFolder)
                                        } else {
                                            SmsRepository.deletePermanently(context, msg)
                                        }
                                        refreshTick++
                                    }) {
                                        Icon(
                                            Icons.Outlined.Delete,
                                            contentDescription = if (selectedFolder != 3) "Move to Trash" else "Delete permanently"
                                        )
                                    }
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