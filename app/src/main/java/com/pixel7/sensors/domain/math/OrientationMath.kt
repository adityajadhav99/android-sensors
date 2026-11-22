package com.pixel7.sensors.domain.math

import com.pixel7.sensors.domain.model.CompassPostureMode
import com.pixel7.sensors.domain.model.DisplayRotation
import com.pixel7.sensors.domain.model.EulerAngles
import com.pixel7.sensors.domain.model.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Pure-Kotlin implementation of Android SensorManager coordinate transforms,
 * verified against AOSP SensorManager.java and Google Pixel 7 (panther) physical axes:
 *   +X: Right edge (Power + Volume buttons)
 *   +Y: Top edge (Selfie camera / earpiece)
 *   +Z: Out of front OLED display glass (-Z out rear camera visor)
 *
 * World frame: ENU (East, Magnetic North, Up).
 * Zero android.* imports so 100% of math executes directly on JVM JUnit tests.
 */
object OrientationMath {

    const val AXIS_X: Int = 1
    const val AXIS_Y: Int = 2
    const val AXIS_Z: Int = 3
    const val AXIS_MINUS_X: Int = AXIS_X or 0x80
    const val AXIS_MINUS_Y: Int = AXIS_Y or 0x80
    const val AXIS_MINUS_Z: Int = AXIS_Z or 0x80

    const val STANDARD_GRAVITY: Float = 9.80665f
    private const val UPRIGHT_ENTER_PITCH_DEG: Float = 75f
    private const val UPRIGHT_EXIT_PITCH_DEG: Float = 65f

    /**
     * Converts a TYPE_ROTATION_VECTOR quaternion into a 3x3 row-major rotation matrix
     * mapping vectors from Device Frame to World ENU Frame (v_world = R * v_device).
     */
    fun quaternionToRotationMatrix(
        qx: Float,
        qy: Float,
        qz: Float,
        qw: Float? = null,
    ): FloatArray {
        val rawW = qw ?: sqrt(max(0f, 1f - (qx * qx + qy * qy + qz * qz)))
        val norm = sqrt(qx * qx + qy * qy + qz * qz + rawW * rawW)
        if (norm < 1e-6f) {
            return identity3x3()
        }
        val x = qx / norm
        val y = qy / norm
        val z = qz / norm
        val w = rawW / norm

        val xx = 2f * x * x
        val yy = 2f * y * y
        val zz = 2f * z * z
        val xy = 2f * x * y
        val xz = 2f * x * z
        val yz = 2f * y * z
        val xw = 2f * x * w
        val yw = 2f * y * w
        val zw = 2f * z * w

        return floatArrayOf(
            1f - yy - zz, xy - zw, xz + yw,
            xy + zw, 1f - xx - zz, yz - xw,
            xz - yw, yz + xw, 1f - xx - yy,
        )
    }

    /**
     * Fallback equivalent to AOSP SensorManager.getRotationMatrix(R, null, gravity, geomagnetic).
     * Returns null when the device is in free-fall or aligned with magnetic pole singularity.
     */
    fun computeRotationMatrixFromGravityAndMag(accel: Vec3, mag: Vec3): FloatArray? {
        val ax = accel.x
        val ay = accel.y
        val az = accel.z
        val normSqA = ax * ax + ay * ay + az * az
        // Free-fall guard (~0.1 g threshold matching AOSP)
        if (normSqA < 0.01f * STANDARD_GRAVITY * STANDARD_GRAVITY) {
            return null
        }

        // H = mag x accel (points approximately East)
        var hx = mag.y * az - mag.z * ay
        var hy = mag.z * ax - mag.x * az
        var hz = mag.x * ay - mag.y * ax
        val normH = sqrt(hx * hx + hy * hy + hz * hz)
        if (normH < 0.1f) {
            return null
        }
        val invH = 1f / normH
        hx *= invH
        hy *= invH
        hz *= invH

        val invA = 1f / sqrt(normSqA)
        val ux = ax * invA
        val uy = ay * invA
        val uz = az * invA

        // M = A x H (horizontal Magnetic North)
        val mx = uy * hz - uz * hy
        val my = uz * hx - ux * hz
        val mz = ux * hy - uy * hx

        return floatArrayOf(
            hx, hy, hz,
            mx, my, mz,
            ux, uy, uz,
        )
    }

