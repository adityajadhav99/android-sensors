package com.pixel7.sensors.domain.logging

import com.pixel7.sensors.domain.model.Vec3
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Snapshot of all logged sensor channels at a single synchronized time step.
 * All vectors use Google Pixel 7 fixed device coordinates (+X right, +Y top, +Z out of glass)
 * and standard SI units.
 */
data class CsvRowSample(
    val epochNs: Long,
    val elapsedRealtimeNs: Long,
    val relTimeSec: Double,
    // IMU (SI: m/s^2, rad/s)
    val accelTotal: Vec3? = null,
    val accelLinear: Vec3? = null,
    val gravity: Vec3? = null,
    val gyroRadPerSec: Vec3? = null,
    // Orientation (unit quaternion + ENU degrees)
    val quatX: Float? = null,
    val quatY: Float? = null,
    val quatZ: Float? = null,
    val quatW: Float? = null,
    val headingMagDeg: Float? = null,
    val headingTrueDeg: Float? = null,
    val pitchDeg: Float? = null,
    val rollDeg: Float? = null,
    // Magnetometer (uT)
    val magMicroTesla: Vec3? = null,
    val magNormMicroTesla: Float? = null,
    val magAccuracy: Int? = null,
    // GNSS (WGS84 / m / m/s / deg)
    val gnssEnabled: Boolean = false,
    val gnssUpdated: Boolean = false,
    val gnssElapsedNs: Long? = null,
    val latDeg: Double? = null,
    val lonDeg: Double? = null,
    val altWgs84M: Double? = null,
    val speedRawMps: Float? = null,
    val speedFilteredMps: Float? = null,
    val speedAccMps: Float? = null,
    val bearingDeg: Float? = null,
    val horizAccM: Float? = null,
    val vertAccM: Float? = null,
    val satsUsed: Int? = null,
    val hasL5: Boolean? = null,
    // Environment (hPa, m, m/s, lux, cm)
    val pressureHpa: Float? = null,
    val baroAltM: Float? = null,
    val variometerMps: Float? = null,
    val lightLux: Float? = null,
    val proximityCm: Float? = null,
)

/**
 * Pure-Kotlin 47-column wide CSV formatter (zero android.* imports for JVM unit testing).
 * Uses Locale.US exclusively so decimal separators are always '.' regardless of device locale.
 */
object CsvLogFormatter {

    val COLUMNS: List<String> = listOf(
        "timestamp_iso_utc",
        "epoch_ms",
        "elapsed_ns",
        "rel_time_s",
        "accel_x_mps2",
        "accel_y_mps2",
        "accel_z_mps2",
        "lin_accel_x_mps2",
        "lin_accel_y_mps2",
        "lin_accel_z_mps2",
        "gravity_x_mps2",
        "gravity_y_mps2",
        "gravity_z_mps2",
        "gyro_x_rads",
        "gyro_y_rads",
        "gyro_z_rads",
        "quat_x",
        "quat_y",
        "quat_z",
        "quat_w",
        "heading_mag_deg",
        "heading_true_deg",
        "pitch_deg",
        "roll_deg",
        "mag_x_ut",
        "mag_y_ut",
        "mag_z_ut",
        "mag_norm_ut",
        "mag_accuracy",
        "gnss_updated",
        "gnss_elapsed_ns",
        "gps_lat_deg",
        "gps_lon_deg",
        "gps_alt_wgs84_m",
        "gps_speed_raw_mps",
        "gps_speed_filtered_mps",
        "gps_speed_acc_mps",
        "gps_bearing_deg",
        "gps_horiz_acc_m",
        "gps_vert_acc_m",
        "gps_sats_used",
        "gps_has_l5",
        "pressure_hpa",
        "baro_alt_m",
        "variometer_mps",
        "light_lux",
        "proximity_cm",
    )

    val HEADER_LINE: String = COLUMNS.joinToString(",")

    private val UTC_MILLIS_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            .withZone(ZoneOffset.UTC)

    fun formatIsoUtcMillis(epochNs: Long): String {
        val epochMs = if (epochNs <= 0L) 0L else epochNs / 1_000_000L
        return UTC_MILLIS_FORMATTER.format(Instant.ofEpochMilli(epochMs))
    }

