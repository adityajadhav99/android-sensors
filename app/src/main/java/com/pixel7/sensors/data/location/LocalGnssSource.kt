package com.pixel7.sensors.data.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.GeomagneticField
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import androidx.core.content.ContextCompat
import com.pixel7.sensors.domain.math.GnssMath
import com.pixel7.sensors.domain.model.FrequencyBand
import com.pixel7.sensors.domain.model.GnssConstellation
import com.pixel7.sensors.domain.model.SatelliteInfo
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.util.concurrent.Executors

sealed interface RawGnssEvent {
    data class ProviderStatus(val gpsEnabled: Boolean) : RawGnssEvent
    data class FixUpdate(
        val rawSpeedMps: Float,
        val hasSpeed: Boolean,
        val speedAccuracyMps: Float?,
        val bearingDeg: Float,
        val hasBearing: Boolean,
        val altitudeWgs84M: Double?,
        val verticalAccuracyM: Float?,
        val horizontalAccuracyM: Float?,
        val latitudeDeg: Double,
        val longitudeDeg: Double,
        val declinationDeg: Float?,
    ) : RawGnssEvent

    data class SatellitesUpdate(
        val satellites: List<SatelliteInfo>,
        val usedCount: Int,
        val hasL5Lock: Boolean,
    ) : RawGnssEvent
}

/**
 * Strictly local, pure AOSP GNSS adapter for Google Pixel 7's Broadcom BCM47765
 * dual-frequency (L1 + L5) receiver. Zero Google Play Services or network providers.
 */
class LocalGnssSource(context: Context) {

    private val appContext = context.applicationContext
    private val locationManager: LocationManager =
        appContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    fun hasFinePermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    fun hasCoarsePermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    fun isGpsProviderEnabled(): Boolean =
        runCatching { locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)

    fun observeGnss(): Flow<RawGnssEvent> = callbackFlow {
        val gpsEnabled = isGpsProviderEnabled()
        trySend(RawGnssEvent.ProviderStatus(gpsEnabled))

        if (!hasFinePermission()) {
            awaitClose {}
            return@callbackFlow
        }

        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "Pixel7GnssThread").apply { isDaemon = true }
        }

        var lastDeclinationLocation: Location? = null
        var cachedDeclinationDeg: Float? = null

        val locationListener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                val prev = lastDeclinationLocation
                if (prev == null || prev.distanceTo(location) > DECLINATION_RECOMPUTE_METERS) {
                    val field = GeomagneticField(
                        location.latitude.toFloat(),
                        location.longitude.toFloat(),
                        if (location.hasAltitude()) location.altitude.toFloat() else 0f,
                        System.currentTimeMillis(),
                    )
                    cachedDeclinationDeg = field.declination
                    lastDeclinationLocation = Location(location)
                }

                trySend(
                    RawGnssEvent.FixUpdate(
                        rawSpeedMps = if (location.hasSpeed()) location.speed else 0f,
                        hasSpeed = location.hasSpeed(),
                        speedAccuracyMps = if (location.hasSpeedAccuracy()) {
                            location.speedAccuracyMetersPerSecond
                        } else {
                            null
                        },
                        bearingDeg = if (location.hasBearing()) location.bearing else 0f,
                        hasBearing = location.hasBearing(),
                        altitudeWgs84M = if (location.hasAltitude()) location.altitude else null,
                        verticalAccuracyM = if (location.hasVerticalAccuracy()) {
                            location.verticalAccuracyMeters
                        } else {
                            null
                        },
                        horizontalAccuracyM = if (location.hasAccuracy()) location.accuracy else null,
                        latitudeDeg = location.latitude,
                        longitudeDeg = location.longitude,
                        declinationDeg = cachedDeclinationDeg,
                    ),
                )
            }

            override fun onProviderEnabled(provider: String) {
                if (provider == LocationManager.GPS_PROVIDER) {
                    trySend(RawGnssEvent.ProviderStatus(true))
                }
            }

            override fun onProviderDisabled(provider: String) {
                if (provider == LocationManager.GPS_PROVIDER) {
                    trySend(RawGnssEvent.ProviderStatus(false))
                }
            }
        }

        val gnssStatusCallback = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatus) {
                val count = status.satelliteCount
                val list = ArrayList<SatelliteInfo>(count)
                var used = 0
                var hasL5 = false
                for (i in 0 until count) {
                    val usedInFix = status.usedInFix(i)
                    if (usedInFix) used++
                    val carrierHz = if (status.hasCarrierFrequencyHz(i)) {
                        status.getCarrierFrequencyHz(i)
                    } else {
                        null
                    }
                    val band = GnssMath.classifyCarrierBand(carrierHz)
                    if (band == FrequencyBand.L5 && status.getCn0DbHz(i) > 0f) {
                        hasL5 = true
                    }
                    list.add(
                        SatelliteInfo(
                            constellation = mapConstellation(status.getConstellationType(i)),
                            svid = status.getSvid(i),
                            azimuthDeg = status.getAzimuthDegrees(i),
                            elevationDeg = status.getElevationDegrees(i),
                            cn0DbHz = status.getCn0DbHz(i),
                            usedInFix = usedInFix,
                            frequencyBand = band,
                            carrierFrequencyMhz = carrierHz?.div(1_000_000f),
                        ),
                    )
                }
                trySend(
                    RawGnssEvent.SatellitesUpdate(
                        satellites = list,
                        usedCount = used,
                        hasL5Lock = hasL5,
                    ),
                )
            }
        }

        val request = LocationRequest.Builder(GPS_INTERVAL_MS)
            .setMinUpdateIntervalMillis(GPS_MIN_INTERVAL_MS)
            .setMinUpdateDistanceMeters(0f)
            .setQuality(LocationRequest.QUALITY_HIGH_ACCURACY)
            .build()

        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            runCatching {
                locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    request,
                    executor,
                    locationListener,
                )
                locationManager.registerGnssStatusCallback(executor, gnssStatusCallback)
            }
        }

        awaitClose {
            runCatching { locationManager.removeUpdates(locationListener) }
            runCatching { locationManager.unregisterGnssStatusCallback(gnssStatusCallback) }
            executor.shutdownNow()
        }
    }

    private fun mapConstellation(type: Int): GnssConstellation = when (type) {
        GnssStatus.CONSTELLATION_GPS -> GnssConstellation.GPS
        GnssStatus.CONSTELLATION_GLONASS -> GnssConstellation.GLONASS
        GnssStatus.CONSTELLATION_GALILEO -> GnssConstellation.GALILEO
        GnssStatus.CONSTELLATION_BEIDOU -> GnssConstellation.BEIDOU
        GnssStatus.CONSTELLATION_QZSS -> GnssConstellation.QZSS
        GnssStatus.CONSTELLATION_IRNSS -> GnssConstellation.NAVIC
        GnssStatus.CONSTELLATION_SBAS -> GnssConstellation.SBAS
        else -> GnssConstellation.UNKNOWN
    }

    companion object {
        private const val GPS_INTERVAL_MS = 1000L
        private const val GPS_MIN_INTERVAL_MS = 500L
        private const val DECLINATION_RECOMPUTE_METERS = 5_000f
    }
}
