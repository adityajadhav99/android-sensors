package com.pixel7.sensors.domain.math

/**
 * Pure-Kotlin ROS builtin_interfaces/msg/Time representation (sec, nanosec).
 */
data class RosTimeStamp(
    val sec: Long,
    val nanosec: Long,
)

enum class RosClockMode(val label: String) {
    /**
     * Anchors boot-monotonic hardware timestamps (SensorEvent.timestamp / Location.elapsedRealtimeNanos)
     * to Unix Epoch once per session, preserving microsecond-accurate monotonic dt without wall-clock step jumps.
     */
    EPOCH_ANCHORED("Epoch (Anchored)"),

    /**
     * Emits raw monotonic nanoseconds-since-boot timestamps (useful for offline relative alignment).
     */
    BOOT_MONOTONIC("Boot Monotonic"),
}

/**
 * Maps Android monotonic hardware sensor timestamps (elapsedRealtimeNanos domain)
 * into monotonic, jitter-free ROS Time stamps.
 */
class RosClockMapper(
    initialWallClockEpochNs: Long,
    initialElapsedRealtimeNs: Long,
) {
    private val bootEpochOffsetNs: Long = initialWallClockEpochNs - initialElapsedRealtimeNs

    fun mapHardwareTimestamp(
        hardwareTimestampNs: Long,
        mode: RosClockMode,
    ): RosTimeStamp {
        val rawNs = when (mode) {
            RosClockMode.EPOCH_ANCHORED -> bootEpochOffsetNs + hardwareTimestampNs
            RosClockMode.BOOT_MONOTONIC -> hardwareTimestampNs
        }
        return fromTotalNanos(rawNs)
    }

    companion object {
        private const val NANOS_PER_SEC: Long = 1_000_000_000L

        fun fromTotalNanos(totalNs: Long): RosTimeStamp {
            val safeNs = if (totalNs < 0L) 0L else totalNs
            val sec = safeNs / NANOS_PER_SEC
            val nano = safeNs % NANOS_PER_SEC
            return RosTimeStamp(sec = sec, nanosec = nano)
        }
    }
}
