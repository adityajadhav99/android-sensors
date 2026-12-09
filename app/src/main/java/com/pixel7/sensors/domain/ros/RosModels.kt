package com.pixel7.sensors.domain.ros

import com.pixel7.sensors.domain.math.RosClockMode
import com.pixel7.sensors.domain.math.RosMountingPreset
import com.pixel7.sensors.domain.model.SensorSubscriptionProfile

enum class RosProtocolVersion(val label: String) {
    ROS2("ROS 2"),
    ROS1("ROS 1"),
}

enum class RosConnectionState(val label: String) {
    IDLE("IDLE"),
    CONNECTING("CONNECTING"),
    STREAMING("STREAMING"),
    RECONNECTING("RECONNECTING"),
    ERROR("ERROR"),
}

enum class RosTopicId(
    val relativeSuffix: String,
    val ros2Type: String,
    val displayName: String,
    val isGlobalTopic: Boolean = false,
) {
    IMU_DATA("/imu/data", "sensor_msgs/msg/Imu", "IMU (Orient + Gyro + Accel)"),
    IMU_MAG("/imu/mag", "sensor_msgs/msg/MagneticField", "Magnetometer (Tesla)"),
    GPS_FIX("/gps/fix", "sensor_msgs/msg/NavSatFix", "GNSS Fix (WGS84)"),
    GPS_VEL("/gps/vel", "geometry_msgs/msg/TwistWithCovarianceStamped", "GNSS Velocity (ENU)"),
    BARO_PRESSURE("/baro/pressure", "sensor_msgs/msg/FluidPressure", "Barometer (Pascals)"),
    ENV_ILLUMINANCE("/env/illuminance", "sensor_msgs/msg/Illuminance", "Ambient Light (Lux)"),
    ENV_PROXIMITY("/env/proximity", "sensor_msgs/msg/Range", "Proximity (Range m)"),
    TF("/tf", "tf2_msgs/msg/TFMessage", "TF2 Orientation", isGlobalTopic = true),
    ;

    fun resolvedTopicName(namespace: String): String {
        if (isGlobalTopic) return relativeSuffix
        val cleanNs = namespace.trim().trimEnd('/')
        if (cleanNs.isEmpty() || cleanNs == "/") return relativeSuffix
        val prefixed = if (cleanNs.startsWith('/')) cleanNs else "/$cleanNs"
        return "$prefixed$relativeSuffix"
    }

    fun messageTypeFor(version: RosProtocolVersion): String = when (version) {
        RosProtocolVersion.ROS2 -> ros2Type
        RosProtocolVersion.ROS1 -> ros2Type.replace("/msg/", "/")
    }
}

data class RosTopicConfig(
    val imuData: Boolean = true,
    val imuMag: Boolean = true,
    val gpsFix: Boolean = false,
    val gpsVel: Boolean = false,
    val baroPressure: Boolean = true,
    val envIlluminance: Boolean = false,
    val envProximity: Boolean = false,
    val tf: Boolean = true,
) {
    fun isEnabled(topic: RosTopicId): Boolean = when (topic) {
        RosTopicId.IMU_DATA -> imuData
        RosTopicId.IMU_MAG -> imuMag
        RosTopicId.GPS_FIX -> gpsFix
        RosTopicId.GPS_VEL -> gpsVel
        RosTopicId.BARO_PRESSURE -> baroPressure
        RosTopicId.ENV_ILLUMINANCE -> envIlluminance
        RosTopicId.ENV_PROXIMITY -> envProximity
        RosTopicId.TF -> tf
    }

    fun withTopic(topic: RosTopicId, enabled: Boolean): RosTopicConfig = when (topic) {
        RosTopicId.IMU_DATA -> copy(imuData = enabled)
        RosTopicId.IMU_MAG -> copy(imuMag = enabled)
        RosTopicId.GPS_FIX -> copy(gpsFix = enabled)
        RosTopicId.GPS_VEL -> copy(gpsVel = enabled)
        RosTopicId.BARO_PRESSURE -> copy(baroPressure = enabled)
        RosTopicId.ENV_ILLUMINANCE -> copy(envIlluminance = enabled)
        RosTopicId.ENV_PROXIMITY -> copy(envProximity = enabled)
        RosTopicId.TF -> copy(tf = enabled)
    }

    fun enabledTopics(): List<RosTopicId> = RosTopicId.entries.filter(::isEnabled)

    val anyGnssEnabled: Boolean
        get() = gpsFix || gpsVel
}

