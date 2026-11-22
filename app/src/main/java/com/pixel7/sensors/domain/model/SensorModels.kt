package com.pixel7.sensors.domain.model

import kotlin.math.sqrt

data class Vec3(
    val x: Float = 0f,
    val y: Float = 0f,
    val z: Float = 0f,
) {
    val magnitude: Float
        get() = sqrt(x * x + y * y + z * z)
}

enum class DisplayRotation {
    ROTATION_0,
    ROTATION_90,
    ROTATION_180,
    ROTATION_270,
}

enum class CompassPostureMode {
    AUTO,
    FLAT,
    UPRIGHT,
}

enum class MagneticQuality {
    HIGH,
    MEDIUM,
    LOW,
    UNRELIABLE,
    INTERFERENCE,
}

enum class SpeedUnit(val label: String, val defaultMaxScale: Float) {
    KMH("km/h", 120f),
    MPH("mph", 80f),
    MPS("m/s", 35f),
    KNOTS("kn", 70f),
}

enum class FrequencyBand(val label: String) {
    L1("L1"),
    L5("L5"),
    OTHER("OTHER"),
}

enum class GnssConstellation(val shortLabel: String) {
    GPS("GPS"),
    GLONASS("GLO"),
    GALILEO("GAL"),
    BEIDOU("BDS"),
    QZSS("QZSS"),
    NAVIC("NavIC"),
    SBAS("SBAS"),
    UNKNOWN("UNK"),
}

data class EulerAngles(
    val azimuthRad: Float = 0f,
    val pitchRad: Float = 0f,
    val rollRad: Float = 0f,
)

data class OrientationSnapshot(
    val magneticHeadingDeg: Float = 0f,
    val trueHeadingDeg: Float = 0f,
    val declinationDeg: Float = 0f,
    val hasDeclination: Boolean = false,
    val rawPitchDeg: Float = 0f,
    val rawRollDeg: Float = 0f,
    val taredPitchDeg: Float = 0f,
    val taredRollDeg: Float = 0f,
    val elevationDeg: Float = 0f,
    val effectivePosture: CompassPostureMode = CompassPostureMode.FLAT,
    val headingAccuracyDeg: Float? = null,
    val isAvailable: Boolean = true,
) {
    fun activeHeadingDeg(useTrueNorth: Boolean): Float =
        if (useTrueNorth && hasDeclination) trueHeadingDeg else magneticHeadingDeg
}

data class WaveformSnapshot(
    val x: List<Float> = emptyList(),
    val y: List<Float> = emptyList(),
    val z: List<Float> = emptyList(),
)

data class GForcePoint(
    val xG: Float,
    val yG: Float,
)

data class ImuSnapshot(
    val accelTotal: Vec3 = Vec3(),
    val accelLinear: Vec3 = Vec3(),
    val gravity: Vec3 = Vec3(),
    val totalGLoad: Float = 0f,
    val gyroRadPerSec: Vec3 = Vec3(),
    val gyroDegPerSec: Vec3 = Vec3(),
    val accelWaveform: WaveformSnapshot = WaveformSnapshot(),
    val gyroWaveform: WaveformSnapshot = WaveformSnapshot(),
    val gForceTrail: List<GForcePoint> = emptyList(),
    val peakGLoad: Float = 0f,
    val hasAccel: Boolean = true,
    val hasLinearAccel: Boolean = true,
    val hasGyro: Boolean = true,
)

data class MagnetometerSnapshot(
    val fieldMicroTesla: Vec3 = Vec3(),
    val magnitudeMicroTesla: Float = 0f,
    val dipAngleDeg: Float? = null,
    val quality: MagneticQuality = MagneticQuality.UNRELIABLE,
    val needsCalibration: Boolean = false,
    val isAvailable: Boolean = true,
)

data class SatelliteInfo(
    val constellation: GnssConstellation,
    val svid: Int,
    val azimuthDeg: Float,
    val elevationDeg: Float,
    val cn0DbHz: Float,
    val usedInFix: Boolean,
    val frequencyBand: FrequencyBand,
    val carrierFrequencyMhz: Float? = null,
)

data class GnssSnapshot(
    val hasFinePermission: Boolean = false,
    val hasCoarsePermission: Boolean = false,
    val isProviderEnabled: Boolean = false,
    val hasFix: Boolean = false,
    val rawSpeedMps: Float = 0f,
    val filteredSpeedMps: Float = 0f,
    val speedAccuracyMps: Float? = null,
    val isStationaryClamped: Boolean = true,
    val peakSpeedMps: Float = 0f,
    val courseOverGroundDeg: Float? = null,
    val altitudeWgs84M: Double? = null,
    val verticalAccuracyM: Float? = null,
    val horizontalAccuracyM: Float? = null,
    val latitudeDeg: Double? = null,
    val longitudeDeg: Double? = null,
    val satellites: List<SatelliteInfo> = emptyList(),
    val usedSatelliteCount: Int = 0,
    val hasL5Lock: Boolean = false,
    val declinationDeg: Float? = null,
)

data class EnvironmentSnapshot(
    val pressureHpa: Float? = null,
    val baroAltitudeM: Float? = null,
    val variometerMps: Float = 0f,
    val qnhHpa: Float = 1013.25f,
    val lightLux: Float? = null,
    val proximityCm: Float? = null,
    val proximityMaxRangeCm: Float? = null,
    val isProximityNear: Boolean = false,
    val hasBarometer: Boolean = true,
    val hasLight: Boolean = true,
    val hasProximity: Boolean = true,
)

data class HardwareSensorInfo(
    val name: String,
    val vendor: String,
    val type: Int,
    val typeName: String,
    val powerMa: Float,
    val resolution: Float,
    val maxRange: Float,
    val minDelayUs: Int,
    val maxHz: Float?,
    val isWakeUp: Boolean,
)

data class SensorHardwareNames(
    val accelerometer: String = "Accelerometer",
    val gyroscope: String = "Gyroscope",
    val magnetometer: String = "Magnetometer",
    val barometer: String = "Barometer",
    val ambientLight: String = "Ambient Light",
    val proximity: String = "Proximity",
)

data class UserPreferences(
    val speedUnit: SpeedUnit = SpeedUnit.KMH,
    val useTrueNorth: Boolean = true,
    val postureMode: CompassPostureMode = CompassPostureMode.AUTO,
    val showLinearAccel: Boolean = false,
    val gyroInDegrees: Boolean = true,
    val qnhHpa: Float = 1013.25f,
    val keepScreenOn: Boolean = false,
    val maskCoordinates: Boolean = true,
)
