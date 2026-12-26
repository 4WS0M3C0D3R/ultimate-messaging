package com.ultimate.messaging.about

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.ultimate.messaging.pdu.ThemePalette
import com.ultimate.messaging.security.LockMode
import com.ultimate.messaging.security.SecurityManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class UpdateState { IDLE, CHECKING, UPDATE_AVAILABLE, UP_TO_DATE }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AboutUpdatesScreen(
    modifier: Modifier = Modifier,
    currentPalette: ThemePalette,
    onPaletteChange: (ThemePalette) -> Unit,
    repoSlug: String,
    versionName: String
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var updateState by remember { mutableStateOf(UpdateState.IDLE) }
    var updateMessage by remember { mutableStateOf("Tap to check GitHub Releases") }
    var apkUrl by remember { mutableStateOf<String?>(null) }
    var isDownloading by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableIntStateOf(0) }

    var lockMode by remember { mutableStateOf(SecurityManager.getLockMode(context)) }
    var pinInput by remember { mutableStateOf("") }
    var totpCode by remember { mutableStateOf(SecurityManager.currentTotpCode(context).orEmpty()) }

    val buttonColor = when (updateState) {
        UpdateState.CHECKING -> Color(0xFFFFC107)         // Yellow
        UpdateState.UPDATE_AVAILABLE -> Color(0xFF00C853) // Green
        UpdateState.UP_TO_DATE -> Color(0xFFD50000)       // Red
        UpdateState.IDLE -> MaterialTheme.colorScheme.primary
    }

    val buttonLabel = when (updateState) {
        UpdateState.CHECKING -> "Checking update..."
        UpdateState.UPDATE_AVAILABLE -> "Update Available!"
        UpdateState.UP_TO_DATE -> "No Update (Latest Installed)"
        UpdateState.IDLE -> "Check for Update"
    }

    val repoUrl = "https://github.com/$repoSlug"

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("About & Updates", style = MaterialTheme.typography.headlineSmall)
        Text("ULTIMATE MESSAGING • v$versionName")
        Text(
            text = "GitHub: $repoUrl",
            color = MaterialTheme.colorScheme.primary,
            textDecoration = TextDecoration.Underline,
            modifier = Modifier.clickable {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(repoUrl)))
            }
        )

        Button(
            colors = ButtonDefaults.buttonColors(
                containerColor = buttonColor,
                contentColor = if (updateState == UpdateState.CHECKING) Color.Black else Color.White
            ),
            onClick = {
                if (updateState == UpdateState.CHECKING || isDownloading) return@Button
                updateState = UpdateState.CHECKING
                updateMessage = "Checking $repoSlug..."
                scope.launch {
                    try {
                        val res = withContext(Dispatchers.IO) {
                            GitHubReleaseUpdater.fetchLatestRelease(repoSlug)
                        }
                        val latestClean = res.latestTag.removePrefix("v").trim()
                        val currentClean = versionName.removePrefix("v").trim()
                        if (latestClean.isNotEmpty() && latestClean != currentClean) {
                            updateState = UpdateState.UPDATE_AVAILABLE
                            updateMessage = "New release: ${res.latestTag}"
                            apkUrl = res.apkDownloadUrl
                        } else {
                            updateState = UpdateState.UP_TO_DATE
                            updateMessage = "Latest version installed (v$versionName)"
                        }
                    } catch (e: Exception) {
                        updateState = UpdateState.UP_TO_DATE
                        updateMessage = "No release found / offline: ${e.message ?: "error"}"
                    }
                }
            }
        ) {
            Text(buttonLabel)
        }
        Text(updateMessage, style = MaterialTheme.typography.bodySmall)

        if (updateState == UpdateState.UPDATE_AVAILABLE && !apkUrl.isNullOrBlank()) {
            Button(
                enabled = !isDownloading,
                onClick = {
                    val targetUrl = apkUrl ?: return@Button
                    isDownloading = true
                    downloadProgress = 0
                    updateMessage = "Downloading APK in-app..."
                    scope.launch {
                        val result = InAppUpdateInstaller.downloadAndInstallReleaseApk(
                            context = context,
                            assetDownloadUrl = targetUrl,
                            onProgress = { pct ->
                                downloadProgress = pct
                                updateMessage = "Downloading APK: $pct%"
                            }
                        )
                        isDownloading = false
                        result.onSuccess { apkFile ->
                            updateMessage = "Downloaded ${apkFile.name} — launching installer"
                        }.onFailure { err ->
                            updateMessage = "In-app install failed: ${err.message ?: "error"}"
                        }
                    }
                }
            ) {
                Text(if (isDownloading) "Installing ($downloadProgress%)..." else "Download & Install APK")
            }

            if (isDownloading) {
                LinearProgressIndicator(
                    progress = { downloadProgress / 100f },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        HorizontalDivider()

        Text("Theme Presets", style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemePalette.entries.forEach { palette ->
                FilterChip(
                    selected = palette == currentPalette,
                    onClick = { onPaletteChange(palette) },
                    label = { Text(palette.label) }
                )
            }
        }

        HorizontalDivider()

        Text("Security (PIN / Password / 2FA / RTC Lock)", style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LockMode.entries.forEach { mode ->
                FilterChip(
                    selected = lockMode == mode,
                    onClick = {
                        lockMode = mode
                        SecurityManager.setLockMode(context, mode)
                    },
                    label = { Text(mode.label) }
                )
            }
        }
        OutlinedTextField(
            value = pinInput,
            onValueChange = { pinInput = it },
            label = { Text("Set PIN / Password") },
            singleLine = true
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                if (pinInput.isNotBlank()) {
                    SecurityManager.setCredential(context, pinInput, if (lockMode == LockMode.NONE) LockMode.PIN else lockMode)
                    pinInput = ""
                    Toast.makeText(context, "COPIED / SAVED :)", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "SORRY :(", Toast.LENGTH_SHORT).show()
                }
            }) {
                Text("Save Lock Credential")
            }
            OutlinedButton(onClick = {
                SecurityManager.generateTotpSecret(context)
                totpCode = SecurityManager.currentTotpCode(context).orEmpty()
                Toast.makeText(context, "2FA Secret Generated :)", Toast.LENGTH_SHORT).show()
            }) {
                Text("Generate 2FA")
            }
        }
        if (totpCode.isNotBlank()) {
            Text("Current 2FA Code: $totpCode", style = MaterialTheme.typography.bodySmall)
        }
    }
}