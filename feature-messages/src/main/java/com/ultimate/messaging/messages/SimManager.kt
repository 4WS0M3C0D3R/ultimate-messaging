package com.ultimate.messaging.messages

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.telephony.SubscriptionManager

data class SimInfo(
    val subscriptionId: Int,
    val slotIndex: Int,
    val displayName: String,
    val phoneNumber: String = ""
) {
    val label: String
        get() = phoneNumber.ifBlank { "SIM ${slotIndex + 1} · $displayName" }
}

object SimManager {
    @SuppressLint("MissingPermission")
    fun getActiveSims(context: Context): List<SimInfo> {
        val sm = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
            ?: return emptyList()
        return runCatching {
            sm.activeSubscriptionInfoList.orEmpty().map { info ->
                val rawNumber = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    runCatching { sm.getPhoneNumber(info.subscriptionId) }.getOrNull().orEmpty()
                } else {
                    @Suppress("DEPRECATION")
                    info.number.orEmpty()
                }
                SimInfo(
                    subscriptionId = info.subscriptionId,
                    slotIndex = info.simSlotIndex,
                    displayName = info.displayName?.toString().orEmpty().ifBlank { "Carrier" },
                    phoneNumber = rawNumber.trim()
                )
            }
        }.getOrElse { emptyList() }
    }
}
