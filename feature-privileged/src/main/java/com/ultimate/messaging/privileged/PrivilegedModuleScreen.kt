package com.ultimate.messaging.privileged

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun PrivilegedModuleScreen(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Shizuku & Root Enrichment (Isolated)", style = MaterialTheme.typography.headlineSmall)
        Text("Optional only. Never gates or blocks SMS/MMS delivery or 3GPP PDU decoding.")
        Text("• Shizuku / ADB READ_LOGS: best-effort IMS messageID, rpRef, callID, ACK 202.")
        Text("• Root (su): optional modem/radio buffer capture; 8-bit messageID wraps at 255.")
    }
}
