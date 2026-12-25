package com.ultimate.messaging.privileged

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
fun PrivilegedModuleScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var statusText by remember { mutableStateOf("Shizuku: Not checked • Root: Not checked") }

    Column(
        modifier = modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Shizuku & Root", style = MaterialTheme.typography.headlineSmall)
        Text(statusText, style = MaterialTheme.typography.bodyMedium)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                val launch = context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(launch)
                    statusText = "Opened Shizuku app to start/allow service"
                } else {
                    Toast.makeText(context, "Shizuku app not installed :(", Toast.LENGTH_SHORT).show()
                    statusText = "Shizuku: Not installed"
                }
            }) {
                Text("Start / Open Shizuku")
            }
            OutlinedButton(onClick = {
                val hasSu = try {
                    val p = Runtime.getRuntime().exec(arrayOf("su", "-c", "id"))
                    p.waitFor() == 0
                } catch (_: Exception) {
                    false
                }
                statusText = if (hasSu) "Root (su): Available :)" else "Root (su): Not granted :("
                Toast.makeText(context, statusText, Toast.LENGTH_SHORT).show()
            }) {
                Text("Check Root")
            }
        }
    }
}
