package com.pixel7.sensors.domain.analysis

import com.pixel7.sensors.domain.logging.CsvLogFormatter
import com.pixel7.sensors.domain.logging.CsvRowSample
import com.pixel7.sensors.domain.logging.LogFileFormat
import com.pixel7.sensors.domain.logging.XlsxWorkbookWriter
import com.pixel7.sensors.domain.model.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class LogAnalysisEngineTest {

    @Test
    fun `XLSX writer and parser round-trip preserves all columns sparse GPS and large ns timestamps`() {
        val originalLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            val baos = ByteArrayOutputStream()
            val samples = listOf(
                CsvRowSample(
                    epochNs = 1_765_263_912_340_000_000L,
                    elapsedRealtimeNs = 9_500_000_000_000_123L,
                    relTimeSec = 0.0,
                    accelTotal = Vec3(0.10f, -0.20f, 9.81f),
                    accelLinear = Vec3(0.02f, 0.01f, 0.00f),
                    gravity = Vec3(0.08f, -0.21f, 9.81f),
                    gyroRadPerSec = Vec3(0.01f, -0.02f, 0.50f),
                    quatX = 0.0f,
                    quatY = 0.0f,
                    quatZ = 0.7071f,
                    quatW = 0.7071f,
                    headingMagDeg = 90.0f,
                    headingTrueDeg = 93.5f,
                    pitchDeg = -1.5f,
                    rollDeg = 0.8f,
                    magMicroTesla = Vec3(22.5f, -12.0f, -38.0f),
                    magNormMicroTesla = 45.76f,
                    magAccuracy = 3,
                    gnssEnabled = true,
                    gnssUpdated = false,
                    pressureHpa = 1013.25f,
                    baroAltM = 0.0f,
                    variometerMps = 0.0f,
                    lightLux = 250.0f,
                    proximityCm = 5.0f,
                ),
                CsvRowSample(
                    epochNs = 1_765_263_913_340_000_000L,
                    elapsedRealtimeNs = 9_500_001_000_000_456L,
                    relTimeSec = 1.0,
                    accelTotal = Vec3(0.20f, 1.50f, 9.81f),
                    accelLinear = Vec3(0.15f, 1.40f, 0.0f),
                    gravity = Vec3(0.05f, 0.10f, 9.81f),
                    gyroRadPerSec = Vec3(0.10f, 0.0f, 1.20f),
                    headingMagDeg = 95.0f,
                    headingTrueDeg = 98.5f,
                    pitchDeg = -2.0f,
                    rollDeg = 1.0f,
                    magMicroTesla = Vec3(85.0f, 0.0f, 0.0f), // triggers interference
                    magNormMicroTesla = 85.0f,
                    magAccuracy = 1,
                    gnssEnabled = true,
                    gnssUpdated = true,
                    gnssElapsedNs = 9_500_001_000_000_000L,
                    latDeg = 37.42199833,
                    lonDeg = -122.08400000,
                    altWgs84M = 32.5,
                    speedRawMps = 6.25f,
                    speedFilteredMps = 6.20f,
                    speedAccMps = 0.25f,
                    bearingDeg = 88.0f,
                    horizAccM = 3.2f,
                    vertAccM = 4.5f,
                    satsUsed = 18,
                    hasL5 = true,
                    pressureHpa = 1012.90f,
                    baroAltM = 2.9f,
                    variometerMps = 1.8f,
                    lightLux = 300.0f,
                    proximityCm = 5.0f,
                ),
                CsvRowSample(
                    epochNs = 1_765_263_914_340_000_000L,
                    elapsedRealtimeNs = 9_500_002_000_000_789L,
                    relTimeSec = 2.0,
                    accelTotal = Vec3(Float.NaN, 0.0f, 9.81f),
                    gnssEnabled = true,
                    gnssUpdated = true,
                    latDeg = 37.42290000,
                    lonDeg = -122.08400000,
                    altWgs84M = 35.0,
                    speedFilteredMps = 8.0f,
                    horizAccM = 2.8f,
                    satsUsed = 19,
                    hasL5 = false,
                ),
            )

            XlsxWorkbookWriter(baos).use { writer ->
                samples.forEach { writer.writeRow(it) }
            }
            val bytes = baos.toByteArray()

            val parsed = TelemetryLogParser.parse("pixel7_log_20261209_120000.xlsx") {
                bytes.inputStream()
            }

            assertEquals(LogFileFormat.XLSX, parsed.sourceFormat)
            assertEquals(3, parsed.rowCount)
            assertFalse(parsed.wasTruncated)
            assertEquals(0.0, parsed.relTimeSec[0], 1e-6)
            assertEquals(2.0, parsed.relTimeSec[2], 1e-6)

            // Row 0 had no GPS fix -> NaN, never 0.0
            assertTrue(parsed.gpsLatDeg[0].isNaN())
            assertTrue(parsed.gpsLonDeg[0].isNaN())
            assertFalse(parsed.gnssUpdated[0])

            // Row 1 & 2 GPS coords preserved accurately
            assertTrue(parsed.gnssUpdated[1])
            assertEquals(37.42199833, parsed.gpsLatDeg[1], 1e-7)
            assertEquals(-122.08400000, parsed.gpsLonDeg[1], 1e-7)
            assertEquals(6.20f, parsed.gpsSpeedFilteredMps[1], 1e-3f)
            assertTrue(parsed.gpsHasL5[1])
            assertFalse(parsed.gpsHasL5[2])

            // NaN sanitized cleanly
            assertTrue(parsed.accelX[2].isNaN())
            assertEquals(9.81f, parsed.accelZ[2], 1e-3f)

            val report = LogAnalyticsEngine.analyze(parsed)
            assertEquals(2, report.gpsTrack.size)
            assertEquals(8.0f, report.summary.maxSpeedMps, 1e-3f)
            assertEquals(50f, report.summary.l5LockPct, 1e-2f)
            assertTrue(report.summary.totalDistanceM > 90.0 && report.summary.totalDistanceM < 110.0)
            assertEquals(0, report.summary.gapCount) // Uniform 1 Hz cadence should not trigger false gap warning
            assertTrue(report.events.any { it.title == "Magnetic Anomaly" })
        } finally {
            Locale.setDefault(originalLocale)
        }
    }

    @Test
    fun `parses Excel-style XLSX when sharedStrings follows sheet1 and uses sparse column letters`() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zip ->
            zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
            zip.write(
                """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <sheetData>
                    <row r="1">
                      <c r="A1" t="s"><v>0</v></c>
                      <c r="B1" t="s"><v>1</v></c>
                      <c r="C1" t="s"><v>2</v></c>
                      <c r="D1" t="s"><v>3</v></c>
                      <c r="AF1" t="s"><v>4</v></c>
                      <c r="AG1" t="s"><v>5</v></c>
                    </row>
                    <row r="2">
                      <c r="A2"><v>0.0</v></c>
                      <c r="B2"><v>0.5</v></c>
                      <c r="C2"><v>0.0</v></c>
                      <c r="D2"><v>9.80665</v></c>
                      <c r="AF2"><v>19.0760</v></c>
                      <c r="AG2"><v>72.8777</v></c>
                    </row>
                    <row r="3">
                      <c r="A3"><v>1.0</v></c>
                      <c r="B3"><v>1.5</v></c>
                      <c r="D3"><v>19.6133</v></c>
                    </row>
                  </sheetData>
                </worksheet>
                """.trimIndent().toByteArray(StandardCharsets.UTF_8),
            )
            zip.closeEntry()

            // Put sharedStrings AFTER sheet1 intentionally to exercise 2-pass parsing
            zip.putNextEntry(ZipEntry("xl/sharedStrings.xml"))
            zip.write(
                """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" count="6" uniqueCount="6">
                  <si><t>rel_time_s</t></si>
                  <si><t>accel_x_mps2</t></si>
                  <si><t>accel_y_mps2</t></si>
                  <si><t>accel_z_mps2</t></si>
                  <si><t>gps_lat_deg</t></si>
                  <si><t>gps_lon_deg</t></si>
                </sst>
                """.trimIndent().toByteArray(StandardCharsets.UTF_8),
            )
            zip.closeEntry()
        }

        val bytes = baos.toByteArray()
        val parsed = TelemetryLogParser.parse("excel_edited.xlsx") { bytes.inputStream() }
        assertEquals(2, parsed.rowCount)
        assertEquals(0.5f, parsed.accelX[0], 1e-4f)
        assertEquals(19.0760, parsed.gpsLatDeg[0], 1e-6)
        assertEquals(72.8777, parsed.gpsLonDeg[0], 1e-6)
        assertEquals(1.0013f, parsed.accelMagG[0], 1e-3f)
        assertTrue(parsed.accelY[1].isNaN())
        assertTrue(parsed.gpsLatDeg[1].isNaN())
    }

    @Test
    fun `CSV round-trip matches parser expectations and Excel column math`() {
        assertEquals("A", CsvLogFormatter.excelColumnName(0))
        assertEquals("Z", CsvLogFormatter.excelColumnName(25))
        assertEquals("AA", CsvLogFormatter.excelColumnName(26))
        assertEquals("AU", CsvLogFormatter.excelColumnName(46))
        assertEquals(31, TelemetryLogParser.parseExcelColumnIndex("AF12"))

        val row1 = CsvLogFormatter.formatRow(
            CsvRowSample(
                epochNs = 1_700_000_000_000_000_000L,
                elapsedRealtimeNs = 10_000_000L,
                relTimeSec = 0.0,
                accelTotal = Vec3(0f, 0f, 9.80665f),
                gnssEnabled = true,
                gnssUpdated = true,
                latDeg = 12.9716,
                lonDeg = 77.5946,
                speedFilteredMps = 4.25f,
            ),
        )
        val csv = "${CsvLogFormatter.HEADER_LINE}\n$row1\n"
        val parsed = TelemetryLogParser.parse("sample.csv") {
            csv.toByteArray(StandardCharsets.UTF_8).inputStream()
        }
        assertEquals(LogFileFormat.CSV, parsed.sourceFormat)
        assertEquals(1, parsed.rowCount)
        assertEquals(4.25f, parsed.gpsSpeedFilteredMps[0], 1e-3f)
        assertEquals(12.9716, parsed.gpsLatDeg[0], 1e-6)
    }

    @Test
    fun `Haversine ENU projection channel stats min-max downsampling and binary search`() {
        // 1 deg latitude ~ 111,195 m
        val degDist = LogAnalyticsEngine.haversineMeters(0.0, 0.0, 1.0, 0.0)
        assertEquals(111_195.0, degDist, 250.0)

        // 5,000 zero samples with a single sharp 50.0 spike at index 2345
        val n = 5_000
        val times = DoubleArray(n) { it * 0.01 }
        val vals = FloatArray(n) { 0f }
        vals[2345] = 50.0f

        val downsampled = LogAnalyticsEngine.downsampleMinMax(
            times = times,
            values = vals,
            startIdx = 0,
            endIdx = n - 1,
            maxBuckets = 100,
        )
        assertTrue(downsampled.size <= 200)
        assertEquals(50.0f, downsampled.maxOf { it.yValue }, 1e-4f)

        val stats = LogAnalyticsEngine.computeChannelStats(
            values = vals,
            startIdx = 2340,
            endIdx = 2349,
            label = "Test",
            unit = "m/s",
        )!!
        assertEquals(10, stats.validCount)
        assertEquals(0f, stats.min, 1e-5f)
        assertEquals(50f, stats.max, 1e-5f)
        assertEquals(5.0f, stats.mean, 1e-4f)

        assertEquals(2345, LogAnalyticsEngine.findNearestRowIndex(times, 23.451, 0, n - 1))

        // Sampling timing gap detection on a 50 Hz stream with one 0.6s stall
        val gapCsv = buildString {
            appendLine("rel_time_s,accel_x_mps2,accel_y_mps2,accel_z_mps2")
            appendLine("0.00,0,0,9.81")
            appendLine("0.02,0,0,9.81")
            appendLine("0.04,0,0,9.81")
            appendLine("0.64,0,0,9.81")
            appendLine("0.66,0,0,9.81")
        }
        val gapLog = TelemetryLogParser.parse("gap_test.csv") {
            gapCsv.toByteArray(StandardCharsets.UTF_8).inputStream()
        }
        val gapReport = LogAnalyticsEngine.analyze(gapLog)
        assertEquals(1, gapReport.summary.gapCount)
        assertTrue(gapReport.events.any { it.title == "Sampling Timing Gap" })
    }
}
