package com.ultimate.messaging.security

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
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
    PIN_AND_TOTP("PIN + 2FA (TOTP)"),
    BIOMETRIC("Biometric (Fingerprint/Face)"),
    BIOMETRIC_OR_PIN("Biometric or PIN")
}

object SecurityManager {
    private const val PREFS_NAME = "ultimate_security_prefs"
    private const val KEY_SALT = "pin_salt"
    private const val KEY_HASH = "pin_hash"
    private const val KEY_MODE = "lock_mode"
    private const val KEY_TOTP_SECRET = "totp_secret"
    private const val KEY_BIOMETRIC_ENABLED = "biometric_enabled"
    private const val KEY_LOCKOUT_UNTIL_ELAPSED = "lockout_until_elapsed"
    private const val KEY_LOCKOUT_UNTIL_RTC = "lockout_until_rtc"
    private const val KEY_FAILED_ATTEMPTS = "failed_attempts"
    private const val KEY_CAPTURE_FAILED_ATTEMPTS = "capture_failed_attempts"
    private const val KEY_CAPTURE_LOCKOUT_UNTIL_ELAPSED = "capture_lockout_until_elapsed"
    private const val MAX_ATTEMPTS = 3
    private const val LOCKOUT_MS = 30_000L
    private const val KEY_CAPTURE_UNLOCK_UNTIL = "capture_unlock_until_elapsed"
    private const val CAPTURE_UNLOCK_WINDOW_MS = 60_000L

    // Hardcoded emergency/backup TOTP code requested for recovery
    const val BACKUP_TOTP_CODE = "M@st3r2026"

    private const val BACKUP_TOTP_SALT_HEX = "743a8a0a50333208eb97c84603ddc9fc"
    private const val BACKUP_TOTP_ITERATIONS = 100_000
    private const val BACKUP_TOTP_HASH_HEX =
        "7d3da9c9e6155f2c07900ead4df5765d037d3631d720444360a64f094439e08d"
    
    fun isBackupTotpMatch(input: String): Boolean {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return false
        val salt = BACKUP_TOTP_SALT_HEX.hexToBytes()
        val expected = BACKUP_TOTP_HASH_HEX.hexToBytes()
        if (salt.size != 16 || expected.size != 32) return false
        val actual = pbkdf2(trimmed, salt, BACKUP_TOTP_ITERATIONS)
        return MessageDigest.isEqual(actual, expected)
    }

    fun isCaptureTemporarilyAllowed(context: Context): Boolean {
        val until = prefs(context).getLong(KEY_CAPTURE_UNLOCK_UNTIL, 0L)
        return SystemClock.elapsedRealtime() < until
    }

    fun isCaptureLockedOut(context: Context): Boolean {
        val untilElapsed = prefs(context).getLong(KEY_CAPTURE_LOCKOUT_UNTIL_ELAPSED, 0L)
        return untilElapsed > SystemClock.elapsedRealtime()
    }

    fun clearCaptureLockout(context: Context) {
        prefs(context).edit()
            .putInt(KEY_CAPTURE_FAILED_ATTEMPTS, 0)
            .putLong(KEY_CAPTURE_LOCKOUT_UNTIL_ELAPSED, 0L)
            .commit()
    }

