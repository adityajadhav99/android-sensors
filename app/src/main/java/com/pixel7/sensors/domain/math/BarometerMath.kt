package com.pixel7.sensors.domain.math

import kotlin.math.pow

/**
 * Pure-Kotlin ISA barometric altimeter, QNH sea-level pressure calibration, and variometer math
 * for Pixel 7's TDK InvenSense ICP10101 barometer.
 */
object BarometerMath {

    const val STANDARD_SEA_LEVEL_HPA: Float = 1013.25f
    private const val BARO_EXPONENT: Double = 1.0 / 5.255
    private const val BARO_SCALE_METERS: Double = 44330.0

    /**
     * Exact AOSP SensorManager.getAltitude(p0, p) ISA formula:
     *   h = 44330 * (1 - (p / p0)^(1 / 5.255))
     */
    fun isaAltitudeMeters(
        pressureHpa: Float,
        qnhHpa: Float = STANDARD_SEA_LEVEL_HPA,
    ): Float {
        if (pressureHpa <= 0f || qnhHpa <= 0f) return 0f
        val ratio = pressureHpa.toDouble() / qnhHpa.toDouble()
        return (BARO_SCALE_METERS * (1.0 - ratio.pow(BARO_EXPONENT))).toFloat()
    }

    /**
     * Solves for local QNH sea-level reference pressure given a measured ambient pressure
     * and a known altitude (e.g., from GNSS or local elevation sign).
     */
    fun solveQnhForKnownAltitude(
        measuredPressureHpa: Float,
        knownAltitudeMeters: Float,
    ): Float {
        if (measuredPressureHpa <= 0f) return STANDARD_SEA_LEVEL_HPA
        val base = (1.0 - knownAltitudeMeters.toDouble() / BARO_SCALE_METERS).coerceAtLeast(0.05)
        return (measuredPressureHpa.toDouble() / base.pow(5.255)).toFloat().coerceIn(850f, 1100f)
    }

    /**
     * Exponentially smoothed vertical climb/sink rate (variometer) in m/s.
     */
    fun computeVariometerMps(
        previousAltitudeM: Float,
        currentAltitudeM: Float,
        dtSeconds: Float,
        previousRateMps: Float,
        alpha: Float = 0.2f,
    ): Float {
        if (dtSeconds <= 0.02f) return previousRateMps
        val rawRate = ((currentAltitudeM - previousAltitudeM) / dtSeconds).coerceIn(-50f, 50f)
        return AngleFilter.smoothScalar(previousRateMps, rawRate, alpha)
    }
}
