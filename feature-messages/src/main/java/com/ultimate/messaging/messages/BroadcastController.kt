package com.ultimate.messaging.messages

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.ConnectivityManager
import android.os.Build
import android.telephony.CellIdentityLte
import android.telephony.CellIdentityNr
import android.telephony.CellInfo
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellSignalStrengthLte
import android.telephony.CellSignalStrengthNr
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import com.ultimate.messaging.pdu.BroadcastChannel
import com.ultimate.messaging.pdu.BroadcastLogStore

object BroadcastController {
    private var telemetryReceiver: BroadcastReceiver? = null

    private data class ServingCellSnapshot(
        val signature: String,
        val rat: String,
        val plmn: String,
        val tac: Int,
        val ci: Long?,
        val pci: Int,
        val earfcnOrArfcn: Int?,
        val band: String?,
        val rsrpDbm: Int?,
        val rsrqDb: Int?,
        val sinrDb: Double?
    )

    private val cellExecutor = Executors.newSingleThreadExecutor()
    private val lastServingSnapshot = ConcurrentHashMap<Int, ServingCellSnapshot>()

    @Volatile
    private var cellCallbacksApi31: List<Pair<TelephonyManager, TelephonyCallback>> = emptyList()

    private fun readApproximateDeviceLocation(appContext: Context): Location? {
        val hasFine = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return null

        val lm = appContext.getSystemService(LocationManager::class.java) ?: return null
        val providers = listOf(
            LocationManager.FUSED_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.GPS_PROVIDER
        )
        return providers.firstNotNullOfOrNull { provider ->
            runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
        }
    }

    private fun locationMeta(appContext: Context): Map<String, String> {
        val loc = readApproximateDeviceLocation(appContext) ?: return emptyMap()
        val ageSec = ((System.currentTimeMillis() - loc.time).coerceAtLeast(0L)) / 1000L
        return mapOf(
            "gpsLat" to "%.5f".format(Locale.US, loc.latitude),
            "gpsLon" to "%.5f".format(Locale.US, loc.longitude),
            "gpsAccM" to "%.0f".format(Locale.US, loc.accuracy),
            "gpsAgeS" to ageSec.toString()
        )
    }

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
                    val snap = buildServingSnapshot(serving) ?: return
                    val prev = lastServingSnapshot.put(subId, snap)
                    if (prev != null && prev.signature != snap.signature) {
                        if (
                            prev.rat == "LTE" && snap.rat == "LTE" &&
                            prev.ci != null && snap.ci != null &&
                            prev.tac != CellInfo.UNAVAILABLE && snap.tac != CellInfo.UNAVAILABLE
                        ) {
                            BroadcastLogStore.recordHandover(
                                subId = subId,
                                rat = snap.rat,
                                plmn = snap.plmn,
                                fromTac = prev.tac,
                                fromCi = prev.ci,
                                fromPci = prev.pci,
                                toTac = snap.tac,
                                toCi = snap.ci,
                                toPci = snap.pci,
                                earfcn = snap.earfcnOrArfcn,
                                band = snap.band,
                                rsrpDbm = snap.rsrpDbm,
                                rsrqDb = snap.rsrqDb,
                                sinrDb = snap.sinrDb,
                                extraMeta = locationMeta(appContext)
                            )
                        } else {
                            val rf = formatRfSuffix(snap)
                            BroadcastLogStore.record(
                                channel = BroadcastChannel.CELL_TOWER_CHANGES,
                                action = "HANDOVER",
                                detail = "sub=$subId ${prev.signature} -> ${snap.signature}$rf",
                                meta = mapOf(
                                    "sub" to subId.toString(),
                                    "fromRat" to prev.rat,
                                    "toRat" to snap.rat,
                                    "band" to (snap.band ?: ""),
                                    "rsrp" to (snap.rsrpDbm?.toString() ?: "")
                                ) + locationMeta(appContext)
                            )
                        }
                    } else if (prev == null) {
                        val rf = formatRfSuffix(snap)
                        BroadcastLogStore.record(
                            channel = BroadcastChannel.CELL_TOWER_CHANGES,
                            action = "SERVING_CELL",
                            detail = "sub=$subId ${snap.signature}$rf",
                            meta = locationMeta(appContext)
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
        lastServingSnapshot.clear()
    }

    private fun buildServingSnapshot(info: CellInfo): ServingCellSnapshot? = when (info) {
        is CellInfoNr -> {
            val id = info.cellIdentity as? CellIdentityNr ?: return null
            val ss = info.cellSignalStrength as? CellSignalStrengthNr
            val plmn = "${id.mccString.orEmpty()}-${id.mncString.orEmpty()}"
            val bands = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                id.bands.joinToString("/") { "n$it" }.ifBlank { null }
            } else null
            val rsrp = ss?.ssRsrp?.takeIf { it != CellInfo.UNAVAILABLE }
            val rsrq = ss?.ssRsrq?.takeIf { it != CellInfo.UNAVAILABLE }
            val sinr = ss?.ssSinr
                ?.takeIf { it != CellInfo.UNAVAILABLE && it > -50 }
                ?.toDouble()
            val arfcn = id.nrarfcn.takeIf { it != CellInfo.UNAVAILABLE }
            ServingCellSnapshot(
                signature = "NR:$plmn:tac=${id.tac}:nci=${id.nci}:pci=${id.pci}",
                rat = "NR",
                plmn = plmn,
                tac = id.tac,
                ci = id.nci.takeIf { it != CellInfo.UNAVAILABLE.toLong() },
                pci = id.pci,
                earfcnOrArfcn = arfcn,
                band = bands,
                rsrpDbm = rsrp,
                rsrqDb = rsrq,
                sinrDb = sinr
            )
        }
        is CellInfoLte -> {
            val id: CellIdentityLte = info.cellIdentity
            val ss = info.cellSignalStrength as? CellSignalStrengthLte
            val plmn = "${id.mccString.orEmpty()}-${id.mncString.orEmpty()}"
            val bands = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                id.bands.joinToString("/") { "B$it" }.ifBlank { null }
            } else null
            val rsrp = ss?.rsrp?.takeIf { it != CellInfo.UNAVAILABLE }
            val rsrq = ss?.rsrq?.takeIf { it != CellInfo.UNAVAILABLE }
            val sinr = ss?.rssnr?.takeIf { it != CellInfo.UNAVAILABLE }?.toDouble()
            val earfcn = id.earfcn.takeIf { it != CellInfo.UNAVAILABLE }
            ServingCellSnapshot(
                signature = "LTE:$plmn:tac=${id.tac}:ci=${id.ci}:pci=${id.pci}",
                rat = "LTE",
                plmn = plmn,
                tac = id.tac,
                ci = id.ci.takeIf { it != CellInfo.UNAVAILABLE }?.toLong(),
                pci = id.pci,
                earfcnOrArfcn = earfcn,
                band = bands,
                rsrpDbm = rsrp,
                rsrqDb = rsrq,
                sinrDb = sinr
            )
        }
        else -> null
    }

    private fun formatRfSuffix(snap: ServingCellSnapshot): String {
        val parts = buildList {
            snap.band?.let { add("band=$it") }
            snap.earfcnOrArfcn?.let { add("arfcn=$it") }
            snap.rsrpDbm?.let { add("rsrp=${it}dBm") }
            snap.rsrqDb?.let { add("rsrq=${it}dB") }
            snap.sinrDb?.let { add("sinr=${it}dB") }
        }
        return if (parts.isEmpty()) "" else " | ${parts.joinToString(" ")}"
    }
}