package com.pixel7.sensors.domain.math

import com.pixel7.sensors.domain.model.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin unit quaternion (x, y, z, w) representing a 3D orientation rotation.
 * Zero android.* imports for fast JVM unit testing.
 */
data class Quat(
    val x: Float = 0f,
    val y: Float = 0f,
    val z: Float = 0f,
    val w: Float = 1f,
) {
    fun normalized(): Quat {
        val norm = sqrt(x * x + y * y + z * z + w * w)
        if (norm < 1e-6f || !norm.isFinite()) return IDENTITY
        val inv = 1f / norm
        return Quat(x * inv, y * inv, z * inv, w * inv)
    }

    companion object {
        val IDENTITY = Quat(0f, 0f, 0f, 1f)

        /**
         * Builds a normalized unit quaternion from Android TYPE_ROTATION_VECTOR values.
         * Computes missing w >= 0 when sensor delivers only the 3 imaginary components.
         */
        fun fromRotationVector(qx: Float, qy: Float, qz: Float, qw: Float?): Quat {
            val resolvedW = qw ?: sqrt(max(0f, 1f - (qx * qx + qy * qy + qz * qz)))
            return Quat(qx, qy, qz, resolvedW).normalized()
        }
    }
}

/**
 * Robot mounting presets mapping Google Pixel 7 physical device coordinates:
 *   +X_d: Right edge (Power/Volume buttons)
 *   +Y_d: Top edge (Front selfie camera / earpiece)
 *   +Z_d: Out of OLED display glass (-Z_d out rear camera bar)
 *
 * into ROS REP-103 body coordinates (+X Forward, +Y Left, +Z Up) with right-handed det(R) = +1.
 *
 * For each preset, qDeviceFromRos maps a vector from ROS body frame R to Android device frame D:
 *   v_D = R(qDeviceFromRos) * v_R
 *   v_R = R(qDeviceFromRos)^T * v_D
 *   q_WorldFromRos = q_WorldFromDevice * q_DeviceFromRos
 */
enum class RosMountingPreset(
    val shortLabel: String,
    val axisSummary: String,
    val qDeviceFromRos: Quat,
) {
    REP103_FLAT_TOP_FORWARD(
        shortLabel = "Flat REP-103",
        axisSummary = "+X=+Yd(Top)  +Y=-Xd(Left)  +Z=+Zd(Glass)",
        // +90 deg about +Z_d
        qDeviceFromRos = Quat(0f, 0f, INV_SQRT2, INV_SQRT2),
    ),
    REP103_UPRIGHT_REAR_CAM_FORWARD(
        shortLabel = "Upright REP-103",
        axisSummary = "+X=-Zd(Rear)  +Y=-Xd(Left)  +Z=+Yd(Top)",
        // R_{D<-R} = [[0, -1, 0], [0, 0, 1], [-1, 0, 0]]
        qDeviceFromRos = Quat(-0.5f, 0.5f, 0.5f, 0.5f),
    ),
    REP103_LANDSCAPE_REAR_CAM_FORWARD(
        shortLabel = "Landscape REP-103",
        axisSummary = "+X=-Zd(Rear)  +Y=+Yd(Top)  +Z=+Xd(Btns)",
        // +90 deg about +Y_d
        qDeviceFromRos = Quat(0f, INV_SQRT2, 0f, INV_SQRT2),
    ),
    ANDROID_RAW(
        shortLabel = "Raw Android",
        axisSummary = "+X=+Xd(Btns)  +Y=+Yd(Top)  +Z=+Zd(Glass)",
        qDeviceFromRos = Quat.IDENTITY,
    ),
}

private const val INV_SQRT2: Float = 0.70710677f

/**
 * Pure-Kotlin coordinate transforms for ROS 2 / ROS 1 sensor topics (REP-103 / REP-145).
 */
object RosMountingMath {

    /** Hamilton quaternion product: a ⊗ b. */
    fun multiply(a: Quat, b: Quat): Quat = Quat(
        x = a.w * b.x + a.x * b.w + a.y * b.z - a.z * b.y,
        y = a.w * b.y - a.x * b.z + a.y * b.w + a.z * b.x,
        z = a.w * b.z + a.x * b.y - a.y * b.x + a.z * b.w,
        w = a.w * b.w - a.x * b.x - a.y * b.y - a.z * b.z,
    )

    /**
     * Transforms a 3D body-frame sensor vector (accelerometer, gyroscope, magnetometer)
     * from Pixel 7 device frame into the selected ROS mounting frame.
     */
    fun transformVector(v: Vec3, preset: RosMountingPreset): Vec3 = when (preset) {
        RosMountingPreset.REP103_FLAT_TOP_FORWARD -> Vec3(
            x = v.y,
            y = -v.x,
            z = v.z,
        )

        RosMountingPreset.REP103_UPRIGHT_REAR_CAM_FORWARD -> Vec3(
            x = -v.z,
            y = -v.x,
            z = v.y,
        )

        RosMountingPreset.REP103_LANDSCAPE_REAR_CAM_FORWARD -> Vec3(
            x = -v.z,
            y = v.y,
            z = v.x,
        )

        RosMountingPreset.ANDROID_RAW -> v
    }

    /**
     * Transforms Android's World-ENU-from-Device orientation quaternion into
     * ROS World-ENU-from-Body orientation quaternion:
     *   q_{W <- R} = q_{W <- D} ⊗ q_{D <- R}
     */
    fun transformOrientation(qWorldFromDevice: Quat, preset: RosMountingPreset): Quat =
        multiply(qWorldFromDevice.normalized(), preset.qDeviceFromRos).normalized()

    /**
     * Decomposes GNSS Doppler ground speed (m/s) and True-North clockwise bearing (deg)
     * into ROS REP-103 World ENU linear velocity (East = +X, North = +Y, Up = +Z).
     */
    fun gnssSpeedBearingToEnuVelocity(
        speedMps: Float,
        bearingDeg: Float?,
        verticalMps: Float = 0f,
    ): Vec3 {
        if (!speedMps.isFinite() || speedMps <= 0f || bearingDeg == null || !bearingDeg.isFinite()) {
            return Vec3(0f, 0f, if (verticalMps.isFinite()) verticalMps else 0f)
        }
        val rad = bearingDeg.toDouble() * (PI / 180.0)
        return Vec3(
            x = (speedMps * sin(rad)).toFloat(), // East
            y = (speedMps * cos(rad)).toFloat(), // North
            z = if (verticalMps.isFinite()) verticalMps else 0f, // Up
        )
    }
}
