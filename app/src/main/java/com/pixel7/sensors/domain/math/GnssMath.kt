package com.pixel7.sensors.domain.math

import com.pixel7.sensors.domain.model.FrequencyBand
import com.pixel7.sensors.domain.model.SpeedUnit

/**
 * Pure-Kotlin GNSS speed filtering, unit conversion, course-over-ground gating,
 * and Pixel 7 Broadcom BCM47765 dual-band L1/L5 carrier classification.
 */
object GnssMath {

    const val MPS_TO_KMH: Double = 3.6
    const val MPS_TO_MPH: Double = 2.2369362920544
    const val MPS_TO_KNOTS: Double = 1.9438444924406

    private const val STATIONARY_FLOOR_MPS: Float = 0.35f
    private const val MIN_COG_SPEED_MPS: Float = 1.0f

    /**
     * Filters out stationary GNSS multipath drift while preserving legitimate walking/driving Doppler speed.
     * Returns Pair(filteredSpeedMps, wasStationaryClamped).
     */
    fun filterStationarySpeed(
        rawSpeedMps: Float,
        hasSpeed: Boolean,
        speedAccuracyMps: Float?,
    ): Pair<Float, Boolean> {
        if (!hasSpeed || rawSpeedMps.isNaN() || rawSpeedMps < STATIONARY_FLOOR_MPS) {
            return 0f to true
        }
        if (speedAccuracyMps != null &&
            !speedAccuracyMps.isNaN() &&
            rawSpeedMps < speedAccuracyMps * 0.8f &&
            rawSpeedMps < 1.0f
        ) {
            return 0f to true
        }
        return rawSpeedMps to false
    }

    fun convertSpeed(speedMps: Float, unit: SpeedUnit): Float = when (unit) {
        SpeedUnit.KMH -> (speedMps * MPS_TO_KMH).toFloat()
        SpeedUnit.MPH -> (speedMps * MPS_TO_MPH).toFloat()
        SpeedUnit.MPS -> speedMps
        SpeedUnit.KNOTS -> (speedMps * MPS_TO_KNOTS).toFloat()
    }

    /**
     * Course-over-ground bearing is only physically meaningful while moving.
     */
    fun filterCourseOverGround(
        bearingDeg: Float,
        hasBearing: Boolean,
        filteredSpeedMps: Float,
    ): Float? {
        if (!hasBearing || bearingDeg.isNaN() || filteredSpeedMps < MIN_COG_SPEED_MPS) {
            return null
        }
        return OrientationMath.normalizeDegrees360(bearingDeg)
    }

    /**
     * Classifies GNSS carrier frequency (Hz) into L1/E1/B1 (~1559-1610 MHz)
     * vs. L5/E5a/B2a (~1164-1215 MHz) for Pixel 7 dual-frequency diagnostics.
     */
    fun classifyCarrierBand(carrierFrequencyHz: Float?): FrequencyBand {
        if (carrierFrequencyHz == null || carrierFrequencyHz <= 0f) return FrequencyBand.OTHER
        val mhz = carrierFrequencyHz / 1_000_000f
        return when {
            mhz in 1559f..1610f -> FrequencyBand.L1
            mhz in 1164f..1215f -> FrequencyBand.L5
            else -> FrequencyBand.OTHER
        }
    }
}