    fun formatRow(sample: CsvRowSample, sb: StringBuilder = StringBuilder(384)): String {
        sb.setLength(0)

        val epochMs = if (sample.epochNs <= 0L) 0L else sample.epochNs / 1_000_000L
        sb.append(formatIsoUtcMillis(sample.epochNs))
        sb.append(',').append(epochMs)
        sb.append(',').append(sample.elapsedRealtimeNs.coerceAtLeast(0L))
        appendDouble(sb, sample.relTimeSec.coerceAtLeast(0.0), "%.6f")

        // IMU
        appendVec3(sb, sample.accelTotal, "%.6f")
        appendVec3(sb, sample.accelLinear, "%.6f")
        appendVec3(sb, sample.gravity, "%.6f")
        appendVec3(sb, sample.gyroRadPerSec, "%.6f")

        // Orientation
        appendFloat(sb, sample.quatX, "%.6f")
        appendFloat(sb, sample.quatY, "%.6f")
        appendFloat(sb, sample.quatZ, "%.6f")
        appendFloat(sb, sample.quatW, "%.6f")
        appendFloat(sb, sample.headingMagDeg, "%.2f")
        appendFloat(sb, sample.headingTrueDeg, "%.2f")
        appendFloat(sb, sample.pitchDeg, "%.2f")
        appendFloat(sb, sample.rollDeg, "%.2f")

        // Magnetometer
        appendVec3(sb, sample.magMicroTesla, "%.3f")
        appendFloat(sb, sample.magNormMicroTesla, "%.3f")
        sb.append(',')
        sample.magAccuracy?.let { sb.append(it) }

        // GNSS
        sb.append(',')
        if (sample.gnssEnabled) {
            sb.append(if (sample.gnssUpdated) '1' else '0')
        }
        sb.append(',')
        sample.gnssElapsedNs?.let { sb.append(it) }
        appendDouble(sb, sample.latDeg, "%.8f")
        appendDouble(sb, sample.lonDeg, "%.8f")
        appendDouble(sb, sample.altWgs84M, "%.3f")
        appendFloat(sb, sample.speedRawMps, "%.4f")
        appendFloat(sb, sample.speedFilteredMps, "%.4f")
        appendFloat(sb, sample.speedAccMps, "%.4f")
        appendFloat(sb, sample.bearingDeg, "%.2f")
        appendFloat(sb, sample.horizAccM, "%.3f")
        appendFloat(sb, sample.vertAccM, "%.3f")
        sb.append(',')
        sample.satsUsed?.let { sb.append(it) }
        sb.append(',')
        sample.hasL5?.let { sb.append(if (it) '1' else '0') }

        // Environment
        appendFloat(sb, sample.pressureHpa, "%.3f")
        appendFloat(sb, sample.baroAltM, "%.3f")
        appendFloat(sb, sample.variometerMps, "%.3f")
        appendFloat(sb, sample.lightLux, "%.2f")
        appendFloat(sb, sample.proximityCm, "%.2f")

        return sb.toString()
    }

    fun buildFileName(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
        second: Int,
        extension: String = "csv",
    ): String = String.format(
        Locale.US,
        "pixel7_log_%04d%02d%02d_%02d%02d%02d.%s",
        year,
        month,
        day,
        hour,
        minute,
        second,
        extension.lowercase(Locale.US),
    )

    fun excelColumnName(zeroBasedIndex: Int): String {
        require(zeroBasedIndex >= 0) { "Column index must be non-negative" }
        val sb = StringBuilder(3)
        var idx = zeroBasedIndex
        while (idx >= 0) {
            val rem = idx % 26
            sb.append(('A'.code + rem).toChar())
            idx = (idx / 26) - 1
        }
        return sb.reverse().toString()
    }

    fun formatDurationMmSs(elapsedMs: Long): String {
        val totalSec = (elapsedMs / 1000L).coerceAtLeast(0L)
        val hours = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
        } else {
            String.format(Locale.US, "%02d:%02d", mins, secs)
        }
    }

    fun formatByteSize(bytes: Long): String {
        val b = bytes.coerceAtLeast(0L)
        return when {
            b < 1024L -> "$b B"
            b < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", b / 1024.0)
            else -> String.format(Locale.US, "%.2f MB", b / (1024.0 * 1024.0))
        }
    }

    private fun appendVec3(sb: StringBuilder, v: Vec3?, pattern: String) {
        if (v == null) {
            sb.append(",,,")
        } else {
            appendFloat(sb, v.x, pattern)
            appendFloat(sb, v.y, pattern)
            appendFloat(sb, v.z, pattern)
        }
    }

    private fun appendFloat(sb: StringBuilder, value: Float?, pattern: String) {
        sb.append(',')
        if (value != null && value.isFinite()) {
            sb.append(String.format(Locale.US, pattern, value))
        }
    }

    private fun appendDouble(sb: StringBuilder, value: Double?, pattern: String) {
        sb.append(',')
        if (value != null && value.isFinite()) {
            sb.append(String.format(Locale.US, pattern, value))
        }
    }
}