    /**
     * Pure-Kotlin equivalent of AOSP SensorManager.remapCoordinateSystem(inR, axisX, axisY, outR).
     * [axisX] specifies which axis of the NEW frame coincides with OLD +X.
     * [axisY] specifies which axis of the NEW frame coincides with OLD +Y.
     */
    fun remapCoordinateSystem(inR: FloatArray, axisX: Int, axisY: Int): FloatArray {
        require(inR.size == 9) { "Expected 3x3 row-major matrix (size 9), got ${inR.size}" }
        val r0 = axisUnitVector(axisX)
        val r1 = axisUnitVector(axisY)
        // Right-handed cross product r2 = r0 x r1
        val r2 = floatArrayOf(
            r0[1] * r1[2] - r0[2] * r1[1],
            r0[2] * r1[0] - r0[0] * r1[2],
            r0[0] * r1[1] - r0[1] * r1[0],
        )
        require(r2[0] != 0f || r2[1] != 0f || r2[2] != 0f) {
            "axisX and axisY must be orthogonal"
        }

        // M has rows r0, r1, r2; compute outR = inR * M
        val m = floatArrayOf(
            r0[0], r0[1], r0[2],
            r1[0], r1[1], r1[2],
            r2[0], r2[1], r2[2],
        )
        val out = FloatArray(9)
        for (row in 0..2) {
            for (col in 0..2) {
                out[row * 3 + col] =
                    inR[row * 3 + 0] * m[0 * 3 + col] +
                    inR[row * 3 + 1] * m[1 * 3 + col] +
                    inR[row * 3 + 2] * m[2 * 3 + col]
            }
        }
        return out
    }

    /**
     * Remaps a raw device-to-world rotation matrix for the active Pixel 7 display rotation
     * and flat vs. upright (camera-sighting) posture, using hysteresis in AUTO mode to
     * avoid Euler gimbal lock near |pitch| = 90 deg.
     */
    fun remapForPosture(
        inR: FloatArray,
        displayRotation: DisplayRotation,
        postureMode: CompassPostureMode,
        previousEffectivePosture: CompassPostureMode = CompassPostureMode.FLAT,
    ): Pair<FloatArray, CompassPostureMode> {
        val flatAxes = flatAxesForDisplay(displayRotation)
        val flatRemapped = remapCoordinateSystem(inR, flatAxes.first, flatAxes.second)
        val flatPitchDeg = abs(radToDeg(getOrientation(flatRemapped).pitchRad))

        val effectivePosture = when (postureMode) {
            CompassPostureMode.FLAT -> CompassPostureMode.FLAT
            CompassPostureMode.UPRIGHT -> CompassPostureMode.UPRIGHT
            CompassPostureMode.AUTO -> {
                if (previousEffectivePosture == CompassPostureMode.UPRIGHT) {
                    if (flatPitchDeg < UPRIGHT_EXIT_PITCH_DEG) CompassPostureMode.FLAT
                    else CompassPostureMode.UPRIGHT
                } else {
                    if (flatPitchDeg > UPRIGHT_ENTER_PITCH_DEG) CompassPostureMode.UPRIGHT
                    else CompassPostureMode.FLAT
                }
            }
        }

        if (effectivePosture == CompassPostureMode.FLAT) {
            return flatRemapped to CompassPostureMode.FLAT
        }
        val uprightAxes = uprightAxesForDisplay(displayRotation)
        return remapCoordinateSystem(inR, uprightAxes.first, uprightAxes.second) to CompassPostureMode.UPRIGHT
    }

    fun flatAxesForDisplay(rotation: DisplayRotation): Pair<Int, Int> = when (rotation) {
        DisplayRotation.ROTATION_0 -> AXIS_X to AXIS_Y
        DisplayRotation.ROTATION_90 -> AXIS_Y to AXIS_MINUS_X
        DisplayRotation.ROTATION_180 -> AXIS_MINUS_X to AXIS_MINUS_Y
        DisplayRotation.ROTATION_270 -> AXIS_MINUS_Y to AXIS_X
    }

