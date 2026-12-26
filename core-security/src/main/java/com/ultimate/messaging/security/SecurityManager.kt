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