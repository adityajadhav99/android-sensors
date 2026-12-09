package com.pixel7.sensors.domain.model

/**
 * Top-level instrument tabs in the Pixel 7 Sensor Cockpit.
 * CockpitTab.ROS is exposed ONLY in the 'robotics' flavor; 'airgapped' shows the 5 core tabs.
 */
enum class CockpitTab(val label: String, val title: String) {
    COCKPIT("Cockpit", "PIXEL 7 COCKPIT"),
    COMPASS("Compass", "MAG / TRUE COMPASS"),
    IMU("IMU", "IMU & ATTITUDE"),
    GNSS("GNSS", "GNSS & SKYPLOT"),
    SENSORS("Sensors", "BARO & DIAGNOSTICS"),
    ANALYZE("Analyze", "LOG ANALYZER"),
    ROS("ROS", "ROS 2 PUBLISHER"),
    ;

    companion object {
        fun visibleTabs(rosEnabled: Boolean): List<CockpitTab> =
            if (rosEnabled) entries else entries.filter { it != ROS }
    }
}

/**
 * Exact minimal set of hardware sensors & GNSS streams needed for active consumers.
 * Keeping unused subsystems powered off (especially BCM47765 GNSS and wake-up Proximity)
 * dramatically cuts Pixel 7 battery draw without sacrificing responsiveness.
 */
data class SensorSubscriptionProfile(
    val rotationVector: Boolean = false,
    val accelerometer: Boolean = false,
    val linearAcceleration: Boolean = false,
    val gravity: Boolean = false,
    val gyroscope: Boolean = false,
    val magnetometer: Boolean = false,
    val barometer: Boolean = false,
    val light: Boolean = false,
    val proximity: Boolean = false,
    val gnss: Boolean = false,
    val captureWaveforms: Boolean = false,
    val uiEmitIntervalMs: Long = 33L,
    val powerSaveMode: Boolean = false,
    val imuSamplingPeriodUs: Int? = null,
    val lowLatency: Boolean = false,
) {
    val activeSensorChannelCount: Int
        get() = listOf(
            rotationVector,
            accelerometer,
            linearAcceleration,
            gravity,
            gyroscope,
            magnetometer,
            barometer,
            light,
            proximity,
        ).count { it }

    /**
     * Computes the union hardware subscription profile across two concurrent consumers
     * (e.g., Foreground Cockpit UI ∪ Active ROS Publisher) so Pixel 7 registers each
     * hardware sensor at most ONCE.
     */
    fun merge(other: SensorSubscriptionProfile): SensorSubscriptionProfile {
        val mergedImuPeriod = listOfNotNull(imuSamplingPeriodUs, other.imuSamplingPeriodUs)
            .minOrNull()
            ?.coerceAtLeast(MIN_SAFE_SAMPLING_PERIOD_US)

        return SensorSubscriptionProfile(
            rotationVector = rotationVector || other.rotationVector,
            accelerometer = accelerometer || other.accelerometer,
            linearAcceleration = linearAcceleration || other.linearAcceleration,
            gravity = gravity || other.gravity,
            gyroscope = gyroscope || other.gyroscope,
            magnetometer = magnetometer || other.magnetometer,
            barometer = barometer || other.barometer,
            light = light || other.light,
            proximity = proximity || other.proximity,
            gnss = gnss || other.gnss,
            captureWaveforms = captureWaveforms || other.captureWaveforms,
            uiEmitIntervalMs = minOf(uiEmitIntervalMs, other.uiEmitIntervalMs),
            powerSaveMode = powerSaveMode && other.powerSaveMode,
            imuSamplingPeriodUs = mergedImuPeriod,
            lowLatency = lowLatency || other.lowLatency,
        )
    }

    companion object {
        // Android 12+ 200 Hz cap floor (never requires HIGH_SAMPLING_RATE_SENSORS)
        const val MIN_SAFE_SAMPLING_PERIOD_US: Int = 5_000
    }
}

/**
 * Pure-Kotlin battery optimization policy mapping visible tab + system Battery Saver state
 * to the minimal hardware subscription profile on Google Pixel 7.
 */
object SensorProfilePolicy {

    fun profileFor(
        tab: CockpitTab,
        hasRotationVector: Boolean,
        hasCachedDeclination: Boolean,
        powerSaveMode: Boolean,
    ): SensorSubscriptionProfile {
        val base = when (tab) {
            CockpitTab.COCKPIT -> SensorSubscriptionProfile(
                rotationVector = hasRotationVector,
                accelerometer = true,
                magnetometer = true,
                barometer = true,
                gnss = true,
                uiEmitIntervalMs = 25L, // ~40 Hz smooth HUD
            )

            CockpitTab.COMPASS -> SensorSubscriptionProfile(
                rotationVector = hasRotationVector,
                accelerometer = !hasRotationVector, // Only needed if RotVec fallback is required
                magnetometer = true,
                // Keep GNSS off once we already obtained one offline WMM declination fix!
                gnss = !hasCachedDeclination,
                uiEmitIntervalMs = 22L, // ~45 Hz silky compass bezel
            )

            CockpitTab.IMU -> SensorSubscriptionProfile(
                rotationVector = hasRotationVector,
                accelerometer = true,
                linearAcceleration = true,
                gravity = true,
                gyroscope = true,
                magnetometer = !hasRotationVector, // Only if RotVec unavailable
                gnss = false, // Shut down BCM47765 GNSS on IMU screen
                captureWaveforms = true,
                uiEmitIntervalMs = 25L, // ~40 Hz oscilloscope & horizon
            )

            CockpitTab.GNSS -> SensorSubscriptionProfile(
                gnss = true,
                uiEmitIntervalMs = 200L, // GPS updates at 1 Hz; 5 Hz UI cadence saves CPU
            )

            CockpitTab.SENSORS -> SensorSubscriptionProfile(
                barometer = true,
                light = true,
                proximity = true, // Wake-up proximity ONLY active while inspecting Sensors tab
                uiEmitIntervalMs = 150L, // Baro 5 Hz, ALS/Prox 2 Hz
            )

            CockpitTab.ANALYZE -> SensorSubscriptionProfile(
                // Offline log inspection powers off all live hardware sensors & GNSS
                uiEmitIntervalMs = 250L,
            )

            CockpitTab.ROS -> SensorSubscriptionProfile(
                // ROS configuration screen itself requires zero sensors until publishing is toggled ON;
                // active ROS topic subscriptions are unioned independently via TelemetryHub.
                uiEmitIntervalMs = 250L,
            )
        }

        return if (powerSaveMode) {
            base.copy(
                uiEmitIntervalMs = (base.uiEmitIntervalMs * 2L).coerceAtMost(400L),
                powerSaveMode = true,
            )
        } else {
            base
        }
    }
}
