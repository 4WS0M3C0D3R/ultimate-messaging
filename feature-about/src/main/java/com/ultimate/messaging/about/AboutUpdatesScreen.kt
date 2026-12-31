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
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.ultimate.messaging.pdu.FeatureStealthPrefs
import com.ultimate.messaging.pdu.StealthTarget
import com.ultimate.messaging.pdu.ThemePalette
import com.ultimate.messaging.security.DialogSecureEffect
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
    versionName: String,
    onRequestCaptureUnlock: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var updateState by remember { mutableStateOf(UpdateState.IDLE) }
    var updateMessage by remember { mutableStateOf("Tap to check GitHub Releases") }
    var releases by remember { mutableStateOf<List<ReleaseAssetOption>>(emptyList()) }
    var selectedRelease by remember { mutableStateOf<ReleaseAssetOption?>(null) }
    var dropdownExpanded by remember { mutableStateOf(false) }
    var showDowngradeDialog by remember { mutableStateOf(false) }

    val downloadStatus by ApkDownloadService.status.collectAsState()
    val isDownloading = downloadStatus.phase == DownloadPhase.DOWNLOADING
    val isInstalling = downloadStatus.phase == DownloadPhase.INSTALLING
    val isTransferring = isDownloading || isInstalling

    var cacheBytes by remember { mutableLongStateOf(InAppUpdateInstaller.getUpdateCacheSizeBytes(context)) }

    LaunchedEffect(versionName, downloadStatus.phase) {
        if (!isDownloading) {
            val activeFile = downloadStatus.filePath?.let { File(it) }?.takeIf { it.exists() }
            val keep = if (downloadStatus.phase == DownloadPhase.READY_FOR_INSTALL) activeFile else null
            InAppUpdateInstaller.pruneUpdateCache(
                context = context,
                keepFile = keep,
                installedVersionName = versionName,
                deletePartFiles = !isDownloading
            )
            cacheBytes = InAppUpdateInstaller.getUpdateCacheSizeBytes(context)
        }
    }
    var autoCheck15m by remember { mutableStateOf(AutoUpdatePrefs.isEnabled(context)) }
    var lastCheckMs by remember { mutableLongStateOf(AutoUpdatePrefs.getLastCheckMs(context)) }
    var checkIntervalMinutes by remember {
        mutableIntStateOf(AutoUpdatePrefs.getCheckIntervalMinutes(context))
    }

    fun formatInterval(minutes: Int): String = when {
        minutes < 60 -> "$minutes min"
        minutes % 60 == 0 -> "${minutes / 60} hr"
        else -> "${minutes / 60} hr${minutes % 60} min"
    }

    var lastCachedTag by remember { mutableStateOf(AutoUpdatePrefs.getLastLatestTag(context)) }
    var autoDownload by remember { mutableStateOf(AutoUpdatePrefs.isAutoDownloadEnabled(context)) }
    var networkPolicy by remember { mutableStateOf(AutoUpdatePrefs.getNetworkPolicy(context)) }

    fun selectNetworkPolicy(target: UpdateNetworkPolicy) {
        val next = if (networkPolicy == target) UpdateNetworkPolicy.ANY else target
        networkPolicy = next
        AutoUpdatePrefs.setNetworkPolicy(context, next)
        if (autoCheck15m) {
            UpdateCheckWorker.syncSchedule(context, repoSlug, true)
        }
        if (isDownloading && !UpdateNotifier.isNetworkAllowed(context, next)) {
            Toast.makeText(
                context,
                "Download will pause until ${next.label} is available",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    var lockMode by remember { mutableStateOf(SecurityManager.getLockMode(context)) }
    var biometricEnabled by remember { mutableStateOf(SecurityManager.isBiometricEnabled(context)) }
    var pinInput by remember { mutableStateOf("") }
    var totpCode by remember { mutableStateOf(SecurityManager.currentTotpCode(context).orEmpty()) }
    var otpAuthUri by remember { mutableStateOf(SecurityManager.buildOtpAuthUri(context).orEmpty()) }

    val hiddenTargets by FeatureStealthPrefs.hiddenTargetsFlow.collectAsState()
    var unhideKeywordInput by remember { mutableStateOf(FeatureStealthPrefs.getUnhideKeyword(context)) }

    val currentClean = versionName.removePrefix("v").trim()
    val selectedRelation = selectedRelease?.let { rel ->
        val relClean = rel.tagName.removePrefix("v").trim()
        when {
            relClean == currentClean -> "Current"
            AutoUpdatePrefs.isNewerRelease(currentClean, rel.tagName) -> "Upgrade"
            else -> "Downgrade"
        }
    }

    val buttonColor = when (updateState) {
        UpdateState.CHECKING -> Color(0xFFFFC107)
        UpdateState.UPDATE_AVAILABLE -> Color(0xFF00C853)
        UpdateState.UP_TO_DATE -> Color(0xFFD50000)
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
            if (enabled) "Auto-update check enabled (every ${formatInterval(checkIntervalMinutes)})" else "Auto-update check disabled",
            Toast.LENGTH_SHORT
        ).show()
    }

    if (showDowngradeDialog && selectedRelease != null) {
        val target = selectedRelease!!
        val secureDialog = !SecurityManager.isCaptureTemporarilyAllowed(context)
        AlertDialog(
            onDismissRequest = { showDowngradeDialog = false },
            title = {
                Column {
                    DialogSecureEffect(secure = secureDialog)
                    Text("Downgrade to ${target.tagName}?")
                }
            },
            text = {
                Text(
                    "Android blocks in-place downgrades. This will download ${target.apkAssetName} " +
                        "to cache first, then open uninstall so you can install the older build."
                )
            },
            confirmButton = {
                Button(onClick = {
                    showDowngradeDialog = false
                    updateMessage = "Downloading ${target.tagName} for downgrade..."
                    ApkDownloadService.startDownload(
                        context = context,
                        assetDownloadUrl = target.apkDownloadUrl,
                        releaseTag = target.tagName,
                        assetName = target.apkAssetName,
                        launchInstaller = false,
                        forDowngrade = true,
                        respectPolicy = false
                    )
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
                if (updateState == UpdateState.CHECKING || isTransferring) return@Button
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

                        if (fetched.isNotEmpty()) {
                            val newerRelease = fetched.firstOrNull {
                                AutoUpdatePrefs.isNewerRelease(currentClean, it.tagName)
                            }
                            if (newerRelease != null) {
                                updateState = UpdateState.UPDATE_AVAILABLE
                                updateMessage = "Found ${fetched.size} release(s). Latest: ${newerRelease.tagName}"
                                UpdateNotifier.notifyNewUpdate(
                                    context = context,
                                    release = newerRelease,
                                    showPopup = false,
                                    autoDownloadIfAllowed = true
                                )
                            } else {
                                updateState = UpdateState.UP_TO_DATE
                                updateMessage = "Found ${fetched.size} release(s). Selected: ${defaultPick?.tagName}"
                            }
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

        val statusLine = when (downloadStatus.phase) {
            DownloadPhase.DOWNLOADING ->
                downloadStatus.message.ifBlank { "Downloading APK: ${downloadStatus.progress}%" }
            DownloadPhase.INSTALLING, DownloadPhase.READY_FOR_INSTALL, DownloadPhase.FAILED ->
                downloadStatus.message.ifBlank { updateMessage }
            DownloadPhase.IDLE -> updateMessage
        }
        Text(statusLine, style = MaterialTheme.typography.bodySmall)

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
                Text("Auto-check for updates (every ${formatInterval(checkIntervalMinutes)})")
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

        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            val floorNote = if (checkIntervalMinutes < 15) " (Android WorkManager runs ≥15 min)" else ""
            Text(
                text = "Check interval: ${formatInterval(checkIntervalMinutes)}$floorNote",
                style = MaterialTheme.typography.bodySmall
            )
            Slider(
                value = checkIntervalMinutes.toFloat(),
                onValueChange = { raw ->
                    checkIntervalMinutes = raw.toInt().coerceIn(
                        AutoUpdatePrefs.MIN_CHECK_INTERVAL_MINUTES,
                        AutoUpdatePrefs.MAX_CHECK_INTERVAL_MINUTES
                    )
                },
                onValueChangeFinished = {
                    AutoUpdatePrefs.setCheckIntervalMinutes(context, checkIntervalMinutes)
                    if (autoCheck15m) {
                        UpdateCheckWorker.syncSchedule(context, repoSlug, true)
                    }
                },
                valueRange = AutoUpdatePrefs.MIN_CHECK_INTERVAL_MINUTES.toFloat()..
                    AutoUpdatePrefs.MAX_CHECK_INTERVAL_MINUTES.toFloat(),
                enabled = autoCheck15m
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    autoDownload = !autoDownload
                    AutoUpdatePrefs.setAutoDownloadEnabled(context, autoDownload)
                }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = autoDownload,
                onCheckedChange = {
                    autoDownload = it
                    AutoUpdatePrefs.setAutoDownloadEnabled(context, it)
                }
            )
            Spacer(Modifier.width(8.dp))
            Text("Auto-download APK when update found")
        }

        listOf(
            UpdateNetworkPolicy.WIFI,
            UpdateNetworkPolicy.DATA,
            UpdateNetworkPolicy.ANY
        ).forEach { policyOption ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { selectNetworkPolicy(policyOption) }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = networkPolicy == policyOption,
                    onCheckedChange = { selectNetworkPolicy(policyOption) }
                )
                Spacer(Modifier.width(8.dp))
                Text(policyOption.label)
            }
        }

        if (releases.isNotEmpty() && selectedRelease != null) {
            val active = selectedRelease!!
            ExposedDropdownMenuBox(
                expanded = dropdownExpanded,
                onExpandedChange = { if (!isTransferring) dropdownExpanded = it }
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
                            AutoUpdatePrefs.isNewerRelease(currentClean, rel.tagName) -> "Upgrade"
                            else -> "Downgrade"
                        }
                        DropdownMenuItem(
                            text = { Text("${rel.tagName} • $tagKind • ${rel.apkAssetName}") },
                            onClick = {
                                selectedRelease = rel
                                dropdownExpanded = false
                            }
                        )
                    }
                }
            }

            val actionLabel = when (downloadStatus.phase) {
                /*DownloadPhase.DOWNLOADING -> {
                    val speedPart = if (downloadStatus.speedText.isNotBlank()) " • ${downloadStatus.speedText}" else ""
                    "Downloading (${downloadStatus.progress}%$speedPart)..."
                }*/
                DownloadPhase.DOWNLOADING -> {
                    val speedPart = if (downloadStatus.speedText.isNotBlank()) " • ${downloadStatus.speedText}" else ""
                    val pct = String.format(java.util.Locale.US, "%.2f", downloadStatus.progressPercent)
                    "Downloading ($pct%$speedPart)..."
                }
                DownloadPhase.INSTALLING -> "Installing..."
                DownloadPhase.READY_FOR_INSTALL -> "Install ${downloadStatus.tag.ifBlank { active.tagName }} APK"
                DownloadPhase.IDLE, DownloadPhase.FAILED -> when (selectedRelation) {
                    "Downgrade" -> "Downgrade to ${active.tagName}"
                    "Current" -> "Reinstall ${active.tagName}"
                    else -> "Download & Install ${active.tagName}"
                }
            }

            val hasCachedApk = downloadStatus.filePath?.let { File(it).exists() } == true
            Button(
                enabled = !isDownloading && (!isInstalling || hasCachedApk),
                onClick = {
                    if ((downloadStatus.phase == DownloadPhase.READY_FOR_INSTALL ||
                            downloadStatus.phase == DownloadPhase.INSTALLING) &&
                        hasCachedApk
                    ) {
                        val apk = File(downloadStatus.filePath!!)
                        val launched = InAppUpdateInstaller.installApk(context, apk)
                        if (!launched) {
                            Toast.makeText(
                                context,
                                "Enable Install unknown apps, then tap Install again",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                        return@Button
                    }
                    if (selectedRelation == "Downgrade") {
                        showDowngradeDialog = true
                        return@Button
                    }
                    ApkDownloadService.startDownload(
                        context = context,
                        assetDownloadUrl = active.apkDownloadUrl,
                        releaseTag = active.tagName,
                        assetName = active.apkAssetName,
                        launchInstaller = true,
                        forDowngrade = false,
                        respectPolicy = false
                    )
                }
            ) {
                Text(actionLabel)
            }

            if (isDownloading) {
                OutlinedButton(onClick = { ApkDownloadService.cancelDownload(context) }) {
                    Text("Cancel Download")
                }
                LinearProgressIndicator(
                    progress = { downloadStatus.progress / 100f },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        if (cacheBytes > 0L && !isDownloading) {
            val cacheMb = String.format("%.1f MB", cacheBytes / 1_048_576.0)
            OutlinedButton(onClick = {
                val removed = InAppUpdateInstaller.clearAllUpdateCache(context)
                cacheBytes = InAppUpdateInstaller.getUpdateCacheSizeBytes(context)
                Toast.makeText(context, "Cleared $removed cached file(s)", Toast.LENGTH_SHORT).show()
            }) {
                Text("Clear Update Cache ($cacheMb)")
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

        if (hiddenTargets.isEmpty()) {
            Text("Stealth / Visibility", style = MaterialTheme.typography.titleMedium)
            Text(
                "Choose modules to hide until you send/receive the unhide keyword. Messages and Updates stay visible.",
                style = MaterialTheme.typography.bodySmall
            )

            StealthTarget.entries.forEach { target ->
                val isChecked = target.id in hiddenTargets
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            val nextChecked = !isChecked
                            FeatureStealthPrefs.setTargetHidden(context, target, nextChecked)
                            Toast.makeText(
                                context,
                                if (nextChecked) {
                                    "${target.label} hidden. Keyword: ${FeatureStealthPrefs.getUnhideKeyword(context)}"
                                } else {
                                    "${target.label} visible"
                                },
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = isChecked,
                        onCheckedChange = { checked ->
                            FeatureStealthPrefs.setTargetHidden(context, target, checked)
                            Toast.makeText(
                                context,
                                if (checked) {
                                    "${target.label} hidden. Keyword: ${FeatureStealthPrefs.getUnhideKeyword(context)}"
                                } else {
                                    "${target.label} visible"
                                },
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(target.label)
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        val allIds = StealthTarget.entries.map { it.id }.toSet()
                        FeatureStealthPrefs.setHiddenTargets(context, allIds)
                        Toast.makeText(
                            context,
                            "Selected modules hidden. Keyword: ${FeatureStealthPrefs.getUnhideKeyword(context)}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                ) {
                    Text("Hide All")
                }
            }
            OutlinedTextField(
                value = unhideKeywordInput,
                onValueChange = { unhideKeywordInput = it },
                label = { Text("Unhide SMS Keyword") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    val saved = FeatureStealthPrefs.setUnhideKeyword(context, unhideKeywordInput)
                    unhideKeywordInput = saved
                    Toast.makeText(context, "Unhide keyword saved: $saved", Toast.LENGTH_SHORT).show()
                }) {
                    Text("Save Keyword")
                }
            }

            HorizontalDivider()
        }

        Text("Security (PIN / Biometric / 2FA / Backup)", style = MaterialTheme.typography.titleMedium)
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
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    biometricEnabled = !biometricEnabled
                    SecurityManager.setBiometricEnabled(context, biometricEnabled)
                }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = biometricEnabled,
                onCheckedChange = { checked ->
                    biometricEnabled = checked
                    SecurityManager.setBiometricEnabled(context, checked)
                }
            )
            Spacer(Modifier.width(8.dp))
            Text("Enable Fingerprint / Face Unlock")
        }
        var showPinInput by remember { mutableStateOf(false) }

        OutlinedTextField(
            value = pinInput,
            onValueChange = { pinInput = it },
            label = { Text("Set PIN / Password") },
            visualTransformation = if (showPinInput) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = if (lockMode == LockMode.PIN) {
                    KeyboardType.NumberPassword
                } else {
                    KeyboardType.Password
                }
            ),
            trailingIcon = {
                TextButton(onClick = { showPinInput = !showPinInput }) {
                    Text(if (showPinInput) "Hide" else "Show")
                }
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                if (pinInput.isNotBlank()) {
                    SecurityManager.setCredential(
                        context,
                        pinInput,
                        if (lockMode == LockMode.NONE) LockMode.PIN else lockMode
                    )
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
                otpAuthUri = SecurityManager.buildOtpAuthUri(context).orEmpty()
                Toast.makeText(context, "2FA Secret Generated :)", Toast.LENGTH_SHORT).show()
            }) {
                Text("Generate 2FA")
            }
            if (otpAuthUri.isNotBlank()) {
                OutlinedButton(onClick = {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(otpAuthUri)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching { context.startActivity(intent) }.onFailure {
                        Toast.makeText(context, "Copy Base32 key into Authy/Authenticator", Toast.LENGTH_LONG).show()
                    }
                }) {
                    Text("Open in Authenticator")
                }
            }
        }
        if (totpCode.isNotBlank()) {
            Text("Current 2FA Code: $totpCode", style = MaterialTheme.typography.bodySmall)
        }
        SecurityManager.getTotpSecretBase32(context)?.let { base32 ->
            Text("Authenticator Key (Base32): $base32", style = MaterialTheme.typography.bodySmall)
        }
        Text("Use Master Key. Contact Developer", style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = onRequestCaptureUnlock) {
            Text("Allow Screenshot / Recording (Master Key)")
        }
    }
}