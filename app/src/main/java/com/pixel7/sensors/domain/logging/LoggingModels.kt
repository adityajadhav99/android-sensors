package com.pixel7.sensors.domain.logging

import com.pixel7.sensors.domain.model.SensorSubscriptionProfile

/**
 * Output file formats supported by the local sensor data logger and offline analyzer.
 */
enum class LogFileFormat(
    val extension: String,
    val mimeType: String,
    val label: String,
) {
    XLSX(
        extension = "xlsx",
        mimeType = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        label = "XLSX",
    ),
    CSV(
        extension = "csv",
        mimeType = "text/csv",
        label = "CSV",
    ),
    ;

    companion object {
        fun fromName(name: String?): LogFileFormat =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: XLSX
    }
}

/**
 * Supported fixed-timestep CSV/XLSX sampling frequencies (all <= 100 Hz, strictly honoring
 * Android 12+ 200 Hz hardware rate cap without requiring HIGH_SAMPLING_RATE_SENSORS).
 */
enum class LoggingRateHz(val hz: Int, val label: String) {
    HZ_1(1, "1 Hz"),
    HZ_10(10, "10 Hz"),
    HZ_25(25, "25 Hz"),
    HZ_50(50, "50 Hz"),
    HZ_100(100, "100 Hz"),
    ;

    val periodNs: Long
        get() = 1_000_000_000L / hz.toLong()

    val approxMbPerMin: Float
        get() = (hz * APPROX_ROW_BYTES * 60f) / (1024f * 1024f)

    companion object {
        private const val APPROX_ROW_BYTES = 360f

        fun fromHz(hz: Int): LoggingRateHz =
            entries.firstOrNull { it.hz == hz } ?: HZ_50
    }
}

/**
 * Per-subsystem column group toggles for CSV logging.
 * Disabling a group powers off its hardware listeners when not otherwise required by UI/ROS,
 * and leaves its CSV columns empty.
 */
data class LoggingSensorGroups(
    val imu: Boolean = true,
    val gnss: Boolean = true,
    val orientation: Boolean = true,
    val magnetometer: Boolean = true,
    val environment: Boolean = true,
) {
    val enabledCount: Int
        get() = listOf(imu, gnss, orientation, magnetometer, environment).count { it }

    val anyEnabled: Boolean
        get() = enabledCount > 0
}

/**
 * User-configurable CSV logger settings persisted locally in Jetpack DataStore.
 */
data class LoggingConfig(
    val format: LogFileFormat = LogFileFormat.XLSX,
    val rate: LoggingRateHz = LoggingRateHz.HZ_50,
    val sensors: LoggingSensorGroups = LoggingSensorGroups(),
) {
    fun toSensorSubscriptionProfile(
        hasRotationVector: Boolean,
        hasLinearAcceleration: Boolean = true,
        hasGravity: Boolean = true,
        hasBarometer: Boolean = true,
        hasLight: Boolean = true,
        hasProximity: Boolean = true,
    ): SensorSubscriptionProfile {
        val imuPeriodUs = (1_000_000 / rate.hz).coerceIn(
            SensorSubscriptionProfile.MIN_SAFE_SAMPLING_PERIOD_US,
            MAX_LOGGING_IMU_PERIOD_US,
        )
        return SensorSubscriptionProfile(
            rotationVector = sensors.orientation && hasRotationVector,
            accelerometer = sensors.imu || (sensors.orientation && !hasRotationVector),
            linearAcceleration = sensors.imu && hasLinearAcceleration,
            gravity = sensors.imu && hasGravity,
            gyroscope = sensors.imu,
            magnetometer = sensors.magnetometer || (sensors.orientation && !hasRotationVector),
            barometer = sensors.environment && hasBarometer,
            light = sensors.environment && hasLight,
            proximity = sensors.environment && hasProximity,
            gnss = sensors.gnss,
            imuSamplingPeriodUs = imuPeriodUs,
            lowLatency = true,
        )
    }

    companion object {
        private const val MAX_LOGGING_IMU_PERIOD_US = 20_000 // Keep >= 50 Hz hardware cadence for smooth UI
    }
}

enum class LoggingStatus {
    IDLE,
    RECORDING,
    FINALIZING,
    ERROR,
}

data class SavedLogInfo(
    val displayName: String,
    val relativePath: String,
    val contentUriString: String,
    val rowCount: Long,
    val bytesWritten: Long,
    val durationMs: Long,
    val rateHz: Int,
    val format: LogFileFormat = LogFileFormat.CSV,
    val mimeType: String = format.mimeType,
)

data class LoggingSessionState(
    val status: LoggingStatus = LoggingStatus.IDLE,
    val activeFileName: String? = null,
    val activeRateHz: Int = 50,
    val activeFormat: LogFileFormat = LogFileFormat.XLSX,
    val elapsedMs: Long = 0L,
    val rowsWritten: Long = 0L,
    val bytesWritten: Long = 0L,
    val measuredHz: Float = 0f,
    val gnssFixesLogged: Long = 0L,
    val lastError: String? = null,
    val lastSavedLog: SavedLogInfo? = null,
    val exportNotice: String? = null,
) {
    val isRecording: Boolean
        get() = status == LoggingStatus.RECORDING

    val isBusy: Boolean
        get() = status == LoggingStatus.RECORDING || status == LoggingStatus.FINALIZING
}
