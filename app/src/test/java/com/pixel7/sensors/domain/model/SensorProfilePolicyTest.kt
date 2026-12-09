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

    @Test
    fun `visibleTabs hides ROS tab in airgapped flavor and exposes it in robotics flavor`() {
        val airgappedTabs = CockpitTab.visibleTabs(rosEnabled = false)
        val roboticsTabs = CockpitTab.visibleTabs(rosEnabled = true)
        assertEquals(6, airgappedTabs.size)
        assertFalse(CockpitTab.ROS in airgappedTabs)
        assertTrue(CockpitTab.ANALYZE in airgappedTabs)
        assertEquals(7, roboticsTabs.size)
        assertTrue(CockpitTab.ROS in roboticsTabs)
        assertTrue(CockpitTab.ANALYZE in roboticsTabs)
    }

    @Test
    fun `Analyze tab powers off all live hardware sensors and GNSS`() {
        val profile = SensorProfilePolicy.profileFor(
            tab = CockpitTab.ANALYZE,
            hasRotationVector = true,
            hasCachedDeclination = true,
            powerSaveMode = false,
        )
        assertEquals(0, profile.activeSensorChannelCount)
        assertFalse(profile.gnss)
        assertFalse(profile.proximity)
    }

    @Test
    fun `profile merge computes exact hardware union and enforces 200Hz floor`() {
        val uiProfile = SensorSubscriptionProfile(
            barometer = true,
            uiEmitIntervalMs = 150L,
            powerSaveMode = true,
        )
        val rosProfile = com.pixel7.sensors.domain.ros.RosConfig(
            imuRateHz = 100,
            topics = com.pixel7.sensors.domain.ros.RosTopicConfig(
                imuData = true,
                imuMag = false,
                gpsFix = false,
                gpsVel = false,
                baroPressure = false,
                envIlluminance = false,
                envProximity = false,
                tf = true,
            ),
        ).toSensorSubscriptionProfile(hasRotationVector = true)

        assertFalse(rosProfile.gnss)
        assertFalse(rosProfile.proximity)
        assertTrue(rosProfile.rotationVector)
        assertTrue(rosProfile.accelerometer)
        assertTrue(rosProfile.gyroscope)
        assertTrue((rosProfile.imuSamplingPeriodUs ?: 0) >= SensorSubscriptionProfile.MIN_SAFE_SAMPLING_PERIOD_US)

        val merged = uiProfile.merge(rosProfile)
        assertTrue(merged.barometer)
        assertTrue(merged.gyroscope)
        assertTrue(merged.lowLatency)
        assertFalse(merged.gnss)
        assertFalse(merged.powerSaveMode)

        val logProfile = com.pixel7.sensors.domain.logging.LoggingConfig(
            rate = com.pixel7.sensors.domain.logging.LoggingRateHz.HZ_100,
            sensors = com.pixel7.sensors.domain.logging.LoggingSensorGroups(
                imu = false,
                gnss = true,
                orientation = false,
                magnetometer = false,
                environment = false,
            ),
        ).toSensorSubscriptionProfile(hasRotationVector = true)
        val threeWay = listOfNotNull(uiProfile, rosProfile, logProfile).reduce { acc, p -> acc.merge(p) }
        assertTrue(threeWay.barometer)
        assertTrue(threeWay.gyroscope)
        assertTrue(threeWay.gnss)
        assertEquals(10_000, threeWay.imuSamplingPeriodUs)
    }
}
