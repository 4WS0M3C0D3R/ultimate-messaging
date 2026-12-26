package com.ultimate.messaging.about

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import java.io.File
import java.text.DateFormat
import java.util.Date

private enum class UpdateState { IDLE, CHECKING, UPDATE_AVAILABLE, UP_TO_DATE }

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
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
    var releases by remember { mutableStateOf<List<ReleaseAssetOption>>(emptyList()) }
    var selectedRelease by remember { mutableStateOf<ReleaseAssetOption?>(null) }
    var dropdownExpanded by remember { mutableStateOf(false) }
    var cachedDowngradeApk by remember { mutableStateOf<File?>(null) }
    var showDowngradeDialog by remember { mutableStateOf(false) }
    var isDownloading by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableIntStateOf(0) }

    var autoCheck15m by remember { mutableStateOf(AutoUpdatePrefs.isEnabled(context)) }
    var lastCheckMs by remember { mutableLongStateOf(AutoUpdatePrefs.getLastCheckMs(context)) }
    var lastCachedTag by remember { mutableStateOf(AutoUpdatePrefs.getLastLatestTag(context)) }

    var lockMode by remember { mutableStateOf(SecurityManager.getLockMode(context)) }
    var pinInput by remember { mutableStateOf("") }
    var totpCode by remember { mutableStateOf(SecurityManager.currentTotpCode(context).orEmpty()) }

    val currentClean = versionName.removePrefix("v").trim()
    val selectedRelation = selectedRelease?.let { rel ->
        val relClean = rel.tagName.removePrefix("v").trim()
        when {
            relClean == currentClean -> "Current"
            GitHubReleaseUpdater.compareSemverDesc(rel.tagName, "v$currentClean") < 0 -> "Upgrade"
            else -> "Downgrade"
        }
    }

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

    fun toggleAutoCheck(enabled: Boolean) {
        autoCheck15m = enabled
        AutoUpdatePrefs.setEnabled(context, enabled)
        UpdateCheckWorker.syncSchedule(context, repoSlug, enabled)
        Toast.makeText(
            context,
            if (enabled) "Auto-update check enabled (every 15 min)" else "Auto-update check disabled",
            Toast.LENGTH_SHORT
        ).show()
    }

    if (showDowngradeDialog && selectedRelease != null) {
        val target = selectedRelease!!
        AlertDialog(
            onDismissRequest = { showDowngradeDialog = false },
            title = { Text("Downgrade to ${target.tagName}?") },
            text = {
                Text(
                    "Android blocks in-place downgrades. This will download ${target.apkAssetName} " +
                        "to cache first, then open uninstall so you can install the older build."
                )
            },
            confirmButton = {
                Button(onClick = {
                    showDowngradeDialog = false
                    isDownloading = true
                    downloadProgress = 0
                    updateMessage = "Downloading ${target.tagName} for downgrade..."
                    scope.launch {
                        val res = InAppUpdateInstaller.downloadAndInstallReleaseApk(
                            context = context,
                            assetDownloadUrl = target.apkDownloadUrl,
                            releaseTag = target.tagName,
                            assetName = target.apkAssetName,
                            launchInstaller = false,
                            onProgress = { pct ->
                                downloadProgress = pct
                                updateMessage = "Downloading ${target.tagName}: $pct%"
                            }
                        )
                        isDownloading = false
                        res.onSuccess { file ->
                            cachedDowngradeApk = file
                            updateMessage = "Cached ${file.name} — uninstalling current build..."
                            InAppUpdateInstaller.uninstallApp(context)
                        }.onFailure { err ->
                            updateMessage = "Download failed: ${err.message ?: "error"}"
                        }
                    }
                }) {
                    Text("Download & Uninstall")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDowngradeDialog = false }) { Text("Cancel") }
            }
        )
    }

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
                        val fetched = withContext(Dispatchers.IO) {
                            GitHubReleaseUpdater.fetchAllReleases(repoSlug)
                        }
                        val now = System.currentTimeMillis()
                        AutoUpdatePrefs.recordCheck(context, now, fetched.firstOrNull()?.tagName, fetched.size)
                        lastCheckMs = now
                        lastCachedTag = fetched.firstOrNull()?.tagName.orEmpty()

                        releases = fetched
                        val defaultPick = fetched.firstOrNull {
                            it.tagName.removePrefix("v").trim() != currentClean
                        } ?: fetched.firstOrNull()
                        selectedRelease = defaultPick
                        cachedDowngradeApk = null

                        if (fetched.isNotEmpty()) {
                            val hasNewer = fetched.any {
                                GitHubReleaseUpdater.compareSemverDesc(it.tagName, "v$currentClean") < 0
                            }
                            updateState = if (hasNewer) UpdateState.UPDATE_AVAILABLE else UpdateState.UP_TO_DATE
                            updateMessage = "Found ${fetched.size} release(s). Selected: ${defaultPick?.tagName}"
                        } else {
                            updateState = UpdateState.UP_TO_DATE
                            updateMessage = "No release APKs found"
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

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { toggleAutoCheck(!autoCheck15m) }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = autoCheck15m,
                onCheckedChange = { toggleAutoCheck(it) }
            )
            Spacer(Modifier.width(8.dp))
            Column {
                Text("Auto-check for updates (every 15 min)")
                val lastCheckText = if (lastCheckMs > 0L) {
                    val formatted = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(lastCheckMs))
                    val tagPart = if (lastCachedTag.isNotBlank()) " • latest $lastCachedTag" else ""
                    "Last check: $formatted$tagPart"
                } else {
                    "Last check: never"
                }
                Text(lastCheckText, style = MaterialTheme.typography.bodySmall)
            }
        }

        if (releases.isNotEmpty() && selectedRelease != null) {
            val active = selectedRelease!!
            ExposedDropdownMenuBox(
                expanded = dropdownExpanded,
                onExpandedChange = { if (!isDownloading) dropdownExpanded = it }
            ) {
                OutlinedTextField(
                    value = "${active.tagName} (${selectedRelation ?: "Release"})",
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Choose Release Version") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = dropdownExpanded) },
                    modifier = Modifier
                        .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                        .fillMaxWidth()
                )
                ExposedDropdownMenu(
                    expanded = dropdownExpanded,
                    onDismissRequest = { dropdownExpanded = false }
                ) {
                    releases.forEach { rel ->
                        val relClean = rel.tagName.removePrefix("v").trim()
                        val tagKind = when {
                            relClean == currentClean -> "Current"
                            GitHubReleaseUpdater.compareSemverDesc(rel.tagName, "v$currentClean") < 0 -> "Upgrade"
                            else -> "Downgrade"
                        }
                        DropdownMenuItem(
                            text = { Text("${rel.tagName} • $tagKind • ${rel.apkAssetName}") },
                            onClick = {
                                selectedRelease = rel
                                cachedDowngradeApk = null
                                dropdownExpanded = false
                            }
                        )
                    }
                }
            }

            val actionLabel = when {
                isDownloading -> "Downloading ($downloadProgress%)..."
                selectedRelation == "Downgrade" -> "Downgrade to ${active.tagName}"
                selectedRelation == "Current" -> "Reinstall ${active.tagName}"
                else -> "Download & Install ${active.tagName}"
            }

            Button(
                enabled = !isDownloading,
                onClick = {
                    if (selectedRelation == "Downgrade") {
                        showDowngradeDialog = true
                        return@Button
                    }
                    isDownloading = true
                    downloadProgress = 0
                    updateMessage = "Downloading ${active.tagName}..."
                    scope.launch {
                        val result = InAppUpdateInstaller.downloadAndInstallReleaseApk(
                            context = context,
                            assetDownloadUrl = active.apkDownloadUrl,
                            releaseTag = active.tagName,
                            assetName = active.apkAssetName,
                            launchInstaller = true,
                            onProgress = { pct ->
                                downloadProgress = pct
                                updateMessage = "Downloading ${active.tagName}: $pct%"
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
                Text(actionLabel)
            }

            cachedDowngradeApk?.let { apk ->
                if (apk.exists()) {
                    OutlinedButton(onClick = { InAppUpdateInstaller.installApk(context, apk) }) {
                        Text("Install Cached ${active.tagName} APK")
                    }
                }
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