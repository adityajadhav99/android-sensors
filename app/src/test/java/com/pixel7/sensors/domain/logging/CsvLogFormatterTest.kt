package com.pixel7.sensors.domain.logging

import com.pixel7.sensors.domain.model.SensorSubscriptionProfile
import com.pixel7.sensors.domain.model.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class CsvLogFormatterTest {

    @Test
    fun `header has exact 47 columns and matches full row cell count`() {
        val headerCols = CsvLogFormatter.HEADER_LINE.split(",")
        assertEquals(47, headerCols.size)
        assertEquals(47, CsvLogFormatter.COLUMNS.size)
        assertEquals("timestamp_iso_utc", headerCols.first())
        assertEquals("proximity_cm", headerCols.last())

        val fullSample = CsvRowSample(
            epochNs = 1_765_263_912_340_000_000L,
            elapsedRealtimeNs = 98_765_432_100L,
            relTimeSec = 1.250000,
            accelTotal = Vec3(0.12f, -0.34f, 9.81f),
            accelLinear = Vec3(0.05f, 0.02f, -0.01f),
            gravity = Vec3(0.07f, -0.36f, 9.82f),
            gyroRadPerSec = Vec3(0.001f, -0.002f, 0.003f),
            quatX = 0.01f,
            quatY = -0.02f,
            quatZ = 0.707f,
            quatW = 0.707f,
            headingMagDeg = 180.50f,
            headingTrueDeg = 182.00f,
            pitchDeg = -1.25f,
            rollDeg = 0.50f,
            magMicroTesla = Vec3(21.5f, -14.2f, -38.1f),
            magNormMicroTesla = 46.02f,
            magAccuracy = 3,
            gnssEnabled = true,
            gnssUpdated = true,
            gnssElapsedNs = 98_700_000_000L,
            latDeg = 37.42199833,
            lonDeg = -122.08400000,
            altWgs84M = 32.500,
            speedRawMps = 5.1234f,
            speedFilteredMps = 5.1200f,
            speedAccMps = 0.2500f,
            bearingDeg = 89.40f,
            horizAccM = 3.200f,
            vertAccM = 4.500f,
            satsUsed = 18,
            hasL5 = true,
            pressureHpa = 1012.345f,
            baroAltM = 7.654f,
            variometerMps = 0.125f,
            lightLux = 345.67f,
            proximityCm = 5.00f,
        )

        val row = CsvLogFormatter.formatRow(fullSample)
        val cells = row.split(",")
        assertEquals(47, cells.size)

        val colMap = CsvLogFormatter.COLUMNS.zip(cells).toMap()
        assertEquals("1765263912340", colMap["epoch_ms"])
        assertEquals("98765432100", colMap["elapsed_ns"])
        assertEquals("1.250000", colMap["rel_time_s"])
        assertEquals("9.810000", colMap["accel_z_mps2"])
        assertEquals("1", colMap["gnss_updated"])
        assertEquals("37.42199833", colMap["gps_lat_deg"])
        assertEquals("-122.08400000", colMap["gps_lon_deg"])
        assertEquals("18", colMap["gps_sats_used"])
        assertEquals("1", colMap["gps_has_l5"])
        assertEquals("1012.345", colMap["pressure_hpa"])
    }

    @Test
    fun `absent GNSS fix and disabled sensors emit empty cells rather than 0_0`() {
        val sparse = CsvRowSample(
            epochNs = 1_700_000_000_000_000_000L,
            elapsedRealtimeNs = 1_000_000L,
            relTimeSec = 0.0,
            gnssEnabled = true,
            gnssUpdated = false,
        )
        val cells = CsvLogFormatter.formatRow(sparse).split(",")
        assertEquals(47, cells.size)
        val colMap = CsvLogFormatter.COLUMNS.zip(cells).toMap()

        assertEquals("0", colMap["gnss_updated"])
        assertEquals("", colMap["gps_lat_deg"])
        assertEquals("", colMap["gps_lon_deg"])
        assertEquals("", colMap["gps_alt_wgs84_m"])
        assertEquals("", colMap["gps_speed_raw_mps"])
        assertEquals("", colMap["gps_bearing_deg"])
        assertEquals("", colMap["accel_x_mps2"])
        assertEquals("", colMap["pressure_hpa"])

        val gnssDisabled = sparse.copy(gnssEnabled = false, gnssUpdated = true)
        val disabledCells = CsvLogFormatter.formatRow(gnssDisabled).split(",")
        val disabledMap = CsvLogFormatter.COLUMNS.zip(disabledCells).toMap()
        assertEquals("", disabledMap["gnss_updated"])
    }

    @Test
    fun `non-finite values sanitize cleanly to empty cells and decimals ignore non-US locale`() {
        val originalLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            val sample = CsvRowSample(
                epochNs = 1_700_000_000_000_000_000L,
                elapsedRealtimeNs = 5_000_000L,
                relTimeSec = 0.5,
                accelTotal = Vec3(Float.NaN, Float.POSITIVE_INFINITY, 9.81f),
                latDeg = Double.NaN,
                pressureHpa = Float.NEGATIVE_INFINITY,
                lightLux = 123.45f,
            )
            val row = CsvLogFormatter.formatRow(sample)
            val cells = row.split(",")
            assertEquals(47, cells.size)
            val colMap = CsvLogFormatter.COLUMNS.zip(cells).toMap()

            assertEquals("0.500000", colMap["rel_time_s"])
            assertEquals("", colMap["accel_x_mps2"])
            assertEquals("", colMap["accel_y_mps2"])
            assertEquals("9.810000", colMap["accel_z_mps2"])
            assertEquals("", colMap["gps_lat_deg"])
            assertEquals("", colMap["pressure_hpa"])
            assertEquals("123.45", colMap["light_lux"])
            assertTrue(colMap["timestamp_iso_utc"]!!.endsWith(".000Z"))
        } finally {
            Locale.setDefault(originalLocale)
        }
    }

    @Test
    fun `LoggingConfig maps sensor groups and rate cleanly while honoring 200Hz cap`() {
        val imuOnly = LoggingConfig(
            rate = LoggingRateHz.HZ_100,
            sensors = LoggingSensorGroups(
                imu = true,
                gnss = false,
                orientation = false,
                magnetometer = false,
                environment = false,
            ),
        ).toSensorSubscriptionProfile(hasRotationVector = true)

        assertTrue(imuOnly.accelerometer)
        assertTrue(imuOnly.linearAcceleration)
        assertTrue(imuOnly.gravity)
        assertTrue(imuOnly.gyroscope)
        assertFalse(imuOnly.rotationVector)
        assertFalse(imuOnly.magnetometer)
        assertFalse(imuOnly.gnss)
        assertFalse(imuOnly.barometer)
        assertFalse(imuOnly.proximity)
        assertEquals(10_000, imuOnly.imuSamplingPeriodUs)
        assertTrue(imuOnly.lowLatency)

        val orientationFallback = LoggingConfig(
            rate = LoggingRateHz.HZ_1,
            sensors = LoggingSensorGroups(
                imu = false,
                gnss = true,
                orientation = true,
                magnetometer = false,
                environment = false,
            ),
        ).toSensorSubscriptionProfile(hasRotationVector = false)

        assertFalse(orientationFallback.rotationVector)
        assertTrue(orientationFallback.accelerometer)
        assertTrue(orientationFallback.magnetometer)
        assertFalse(orientationFallback.gyroscope)
        assertTrue(orientationFallback.gnss)
        assertTrue((orientationFallback.imuSamplingPeriodUs ?: 0) >= SensorSubscriptionProfile.MIN_SAFE_SAMPLING_PERIOD_US)
        assertEquals(20_000, orientationFallback.imuSamplingPeriodUs)
    }

    @Test
    fun `filename duration and byte size formatting helpers`() {
        assertEquals(
            "pixel7_log_20261209_070503.csv",
            CsvLogFormatter.buildFileName(2026, 12, 9, 7, 5, 3),
        )
        assertEquals("00:00", CsvLogFormatter.formatDurationMmSs(0L))
        assertEquals("02:05", CsvLogFormatter.formatDurationMmSs(125_400L))
        assertEquals("1:01:05", CsvLogFormatter.formatDurationMmSs(3_665_000L))
        assertEquals("512 B", CsvLogFormatter.formatByteSize(512L))
        assertEquals("2.0 KB", CsvLogFormatter.formatByteSize(2048L))
        assertEquals("1.50 MB", CsvLogFormatter.formatByteSize((1.5 * 1024 * 1024).toLong()))
    }
}
