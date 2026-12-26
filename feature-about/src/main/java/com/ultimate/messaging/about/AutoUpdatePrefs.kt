package com.ultimate.messaging.about

import android.content.Context

object AutoUpdatePrefs {
    private const val PREFS_NAME = "ultimate_update_prefs"
    private const val KEY_AUTO_UPDATE_15M = "auto_update_15m"
    private const val KEY_LAST_CHECK_MS = "last_update_check_ms"
    private const val KEY_LAST_LATEST_TAG = "last_latest_tag"
    private const val KEY_LAST_RELEASE_COUNT = "last_release_count"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_UPDATE_15M, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_UPDATE_15M, enabled)
            .commit()
    }

    fun recordCheck(context: Context, timestampMs: Long, latestTag: String?, count: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_CHECK_MS, timestampMs)
            .putString(KEY_LAST_LATEST_TAG, latestTag.orEmpty())
            .putInt(KEY_LAST_RELEASE_COUNT, count)
            .commit()
    }

    fun getLastCheckMs(context: Context): Long =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getLong(KEY_LAST_CHECK_MS, 0L)

    fun getLastLatestTag(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LAST_LATEST_TAG, "").orEmpty()

    fun getLastReleaseCount(context: Context): Int =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_LAST_RELEASE_COUNT, 0)
}