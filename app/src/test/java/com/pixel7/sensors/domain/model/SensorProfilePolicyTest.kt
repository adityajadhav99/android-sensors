package com.pixel7.sensors.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensorProfilePolicyTest {

    @Test
    fun `IMU tab powers off GNSS barometer magnetometer and wake-up proximity`() {
        val profile = SensorProfilePolicy.profileFor(
            tab = CockpitTab.IMU,
            hasRotationVector = true,
            hasCachedDeclination = false,
            powerSaveMode = false,
        )
        assertTrue(profile.rotationVector)
        assertTrue(profile.accelerometer)
        assertTrue(profile.linearAcceleration)
        assertTrue(profile.gravity)
        assertTrue(profile.gyroscope)
        assertTrue(profile.captureWaveforms)
        assertFalse(profile.gnss)
        assertFalse(profile.magnetometer)
        assertFalse(profile.barometer)
        assertFalse(profile.light)
        assertFalse(profile.proximity)
    }

    @Test
    fun `Compass tab stops GNSS once local WMM declination is cached`() {
        val beforeFix = SensorProfilePolicy.profileFor(
            tab = CockpitTab.COMPASS,
            hasRotationVector = true,
            hasCachedDeclination = false,
            powerSaveMode = false,
        )
        assertTrue(beforeFix.gnss)
        assertFalse(beforeFix.gyroscope)
        assertFalse(beforeFix.proximity)

        val afterFix = SensorProfilePolicy.profileFor(
            tab = CockpitTab.COMPASS,
            hasRotationVector = true,
            hasCachedDeclination = true,
            powerSaveMode = false,
        )
        assertFalse(afterFix.gnss)
        assertEquals(2, afterFix.activeSensorChannelCount) // RotVec + Mag only
    }

    @Test
    fun `GNSS tab powers off all IMU barometer and proximity sensors`() {
        val profile = SensorProfilePolicy.profileFor(
            tab = CockpitTab.GNSS,
            hasRotationVector = true,
            hasCachedDeclination = true,
            powerSaveMode = false,
        )
        assertTrue(profile.gnss)
        assertEquals(0, profile.activeSensorChannelCount)
        assertTrue(profile.uiEmitIntervalMs >= 150L)
    }

    @Test
    fun `wake-up proximity sensor is ONLY enabled on Sensors tab`() {
        CockpitTab.entries.forEach { tab ->
            val profile = SensorProfilePolicy.profileFor(
                tab = tab,
                hasRotationVector = true,
                hasCachedDeclination = true,
                powerSaveMode = false,
            )
            assertEquals(tab == CockpitTab.SENSORS, profile.proximity)
        }
    }

    @Test
    fun `battery saver mode doubles UI emit interval and flags powerSaveMode`() {
        val normal = SensorProfilePolicy.profileFor(CockpitTab.COCKPIT, true, true, powerSaveMode = false)
        val eco = SensorProfilePolicy.profileFor(CockpitTab.COCKPIT, true, true, powerSaveMode = true)
        assertTrue(eco.powerSaveMode)
        assertEquals(normal.uiEmitIntervalMs * 2L, eco.uiEmitIntervalMs)
    }
}
