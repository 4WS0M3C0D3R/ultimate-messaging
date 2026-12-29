package com.ultimate.messaging.messages

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.ultimate.messaging.pdu.BroadcastChannel
import com.ultimate.messaging.pdu.BroadcastEventLog
import com.ultimate.messaging.pdu.BroadcastLogStore

private fun channelAccentColor(channel: BroadcastChannel): Color = when (channel) {
    BroadcastChannel.SMS_STATUS -> Color(0xFF00E676)
    BroadcastChannel.SMS_INCOMING -> Color(0xFF00E5FF)
    BroadcastChannel.WAP_PUSH_MMS -> Color(0xFFEA80FC)
    BroadcastChannel.EMERGENCY_CB -> Color(0xFFFF5252)
    BroadcastChannel.SYSTEM_TELEMETRY -> Color(0xFFFFCA28)
    BroadcastChannel.CELL_TOWER_CHANGES -> Color(0xFF64B5F6)
}

private fun actionBadgeColor(action: String): Color = when {
    action.contains("PERM", ignoreCase = true) ||
        action.contains("ERR", ignoreCase = true) ||
        action.contains("FAIL", ignoreCase = true) -> Color(0xFFFF5252)
    action.contains("HANDOVER", ignoreCase = true) -> Color(0xFFFFCA28)
    action.contains("SERVING", ignoreCase = true) -> Color(0xFF00E676)
    else -> Color(0xFF64B5F6)
}

private fun copyBroadcastText(context: Context, label: String, text: String) {
    runCatching {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, "Copied :)", Toast.LENGTH_SHORT).show()
    }.onFailure {
        Toast.makeText(context, "Copy failed :(", Toast.LENGTH_SHORT).show()
    }
}

private fun formatBroadcastEvent(ev: BroadcastEventLog, fmt: SimpleDateFormat): String {
    val time = fmt.format(Date(ev.timestampMs))
    val detail = ev.detail.ifBlank { ev.channel.label }
    return "[$time] ${ev.channel.name} | ${ev.action} | $detail"
}

@Composable
private fun BroadcastTagPill(text: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = 0.16f))
            .border(1.dp, color.copy(alpha = 0.65f), RoundedCornerShape(999.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            color = color,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
fun BroadcastTogglesDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var states by remember { mutableStateOf(BroadcastPrefs.allStates(context)) }
    val events by BroadcastLogStore.events.collectAsState()
    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    LaunchedEffect(context) {
        states = BroadcastPrefs.allStates(context)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                "Broadcast Channels & Lab Log",
                color = Color(0xFF00E5FF),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Channels",
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TextButton(
                        onClick = {
                            val summary = BroadcastChannel.entries.joinToString("\n") { ch ->
                                val on = states[ch] == true
                                "${ch.name} (${ch.prefKey}): ${if (on) "ON" else "OFF"}"
                            }
                            copyBroadcastText(context, "Broadcast Channels", summary)
                        }
                    ) {
                        Text("Copy States", color = Color(0xFF00E5FF))
                    }
                }

                BroadcastChannel.entries.forEach { channel ->
                    val enabled = states[channel] == true
                    val accent = channelAccentColor(channel)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(accent.copy(alpha = 0.08f))
                            .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            channel.label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = accent,
                            modifier = Modifier.weight(1f)
                        )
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
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color(0xFF0B0F14),
                                checkedTrackColor = accent
                            )
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Recent Events (${events.size})",
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFFFCA28)
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            enabled = events.isNotEmpty(),
                            onClick = {
                                val dump = events.joinToString("\n") { formatBroadcastEvent(it, fmt) }
                                copyBroadcastText(context, "Broadcast Lab Log", dump)
                            }
                        ) {
                            Text("Copy All", color = Color(0xFF00E676))
                        }
                        TextButton(onClick = { BroadcastLogStore.clear() }) {
                            Text("Clear", color = Color(0xFFFF5252))
                        }
                    }
                }

                LazyColumn(
                    modifier = Modifier.heightIn(max = 180.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(events) { ev ->
                        val chColor = channelAccentColor(ev.channel)
                        val actColor = actionBadgeColor(ev.action)
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, chColor.copy(alpha = 0.45f), RoundedCornerShape(8.dp)),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            fmt.format(Date(ev.timestampMs)),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = Color(0xFFB0BEC5)
                                        )
                                        BroadcastTagPill(ev.channel.name, chColor)
                                        if (ev.action.isNotBlank()) {
                                            BroadcastTagPill(ev.action, actColor)
                                        }
                                    }
                                    Text(
                                        ev.detail.ifBlank { "${ev.action} · ${ev.channel.label}" },
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        copyBroadcastText(
                                            context,
                                            "Broadcast Event",
                                            formatBroadcastEvent(ev, fmt)
                                        )
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.ContentCopy,
                                        contentDescription = "Copy event",
                                        tint = chColor,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        }
    )
}