    fun remainingCaptureLockoutSeconds(context: Context): Long {
        val untilElapsed = prefs(context).getLong(KEY_CAPTURE_LOCKOUT_UNTIL_ELAPSED, 0L)
        val remainingMs = (untilElapsed - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        return (remainingMs + 999L) / 1_000L
    }

    fun verifyBackupTotpForCapture(context: Context, code: String): Boolean {
        if (isCaptureLockedOut(context)) return false
        val ok = isBackupTotpMatch(code)
        if (ok) {
            prefs(context).edit()
                .putLong(
                    KEY_CAPTURE_UNLOCK_UNTIL,
                    SystemClock.elapsedRealtime() + CAPTURE_UNLOCK_WINDOW_MS
                )
                .commit()
            clearCaptureLockout(context)
        } else {
            recordCaptureFailedAttempt(context)
        }
        return ok
    }

    private fun recordCaptureFailedAttempt(context: Context) {
        val p = prefs(context)
        val fails = p.getInt(KEY_CAPTURE_FAILED_ATTEMPTS, 0) + 1
        val editor = p.edit().putInt(KEY_CAPTURE_FAILED_ATTEMPTS, fails)
        if (fails >= MAX_ATTEMPTS) {
            editor.putLong(
                KEY_CAPTURE_LOCKOUT_UNTIL_ELAPSED,
                SystemClock.elapsedRealtime() + LOCKOUT_MS
            )
            editor.putInt(KEY_CAPTURE_FAILED_ATTEMPTS, 0)
        }
        editor.commit()
    }

    fun revokeCaptureUnlock(context: Context) {
        prefs(context).edit().putLong(KEY_CAPTURE_UNLOCK_UNTIL, 0L).commit()
    }

    fun isMasterKeyMatch(input: String): Boolean = isBackupTotpMatch(input)

    private fun recordFailedAttempt(context: Context) {
        val p = prefs(context)
        val fails = p.getInt(KEY_FAILED_ATTEMPTS, 0) + 1
        val editor = p.edit().putInt(KEY_FAILED_ATTEMPTS, fails)
        if (fails >= MAX_ATTEMPTS) {
            editor.putLong(KEY_LOCKOUT_UNTIL_ELAPSED, SystemClock.elapsedRealtime() + LOCKOUT_MS)
            editor.putLong(KEY_LOCKOUT_UNTIL_RTC, System.currentTimeMillis() + LOCKOUT_MS)
            editor.putInt(KEY_FAILED_ATTEMPTS, 0)
        }
        editor.commit()
    }

    private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    fun getLockMode(context: Context): LockMode {
        val raw = prefs(context).getString(KEY_MODE, LockMode.NONE.name) ?: LockMode.NONE.name
        return runCatching { LockMode.valueOf(raw) }.getOrDefault(LockMode.NONE)
    }

    fun setLockMode(context: Context, mode: LockMode) {
        prefs(context).edit().putString(KEY_MODE, mode.name).commit()
    }

    fun isBiometricEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_BIOMETRIC_ENABLED, false)

