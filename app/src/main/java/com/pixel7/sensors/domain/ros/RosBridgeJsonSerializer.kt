package com.pixel7.sensors.domain.ros

import com.pixel7.sensors.domain.math.Quat
import com.pixel7.sensors.domain.math.RosTimeStamp
import com.pixel7.sensors.domain.model.MagneticQuality
import com.pixel7.sensors.domain.model.Vec3
import java.util.Locale

/**
 * Zero-dependency, zero-reflection, NaN-safe rosbridge v2 JSON serializer.
 *
 * Strictly enforces ROS 2 common_interfaces / REP-145 SI units:
 *  - sensor_msgs/msg/Imu: rad/s, m/s^2 (proper acceleration incl. gravity), unit quaternion
 *  - sensor_msgs/msg/MagneticField: Tesla (Android uT * 1e-6)
 *  - sensor_msgs/msg/NavSatFix: WGS84 deg/m + diagonal m^2 covariance
 *  - geometry_msgs/msg/TwistWithCovarianceStamped: ENU m/s + 36-element covariance
 *  - sensor_msgs/msg/FluidPressure: Pascals (Android hPa * 100.0)
 *  - sensor_msgs/msg/Illuminance: Lux
 *  - sensor_msgs/msg/Range: meters (Android cm * 0.01), INFRARED (1)
 *  - tf2_msgs/msg/TFMessage: TransformStamped parent -> child
 *
 * Pure Kotlin (zero android.* imports) for deterministic JVM unit testing.
 */
object RosBridgeJsonSerializer {

    // NavSatStatus constants (ROS 2 sensor_msgs/msg/NavSatStatus)
    const val NAVSAT_STATUS_NO_FIX: Int = -1
    const val NAVSAT_STATUS_FIX: Int = 0
    const val NAVSAT_SERVICE_GPS: Int = 1
    const val NAVSAT_SERVICE_GLONASS: Int = 2
    const val NAVSAT_SERVICE_COMPASS: Int = 4
    const val NAVSAT_SERVICE_GALILEO: Int = 8

    // NavSatFix position_covariance_type
    const val COVARIANCE_TYPE_UNKNOWN: Int = 0
    const val COVARIANCE_TYPE_DIAGONAL_KNOWN: Int = 2

    // Range radiation_type
    const val RANGE_RADIATION_INFRARED: Int = 1

    const val MICROTESLA_TO_TESLA: Double = 1e-6
    const val HPA_TO_PASCALS: Double = 100.0
    const val CM_TO_METERS: Double = 0.01

    fun buildAdvertiseJson(
        topic: String,
        topicId: RosTopicId,
        version: RosProtocolVersion,
    ): String {
        val type = topicId.messageTypeFor(version)
        val sb = StringBuilder(128)
        sb.append("{\"op\":\"advertise\",\"topic\":\"")
        appendEscaped(sb, topic)
        sb.append("\",\"type\":\"")
        appendEscaped(sb, type)
        sb.append("\"}")
        return sb.toString()
    }

    fun buildUnadvertiseJson(topic: String): String {
        val sb = StringBuilder(96)
        sb.append("{\"op\":\"unadvertise\",\"topic\":\"")
        appendEscaped(sb, topic)
        sb.append("\"}")
        return sb.toString()
    }

