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

data class GnssFixTelemetry(
    val provider: String,
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Double?,
    val mslAltitudeMeters: Double?,
    val speedMps: Float?,
    val speedAccuracyMps: Float? = null,
    val bearingDeg: Float?,
    val bearingAccuracyDeg: Float? = null,
    val horizontalAccuracyM: Float?,
    val verticalAccuracyM: Float?,
    val fixTimeMs: Long
)

data class GnssHardwareInfo(
    val modelName: String? = null,
    val yearOfHardware: Int = 0
)

data class GnssSatelliteBlip(
    val constellation: Int,
    val constellationLabel: String,
    val svid: Int,
    val azimuthDeg: Float,
    val elevationDeg: Float,
    val cn0DbHz: Float,
    val basebandCn0DbHz: Float?,
    val snrDb: Float? = null,
    val carrierFreqMhz: Float?,
    val usedInFix: Boolean,
    val hasEphemeris: Boolean,
    val hasAlmanac: Boolean
)

data class LostGnssSatellite(
    val blip: GnssSatelliteBlip,
    val lastSeenMs: Long
)

data class GnssRadarSnapshot(
    val active: Boolean = false,
    val permissionMissing: Boolean = false,
    val lastUpdateMs: Long = 0L,
    val satellites: List<GnssSatelliteBlip> = emptyList(),
    val lostSatellites: List<LostGnssSatellite> = emptyList(),
    val uniqueSvCount: Int = 0,
    val usedInFixCount: Int = 0,
    val strongLockCount: Int = 0,
    val constellationCounts: Map<String, Int> = emptyMap(),
    val lastAlertSummary: String? = null,
    val lastFix: GnssFixTelemetry? = null,
    val hardwareInfo: GnssHardwareInfo? = null
)

object GnssRadarTracker {
    private const val CHANNEL_ID = "gnss_offline_locks"
    private const val STRONG_CN0_THRESHOLD = 32f
    private const val MIN_ALERT_ELEVATION_DEG = 15f

    private val executor = Executors.newSingleThreadExecutor()
    private val _snapshot = MutableStateFlow(GnssRadarSnapshot())
    val snapshot: StateFlow<GnssRadarSnapshot> = _snapshot.asStateFlow()

    private val alertedKeys = LinkedHashSet<String>()
    private val lostHistory = LinkedHashMap<Pair<Int, Int>, LostGnssSatellite>()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var locationManager: LocationManager? = null

    @Volatile
    private var gnssCallback: GnssStatus.Callback? = null