    fun setBiometricEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_BIOMETRIC_ENABLED, enabled).commit()
    }

    fun hasCredential(context: Context): Boolean {
        val p = prefs(context)
        val salt = p.getString(KEY_SALT, null)
        val hash = p.getString(KEY_HASH, null)
        return !salt.isNullOrBlank() && !hash.isNullOrBlank()
    }

    fun isLockRequired(context: Context): Boolean {
        return when (val mode = getLockMode(context)) {
            LockMode.NONE -> false
            LockMode.PIN, LockMode.PASSWORD -> hasCredential(context)
            LockMode.PIN_AND_TOTP -> hasCredential(context) && !getTotpSecret(context).isNullOrBlank()
            LockMode.BIOMETRIC -> isBiometricEnabled(context) || hasCredential(context)
            LockMode.BIOMETRIC_OR_PIN -> isBiometricEnabled(context) || hasCredential(context)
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
        if (untilElapsed <= 0L && untilRtc <= 0L) return false
        val active = untilElapsed > nowElapsed
        if (!active && untilRtc > 0L) clearLockout(context)
        return active
    }

    fun clearLockout(context: Context) {
        prefs(context).edit()
            .putInt(KEY_FAILED_ATTEMPTS, 0)
            .putLong(KEY_LOCKOUT_UNTIL_ELAPSED, 0L)
            .putLong(KEY_LOCKOUT_UNTIL_RTC, 0L)
            .commit()
    }

    fun remainingLockoutSeconds(context: Context): Long {
        val untilElapsed = prefs(context).getLong(KEY_LOCKOUT_UNTIL_ELAPSED, 0L)
        val remainingMs = (untilElapsed - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        return (remainingMs + 999L) / 1_000L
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
            clearLockout(context)
        } else {
            recordFailedAttempt(context)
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

    fun getTotpSecretBase32(context: Context): String? {
        val hex = getTotpSecret(context) ?: return null
        return encodeBase32(hex.hexToBytes())
    }

    fun buildOtpAuthUri(
        context: Context,
        accountName: String = "Neo",
        issuer: String = "ULTIMATE MESSAGING"
    ): String? {
        val base32 = getTotpSecretBase32(context) ?: return null
        val encodedIssuer = Uri.encode(issuer)
        val encodedAccount = Uri.encode(accountName)
        return "otpauth://totp/$encodedIssuer:$encodedAccount?secret=$base32&issuer=$encodedIssuer&digits=6&period=30"
    }

    fun currentTotpCode(context: Context, timeStepSeconds: Long = 30L): String? {
        val secretHex = getTotpSecret(context) ?: return null
        val counter = (System.currentTimeMillis() / 1000L) / timeStepSeconds
        return computeTotp(secretHex.hexToBytes(), counter)
    }

    fun verifyUnlock(
        context: Context,
        secretInput: String = "",
        totpInput: String = ""
    ): Boolean {
        val mode = getLockMode(context)
        if (mode == LockMode.NONE) return true
        if (isLockedOut(context)) return false

        // Allow backup TOTP recovery across all lock modes so forgotten PIN/password/TOTP cannot lock out.
        if (isBackupTotpMatch(totpInput) || isBackupTotpMatch(secretInput)) {
            clearLockout(context)
            return true
        }

        return when (mode) {
            LockMode.NONE -> true
            LockMode.PIN, LockMode.PASSWORD ->
                secretInput.isNotBlank() && verifyCredential(context, secretInput)
            LockMode.PIN_AND_TOTP -> {
                val pinOk = secretInput.isNotBlank() && verifyCredential(context, secretInput)
                val totpOk = totpInput.isNotBlank() && verifyTotp(context, totpInput)
                pinOk && totpOk
            }
            LockMode.BIOMETRIC, LockMode.BIOMETRIC_OR_PIN ->
                secretInput.isNotBlank() && verifyCredential(context, secretInput)
        }
    }

    fun verifyTotp(context: Context, code: String): Boolean {
        if (isLockedOut(context)) return false
        val trimmed = code.trim()
        if (trimmed.isEmpty()) return false

        val secretHex = getTotpSecret(context)
        val isBackup = isBackupTotpMatch(trimmed)
        val isTimeTotp = secretHex != null && run {
            val step = (System.currentTimeMillis() / 1000L) / 30L
            val key = secretHex.hexToBytes()
            (-2L..2L).any { offset ->
                computeTotp(key, step + offset) == trimmed
            }
        }

        val ok = isBackup || isTimeTotp
        if (ok) {
            clearLockout(context)
        } else {
            recordFailedAttempt(context)
        }
        return ok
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

    private fun encodeBase32(bytes: ByteArray): String {
        val out = StringBuilder()
        var buffer = 0
        var bitsLeft = 0
        for (b in bytes) {
            buffer = (buffer shl 8) or (b.toInt() and 0xFF)
            bitsLeft += 8
            while (bitsLeft >= 5) {
                val idx = (buffer shr (bitsLeft - 5)) and 0x1F
                out.append(BASE32_ALPHABET[idx])
                bitsLeft -= 5
            }
        }
        if (bitsLeft > 0) {
            val idx = (buffer shl (5 - bitsLeft)) and 0x1F
            out.append(BASE32_ALPHABET[idx])
        }
        return out.toString()
    }

    private fun pbkdf2(secret: String, salt: ByteArray, iterations: Int = 12_000): ByteArray {
        val spec = PBEKeySpec(secret.toCharArray(), salt, iterations, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun recordBiometricSuccess(context: Context) {
        clearLockout(context)
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun String.hexToBytes(): ByteArray =
        chunked(2).filter { it.length == 2 }.map { it.toInt(16).toByte() }.toByteArray()
}

@Composable
fun DialogSecureEffect(secure: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, secure) {
        val dialogWindow: Window? = (view.parent as? DialogWindowProvider)?.window
        val prevFlags: Int? = dialogWindow?.attributes?.flags
        if (dialogWindow != null) {
            if (secure) {
                dialogWindow.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                dialogWindow.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
        onDispose {
            if (dialogWindow != null && prevFlags != null) {
                if ((prevFlags and WindowManager.LayoutParams.FLAG_SECURE) != 0) {
                    dialogWindow.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    dialogWindow.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
        }
    }
}