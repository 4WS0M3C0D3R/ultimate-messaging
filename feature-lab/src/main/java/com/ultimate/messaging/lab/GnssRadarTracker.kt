package com.ultimate.messaging.lab

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors

data class GnssSatelliteBlip(
    val constellation: Int,
    val constellationLabel: String,
    val svid: Int,
    val azimuthDeg: Float,
    val elevationDeg: Float,
    val cn0DbHz: Float,
    val carrierFreqMhz: Float?,
    val usedInFix: Boolean,
    val hasEphemeris: Boolean
)

data class GnssRadarSnapshot(
    val active: Boolean = false,
    val permissionMissing: Boolean = false,
    val lastUpdateMs: Long = 0L,
    val satellites: List<GnssSatelliteBlip> = emptyList(),
    val usedInFixCount: Int = 0,
    val strongLockCount: Int = 0,
    val constellationCounts: Map<String, Int> = emptyMap(),
    val lastAlertSummary: String? = null
)

object GnssRadarTracker {
    private const val CHANNEL_ID = "gnss_offline_locks"
    private const val STRONG_CN0_THRESHOLD = 32f
    private const val MIN_ALERT_ELEVATION_DEG = 15f

    private val executor = Executors.newSingleThreadExecutor()
    private val _snapshot = MutableStateFlow(GnssRadarSnapshot())
    val snapshot: StateFlow<GnssRadarSnapshot> = _snapshot.asStateFlow()

    private val alertedKeys = LinkedHashSet<String>()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var locationManager: LocationManager? = null

    @Volatile
    private var gnssCallback: GnssStatus.Callback? = null

    private val passiveLocationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            // Keeps the GNSS engine active for offline GnssStatus callbacks.
        }

        @Deprecated("Deprecated in Android API")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
    }

    fun start(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx

        val hasFine = ContextCompat.checkSelfPermission(
            ctx,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasFine) {
            _snapshot.value = GnssRadarSnapshot(active = false, permissionMissing = true)
            return
        }

        if (gnssCallback != null) return

        ensureNotificationChannel(ctx)
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return
        locationManager = lm

        val cb = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatus) {
                val count = status.satelliteCount
                val blips = ArrayList<GnssSatelliteBlip>(count)
                val counts = LinkedHashMap<String, Int>()
                var usedCount = 0
                var strongCount = 0

                for (i in 0 until count) {
                    val constellation = status.getConstellationType(i)
                    val label = constellationName(constellation)
                    val svid = status.getSvid(i)
                    val az = status.getAzimuthDegrees(i)
                    val el = status.getElevationDegrees(i)
                    val cn0 = status.getCn0DbHz(i)
                    val used = status.usedInFix(i)
                    val hasEph = status.hasEphemerisData(i)
                    val freqMhz = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && status.hasCarrierFrequencyHz(i)) {
                        status.getCarrierFrequencyHz(i) / 1_000_000f
                    } else {
                        null
                    }

                    if (used) usedCount++
                    if (cn0 >= STRONG_CN0_THRESHOLD) strongCount++
                    counts[label] = (counts[label] ?: 0) + 1

                    blips += GnssSatelliteBlip(
                        constellation = constellation,
                        constellationLabel = label,
                        svid = svid,
                        azimuthDeg = az,
                        elevationDeg = el,
                        cn0DbHz = cn0,
                        carrierFreqMhz = freqMhz,
                        usedInFix = used,
                        hasEphemeris = hasEph
                    )
                }

                val sortedBlips = blips.sortedByDescending { it.cn0DbHz }
                val newAlert = maybeNotifyNewLocks(ctx, sortedBlips)

                _snapshot.value = GnssRadarSnapshot(
                    active = true,
                    permissionMissing = false,
                    lastUpdateMs = System.currentTimeMillis(),
                    satellites = sortedBlips,
                    usedInFixCount = usedCount,
                    strongLockCount = strongCount,
                    constellationCounts = counts,
                    lastAlertSummary = newAlert ?: _snapshot.value.lastAlertSummary
                )
            }
        }

        gnssCallback = cb

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                lm.registerGnssStatusCallback(executor, cb)
            } else {
                @Suppress("DEPRECATION")
                lm.registerGnssStatusCallback(cb)
            }
        }

        runCatching {
            @Suppress("MissingPermission")
            lm.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                2_000L,
                0f,
                passiveLocationListener,
                ctx.mainLooper
            )
        }

        _snapshot.value = _snapshot.value.copy(active = true, permissionMissing = false)
    }

    fun stop() {
        val lm = locationManager
        val cb = gnssCallback
        if (lm != null && cb != null) {
            runCatching { lm.unregisterGnssStatusCallback(cb) }
            runCatching { lm.removeUpdates(passiveLocationListener) }
        }
        gnssCallback = null
        locationManager = null
        _snapshot.value = _snapshot.value.copy(active = false)
    }

    fun resetAlertHistory() {
        synchronized(alertedKeys) {
            alertedKeys.clear()
        }
    }

    private fun maybeNotifyNewLocks(context: Context, blips: List<GnssSatelliteBlip>): String? {
        val candidates = blips.filter {
            (it.usedInFix || it.cn0DbHz >= STRONG_CN0_THRESHOLD) && it.elevationDeg >= MIN_ALERT_ELEVATION_DEG
        }
        if (candidates.isEmpty()) return null

        val fresh = mutableListOf<GnssSatelliteBlip>()
        synchronized(alertedKeys) {
            for (sv in candidates) {
                val key = "${sv.constellationLabel}-${sv.svid}"
                if (alertedKeys.add(key)) {
                    fresh += sv
                    if (alertedKeys.size > 256) {
                        val oldest = alertedKeys.first()
                        alertedKeys.remove(oldest)
                    }
                }
            }
        }
        if (fresh.isEmpty()) return null

        val top = fresh.take(3).joinToString(", ") {
            "${it.constellationLabel} #${it.svid} (${it.elevationDeg.toInt()}° / ${it.cn0DbHz.toInt()} dB-Hz)"
        }
        val summary = if (fresh.size > 3) "$top +${fresh.size - 3} more" else top

        val canNotify = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        if (canNotify) {
            val nm = context.getSystemService(NotificationManager::class.java)
            val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle("GNSS Satellites In Range (${fresh.size} new)")
                .setContentText(summary)
                .setStyle(NotificationCompat.BigTextStyle().bigText(summary))
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .build()
            runCatching { nm?.notify(9041, notif) }
        }
        return summary
    }

    private fun ensureNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Offline GNSS Locks",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Local alerts when GNSS satellites enter range or lock overhead"
            }
            nm.createNotificationChannel(channel)
        }
    }

    fun constellationName(type: Int): String = when (type) {
        GnssStatus.CONSTELLATION_GPS -> "GPS"
        GnssStatus.CONSTELLATION_GLONASS -> "GLO"
        GnssStatus.CONSTELLATION_GALILEO -> "GAL"
        GnssStatus.CONSTELLATION_BEIDOU -> "BDS"
        GnssStatus.CONSTELLATION_IRNSS -> "NavIC"
        GnssStatus.CONSTELLATION_QZSS -> "QZSS"
        GnssStatus.CONSTELLATION_SBAS -> "SBAS"
        else -> "SV-$type"
    }
}