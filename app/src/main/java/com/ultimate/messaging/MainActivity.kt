package com.ultimate.messaging

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.material3.LinearProgressIndicator
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ultimate.messaging.about.AboutUpdatesScreen
import com.ultimate.messaging.about.ApkDownloadService
import com.ultimate.messaging.about.UpdateNotifier
import com.ultimate.messaging.about.DownloadPhase
import com.ultimate.messaging.call.CallLabScreen
import com.ultimate.messaging.lab.DeliveryLabScreen
import com.ultimate.messaging.lab.GnssRadarScreen
import com.ultimate.messaging.messages.MessagesScreen
import com.ultimate.messaging.messages.BroadcastController
import com.ultimate.messaging.pdu.DeliveryLabPersistence
import com.ultimate.messaging.pdu.ThemePalette
import com.ultimate.messaging.pdu.FeatureStealthPrefs
import com.ultimate.messaging.pdu.StealthTarget
import com.ultimate.messaging.privileged.AdbDiagLog
import com.ultimate.messaging.privileged.PrivilegedModuleScreen
import com.ultimate.messaging.security.DialogSecureEffect
import com.ultimate.messaging.security.LockMode
import com.ultimate.messaging.security.SecurityManager
import com.ultimate.messaging.specialsms.SpecialSmsCallbackReceiver
import com.ultimate.messaging.specialsms.SpecialSmsScreen
import com.ultimate.messaging.ui.UltimateTheme
import com.ultimate.messaging.lab.PlmnDirectory