    fun uprightAxesForDisplay(rotation: DisplayRotation): Pair<Int, Int> = when (rotation) {
        DisplayRotation.ROTATION_0 -> AXIS_X to AXIS_Z
        DisplayRotation.ROTATION_90 -> AXIS_Z to AXIS_MINUS_X
        DisplayRotation.ROTATION_180 -> AXIS_MINUS_X to AXIS_MINUS_Z
        DisplayRotation.ROTATION_270 -> AXIS_MINUS_Z to AXIS_X
    }

    /**
     * Exact AOSP SensorManager.getOrientation(R, values) formulas for 3x3 matrix R:
     *   azimuth = atan2(R[1], R[4])  -> rotation around -Z_w  [-pi, +pi]
     *   pitch   = asin(-R[7])        -> rotation around -X    [-pi/2, +pi/2] (top edge UP is NEGATIVE)
     *   roll    = atan2(-R[6], R[8]) -> rotation around +Y    [-pi, +pi]     (right edge DOWN is POSITIVE)
     */
    fun getOrientation(r: FloatArray): EulerAngles {
        require(r.size == 9) { "Expected 3x3 row-major matrix (size 9), got ${r.size}" }
        val azimuth = atan2(r[1].toDouble(), r[4].toDouble()).toFloat()
        val pitch = asin((-r[7]).coerceIn(-1f, 1f).toDouble()).toFloat()
        val roll = atan2((-r[6]).toDouble(), r[8].toDouble()).toFloat()
        return EulerAngles(azimuthRad = azimuth, pitchRad = pitch, rollRad = roll)
    }

    /** Normalizes an angle in radians to compass degrees in [0f, 360f). */
    fun normalizeAzimuthDeg(azimuthRad: Float): Float {
        val deg = radToDeg(azimuthRad)
        return normalizeDegrees360(deg)
    }

    fun normalizeDegrees360(deg: Float): Float {
        val mod = ((deg % 360f) + 360f) % 360f
        return if (mod >= 360f) 0f else mod
    }

    /**
     * Converts AOSP raw pitch (top edge UP = negative) to aviation nose-up-positive elevation.
     */
    fun toAviationElevationDeg(rawPitchDeg: Float): Float = -rawPitchDeg

    fun radToDeg(rad: Float): Float = (rad * (180.0 / PI)).toFloat()

    fun vec3RadToDeg(v: Vec3): Vec3 = Vec3(
        x = radToDeg(v.x),
        y = radToDeg(v.y),
        z = radToDeg(v.z),
    )

    /** Transforms a vector from Device frame to World ENU frame: v_world = R * v_device. */
    fun transformToWorld(r: FloatArray, v: Vec3): Vec3 {
        require(r.size == 9) { "Expected 3x3 matrix" }
        return Vec3(
            x = r[0] * v.x + r[1] * v.y + r[2] * v.z,
            y = r[3] * v.x + r[4] * v.y + r[5] * v.z,
            z = r[6] * v.x + r[7] * v.y + r[8] * v.z,
        )
    }

    fun cardinalDirection(headingDeg: Float): String {
        val dirs = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        val idx = ((normalizeDegrees360(headingDeg) + 22.5f) / 45f).toInt() % 8
        return dirs[idx]
    }

    fun identity3x3(): FloatArray = floatArrayOf(
        1f, 0f, 0f,
        0f, 1f, 0f,
        0f, 0f, 1f,
    )

    private fun axisUnitVector(axis: Int): FloatArray {
        val sign = if ((axis and 0x80) != 0) -1f else 1f
        return when (axis and 0x7f) {
            AXIS_X -> floatArrayOf(sign, 0f, 0f)
            AXIS_Y -> floatArrayOf(0f, sign, 0f)
            AXIS_Z -> floatArrayOf(0f, 0f, sign)
            else -> throw IllegalArgumentException("Invalid axis constant: $axis")
        }
    }
}
