package com.ultimate.messaging.call

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.telephony.CellIdentityGsm
import android.telephony.CellIdentityLte
import android.telephony.CellIdentityNr
import android.telephony.CellIdentityWcdma
import android.telephony.CellInfo
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellInfoWcdma
import android.telephony.TelephonyManager
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

object LocalRfCollector {
    @SuppressLint("MissingPermission")
    fun captureNetworkContext(context: Context, subId: Int = -1): NetworkContextSnapshot {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
        val activeNet = cm?.activeNetwork
        val caps = activeNet?.let { cm.getNetworkCapabilities(it) }
        val linkProps = activeNet?.let { cm.getLinkProperties(it) }

        val transport = when {
            caps == null -> "NONE"
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "WIFI"
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> "CELLULAR"
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) -> "ETHERNET"
            else -> "OTHER"
        }

        val baseTm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        val tm = if (subId >= 0) baseTm?.createForSubscriptionId(subId) else baseTm

        return NetworkContextSnapshot(
            activeTransport = transport,
            interfaceName = linkProps?.interfaceName.orEmpty(),
            dnsServers = linkProps?.dnsServers.orEmpty().mapNotNull { it.hostAddress },
            isMetered = caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == false,
            isRoaming = tm?.isNetworkRoaming == true,
            operatorMccMnc = tm?.networkOperator.orEmpty(),
            dataNetworkType = tm?.dataNetworkType?.toString().orEmpty(),
            voiceNetworkType = tm?.voiceNetworkType?.toString().orEmpty()
        )
    }

    @SuppressLint("MissingPermission")
    fun captureSnapshot(context: Context, stage: String, subId: Int = -1): List<CellTowerSnapshot> {
        return try {
            val baseTm = context.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
            val tm = if (subId >= 0) baseTm.createForSubscriptionId(subId) else baseTm
            val now = System.currentTimeMillis()
            val cells = tm.allCellInfo.orEmpty()
            cells.mapNotNull { mapCellInfo(it, stage, now) }
                .sortedByDescending { it.isRegistered }
        } catch (_: SecurityException) {
            emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun requestFreshSnapshot(context: Context, stage: String, subId: Int = -1): List<CellTowerSnapshot> {
        return try {
            val baseTm = context.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
            val tm = if (subId >= 0) baseTm.createForSubscriptionId(subId) else baseTm
            val now = System.currentTimeMillis()
            suspendCancellableCoroutine { cont ->
                tm.requestCellInfoUpdate(
                    context.mainExecutor,
                    object : TelephonyManager.CellInfoCallback() {
                        override fun onCellInfo(cellInfo: MutableList<CellInfo>) {
                            if (cont.isActive) {
                                cont.resume(
                                    cellInfo.mapNotNull { mapCellInfo(it, stage, now) }
                                        .sortedByDescending { it.isRegistered }
                                )
                            }
                        }

                        override fun onError(errorCode: Int, detail: Throwable?) {
                            if (cont.isActive) {
                                cont.resume(captureSnapshot(context, stage, subId))
                            }
                        }
                    }
                )
            }
        } catch (_: Exception) {
            captureSnapshot(context, stage, subId)
        }
    }

    private fun mapCellInfo(info: CellInfo, stage: String, timestampMs: Long): CellTowerSnapshot? {
        return when (info) {
            is CellInfoLte -> {
                val id = info.cellIdentity as CellIdentityLte
                val sig = info.cellSignalStrength
                CellTowerSnapshot(
                    stage = stage,
                    timestampMs = timestampMs,
                    rat = "LTE",
                    isRegistered = info.isRegistered,
                    mcc = id.mccString.orEmpty(),
                    mnc = id.mncString.orEmpty(),
                    tacOrLac = id.tac.takeIf { it != CellInfo.UNAVAILABLE }?.toString().orEmpty(),
                    cellId = id.ci.takeIf { it != CellInfo.UNAVAILABLE }?.toString().orEmpty(),
                    pciOrPsc = id.pci.takeIf { it != CellInfo.UNAVAILABLE }?.toString().orEmpty(),
                    arfcn = id.earfcn.takeIf { it != CellInfo.UNAVAILABLE }?.toString().orEmpty(),
                    rsrpOrDbm = sig.rsrp.takeIf { it != CellInfo.UNAVAILABLE } ?: sig.dbm,
                    rsrq = sig.rsrq.takeIf { it != CellInfo.UNAVAILABLE },
                    sinrOrCqi = sig.cqi.takeIf { it != CellInfo.UNAVAILABLE },
                    timingAdvance = sig.timingAdvance.takeIf { it != CellInfo.UNAVAILABLE }
                )
            }
            is CellInfoNr -> {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
                val id = info.cellIdentity as CellIdentityNr
                val sig = info.cellSignalStrength as android.telephony.CellSignalStrengthNr
                val sinr = sig.ssSinr.takeIf { it != CellInfo.UNAVAILABLE }
                CellTowerSnapshot(
                    stage = stage,
                    timestampMs = timestampMs,
                    rat = "NR",
                    isRegistered = info.isRegistered,
                    mcc = id.mccString.orEmpty(),
                    mnc = id.mncString.orEmpty(),
                    tacOrLac = id.tac.takeIf { it != CellInfo.UNAVAILABLE }?.toString().orEmpty(),
                    cellId = id.nci.takeIf { it != CellInfo.UNAVAILABLE_LONG }?.toString().orEmpty(),
                    pciOrPsc = id.pci.takeIf { it != CellInfo.UNAVAILABLE }?.toString().orEmpty(),
                    arfcn = id.nrarfcn.takeIf { it != CellInfo.UNAVAILABLE }?.toString().orEmpty(),
                    rsrpOrDbm = sig.ssRsrp.takeIf { it != CellInfo.UNAVAILABLE } ?: sig.dbm,
                    rsrq = sig.ssRsrq.takeIf { it != CellInfo.UNAVAILABLE },
                    sinrOrCqi = sinr,
                    sinrDb = sinr,
                    levelBars = sig.level
                )
            }
            is CellInfoGsm -> {
                val id = info.cellIdentity as CellIdentityGsm
                val sig = info.cellSignalStrength
                CellTowerSnapshot(
                    stage = stage,
                    timestampMs = timestampMs,
                    rat = "GSM",
                    isRegistered = info.isRegistered,
                    mcc = id.mccString.orEmpty(),
                    mnc = id.mncString.orEmpty(),
                    tacOrLac = id.lac.takeIf { it != CellInfo.UNAVAILABLE }?.toString().orEmpty(),
                    cellId = id.cid.takeIf { it != CellInfo.UNAVAILABLE }?.toString().orEmpty(),
                    pciOrPsc = id.bsic.takeIf { it != CellInfo.UNAVAILABLE }?.toString().orEmpty(),
                    arfcn = id.arfcn.takeIf { it != CellInfo.UNAVAILABLE }?.toString().orEmpty(),
                    rsrpOrDbm = sig.dbm,
                    timingAdvance = sig.timingAdvance.takeIf { it != CellInfo.UNAVAILABLE }
                )
            }
            is CellInfoWcdma -> {
                val id = info.cellIdentity as CellIdentityWcdma
                val sig = info.cellSignalStrength
                CellTowerSnapshot(
                    stage = stage,
                    timestampMs = timestampMs,
                    rat = "WCDMA",
                    isRegistered = info.isRegistered,
                    mcc = id.mccString.orEmpty(),
                    mnc = id.mncString.orEmpty(),
                    tacOrLac = id.lac.takeIf { it != CellInfo.UNAVAILABLE }?.toString().orEmpty(),
                    cellId = id.cid.takeIf { it != CellInfo.UNAVAILABLE }?.toString().orEmpty(),
                    pciOrPsc = id.psc.takeIf { it != CellInfo.UNAVAILABLE }?.toString().orEmpty(),
                    arfcn = id.uarfcn.takeIf { it != CellInfo.UNAVAILABLE }?.toString().orEmpty(),
                    rsrpOrDbm = sig.dbm
                )
            }
            else -> null
        }
    }
}