    fun buildImuPublishJson(
        topic: String,
        frameId: String,
        stamp: RosTimeStamp,
        version: RosProtocolVersion,
        orientation: Quat?,
        orientationStdRad: Float?,
        angularVelocityRadPerSec: Vec3?,
        linearAccelProperMps2: Vec3?,
    ): String {
        val sb = StringBuilder(540)
        sb.append("{\"op\":\"publish\",\"topic\":\"")
        appendEscaped(sb, topic)
        sb.append("\",\"msg\":{")
        appendHeader(sb, stamp, frameId, version)

        val q = orientation?.normalized() ?: Quat.IDENTITY
        sb.append(",\"orientation\":{\"x\":")
        appendDouble(sb, q.x.toDouble())
        sb.append(",\"y\":")
        appendDouble(sb, q.y.toDouble())
        sb.append(",\"z\":")
        appendDouble(sb, q.z.toDouble())
        sb.append(",\"w\":")
        appendDouble(sb, q.w.toDouble())
        sb.append("},\"orientation_covariance\":")
        if (orientation == null) {
            appendUnavailableCov3x3(sb)
        } else {
            val yawVar = if (orientationStdRad != null && orientationStdRad.isFinite() && orientationStdRad > 0f) {
                (orientationStdRad * orientationStdRad).toDouble().coerceIn(1e-4, 1.0)
            } else {
                0.01
            }
            appendDiagCov3x3(sb, 0.0025, 0.0025, yawVar)
        }

        val gyro = angularVelocityRadPerSec ?: Vec3()
        sb.append(",\"angular_velocity\":")
        appendVec3(sb, gyro.x.toDouble(), gyro.y.toDouble(), gyro.z.toDouble())
        sb.append(",\"angular_velocity_covariance\":")
        if (angularVelocityRadPerSec == null) {
            appendUnavailableCov3x3(sb)
        } else {
            // Pixel 7 LSM6DSR/LSM6DSV gyro noise variance (~0.01 rad/s)^2
            appendDiagCov3x3(sb, 0.0001, 0.0001, 0.0001)
        }

        val accel = linearAccelProperMps2 ?: Vec3()
        sb.append(",\"linear_acceleration\":")
        appendVec3(sb, accel.x.toDouble(), accel.y.toDouble(), accel.z.toDouble())
        sb.append(",\"linear_acceleration_covariance\":")
        if (linearAccelProperMps2 == null) {
            appendUnavailableCov3x3(sb)
        } else {
            // Pixel 7 LSM6DSR/LSM6DSV accel noise variance (~0.02 m/s^2)^2
            appendDiagCov3x3(sb, 0.0004, 0.0004, 0.0004)
        }

        sb.append("}}")
        return sb.toString()
    }

    fun buildMagneticFieldPublishJson(
        topic: String,
        frameId: String,
        stamp: RosTimeStamp,
        version: RosProtocolVersion,
        fieldMicroTesla: Vec3,
        quality: MagneticQuality,
    ): String {
        val bxT = fieldMicroTesla.x.toDouble() * MICROTESLA_TO_TESLA
        val byT = fieldMicroTesla.y.toDouble() * MICROTESLA_TO_TESLA
        val bzT = fieldMicroTesla.z.toDouble() * MICROTESLA_TO_TESLA

        // Variance in Tesla^2 (scaled up when interference or low calibration accuracy is detected)
        val varianceT2 = when (quality) {
            MagneticQuality.HIGH -> 1e-12
            MagneticQuality.MEDIUM -> 1e-11
            MagneticQuality.LOW -> 1e-10
            MagneticQuality.UNRELIABLE, MagneticQuality.INTERFERENCE -> 1e-8
        }

        val sb = StringBuilder(300)
        sb.append("{\"op\":\"publish\",\"topic\":\"")
        appendEscaped(sb, topic)
        sb.append("\",\"msg\":{")
        appendHeader(sb, stamp, frameId, version)
        sb.append(",\"magnetic_field\":")
        appendVec3(sb, bxT, byT, bzT)
        sb.append(",\"magnetic_field_covariance\":")
        appendDiagCov3x3(sb, varianceT2, varianceT2, varianceT2)
        sb.append("}}")
        return sb.toString()
    }

