package com.pixel7.sensors.domain.math

import com.pixel7.sensors.domain.model.FrequencyBand
import com.pixel7.sensors.domain.model.SpeedUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GnssAndBarometerMathTest {

    @Test
    fun `T13 standard sea level pressure yields 0 meters ISA altitude`() {
        assertEquals(0f, BarometerMath.isaAltitudeMeters(1013.25f, 1013.25f), 0.05f)
    }

    @Test
    fun `T14 898_75 hPa yields approximately 1000 meters ISA altitude`() {
        assertEquals(1000f, BarometerMath.isaAltitudeMeters(898.75f, 1013.25f), 2.0f)
    }

    @Test
    fun `solveQnhForKnownAltitude round-trips cleanly with isaAltitudeMeters`() {
        val qnh = BarometerMath.solveQnhForKnownAltitude(measuredPressureHpa = 950f, knownAltitudeMeters = 600f)
        val reconstructedAlt = BarometerMath.isaAltitudeMeters(pressureHpa = 950f, qnhHpa = qnh)
        assertEquals(600f, reconstructedAlt, 0.5f)
    }

    @Test
    fun `variometer returns positive climb rate when altitude rises`() {
        val rate = BarometerMath.computeVariometerMps(
            previousAltitudeM = 100f,
            currentAltitudeM = 102f,
            dtSeconds = 1.0f,
            previousRateMps = 0f,
            alpha = 0.5f,
        )
        assertEquals(1.0f, rate, 0.01f)
    }

    @Test
    fun `GNSS speed unit conversions match SI standards`() {
        assertEquals(36.0f, GnssMath.convertSpeed(10f, SpeedUnit.KMH), 0.01f)
        assertEquals(22.37f, GnssMath.convertSpeed(10f, SpeedUnit.MPH), 0.02f)
        assertEquals(19.44f, GnssMath.convertSpeed(10f, SpeedUnit.KNOTS), 0.02f)
        assertEquals(10.0f, GnssMath.convertSpeed(10f, SpeedUnit.MPS), 0.001f)
    }

    @Test
    fun `GNSS stationary drift clamping zeroes sub-threshold noise while passing real walking speed`() {
        val (stillSpeed, stillClamped) = GnssMath.filterStationarySpeed(0.25f, hasSpeed = true, speedAccuracyMps = 0.3f)
        assertEquals(0f, stillSpeed, 0.001f)
        assertTrue(stillClamped)

        val (noisySpeed, noisyClamped) = GnssMath.filterStationarySpeed(0.55f, hasSpeed = true, speedAccuracyMps = 1.2f)
        assertEquals(0f, noisySpeed, 0.001f)
        assertTrue(noisyClamped)

        val (walkSpeed, walkClamped) = GnssMath.filterStationarySpeed(1.45f, hasSpeed = true, speedAccuracyMps = 0.25f)
        assertEquals(1.45f, walkSpeed, 0.001f)
        assertFalse(walkClamped)
    }

    @Test
    fun `GNSS course over ground is hidden while stationary and normalized while moving`() {
        assertNull(GnssMath.filterCourseOverGround(120f, hasBearing = true, filteredSpeedMps = 0.4f))
        assertEquals(275f, GnssMath.filterCourseOverGround(275f, hasBearing = true, filteredSpeedMps = 2.5f)!!, 0.01f)
    }

    @Test
    fun `BCM47765 dual-band carrier frequencies classify L1 and L5 accurately`() {
        assertEquals(FrequencyBand.L1, GnssMath.classifyCarrierBand(1_575_420_000f)) // GPS L1 / Galileo E1
        assertEquals(FrequencyBand.L5, GnssMath.classifyCarrierBand(1_176_450_000f)) // GPS L5 / Galileo E5a / NavIC L5
        assertEquals(FrequencyBand.OTHER, GnssMath.classifyCarrierBand(null))
    }
}
