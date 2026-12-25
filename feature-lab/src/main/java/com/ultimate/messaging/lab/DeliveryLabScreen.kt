package com.ultimate.messaging.lab

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.ultimate.messaging.pdu.PduSectionColor
import com.ultimate.messaging.pdu.StatusReportDecoder

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeliveryLabScreen(modifier: Modifier = Modifier) {
    val samples = listOf(
        "0791198901506199065C0A814874770370622152812230226221528122402200",
        "079119890150619906580A810931170965622152813105226221528131052245"
    )

    Column(
        modifier = modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Delivery Report Lab (Option B)", style = MaterialTheme.typography.headlineSmall)
        samples.forEach { hex ->
            val decoded = StatusReportDecoder.decodeHex(hex)
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${decoded.statusLabel} • MsgRef ${decoded.messageRef}", style = MaterialTheme.typography.titleMedium)
                    Text("SMSC: ${decoded.smsc} (${decoded.smscLookupTag})", style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        decoded.sections.forEach { badge ->
                            val chipColor = when (badge.color) {
                                PduSectionColor.CYAN -> Color(0xFF00BCD4)
                                PduSectionColor.BLUE -> Color(0xFF448AFF)
                                PduSectionColor.MAGENTA -> Color(0xFFE040FB)
                                PduSectionColor.AMBER -> Color(0xFFFFB300)
                                PduSectionColor.EMERALD -> Color(0xFF00E676)
                                PduSectionColor.CRIMSON -> Color(0xFFFF5252)
                                PduSectionColor.MUTED -> Color(0xFF90A4AE)
                            }
                            AssistChip(
                                onClick = {},
                                label = { Text("${badge.label}: ${badge.value}") },
                                colors = AssistChipDefaults.assistChipColors(labelColor = chipColor)
                            )
                        }
                    }
                    Text(decoded.rawHex, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