data class RosConfig(
    val host: String = "127.0.0.1",
    val port: Int = 9090,
    val useTls: Boolean = false,
    val allowCgnatVpn: Boolean = false,
    val protocolVersion: RosProtocolVersion = RosProtocolVersion.ROS2,
    val namespace: String = "/pixel7",
    val frameId: String = "pixel7_imu_link",
    val tfParentFrameId: String = "odom",
    val mountingPreset: RosMountingPreset = RosMountingPreset.REP103_FLAT_TOP_FORWARD,
    val clockMode: RosClockMode = RosClockMode.EPOCH_ANCHORED,
    val imuRateHz: Int = 50,
    val topics: RosTopicConfig = RosTopicConfig(),
) {
    val sanitizedImuRateHz: Int
        get() = imuRateHz.coerceIn(5, 100)

    val endpointUri: String
        get() {
            val scheme = if (useTls) "wss" else "ws"
            val trimmedHost = host.trim()
            val formattedHost = if (trimmedHost.contains(':') && !trimmedHost.startsWith('[')) {
                "[$trimmedHost]"
            } else {
                trimmedHost
            }
            return "$scheme://$formattedHost:$port"
        }

    /**
     * Maps the user's enabled ROS topics to the exact minimal Pixel 7 hardware sensor profile.
     * Unused hardware subsystems (especially BCM47765 GNSS and wake-up Proximity) stay OFF.
     */
    fun toSensorSubscriptionProfile(hasRotationVector: Boolean): SensorSubscriptionProfile {
        val needOrientation = topics.imuData || topics.tf
        val needAccel = topics.imuData || (needOrientation && !hasRotationVector)
        val needGyro = topics.imuData
        val needMag = topics.imuMag || (needOrientation && !hasRotationVector)
        val needBaro = topics.baroPressure
        val needLight = topics.envIlluminance
        val needProx = topics.envProximity
        val needGnss = topics.gpsFix || topics.gpsVel

        // Stay strictly <= 200 Hz (period >= 5_000 us) so HIGH_SAMPLING_RATE_SENSORS is never required.
        val imuPeriodUs = (1_000_000 / sanitizedImuRateHz).coerceAtLeast(10_000)

        return SensorSubscriptionProfile(
            rotationVector = needOrientation && hasRotationVector,
            accelerometer = needAccel,
            linearAcceleration = false,
            gravity = false,
            gyroscope = needGyro,
            magnetometer = needMag,
            barometer = needBaro,
            light = needLight,
            proximity = needProx,
            gnss = needGnss,
            captureWaveforms = false,
            uiEmitIntervalMs = 200L,
            powerSaveMode = false,
            imuSamplingPeriodUs = if (needAccel || needGyro || needOrientation) imuPeriodUs else null,
            lowLatency = true,
        )
    }
}

data class RosTopicStats(
    val publishedCount: Long = 0L,
    val measuredHz: Float = 0f,
)

data class RosTelemetryStats(
    val connectionState: RosConnectionState = RosConnectionState.IDLE,
    val isPublishingActive: Boolean = false,
    val isForegroundServiceActive: Boolean = false,
    val activeEndpoint: String = "",
    val totalMessagesSent: Long = 0L,
    val totalHz: Float = 0f,
    val txKBps: Float = 0f,
    val droppedFrames: Long = 0L,
    val reconnectCount: Int = 0,
    val lastError: String? = null,
    val perTopic: Map<RosTopicId, RosTopicStats> = emptyMap(),
)
