package com.pixel7.sensors.domain.math

import com.pixel7.sensors.domain.model.MagneticQuality
import com.pixel7.sensors.domain.model.Vec3
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Pure-Kotlin magnetometer quality, True North declination, and magnetic inclination helpers.
 */
object MagneticMath {

    /** Earth's normal ambient surface geomagnetic field spans ~25-65 uT; flag anomalies outside 20-75 uT. */
    const val MIN_EARTH_FIELD_UT: Float = 20f
    const val MAX_EARTH_FIELD_UT: Float = 75f

    // Mirrors SensorManager.SENSOR_STATUS_* integer constants without importing android.*
    const val STATUS_UNRELIABLE: Int = 0
    const val STATUS_ACCURACY_LOW: Int = 1
    const val STATUS_ACCURACY_MEDIUM: Int = 2
    const val STATUS_ACCURACY_HIGH: Int = 3

    /**
     * Converts Magnetic North heading to True North heading using GeomagneticField.declination.
     * Positive declination means Magnetic North is East of True North.
     */
    fun toTrueNorth(magneticHeadingDeg: Float, declinationDeg: Float): Float =
        OrientationMath.normalizeDegrees360(magneticHeadingDeg + declinationDeg)

    /**
     * Evaluates Pixel 7 MMC56X3X magnetometer reliability by combining Android accuracy status
     * with physical field magnitude |B| against Earth's expected 20-75 uT envelope.
     */
    fun evaluateQuality(fieldMicroTesla: Vec3, sensorAccuracyStatus: Int): MagneticQuality {
        val mag = fieldMicroTesla.magnitude
        if (mag < MIN_EARTH_FIELD_UT || mag > MAX_EARTH_FIELD_UT) {
            return MagneticQuality.INTERFERENCE
        }
        return when (sensorAccuracyStatus) {
            STATUS_ACCURACY_HIGH -> MagneticQuality.HIGH
            STATUS_ACCURACY_MEDIUM -> MagneticQuality.MEDIUM
            STATUS_ACCURACY_LOW -> MagneticQuality.LOW
            else -> MagneticQuality.UNRELIABLE
        }
    }

    fun needsCalibration(quality: MagneticQuality): Boolean =
        quality == MagneticQuality.INTERFERENCE ||
            quality == MagneticQuality.LOW ||
            quality == MagneticQuality.UNRELIABLE

    /**
     * Computes magnetic dip (inclination) angle in degrees from a world-frame ENU magnetic vector.
     * Positive dip indicates downward-pointing field lines (Northern Hemisphere).
     */
    fun computeDipAngleDeg(fieldWorldEnu: Vec3): Float {
        val horizontal = sqrt(fieldWorldEnu.x * fieldWorldEnu.x + fieldWorldEnu.y * fieldWorldEnu.y)
        return (atan2((-fieldWorldEnu.z).toDouble(), horizontal.toDouble()) * (180.0 / PI)).toFloat()
    }
}
