package com.ultimate.messaging.security

import android.content.Context
import android.os.SystemClock
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

enum class LockMode(val label: String) {
    NONE("Off"),
    PIN("PIN"),
    PASSWORD("Password"),
    PIN_AND_TOTP("PIN + 2FA (TOTP)")
}

object SecurityManager {
    private const val PREFS_NAME = "ultimate_security_prefs"
    private const val KEY_SALT = "pin_salt"
    private const val KEY_HASH = "pin_hash"
    private const val KEY_MODE = "lock_mode"
    private const val KEY_TOTP_SECRET = "totp_secret"
    private const val KEY_LOCKOUT_UNTIL_ELAPSED = "lockout_until_elapsed"
    private const val KEY_LOCKOUT_UNTIL_RTC = "lockout_until_rtc"
    private const val KEY_FAILED_ATTEMPTS = "failed_attempts"
    private const val MAX_ATTEMPTS = 5
    private const val LOCKOUT_MS = 30_000L

    fun getLockMode(context: Context): LockMode {
        val raw = prefs(context).getString(KEY_MODE, LockMode.NONE.name) ?: LockMode.NONE.name
        return runCatching { LockMode.valueOf(raw) }.getOrDefault(LockMode.NONE)
    }

    fun setLockMode(context: Context, mode: LockMode) {
        prefs(context).edit().putString(KEY_MODE, mode.name).commit()
    }

    fun hasCredential(context: Context): Boolean {
        val p = prefs(context)
        val salt = p.getString(KEY_SALT, null)
        val hash = p.getString(KEY_HASH, null)
        return !salt.isNullOrBlank() && !hash.isNullOrBlank()
    }

    fun isLockRequired(context: Context): Boolean {
        val mode = getLockMode(context)
        if (mode == LockMode.NONE) return false
        return when (mode) {
            LockMode.PIN, LockMode.PASSWORD -> hasCredential(context)
            LockMode.PIN_AND_TOTP -> hasCredential(context) && !getTotpSecret(context).isNullOrBlank()
        }
    }