    private val passiveLocationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val mslAlt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && location.hasMslAltitude()) {
                location.mslAltitudeMeters
            } else {
                null
            }
            val fix = GnssFixTelemetry(
                provider = location.provider ?: "gps",
                latitude = location.latitude,
                longitude = location.longitude,
                altitudeMeters = if (location.hasAltitude()) location.altitude else null,
                mslAltitudeMeters = mslAlt,
                speedMps = if (location.hasSpeed()) location.speed else null,
                speedAccuracyMps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && location.hasSpeedAccuracy()) {
                    location.speedAccuracyMetersPerSecond
                } else null,
                bearingDeg = if (location.hasBearing()) location.bearing else null,
                bearingAccuracyDeg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && location.hasBearingAccuracy()) {
                    location.bearingAccuracyDegrees
                } else null,
                horizontalAccuracyM = if (location.hasAccuracy()) location.accuracy else null,
                verticalAccuracyM = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && location.hasVerticalAccuracy()) {
                    location.verticalAccuracyMeters
                } else {
                    null
                },
                fixTimeMs = location.time
            )
            _snapshot.value = _snapshot.value.copy(lastFix = fix)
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

        val hwInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            GnssHardwareInfo(
                modelName = runCatching { lm.gnssHardwareModelName }.getOrNull(),
                yearOfHardware = runCatching { lm.gnssYearOfHardware }.getOrDefault(0)
            )
        } else {
            null
        }
        _snapshot.value = _snapshot.value.copy(hardwareInfo = hwInfo)

        val cb = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatus) {
                val count = status.satelliteCount
                val blips = ArrayList<GnssSatelliteBlip>(count)
                val counts = linkedMapOf(
                    "GPS" to 0,
                    "GLO" to 0,
                    "GAL" to 0,
                    "BDS" to 0,
                    "NavIC" to 0,
                    "QZSS" to 0,
                    "SBAS" to 0
                )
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
                    val hasAlm = status.hasAlmanacData(i)
                    val basebandCn0 = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && status.hasBasebandCn0DbHz(i)) {
                        status.getBasebandCn0DbHz(i)
                    } else {
                        null
                    }
                    val snrDb = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && status.hasSnrDb(i)) {
                        status.getSnrDb(i)
                    } else {
                        null
                    }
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
                        basebandCn0DbHz = basebandCn0,
                        snrDb = snrDb,
                        carrierFreqMhz = freqMhz,
                        usedInFix = used,
                        hasEphemeris = hasEph,
                        hasAlmanac = hasAlm
                    )
                }

                val nowMs = System.currentTimeMillis()
                val sortedBlips = blips.sortedByDescending { it.cn0DbHz }
                val activeKeys = sortedBlips.map { it.constellation to it.svid }.toSet()
                val previousActive = _snapshot.value.satellites

                val lostSnapshot = synchronized(lostHistory) {
                    // Re-promoted as soon as an SV returns to active status
                    activeKeys.forEach { lostHistory.remove(it) }

                    // Move newly missing SVs into history (keep strongest/latest blip per SV)
                    previousActive
                        .filter { (it.constellation to it.svid) !in activeKeys }
                        .groupBy { it.constellation to it.svid }
                        .forEach { (key, group) ->
                            val best = group.maxByOrNull { it.cn0DbHz } ?: return@forEach
                            lostHistory[key] = LostGnssSatellite(blip = best, lastSeenMs = nowMs)
                        }

                    // Cap history to 100 most recently lost SVs
                    if (lostHistory.size > 10000) {
                        val overflow = lostHistory.entries
                            .sortedBy { it.value.lastSeenMs }
                            .take(lostHistory.size - 10000)
                            .map { it.key }
                        overflow.forEach { lostHistory.remove(it) }
                    }

                    lostHistory.values.sortedByDescending { it.lastSeenMs }
                }

                val uniqueSvs = activeKeys.size
                val newAlert = maybeNotifyNewLocks(ctx, sortedBlips)

                _snapshot.value = GnssRadarSnapshot(
                    active = true,
                    permissionMissing = false,
                    lastUpdateMs = nowMs,
                    satellites = sortedBlips,
                    lostSatellites = lostSnapshot,
                    uniqueSvCount = uniqueSvs,
                    usedInFixCount = usedCount,
                    strongLockCount = strongCount,
                    constellationCounts = counts,
                    lastAlertSummary = newAlert ?: _snapshot.value.lastAlertSummary,
                    lastFix = _snapshot.value.lastFix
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

    fun gnssBandLabel(constellation: Int, freqMhz: Float?): String {
        if (freqMhz == null || freqMhz <= 0f) return "—"
        return when (constellation) {
            GnssStatus.CONSTELLATION_GPS -> when {
                freqMhz in 1570f..1582f -> "L1"
                freqMhz in 1220f..1235f -> "L2"
                freqMhz in 1170f..1185f -> "L5"
                else -> "L-band"
            }
            GnssStatus.CONSTELLATION_GALILEO -> when {
                freqMhz in 1570f..1582f -> "E1"
                freqMhz in 1170f..1215f -> "E5a/E5"
                freqMhz in 1260f..1300f -> "E6"
                else -> "E-band"
            }
            GnssStatus.CONSTELLATION_BEIDOU -> when {
                freqMhz in 1558f..1565f -> "B1I"
                freqMhz in 1570f..1580f -> "B1C"
                freqMhz in 1170f..1185f -> "B2a"
                freqMhz in 1200f..1215f -> "B2"
                freqMhz in 1260f..1278f -> "B3I"
                else -> "B-band"
            }
            GnssStatus.CONSTELLATION_GLONASS -> when {
                freqMhz in 1595f..1615f -> "G1"
                freqMhz in 1240f..1256f -> "G2"
                else -> "G-band"
            }
            GnssStatus.CONSTELLATION_QZSS -> when {
                freqMhz in 1570f..1582f -> "L1"
                freqMhz in 1170f..1185f -> "L5"
                else -> "Q-band"
            }
            GnssStatus.CONSTELLATION_IRNSS -> when {
                freqMhz in 1170f..1185f -> "L5"
                freqMhz in 1570f..1582f -> "L1"
                else -> "S/L-band"
            }
            else -> "GNSS"
        }
    }
}