    fun buildNavSatFixPublishJson(
        topic: String,
        frameId: String,
        stamp: RosTimeStamp,
        version: RosProtocolVersion,
        hasFix: Boolean,
        serviceBitmask: Int,
        latitudeDeg: Double,
        longitudeDeg: Double,
        altitudeWgs84M: Double?,
        horizontalAccuracyM: Float?,
        verticalAccuracyM: Float?,
    ): String {
        val statusVal = if (hasFix) NAVSAT_STATUS_FIX else NAVSAT_STATUS_NO_FIX
        val resolvedService = if (serviceBitmask > 0) serviceBitmask else NAVSAT_SERVICE_GPS

        val hasHoriz = horizontalAccuracyM != null && horizontalAccuracyM.isFinite() && horizontalAccuracyM > 0f
        val hasVert = verticalAccuracyM != null && verticalAccuracyM.isFinite() && verticalAccuracyM > 0f
        val covType = if (hasHoriz) COVARIANCE_TYPE_DIAGONAL_KNOWN else COVARIANCE_TYPE_UNKNOWN
        val hVar = if (hasHoriz) (horizontalAccuracyM!! * horizontalAccuracyM).toDouble() else 0.0
        val vVar = when {
            hasVert -> (verticalAccuracyM!! * verticalAccuracyM).toDouble()
            hasHoriz -> hVar * 4.0
            else -> 0.0
        }

        val sb = StringBuilder(380)
        sb.append("{\"op\":\"publish\",\"topic\":\"")
        appendEscaped(sb, topic)
        sb.append("\",\"msg\":{")
        appendHeader(sb, stamp, frameId, version)
        sb.append(",\"status\":{\"status\":")
        sb.append(statusVal)
        sb.append(",\"service\":")
        sb.append(resolvedService)
        sb.append("},\"latitude\":")
        appendDouble(sb, latitudeDeg, "%.8f")
        sb.append(",\"longitude\":")
        appendDouble(sb, longitudeDeg, "%.8f")
        sb.append(",\"altitude\":")
        appendDouble(sb, altitudeWgs84M ?: 0.0, "%.3f")
        sb.append(",\"position_covariance\":")
        appendDiagCov3x3(sb, hVar, hVar, vVar)
        sb.append(",\"position_covariance_type\":")
        sb.append(covType)
        sb.append("}}")
        return sb.toString()
    }

    fun buildGnssVelocityPublishJson(
        topic: String,
        frameId: String,
        stamp: RosTimeStamp,
        version: RosProtocolVersion,
        enuVelocityMps: Vec3,
        speedAccuracyMps: Float?,
    ): String {
        val speedVar = if (speedAccuracyMps != null && speedAccuracyMps.isFinite() && speedAccuracyMps > 0f) {
            (speedAccuracyMps * speedAccuracyMps).toDouble()
        } else {
            0.25
        }
        val sb = StringBuilder(480)
        sb.append("{\"op\":\"publish\",\"topic\":\"")
        appendEscaped(sb, topic)
        sb.append("\",\"msg\":{")
        appendHeader(sb, stamp, frameId, version)
        sb.append(",\"twist\":{\"twist\":{\"linear\":")
        appendVec3(sb, enuVelocityMps.x.toDouble(), enuVelocityMps.y.toDouble(), enuVelocityMps.z.toDouble())
        sb.append(",\"angular\":{\"x\":0.0,\"y\":0.0,\"z\":0.0}},\"covariance\":[")
        // 6x6 row-major covariance matrix (36 doubles); linear xyz diagonal populated, angular unknown (0)
        for (idx in 0 until 36) {
            if (idx > 0) sb.append(',')
            val v = when (idx) {
                0, 7 -> speedVar
                14 -> speedVar * 4.0
                else -> 0.0
            }
            appendDouble(sb, v)
        }
        sb.append("]}}}")
        return sb.toString()
    }

    fun buildFluidPressurePublishJson(
        topic: String,
        frameId: String,
        stamp: RosTimeStamp,
        version: RosProtocolVersion,
        pressureHpa: Float,
    ): String {
        val pressurePa = pressureHpa.toDouble() * HPA_TO_PASCALS
        val sb = StringBuilder(200)
        sb.append("{\"op\":\"publish\",\"topic\":\"")
        appendEscaped(sb, topic)
        sb.append("\",\"msg\":{")
        appendHeader(sb, stamp, frameId, version)
        sb.append(",\"fluid_pressure\":")
        appendDouble(sb, pressurePa, "%.2f")
        sb.append(",\"variance\":1.0}}")
        return sb.toString()
    }

    fun buildIlluminancePublishJson(
        topic: String,
        frameId: String,
        stamp: RosTimeStamp,
        version: RosProtocolVersion,
        lux: Float,
    ): String {
        val sb = StringBuilder(190)
        sb.append("{\"op\":\"publish\",\"topic\":\"")
        appendEscaped(sb, topic)
        sb.append("\",\"msg\":{")
        appendHeader(sb, stamp, frameId, version)
        sb.append(",\"illuminance\":")
        appendDouble(sb, lux.toDouble(), "%.2f")
        sb.append(",\"variance\":0.0}}")
        return sb.toString()
    }

