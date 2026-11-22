package com.pixel7.sensors.domain.math

import com.pixel7.sensors.domain.model.MagneticQuality
import com.pixel7.sensors.domain.model.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilterAndMagneticMathTest {

    private val tol = 0.01f

    @Test
    fun `T9 circular smoothing crosses 358 to 2 deg via North 0 deg not South 180`() {
        val smoothed = AngleFilter.smoothHeadingDeg(previousDeg = 358f, targetDeg = 2f, alpha = 0.5f)
        assertEquals(0f, smoothed, tol)
    }

    @Test
    fun `T10 circular smoothing crosses 2 to 358 deg via North 0 deg not South 180`() {
        val smoothed = AngleFilter.smoothHeadingDeg(previousDeg = 2f, targetDeg = 358f, alpha = 0.5f)
        assertEquals(0f, smoothed, tol)
    }

    @Test
    fun `T11 positive East declination wraps True North cleanly across 360`() {
        assertEquals(5f, MagneticMath.toTrueNorth(magneticHeadingDeg = 355f, declinationDeg = 10f), tol)
    }

    @Test
    fun `T12 negative West declination wraps True North cleanly below 0`() {
        assertEquals(355f, MagneticMath.toTrueNorth(magneticHeadingDeg = 5f, declinationDeg = -10f), tol)
    }

    @Test
    fun `magnetometer flags ferromagnetic interference outside 20 to 75 uT`() {
        val normal = MagneticMath.evaluateQuality(Vec3(0f, 25f, -40f), MagneticMath.STATUS_ACCURACY_HIGH)
        assertEquals(MagneticQuality.HIGH, normal)
        assertFalse(MagneticMath.needsCalibration(normal))

        val strongMagnet = MagneticMath.evaluateQuality(Vec3(80f, 40f, -20f), MagneticMath.STATUS_ACCURACY_HIGH)
        assertEquals(MagneticQuality.INTERFERENCE, strongMagnet)
        assertTrue(MagneticMath.needsCalibration(strongMagnet))

        val shieldedWeak = MagneticMath.evaluateQuality(Vec3(3f, 4f, 5f), MagneticMath.STATUS_ACCURACY_HIGH)
        assertEquals(MagneticQuality.INTERFERENCE, shieldedWeak)
        assertTrue(MagneticMath.needsCalibration(shieldedWeak))
    }

    @Test
    fun `magnetic dip angle is positive in Northern Hemisphere when field points down`() {
        // Horizontal North = 25 uT, vertical Z = -25 uT => +45 deg downward dip
        val dip = MagneticMath.computeDipAngleDeg(Vec3(0f, 25f, -25f))
        assertEquals(45f, dip, 0.1f)
    }

    @Test
    fun `ring buffer overwrites oldest samples in chronological order`() {
        val buf = FloatRingBuffer(capacity = 3)
        buf.push(1f)
        buf.push(2f)
        buf.push(3f)
        buf.push(4f)
        buf.push(5f)
        assertEquals(listOf(3f, 4f, 5f), buf.toOrderedList())
    }
}
