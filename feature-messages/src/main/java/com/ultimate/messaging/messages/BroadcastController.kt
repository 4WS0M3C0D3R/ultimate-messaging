package com.ultimate.messaging.messages

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import android.telephony.CellIdentityLte
import android.telephony.CellIdentityNr
import android.telephony.CellInfo
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import com.ultimate.messaging.pdu.BroadcastChannel
import com.ultimate.messaging.pdu.BroadcastEventLog
import com.ultimate.messaging.pdu.BroadcastLogStore

object BroadcastController {
    private var telemetryReceiver: BroadcastReceiver? = null

    private val cellExecutor = Executors.newSingleThreadExecutor()
    private val lastServingSignature = ConcurrentHashMap<Int, String>()

    @Volatile
    private var cellCallbacksApi31: List<Pair<TelephonyManager, TelephonyCallback>> = emptyList()

    fun syncRuntimeReceivers(context: Context) {
        val appContext = context.applicationContext
        BroadcastLogStore.init(appContext)
        syncSystemTelemetry(appContext)
        syncCellTowerListener(appContext)
    }

    private fun syncSystemTelemetry(appContext: Context) {
        if (BroadcastPrefs.isEnabled(appContext, BroadcastChannel.SYSTEM_TELEMETRY)) {
            if (telemetryReceiver == null) {
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(ctx: Context, intent: Intent) {
                        if (!BroadcastPrefs.isEnabled(ctx, BroadcastChannel.SYSTEM_TELEMETRY)) return
                        val action = intent.action.orEmpty()
                        val subInfo = intent.extras?.keySet()?.joinToString(",") ?: ""
                        BroadcastLogStore.record(
                            channel = BroadcastChannel.SYSTEM_TELEMETRY,
                            action = action,
                            detail = subInfo
                        )
                    }
                }
                val filter = IntentFilter().apply {
                    addAction("android.intent.action.SIM_STATE_CHANGED")
                    @Suppress("DEPRECATION")
                    addAction(ConnectivityManager.CONNECTIVITY_ACTION)
                }
                val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ContextCompat.RECEIVER_NOT_EXPORTED
                } else {
                    0
                }
                ContextCompat.registerReceiver(appContext, receiver, filter, flags)
                telemetryReceiver = receiver
            }
        } else {
            telemetryReceiver?.let { runCatching { appContext.unregisterReceiver(it) } }
            telemetryReceiver = null
        }
    }

    private fun syncCellTowerListener(appContext: Context) {
        val enabled = BroadcastPrefs.isEnabled(appContext, BroadcastChannel.CELL_TOWER_CHANGES)
        val hasFineLocation = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasPhoneState = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED

        if (!enabled) {
            unregisterCellListeners()
            return
        }
        if (!hasFineLocation || !hasPhoneState) {
            BroadcastLogStore.record(
                channel = BroadcastChannel.CELL_TOWER_CHANGES,
                action = "PERM_MISSING",
                detail = "fineLoc=$hasFineLocation phoneState=$hasPhoneState"
            )
            unregisterCellListeners()
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (cellCallbacksApi31.isNotEmpty()) return
            registerCellCallbacksApi31(appContext)
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun registerCellCallbacksApi31(appContext: Context) {
        val baseTm = appContext.getSystemService(TelephonyManager::class.java) ?: return
        val subIds = runCatching {
            val sm = appContext.getSystemService(SubscriptionManager::class.java)
            sm?.activeSubscriptionInfoList?.map { it.subscriptionId }?.filter { it >= 0 }.orEmpty()
        }.getOrDefault(emptyList()).ifEmpty { listOf(-1) }

        val registered = mutableListOf<Pair<TelephonyManager, TelephonyCallback>>()
        subIds.forEach { subId ->
            val tm = if (subId >= 0) baseTm.createForSubscriptionId(subId) else baseTm
            val callback = object : TelephonyCallback(), TelephonyCallback.CellInfoListener {
                override fun onCellInfoChanged(cellInfo: MutableList<CellInfo>) {
                    if (!BroadcastPrefs.isEnabled(appContext, BroadcastChannel.CELL_TOWER_CHANGES)) return
                    val serving = cellInfo.firstOrNull { it.isRegistered } ?: return
                    val sig = servingSignature(serving) ?: return
                    val prev = lastServingSignature.put(subId, sig)
                    if (prev != null && prev != sig) {
                        BroadcastLogStore.record(
                            channel = BroadcastChannel.CELL_TOWER_CHANGES,
                            action = "HANDOVER",
                            detail = "sub=$subId $prev ->$sig"
                        )
                    } else if (prev == null) {
                        BroadcastLogStore.record(
                            channel = BroadcastChannel.CELL_TOWER_CHANGES,
                            action = "SERVING_CELL",
                            detail = "sub=$subId$sig"
                        )
                    }
                }
            }
            runCatching {
                tm.registerTelephonyCallback(cellExecutor, callback)
                registered += tm to callback
            }
        }
        cellCallbacksApi31 = registered
    }

    private fun unregisterCellListeners() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            cellCallbacksApi31.forEach { (tm, cb) ->
                runCatching { tm.unregisterTelephonyCallback(cb) }
            }
            cellCallbacksApi31 = emptyList()
        }
        lastServingSignature.clear()
    }

    private fun servingSignature(info: CellInfo): String? = when (info) {
        is CellInfoNr -> {
            val id = info.cellIdentity as? CellIdentityNr
            id?.let { "NR:${it.mccString}-${it.mncString}:tac=${it.tac}:nci=${it.nci}:pci=${it.pci}" }
        }
        is CellInfoLte -> {
            val id: CellIdentityLte = info.cellIdentity
            "LTE:${id.mccString}-${id.mncString}:tac=${id.tac}:ci=${id.ci}:pci=${id.pci}"
        }
        else -> null
    }
}