    fun buildProximityRangePublishJson(
        topic: String,
        frameId: String,
        stamp: RosTimeStamp,
        version: RosProtocolVersion,
        distanceCm: Float,
        maxRangeCm: Float,
    ): String {
        val rangeM = distanceCm.toDouble() * CM_TO_METERS
        val maxRangeM = maxRangeCm.toDouble() * CM_TO_METERS
        val sb = StringBuilder(240)
        sb.append("{\"op\":\"publish\",\"topic\":\"")
        appendEscaped(sb, topic)
        sb.append("\",\"msg\":{")
        appendHeader(sb, stamp, frameId, version)
        sb.append(",\"radiation_type\":")
        sb.append(RANGE_RADIATION_INFRARED)
        sb.append(",\"field_of_view\":0.5236,\"min_range\":0.0,\"max_range\":")
        appendDouble(sb, maxRangeM, "%.4f")
        sb.append(",\"range\":")
        appendDouble(sb, rangeM, "%.4f")
        sb.append("}}")
        return sb.toString()
    }

    fun buildTfOrientationPublishJson(
        topic: String,
        parentFrameId: String,
        childFrameId: String,
        stamp: RosTimeStamp,
        version: RosProtocolVersion,
        orientation: Quat,
    ): String {
        val q = orientation.normalized()
        val sb = StringBuilder(300)
        sb.append("{\"op\":\"publish\",\"topic\":\"")
        appendEscaped(sb, topic)
        sb.append("\",\"msg\":{\"transforms\":[{")
        appendHeader(sb, stamp, parentFrameId, version)
        sb.append(",\"child_frame_id\":\"")
        appendEscaped(sb, childFrameId)
        sb.append("\",\"transform\":{\"translation\":{\"x\":0.0,\"y\":0.0,\"z\":0.0},\"rotation\":{\"x\":")
        appendDouble(sb, q.x.toDouble())
        sb.append(",\"y\":")
        appendDouble(sb, q.y.toDouble())
        sb.append(",\"z\":")
        appendDouble(sb, q.z.toDouble())
        sb.append(",\"w\":")
        appendDouble(sb, q.w.toDouble())
        sb.append("}}}]}}")
        return sb.toString()
    }

    private fun appendHeader(
        sb: StringBuilder,
        stamp: RosTimeStamp,
        frameId: String,
        version: RosProtocolVersion,
    ) {
        sb.append("\"header\":{")
        if (version == RosProtocolVersion.ROS1) {
            sb.append("\"seq\":0,\"stamp\":{\"secs\":")
            sb.append(stamp.sec)
            sb.append(",\"nsecs\":")
            sb.append(stamp.nanosec)
            sb.append("},\"frame_id\":\"")
        } else {
            sb.append("\"stamp\":{\"sec\":")
            sb.append(stamp.sec)
            sb.append(",\"nanosec\":")
            sb.append(stamp.nanosec)
            sb.append("},\"frame_id\":\"")
        }
        appendEscaped(sb, frameId)
        sb.append("\"}")
    }

    private fun appendVec3(sb: StringBuilder, x: Double, y: Double, z: Double) {
        sb.append("{\"x\":")
        appendDouble(sb, x)
        sb.append(",\"y\":")
        appendDouble(sb, y)
        sb.append(",\"z\":")
        appendDouble(sb, z)
        sb.append('}')
    }

    private fun appendDiagCov3x3(sb: StringBuilder, d0: Double, d1: Double, d2: Double) {
        sb.append('[')
        appendDouble(sb, d0)
        sb.append(",0.0,0.0,0.0,")
        appendDouble(sb, d1)
        sb.append(",0.0,0.0,0.0,")
        appendDouble(sb, d2)
        sb.append(']')
    }

    private fun appendUnavailableCov3x3(sb: StringBuilder) {
        sb.append("[-1.0,0.0,0.0,0.0,0.0,0.0,0.0,0.0,0.0]")
    }

    private fun appendDouble(sb: StringBuilder, value: Double, fmt: String? = null) {
        val safe = if (value.isFinite()) value else 0.0
        val clean = if (safe == -0.0) 0.0 else safe
        if (fmt != null) {
            sb.append(String.format(Locale.US, fmt, clean))
        } else {
            // Preserve precision for Tesla values (~1e-5) while keeping JSON compact
            sb.append(String.format(Locale.US, "%.8g", clean))
        }
    }

    private fun appendEscaped(sb: StringBuilder, text: String) {
        for (ch in text) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code >= 0x20) sb.append(ch)
            }
        }
    }
}
