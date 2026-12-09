package com.pixel7.sensors.domain.analysis

import com.pixel7.sensors.domain.logging.LogFileFormat

enum class AnalysisSignalGroup(val label: String) {
    ACCEL("Accel"),
    LINEAR_ACCEL("Linear"),
    GYRO("Gyro"),
    ORIENTATION("Attitude"),
    SPEED_ALT("Speed/Alt"),
    MAG("Mag"),
    BARO_ENV("Baro/Env"),
}

enum class GpsColorMetric(val label: String) {
    SPEED("Speed"),
    ALTITUDE("Altitude"),
    L5_LOCK("L1 / L5"),
}

/**
 * Columnar primitive-array representation of a parsed .xlsx or .csv telemetry log.
 * Missing or non-numeric cells are represented as Float.NaN / Double.NaN so absent
 * fixes never skew averages or plots as zero.
 */
class ParsedTelemetryLog(
    val displayName: String,
    val sourceFormat: LogFileFormat,
    val rowCount: Int,
    val wasTruncated: Boolean,
    val startIsoUtc: String?,
    val recognizedColumns: List<String>,
    val relTimeSec: DoubleArray,
    val accelX: FloatArray,
    val accelY: FloatArray,
    val accelZ: FloatArray,
    val accelMagG: FloatArray,
    val linAccelX: FloatArray,
    val linAccelY: FloatArray,
    val linAccelZ: FloatArray,
    val gyroXRad: FloatArray,
    val gyroYRad: FloatArray,
    val gyroZRad: FloatArray,
    val headingMagDeg: FloatArray,
    val headingTrueDeg: FloatArray,
    val pitchDeg: FloatArray,
    val rollDeg: FloatArray,
    val magXUt: FloatArray,
    val magYUt: FloatArray,
    val magZUt: FloatArray,
    val magNormUt: FloatArray,
    val gnssUpdated: BooleanArray,
    val gpsLatDeg: DoubleArray,
    val gpsLonDeg: DoubleArray,
    val gpsAltWgs84M: DoubleArray,
    val gpsSpeedRawMps: FloatArray,
    val gpsSpeedFilteredMps: FloatArray,
    val gpsBearingDeg: FloatArray,
    val gpsHorizAccM: FloatArray,
    val gpsSatsUsed: FloatArray,
    val gpsHasL5: BooleanArray,
    val pressureHpa: FloatArray,
    val baroAltM: FloatArray,
    val variometerMps: FloatArray,
    val lightLux: FloatArray,
    val proximityCm: FloatArray,
    val hasAccel: Boolean,
    val hasLinearAccel: Boolean,
    val hasGyro: Boolean,
    val hasOrientation: Boolean,
    val hasMagnetometer: Boolean,
    val hasGpsCoords: Boolean,
    val hasGpsSpeed: Boolean,
    val hasGpsAlt: Boolean,
    val hasBarometer: Boolean,
    val hasLight: Boolean,
) {
    fun isGroupAvailable(group: AnalysisSignalGroup): Boolean = when (group) {
        AnalysisSignalGroup.ACCEL -> hasAccel
        AnalysisSignalGroup.LINEAR_ACCEL -> hasLinearAccel
        AnalysisSignalGroup.GYRO -> hasGyro
        AnalysisSignalGroup.ORIENTATION -> hasOrientation
        AnalysisSignalGroup.SPEED_ALT -> hasGpsSpeed || hasGpsAlt || hasBarometer
        AnalysisSignalGroup.MAG -> hasMagnetometer
        AnalysisSignalGroup.BARO_ENV -> hasBarometer || hasLight
    }

    fun firstAvailableGroup(): AnalysisSignalGroup =
        AnalysisSignalGroup.entries.firstOrNull { isGroupAvailable(it) } ?: AnalysisSignalGroup.ACCEL
}

data class ChannelStats(
    val label: String,
    val unit: String,
    val validCount: Int,
    val min: Float,
    val mean: Float,
    val max: Float,
    val rms: Float,
    val stdDev: Float,
)

data class GpsTrackPoint(
    val rowIndex: Int,
    val relTimeSec: Double,
    val eastMeters: Double,
    val northMeters: Double,
    val latDeg: Double,
    val lonDeg: Double,
    val speedMps: Float,
    val altitudeM: Float,
    val horizAccM: Float,
    val hasL5: Boolean,
)

data class GForceScatterPoint(
    val rowIndex: Int,
    val xG: Float,
    val yG: Float,
)

data class DetectedLogEvent(
    val title: String,
    val detail: String,
    val rowIndex: Int,
    val relTimeSec: Double,
    val signalGroup: AnalysisSignalGroup,
    val isWarning: Boolean = false,
)

data class PlotPoint(
    val xFrac: Float,
    val yValue: Float,
)

data class LogSummaryStats(
    val durationSec: Double,
    val effectiveHz: Float,
    val meanDtMs: Float,
    val maxDtMs: Float,
    val gapCount: Int,
    val totalDistanceM: Double,
    val maxSpeedMps: Float,
    val avgMovingSpeedMps: Float,
    val peakTotalG: Float,
    val peakLinearAccelMps2: Float,
    val peakGyroDegPerSec: Float,
    val minAltM: Float?,
    val maxAltM: Float?,
    val elevationGainM: Float,
    val elevationLossM: Float,
    val minPressureHpa: Float?,
    val maxPressureHpa: Float?,
    val meanMagNormUt: Float?,
    val magInterferencePct: Float,
    val gnssFixCount: Int,
    val meanSatsUsed: Float?,
    val l5LockPct: Float,
    val meanHorizAccM: Float?,
)

data class LogAnalysisReport(
    val log: ParsedTelemetryLog,
    val summary: LogSummaryStats,
    val gpsTrack: List<GpsTrackPoint>,
    val gForceScatter: List<GForceScatterPoint>,
    val events: List<DetectedLogEvent>,
)
