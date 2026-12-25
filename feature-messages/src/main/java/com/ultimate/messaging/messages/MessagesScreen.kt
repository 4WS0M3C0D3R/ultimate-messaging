package com.ultimate.messaging.messages

import android.app.role.RoleManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
fun MessagesScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val isDefault = isDefaultSmsApp(context)

    Column(
        modifier = modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Messages (Default SMS/MMS)", style = MaterialTheme.typography.headlineSmall)
        Text(
            text = if (isDefault) "Active default messaging handler (zero root/Shizuku needed)."
            else "Not currently default SMS app. Set ULTIMATE MESSAGING as default to unlock full PDU delivery.",
            color = if (isDefault) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error
        )
        if (!isDefault && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = context.getSystemService(RoleManager::class.java)
            val intent = roleManager?.createRequestRoleIntent(RoleManager.ROLE_SMS)
            if (intent != null) {
                Button(onClick = { context.startActivity(intent) }) {
                    Text("Set as Default SMS App")
                }
            }
        }
    }
}

private fun isDefaultSmsApp(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        context.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_SMS) == true
    } else {
        false
    }
}
