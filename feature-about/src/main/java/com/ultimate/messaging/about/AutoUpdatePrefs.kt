package com.ultimate.messaging.about

import android.content.Context

enum class UpdateNetworkPolicy(val wireValue: String, val label: String) {
    WIFI("wifi", "Wi-Fi only"),
    DATA("data", "Mobile data only"),
    ANY("any", "Any network (Wi-Fi or data)");

    companion object {
        fun fromWire(value: String?): UpdateNetworkPolicy =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: ANY
    }
}

object AutoUpdatePrefs {
    private const val PREFS_NAME = "ultimate_update_prefs"
    private const val KEY_AUTO_UPDATE_15M = "auto_update_15m"
    private const val KEY_CHECK_INTERVAL_MINUTES = "update_check_interval_minutes"
    const val MIN_CHECK_INTERVAL_MINUTES = 5
    const val MAX_CHECK_INTERVAL_MINUTES = 1440 // 24 hours
    const val DEFAULT_CHECK_INTERVAL_MINUTES = 15
    private const val KEY_AUTO_DOWNLOAD = "auto_download_apk"
    private const val KEY_NETWORK_POLICY = "update_network_policy"
    private const val KEY_LAST_CHECK_MS = "last_update_check_ms"
    private const val KEY_LAST_LATEST_TAG = "last_latest_tag"
    private const val KEY_LAST_RELEASE_COUNT = "last_release_count"
    private const val KEY_LAST_NOTIFIED_TAG = "last_notified_tag"
    private const val KEY_PENDING_TAG = "pending_update_tag"
    private const val KEY_PENDING_URL = "pending_update_url"
    private const val KEY_PENDING_ASSET = "pending_update_asset"
    private const val KEY_PENDING_NOTES = "pending_update_notes"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_UPDATE_15M, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_UPDATE_15M, enabled).commit()
    }

    fun getCheckIntervalMinutes(context: Context): Int =
        prefs(context)
            .getInt(KEY_CHECK_INTERVAL_MINUTES, DEFAULT_CHECK_INTERVAL_MINUTES)
            .coerceIn(MIN_CHECK_INTERVAL_MINUTES, MAX_CHECK_INTERVAL_MINUTES)

    fun setCheckIntervalMinutes(context: Context, minutes: Int) {
        val clamped = minutes.coerceIn(MIN_CHECK_INTERVAL_MINUTES, MAX_CHECK_INTERVAL_MINUTES)
        prefs(context).edit().putInt(KEY_CHECK_INTERVAL_MINUTES, clamped).commit()
    }

    fun isAutoDownloadEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_DOWNLOAD, false)

    fun setAutoDownloadEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_DOWNLOAD, enabled).commit()
    }

    fun getNetworkPolicy(context: Context): UpdateNetworkPolicy =
        UpdateNetworkPolicy.fromWire(prefs(context).getString(KEY_NETWORK_POLICY, null))

    fun setNetworkPolicy(context: Context, policy: UpdateNetworkPolicy) {
        prefs(context).edit().putString(KEY_NETWORK_POLICY, policy.wireValue).commit()
    }

    fun recordCheck(context: Context, timestampMs: Long, latestTag: String?, count: Int) {
        prefs(context).edit()
            .putLong(KEY_LAST_CHECK_MS, timestampMs)
            .putString(KEY_LAST_LATEST_TAG, latestTag.orEmpty())
            .putInt(KEY_LAST_RELEASE_COUNT, count)
            .commit()
    }

    fun getLastCheckMs(context: Context): Long =
        prefs(context).getLong(KEY_LAST_CHECK_MS, 0L)

    fun getLastLatestTag(context: Context): String =
        prefs(context).getString(KEY_LAST_LATEST_TAG, "").orEmpty()

    fun getLastReleaseCount(context: Context): Int =
        prefs(context).getInt(KEY_LAST_RELEASE_COUNT, 0)

    fun getLastNotifiedTag(context: Context): String =
        prefs(context).getString(KEY_LAST_NOTIFIED_TAG, "").orEmpty()

    fun setLastNotifiedTag(context: Context, tag: String) {
        prefs(context).edit().putString(KEY_LAST_NOTIFIED_TAG, tag).commit()
    }

    fun setPendingUpdate(context: Context, release: ReleaseAssetOption?) {
        prefs(context).edit().apply {
            if (release == null) {
                remove(KEY_PENDING_TAG)
                remove(KEY_PENDING_URL)
                remove(KEY_PENDING_ASSET)
                remove(KEY_PENDING_NOTES)
            } else {
                putString(KEY_PENDING_TAG, release.tagName)
                putString(KEY_PENDING_URL, release.apkDownloadUrl)
                putString(KEY_PENDING_ASSET, release.apkAssetName)
                putString(KEY_PENDING_NOTES, release.changelog)
            }
            commit()
        }
    }

    private fun normalizeVersionTag(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V")
    
    fun isNewerRelease(currentVersionName: String, candidateTag: String): Boolean {
        val cur = normalizeVersionTag(currentVersionName)
        val cand = normalizeVersionTag(candidateTag)
        if (cur.isBlank() || cand.isBlank() || cur.equals(cand, ignoreCase = true)) return false
    
        val curParts = cur.split(".", "-", "_").mapNotNull { it.toIntOrNull() }
        val candParts = cand.split(".", "-", "_").mapNotNull { it.toIntOrNull() }
        if (curParts.isNotEmpty() && candParts.isNotEmpty()) {
            val maxLen = maxOf(curParts.size, candParts.size)
            for (i in 0 until maxLen) {
                val c = candParts.getOrElse(i) { 0 }
                val r = curParts.getOrElse(i) { 0 }
                if (c != r) return c > r
            }
            return false
        }
        return false
    }
    
    fun getPendingUpdate(context: Context, currentVersionName: String? = null): ReleaseAssetOption? {
        val tag = prefs(context).getString(KEY_PENDING_TAG, "").orEmpty()
        val url = prefs(context).getString(KEY_PENDING_URL, "").orEmpty()
        val asset = prefs(context).getString(KEY_PENDING_ASSET, "").orEmpty()
        if (tag.isBlank() || url.isBlank() || asset.isBlank()) return null
        if (currentVersionName != null && !isNewerRelease(currentVersionName, tag)) {
            setPendingUpdate(context, null)
            return null
        }
        return ReleaseAssetOption(
            tagName = tag,
            releaseName = tag,
            apkDownloadUrl = url,
            apkAssetName = asset,
            isPrerelease = false,
            isDraft = false,
            changelog = prefs(context).getString(KEY_PENDING_NOTES, "").orEmpty()
        )
    }
}