    fun setCredential(context: Context, secret: String, mode: LockMode) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val hash = pbkdf2(secret, salt)
        prefs(context).edit()
            .putString(KEY_SALT, salt.toHex())
            .putString(KEY_HASH, hash.toHex())
            .putString(KEY_MODE, mode.name)
            .putInt(KEY_FAILED_ATTEMPTS, 0)
            .commit()
    }

    fun isLockedOut(context: Context): Boolean {
        val p = prefs(context)
        val untilElapsed = p.getLong(KEY_LOCKOUT_UNTIL_ELAPSED, 0L)
        val untilRtc = p.getLong(KEY_LOCKOUT_UNTIL_RTC, 0L)
        val nowElapsed = SystemClock.elapsedRealtime()
        val nowRtc = System.currentTimeMillis()
        // Monotonic elapsedRealtime prevents wall-clock rollback bypass
        return (untilElapsed > nowElapsed) || (untilRtc > nowRtc)
    }

    fun verifyCredential(context: Context, input: String): Boolean {
        if (isLockedOut(context)) return false
        val p = prefs(context)
        val saltHex = p.getString(KEY_SALT, null) ?: return false
        val hashHex = p.getString(KEY_HASH, null) ?: return false
        val expected = hashHex.hexToBytes()
        val actual = pbkdf2(input, saltHex.hexToBytes())
        val ok = MessageDigest.isEqual(expected, actual)
        if (ok) {
            p.edit()
                .putInt(KEY_FAILED_ATTEMPTS, 0)
                .putLong(KEY_LOCKOUT_UNTIL_ELAPSED, 0L)
                .putLong(KEY_LOCKOUT_UNTIL_RTC, 0L)
                .commit()
        } else {
            val fails = p.getInt(KEY_FAILED_ATTEMPTS, 0) + 1
            val editor = p.edit().putInt(KEY_FAILED_ATTEMPTS, fails)
            if (fails >= MAX_ATTEMPTS) {
                editor.putLong(KEY_LOCKOUT_UNTIL_ELAPSED, SystemClock.elapsedRealtime() + LOCKOUT_MS)
                editor.putLong(KEY_LOCKOUT_UNTIL_RTC, System.currentTimeMillis() + LOCKOUT_MS)
                editor.putInt(KEY_FAILED_ATTEMPTS, 0)
            }
            editor.commit()
        }
        return ok
    }

    fun generateTotpSecret(context: Context): String {
        val key = ByteArray(20).also { SecureRandom().nextBytes(it) }
        val hex = key.toHex()
        prefs(context).edit().putString(KEY_TOTP_SECRET, hex).commit()
        return hex
    }

    fun getTotpSecret(context: Context): String? =
        prefs(context).getString(KEY_TOTP_SECRET, null)

    fun currentTotpCode(context: Context, timeStepSeconds: Long = 30L): String? {
        val secretHex = getTotpSecret(context) ?: return null
        val counter = (System.currentTimeMillis() / 1000L) / timeStepSeconds
        return computeTotp(secretHex.hexToBytes(), counter)
    }

    fun verifyTotp(context: Context, code: String): Boolean {
        val secretHex = getTotpSecret(context) ?: return false
        val step = (System.currentTimeMillis() / 1000L) / 30L
        val key = secretHex.hexToBytes()
        return (-1L..1L).any { offset ->
            computeTotp(key, step + offset) == code.trim()
        }
    }

    private fun computeTotp(key: ByteArray, counter: Long): String {
        val data = ByteBuffer.allocate(8).putLong(counter).array()
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(key, "HmacSHA1"))
        val hash = mac.doFinal(data)
        val offset = hash[hash.size - 1].toInt() and 0x0F
        val binary = ((hash[offset].toInt() and 0x7F) shl 24) or
            ((hash[offset + 1].toInt() and 0xFF) shl 16) or
            ((hash[offset + 2].toInt() and 0xFF) shl 8) or
            (hash[offset + 3].toInt() and 0xFF)
        val otp = binary % 1_000_000
        return otp.toString().padStart(6, '0')
    }

    private fun pbkdf2(secret: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(secret.toCharArray(), salt, 12_000, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun String.hexToBytes(): ByteArray =
        chunked(2).filter { it.length == 2 }.map { it.toInt(16).toByte() }.toByteArray()
}
```[span_5](start_span)[span_5](end_span)

### 2. `MainActivity.kt` (full modified file)
Blocks `UltimateMessagingShell` behind a `LockGateScreen` whenever `SecurityManager.isLockRequired(context)` is true, supports `PIN`, `PASSWORD`, and `PIN_AND_TOTP`, enforces lockout, and re-locks on `ON_STOP` (backgrounding)[span_6](start_span)[span_6](end_span)[span_7](start_span)[span_7](end_span).

```kotlin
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
```[span_8](start_span)[span_8](end_span)[span_9](start_span)[span_9](end_span)

### Verification
* Save a PIN in **About**, force-stop the app, and relaunch—`LockGateScreen` appears before `MessagesScreen`[span_10](start_span)[span_10](end_span)[span_11](start_span)[span_11](end_span).
* Enter the wrong PIN 5 times—lockout triggers and blocks retries for 30 seconds; enter the right PIN—`UltimateMessagingShell` opens[span_12](start_span)[span_12](end_span)[span_13](start_span)[span_13](end_span).

http://googleusercontent.com/lmdx_content/nUvxVHiTkiwVtbfYRcxJtbtCOJcrnkKyYsjqAQfZOoWeDYbNmvyVxYTlkIjajlqYmVvKHiDutggVruzYIihLNhINYkAyvstOAIZpZPuwIfjRKmOLYgLykhqMoMmtlpkHdLIXXfxEyIIcmFWAobgGmufQpZqKgqkXrYxQKtHOAnpxMuqmrbZpwhbaABSqjiXuEvGostUPPfGOHVEbOvgWJuaWKIKgNZEhQmvqUlCHvOJdAGxujNsoiFWEjvFOvEgJTxzOTBBDRarxVWmwbrFCqNIcaWdJlHsdXhealMLTKncMyknHRZRoWFKoIKsgFzKcAqqpnBVIrrrGFLBvqeMdFJw976484