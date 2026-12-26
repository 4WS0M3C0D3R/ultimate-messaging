package com.ultimate.messaging

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ultimate.messaging.about.AboutUpdatesScreen
import com.ultimate.messaging.lab.DeliveryLabScreen
import com.ultimate.messaging.messages.MessagesScreen
import com.ultimate.messaging.pdu.ThemePalette
import com.ultimate.messaging.privileged.PrivilegedModuleScreen
import com.ultimate.messaging.security.LockMode
import com.ultimate.messaging.security.SecurityManager
import com.ultimate.messaging.ui.UltimateTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val context = LocalContext.current
            val lifecycleOwner = LocalLifecycleOwner.current

            var palette by remember { mutableStateOf(ThemePalette.CYBER_AMOLED) }
            var lockRequired by remember { mutableStateOf(SecurityManager.isLockRequired(context)) }
            var isUnlocked by remember { mutableStateOf(!lockRequired) }

            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME -> {
                            lockRequired = SecurityManager.isLockRequired(context)
                            if (!lockRequired) isUnlocked = true
                        }
                        Lifecycle.Event.ON_STOP -> {
                            lockRequired = SecurityManager.isLockRequired(context)
                            if (lockRequired) isUnlocked = false
                        }
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            UltimateTheme(palette = palette) {
                if (lockRequired && !isUnlocked) {
                    LockGateScreen(
                        mode = SecurityManager.getLockMode(context),
                        onUnlocked = { isUnlocked = true }
                    )
                } else {
                    UltimateMessagingShell(
                        palette = palette,
                        onPaletteChange = { palette = it }
                    )
                }
            }
        }
    }
}

@Composable
private fun LockGateScreen(
    mode: LockMode,
    onUnlocked: () -> Unit
) {
    val context = LocalContext.current
    var secretInput by remember { mutableStateOf("") }
    var totpInput by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }

    val needsTotp = mode == LockMode.PIN_AND_TOTP

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)
        ) {
            Text("App Locked", style = MaterialTheme.typography.headlineSmall)
            Text("Mode: ${mode.label}", style = MaterialTheme.typography.bodyMedium)

            OutlinedTextField(
                value = secretInput,
                onValueChange = {
                    secretInput = it
                    errorText = null
                },
                label = { Text(if (mode == LockMode.PASSWORD) "Password" else "PIN") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (mode == LockMode.PASSWORD) KeyboardType.Password else KeyboardType.NumberPassword
                ),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            if (needsTotp) {
                OutlinedTextField(
                    value = totpInput,
                    onValueChange = {
                        totpInput = it
                        errorText = null
                    },
                    label = { Text("6-Digit 2FA Code") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (errorText != null) {
                Text(
                    text = errorText.orEmpty(),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }

            Button(
                onClick = {
                    if (SecurityManager.isLockedOut(context)) {
                        errorText = "Too many failed attempts. Wait 30s and retry."
                        return@Button
                    }
                    val credOk = SecurityManager.verifyCredential(context, secretInput)
                    val totpOk = !needsTotp || SecurityManager.verifyTotp(context, totpInput)
                    if (credOk && totpOk) {
                        secretInput = ""
                        totpInput = ""
                        errorText = null
                        onUnlocked()
                    } else {
                        errorText = if (SecurityManager.isLockedOut(context)) {
                            "Locked out for 30s."
                        } else {
                            "Invalid credential${if (needsTotp) " or 2FA code" else ""}."
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Unlock")
            }
        }
    }
}

@Composable
private fun UltimateMessagingShell(
    palette: ThemePalette,
    onPaletteChange: (ThemePalette) -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf(
        Triple("Messages", Icons.Rounded.ChatBubble, 0),
        Triple("Lab", Icons.Rounded.Science, 1),
        Triple("Root/Shizuku", Icons.Rounded.Security, 2),
        Triple("About", Icons.Rounded.Info, 3),
    )

    Scaffold(
        bottomBar = {
            NavigationBar {
                tabs.forEach { (label, icon, idx) ->
                    NavigationBarItem(
                        selected = selectedTab == idx,
                        onClick = { selectedTab = idx },
                        icon = { Icon(icon, contentDescription = label) },
                        label = { Text(label) }
                    )
                }
            }
        }
    ) { innerPadding ->
        when (selectedTab) {
            0 -> MessagesScreen(modifier = Modifier.padding(innerPadding))
            1 -> DeliveryLabScreen(modifier = Modifier.padding(innerPadding))
            2 -> PrivilegedModuleScreen(modifier = Modifier.padding(innerPadding))
            else -> AboutUpdatesScreen(
                modifier = Modifier.padding(innerPadding),
                currentPalette = palette,
                onPaletteChange = onPaletteChange,
                repoSlug = BuildConfig.GITHUB_REPO,
                versionName = BuildConfig.VERSION_NAME
            )
        }
    }
}