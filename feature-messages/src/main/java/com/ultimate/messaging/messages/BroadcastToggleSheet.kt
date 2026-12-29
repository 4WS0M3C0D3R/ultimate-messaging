package com.ultimate.messaging.messages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
        title = { Text("Broadcast Channels & Lab Log") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BroadcastChannel.entries.forEach { channel ->
                    val enabled = states[channel] == true
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(channel.label, style = MaterialTheme.typography.bodyMedium)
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

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Recent Events (${events.size})", fontWeight = FontWeight.Bold)
                    TextButton(onClick = { BroadcastLogStore.clear() }) { Text("Clear") }
                }

                LazyColumn(
                    modifier = Modifier.heightIn(max = 180.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(events) { ev ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(8.dp)) {
                                Text(
                                    "${fmt.format(Date(ev.timestampMs))} · ${ev.channel.name}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    ev.detail.ifBlank { "${ev.action} · ${ev.channel.label}" },
                                    style = MaterialTheme.typography.bodySmall
                                )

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
