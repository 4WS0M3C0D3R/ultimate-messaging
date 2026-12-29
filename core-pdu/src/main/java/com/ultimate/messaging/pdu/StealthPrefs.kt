package com.ultimate.messaging.pdu

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class StealthTarget(val id: String, val label: String) {
    LAB("lab", "Delivery Report Lab"),
    SPECIAL_SMS("special_sms", "Special SMS / WAP-Push"),
    CALL("call", "Call Lab"),
    PRIVILEGED("privileged", "Root / Shizuku Tools"),
    BROADCAST_TELEMETRY("broadcast_telemetry", "Broadcast & Cell Telemetry")
}

object FeatureStealthPrefs {
    private const val PREFS_NAME = "feature_stealth_prefs"
    private const val KEY_HIDDEN_TARGETS = "hidden_targets"
    private const val KEY_UNHIDE_KEYWORD = "unhide_keyword"
    private const val DEFAULT_KEYWORD = "UNHIDE"

  private val ALL_TARGET_IDS: Set<String> = StealthTarget.entries.map { it.id }.toSet()

  private val _hiddenTargetsFlow = MutableStateFlow(ALL_TARGET_IDS)
  val hiddenTargetsFlow: StateFlow<Set<String>> = _hiddenTargetsFlow.asStateFlow()

  fun init(context: Context) {
      _hiddenTargetsFlow.value = getHiddenTargets(context)
  }

  fun getHiddenTargets(context: Context): Set<String> {
      val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      if (!prefs.contains(KEY_HIDDEN_TARGETS)) {
          return ALL_TARGET_IDS
      }
      return prefs.getStringSet(KEY_HIDDEN_TARGETS, emptySet())
          ?.toSet()
          ?: emptySet()
  }

    fun isTargetHidden(context: Context, target: StealthTarget): Boolean =
        target.id in getHiddenTargets(context)

    fun isAnyHidden(context: Context): Boolean =
        getHiddenTargets(context).isNotEmpty()

    fun setHiddenTargets(context: Context, targets: Set<String>) {
        val cleaned = targets.intersect(StealthTarget.entries.map { it.id }.toSet())
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_HIDDEN_TARGETS, cleaned)
            .apply()
        _hiddenTargetsFlow.value = cleaned
    }

    fun setTargetHidden(context: Context, target: StealthTarget, hidden: Boolean) {
        val next = getHiddenTargets(context).toMutableSet()
        if (hidden) next += target.id else next -= target.id
        setHiddenTargets(context, next)
    }

    fun unhideAll(context: Context) {
        setHiddenTargets(context, emptySet())
    }

    fun getUnhideKeyword(context: Context): String =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_UNHIDE_KEYWORD, DEFAULT_KEYWORD)
            ?.trim()
            ?.ifBlank { DEFAULT_KEYWORD }
            ?: DEFAULT_KEYWORD

    fun setUnhideKeyword(context: Context, keyword: String): String {
        val cleaned = keyword.trim().ifBlank { DEFAULT_KEYWORD }
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_UNHIDE_KEYWORD, cleaned)
            .apply()
        return cleaned
    }

    fun checkAndUnhideIfMatched(context: Context, messageBody: String): Boolean {
        if (!isAnyHidden(context)) return false
        val keyword = getUnhideKeyword(context)
        val matched = messageBody.trim().equals(keyword, ignoreCase = true) ||
            messageBody.split(Regex("\\s+")).any { it.equals(keyword, ignoreCase = true) }
        if (matched) {
            unhideAll(context)
        }
        return matched
    }
}