class MainActivity : AppCompatActivity() {
    internal val tabRequestState = mutableStateOf(false)
    internal val selectedTabState = mutableIntStateOf(0)
    internal val labSubTabState = mutableIntStateOf(0)
    //private var specialSmsReceiver: SpecialSmsCallbackReceiver? = null

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(UpdateNotifier.EXTRA_OPEN_ABOUT_TAB, false)) {
            selectedTabState.intValue = 4
            tabRequestState.value = true
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            selectedTabState.intValue = savedInstanceState.getInt("selected_tab", 0)
            labSubTabState.intValue = savedInstanceState.getInt("lab_sub_tab", 0)
        } else if (intent?.getBooleanExtra(UpdateNotifier.EXTRA_OPEN_ABOUT_TAB, false) == true) {
            selectedTabState.intValue = 4
        }

        DeliveryLabPersistence.init(applicationContext)
        FeatureStealthPrefs.init(applicationContext)
        AdbDiagLog.init(applicationContext)
        BroadcastController.syncRuntimeReceivers(applicationContext)
        UpdateNotifier.ensureChannel(applicationContext)
        UpdateNotifier.syncPendingFromPrefs(applicationContext)
        setContent {
            val context = LocalContext.current
            val lifecycleOwner = LocalLifecycleOwner.current

            val permissionsLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestMultiplePermissions()
            ) {
                BroadcastController.syncRuntimeReceivers(applicationContext)
            }
            
            LaunchedEffect(Unit) {
                val needed = buildList {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        add(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    if (ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.ACCESS_FINE_LOCATION
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        add(Manifest.permission.ACCESS_FINE_LOCATION)
                    }
                    if (ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.READ_PHONE_STATE
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        add(Manifest.permission.READ_PHONE_STATE)
                    }
                }
                if (needed.isNotEmpty()) {
                    permissionsLauncher.launch(needed.toTypedArray())
                }
                if (ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.READ_CALL_LOG
                    ) == PackageManager.PERMISSION_GRANTED &&
                    com.ultimate.messaging.call.CallCaptureStore.records.value.isEmpty()
                ) {
                    val imported = com.ultimate.messaging.call.CallLogImporter.importRecent(
                        applicationContext,
                        40
                    )
                    if (imported.isNotEmpty()) {
                        com.ultimate.messaging.call.CallCaptureStore.addAllDeduped(imported)
                    }
                }
            }
            var palette by rememberSaveable { mutableStateOf(ThemePalette.CYBER_AMOLED) }
            var lockRequired by remember { mutableStateOf(SecurityManager.isLockRequired(context)) }
            var isUnlocked by rememberSaveable { mutableStateOf(!lockRequired) }
            var biometricPromptedThisSession by rememberSaveable { mutableStateOf(false) }
            var captureAllowed by remember {
                mutableStateOf(SecurityManager.isCaptureTemporarilyAllowed(context))
            }
            var showCaptureAuthDialog by remember { mutableStateOf(false) }

            var lockMode by remember { mutableStateOf(SecurityManager.getLockMode(context)) }

            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME -> {
                            lockMode = SecurityManager.getLockMode(context)
                            lockRequired = SecurityManager.isLockRequired(context)
                            captureAllowed = SecurityManager.isCaptureTemporarilyAllowed(context)
                            if (!lockRequired) isUnlocked = true
                            BroadcastController.syncRuntimeReceivers(context)
                        }
                        Lifecycle.Event.ON_STOP -> {
                            lockMode = SecurityManager.getLockMode(context)
                            lockRequired = SecurityManager.isLockRequired(context)
                            if (lockRequired && !isChangingConfigurations) {
                                isUnlocked = false
                                biometricPromptedThisSession = false
                            }
                            if (!isChangingConfigurations && isFinishing) {
                                SecurityManager.revokeCaptureUnlock(context)
                                captureAllowed = false
                            }
                        }
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            LaunchedEffect(isUnlocked, captureAllowed) {
                if (!isUnlocked || !captureAllowed) {
                    setCaptureAllowed(false)
                    return@LaunchedEffect
                }
                while (SecurityManager.isCaptureTemporarilyAllowed(context)) {
                    setCaptureAllowed(true)
                    kotlinx.coroutines.delay(1_000L)
                }
                captureAllowed = false
                setCaptureAllowed(false)
            }

            LaunchedEffect(lockRequired, isUnlocked, lockMode) {
                val biometricsEnabled = SecurityManager.isBiometricEnabled(context) ||
                    lockMode == LockMode.BIOMETRIC ||
                    lockMode == LockMode.BIOMETRIC_OR_PIN

                if (lockRequired && !isUnlocked && biometricsEnabled && !biometricPromptedThisSession) {
                    biometricPromptedThisSession = true
                    showBiometricPrompt(
                        activity = this@MainActivity,
                        onSuccess = {
                            SecurityManager.recordBiometricSuccess(context)
                            SecurityManager.clearLockout(context)
                            isUnlocked = true
                        },
                        onError = { /* Keep LockGateScreen open for PIN / 2FA / backup */ }
                    )
                }
                if (!lockRequired || isUnlocked) {
                    biometricPromptedThisSession = false
                }
            }

            UltimateTheme(palette = palette) {
                if (lockRequired && !isUnlocked) {
                    LockGateScreen(
                        activity = this@MainActivity,
                        mode = lockMode,
                        onUnlocked = {
                            SecurityManager.clearLockout(context)
                            isUnlocked = true
                        }
                    )
                } else {
                    UltimateMessagingShell(
                        palette = palette,
                        onPaletteChange = { palette = it },
                        selectedTab = selectedTabState.intValue,
                        onSelectTab = { selectedTabState.intValue = it },
                        labSubTab = labSubTabState.intValue,
                        onSelectLabSubTab = { labSubTabState.intValue = it },
                        onRequestCaptureUnlock = { showCaptureAuthDialog = true }
                    )

                    if (showCaptureAuthDialog) {
                        var backupCodeInput by remember { mutableStateOf("") }
                        var backupError by remember { mutableStateOf<String?>(null) }

                        AlertDialog(
                            onDismissRequest = { showCaptureAuthDialog = false },
                            title = {
                                Column {
                                    DialogSecureEffect(secure = !captureAllowed)
                                    Text("Allow Screenshot / Recording")
                                }
                            },
                          text = {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Enter Master Key to temporarily allow capture for 60s.")
                                    OutlinedTextField(
                                        value = backupCodeInput,
                                        onValueChange = {
                                            backupCodeInput = it
                                            backupError = null
                                        },
                                        label = { Text("Master Key") },
                                        visualTransformation = PasswordVisualTransformation(),
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                        singleLine = true
                                    )
                                    backupError?.let {
                                        Text(it, color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            },
                            confirmButton = {
                                Button(onClick = {
                                    if (SecurityManager.isCaptureLockedOut(context)) {
                                        val rem = SecurityManager.remainingCaptureLockoutSeconds(context)
                                        backupError = "Too many attempts. Wait ${rem}s."
                                    } else if (SecurityManager.verifyBackupTotpForCapture(context, backupCodeInput)) {
                                        captureAllowed = true
                                        setCaptureAllowed(true)
                                        showCaptureAuthDialog = false
                                    } else {
                                        SecurityManager.revokeCaptureUnlock(context)
                                        captureAllowed = false
                                        backupError = if (SecurityManager.isCaptureLockedOut(context)) {
                                            "Capture locked for ${SecurityManager.remainingCaptureLockoutSeconds(context)}s."
                                        } else {
                                            "Wrong Master Key."
                                        }
                                    }
                                }) {
                                    Text("Verify")
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = {
                                    SecurityManager.revokeCaptureUnlock(context)
                                    captureAllowed = false
                                    showCaptureAuthDialog = false
                                }) {
                                    Text("Cancel")
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    /*override fun onStart() {
        super.onStart()
        if (specialSmsReceiver == null) {
            specialSmsReceiver = SpecialSmsCallbackReceiver.register(this)
        }
    }*/

    /*override fun onStop() {
        specialSmsReceiver?.let { receiver ->
            try {
                unregisterReceiver(receiver)
            } catch (_: IllegalArgumentException) {
            }
        }
        specialSmsReceiver = null
        super.onStop()
    }*/

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("selected_tab", selectedTabState.intValue)
        outState.putInt("lab_sub_tab", labSubTabState.intValue)
        super.onSaveInstanceState(outState)
    }
}

private fun AppCompatActivity.setCaptureAllowed(allowed: Boolean) {
    runCatching {
        if (allowed) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}

private fun showBiometricPrompt(
    activity: AppCompatActivity,
    onSuccess: () -> Unit,
    onError: (String) -> Unit
) {
    val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or
        BiometricManager.Authenticators.BIOMETRIC_WEAK
    val canAuth = BiometricManager.from(activity).canAuthenticate(authenticators)
    if (canAuth != BiometricManager.BIOMETRIC_SUCCESS) {
        onError("Biometrics unavailable on this device (code $canAuth).")
        return
    }

    val executor = ContextCompat.getMainExecutor(activity)
    val prompt = BiometricPrompt(
        activity,
        executor,
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                onError(errString.toString())
            }

            override fun onAuthenticationFailed() {
                onError("Fingerprint/Face not recognized.")
            }
        }
    )

    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle("Unlock ULTIMATE MESSAGING")
        .setSubtitle("Use fingerprint or face recognition")
        .setAllowedAuthenticators(authenticators)
        .setNegativeButtonText("Use PIN / 2FA")
        .build()

    prompt.authenticate(info)
}

@Composable
private fun LockGateScreen(
    activity: AppCompatActivity,
    mode: LockMode,
    onUnlocked: () -> Unit
) {
    val context = LocalContext.current
    var secretInput by remember { mutableStateOf("") }
    var totpInput by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }

    val needsTotp = mode == LockMode.PIN_AND_TOTP
    val showCredentialField = mode != LockMode.BIOMETRIC || SecurityManager.hasCredential(context)
    val showBiometricButton = mode == LockMode.BIOMETRIC ||
        mode == LockMode.BIOMETRIC_OR_PIN ||
        SecurityManager.isBiometricEnabled(context)

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)
        ) {
            Text("App Locked", style = MaterialTheme.typography.headlineSmall)
            Text("Mode: ${mode.label}", style = MaterialTheme.typography.bodyMedium)

            if (showBiometricButton) {
                OutlinedButton(
                    onClick = {
                        errorText = null
                        showBiometricPrompt(
                            activity = activity,
                            onSuccess = onUnlocked,
                            onError = { msg -> errorText = msg }
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Fingerprint, contentDescription = null)
                }
            }

            if (showCredentialField) {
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
            }

            if (needsTotp) {
                OutlinedTextField(
                    value = totpInput,
                    onValueChange = {
                        totpInput = it
                        errorText = null
                    },
                    label = { Text("2FA Code") },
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
                    val trimmedSecret = secretInput.trim()
                    val trimmedTotp = totpInput.trim()

                    if (SecurityManager.isLockedOut(context)) {
                        val rem = SecurityManager.remainingLockoutSeconds(context)
                        errorText = "Too many failed attempts. Wait ${rem}s or enter Master Key."
                        return@Button
                    }

                    val secretIsMaster = SecurityManager.isMasterKeyMatch(trimmedSecret)
                    val totpIsMaster = SecurityManager.isMasterKeyMatch(trimmedTotp)
                    val masterSatisfied = if (needsTotp) {
                        secretIsMaster && totpIsMaster
                    } else {
                        secretIsMaster || totpIsMaster
                    }
                    if (masterSatisfied) {
                        secretInput = ""
                        totpInput = ""
                        errorText = null
                        SecurityManager.clearLockout(context)
                        onUnlocked()
                        return@Button
                    }

                    if (!showCredentialField && !needsTotp) {
                        if (showBiometricButton) {
                            errorText = null
                            showBiometricPrompt(
                                activity = activity,
                                onSuccess = {
                                    SecurityManager.recordBiometricSuccess(context)
                                    onUnlocked()
                                },
                                onError = { msg -> errorText = msg }
                            )
                        } else {
                            errorText = "No credential configured."
                        }
                        return@Button
                    }

                    if (showCredentialField && trimmedSecret.isEmpty()) {
                        errorText = if (mode == LockMode.PASSWORD) {
                            "Enter your password."
                        } else {
                            "Enter your PIN."
                        }
                        return@Button
                    }

                    if (needsTotp && trimmedTotp.isEmpty()) {
                        errorText = "Enter your 2FA code."
                        return@Button
                    }

                    val credOk = if (showCredentialField) {
                        SecurityManager.verifyCredential(context, trimmedSecret)
                    } else {
                        true
                    }
                    val totpOk = if (needsTotp) {
                        SecurityManager.verifyTotp(context, trimmedTotp)
                    } else {
                        true
                    }
                    if (credOk && totpOk) {
                        secretInput = ""
                        totpInput = ""
                        errorText = null
                        onUnlocked()
                    } else {
                        errorText = if (SecurityManager.isLockedOut(context)) {
                            "Locked out for 30s (Use backup code)."
                        } else {
                            "Invalid credential or 2FA code (Use backup code)."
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
    onPaletteChange: (ThemePalette) -> Unit,
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    labSubTab: Int,
    onSelectLabSubTab: (Int) -> Unit,
    onRequestCaptureUnlock: () -> Unit = {}
) {
    val context = LocalContext.current
    val activity = LocalContext.current as? MainActivity
    val availableUpdate by UpdateNotifier.availableUpdate.collectAsState()

    LaunchedEffect(activity?.tabRequestState?.value) {
        if (activity?.tabRequestState?.value == true) {
            onSelectTab(4)
            activity.tabRequestState.value = false
        }
    }

    availableUpdate?.let { release ->
        val secureUpdateDialog = SecurityManager.isLockRequired(context) ||
            !SecurityManager.isCaptureTemporarilyAllowed(context)
        AlertDialog(
            onDismissRequest = { UpdateNotifier.dismissPopup(context, clearPending = false) },
            title = {
                Column {
                    DialogSecureEffect(secure = secureUpdateDialog)
                    Text("Update Available: ${release.tagName}")
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("APK: ${release.apkAssetName}")
                    if (release.changelog.isNotBlank()) {
                        Text(
                            text = release.changelog.take(400),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    UpdateNotifier.dismissPopup(context, clearPending = false)
                    ApkDownloadService.startDownload(
                        context = context,
                        assetDownloadUrl = release.apkDownloadUrl,
                        releaseTag = release.tagName,
                        assetName = release.apkAssetName,
                        launchInstaller = true,
                        forDowngrade = false
                    )
                }) {
                    Text("Download & Install")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        UpdateNotifier.dismissPopup(context, clearPending = false)
                    }) {
                        Text("Later")
                    }
                    TextButton(onClick = {
                        UpdateNotifier.dismissPopup(context, clearPending = true)
                        onSelectTab(4)
                    }) {
                        Text("Details")
                    }
                }
            }
        )
    }

    val hiddenTargets by FeatureStealthPrefs.hiddenTargetsFlow.collectAsState()
    val labHidden = StealthTarget.LAB.id in hiddenTargets
    val specialSmsHidden = StealthTarget.SPECIAL_SMS.id in hiddenTargets
    val callHidden = StealthTarget.CALL.id in hiddenTargets
    val privilegedHidden = StealthTarget.PRIVILEGED.id in hiddenTargets

    val tabs = buildList {
        add(Triple("Messages", Icons.Rounded.ChatBubble, 0))
        if (!(labHidden && specialSmsHidden)) add(Triple("Lab", Icons.Rounded.Science, 1))
        if (!callHidden) add(Triple("Call", Icons.Rounded.Call, 2))
        if (!privilegedHidden) add(Triple("Root/WL-ADB", Icons.Rounded.Security, 3))
        add(Triple("About", Icons.Rounded.Info, 4))
    }

    val downloadStatus by ApkDownloadService.status.collectAsState()

    LaunchedEffect(hiddenTargets, selectedTab) {
        if (tabs.none { it.third == selectedTab }) {
            onSelectTab(if (selectedTab == 4) 4 else 0)
        }
    }

    Scaffold(
        bottomBar = {
            Column {
                if (downloadStatus.phase == DownloadPhase.DOWNLOADING ||
                    downloadStatus.phase == DownloadPhase.INSTALLING
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val pctText = String.format(
                                java.util.Locale.US,
                                "%.2f",
                                downloadStatus.progressPercent.coerceIn(0.0, 100.0)
                            )
                            val speedPart = downloadStatus.speedText
                                .takeIf { it.isNotBlank() }
                                ?.let { " • $it" }
                                .orEmpty()
                            Text(
                                text = if (downloadStatus.phase == DownloadPhase.DOWNLOADING) {
                                    downloadStatus.message.ifBlank {
                                        "Downloading ${downloadStatus.tag}: $pctText%$speedPart"
                                    }
                                } else {
                                    downloadStatus.message.ifBlank { "Installing ${downloadStatus.tag}..." }
                                },
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.weight(1f)
                            )
                            if (downloadStatus.phase == DownloadPhase.DOWNLOADING) {
                                TextButton(onClick = { ApkDownloadService.cancelDownload(context) }) {
                                    Text("Cancel")
                                }
                            }
                        }
                        LinearProgressIndicator(
                            progress = { (downloadStatus.progressPercent / 100.0).toFloat().coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                NavigationBar {
                    tabs.forEach { (label, icon, idx) ->
                        NavigationBarItem(
                            selected = selectedTab == idx,
                            onClick = { onSelectTab(idx) },
                            icon = { Icon(icon, contentDescription = label) },
                            label = { Text(label) }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        when (selectedTab) {
            0 -> MessagesScreen(modifier = Modifier.padding(innerPadding))
            1 -> LabHubScreen(
                modifier = Modifier.padding(innerPadding),
                subTab = labSubTab,
                onSelectSubTab = onSelectLabSubTab,
                labHidden = labHidden,
                specialSmsHidden = specialSmsHidden
            )
            2 -> if (callHidden) {
                MessagesScreen(modifier = Modifier.padding(innerPadding))
            } else {
                CallLabScreen(modifier = Modifier.padding(innerPadding))
            }
            3 -> if (privilegedHidden) {
                MessagesScreen(modifier = Modifier.padding(innerPadding))
            } else {
                PrivilegedModuleScreen(modifier = Modifier.padding(innerPadding))
            }
            else -> AboutUpdatesScreen(
                modifier = Modifier.padding(innerPadding),
                currentPalette = palette,
                onPaletteChange = onPaletteChange,
                repoSlug = BuildConfig.GITHUB_REPO,
                versionName = BuildConfig.VERSION_NAME,
                onRequestCaptureUnlock = onRequestCaptureUnlock
            )
        }
    }
}

@Composable
private fun LabHubScreen(
    modifier: Modifier = Modifier,
    subTab: Int,
    onSelectSubTab: (Int) -> Unit,
    labHidden: Boolean,
    specialSmsHidden: Boolean
) {
    val context = LocalContext.current
    LaunchedEffect(context) {
        PlmnDirectory.ensureLoaded(context)
    }
    LaunchedEffect(labHidden, specialSmsHidden, subTab) {
        when {
            labHidden && specialSmsHidden && subTab != 2 -> onSelectSubTab(2)
            subTab == 0 && labHidden && !specialSmsHidden -> onSelectSubTab(1)
            subTab == 1 && specialSmsHidden && !labHidden -> onSelectSubTab(0)
        }
    }
    val visibleSubTabs = buildList {
        if (!labHidden) add(0 to "Delivery Lab")
        if (!specialSmsHidden) add(1 to "Special SMS")
        add(2 to "GNSS Radar")
    }
    val activeIdx = visibleSubTabs.indexOfFirst { it.first == subTab }.coerceAtLeast(0)

    Column(modifier = modifier.fillMaxSize()) {
        if (visibleSubTabs.isNotEmpty()) {
            TabRow(selectedTabIndex = activeIdx) {
                visibleSubTabs.forEach { (idx, title) ->
                    Tab(
                        selected = subTab == idx,
                        onClick = { onSelectSubTab(idx) },
                        text = { Text(title) }
                    )
                }
            }
        }
        when (subTab) {
            0 -> if (!labHidden) DeliveryLabScreen(modifier = Modifier.weight(1f))
            1 -> if (!specialSmsHidden) SpecialSmsScreen(modifier = Modifier.weight(1f))
            else -> GnssRadarScreen(modifier = Modifier.weight(1f))
        }
    }
}