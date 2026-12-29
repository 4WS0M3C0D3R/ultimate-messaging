package com.ultimate.messaging.messages

import android.content.Context

enum class BroadcastChannel(
    val prefKey: String,
    val label: String,
    val defaultEnabled: Boolean
) {
    SMS_STATUS("toggle_sms_status", "SMS/MMS Sent & Delivery", true),
    SMS_INCOMING("toggle_sms_incoming", "Incoming SMS (Deliver/Recv)", true),
    WAP_PUSH_MMS("toggle_wap_push_mms", "WAP Push / MMS Notify", true),
    EMERGENCY_CB("toggle_emergency_cb", "Emergency / Cell Broadcast Lab", false),
    SYSTEM_TELEMETRY("toggle_system_telemetry", "SIM / Boot / Network Events", false),
    CELL_TOWER_CHANGES("toggle_cell_tower_changes", "Cell Tower / Handover Events", false)
}

object BroadcastPrefs {
    private const val PREFS_NAME = "ultimate_broadcast_toggles"

    fun isEnabled(context: Context, channel: BroadcastChannel): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(channel.prefKey, channel.defaultEnabled)
    }

    fun setEnabled(context: Context, channel: BroadcastChannel, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(channel.prefKey, enabled)
            .apply()
    }

    fun allStates(context: Context): Map<BroadcastChannel, Boolean> =
        BroadcastChannel.entries.associateWith { isEnabled(context, it) }
}