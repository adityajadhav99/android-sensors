package com.pixel7.sensors.domain.math

import com.pixel7.sensors.domain.model.Vec3
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.sqrt

class RosMountingMathTest {

    private val eps = 1e-4f
    private val invSqrt2 = (1.0 / sqrt(2.0)).toFloat()

    @Test
    fun `flat REP-103 preset maps Pixel 7 facing East to ROS ENU identity orientation`() {
        // Android flat face-up with top edge (+Y_d) pointing East (+X_w): -90 deg about +Z_w
        val qWorldFromAndroid = Quat(0f, 0f, -invSqrt2, invSqrt2)
        val qWorldFromRos = RosMountingMath.transformOrientation(
            qWorldFromAndroid,
            RosMountingPreset.REP103_FLAT_TOP_FORWARD,
        )
        assertEquals(0f, qWorldFromRos.x, eps)
        assertEquals(0f, qWorldFromRos.y, eps)
        assertEquals(0f, qWorldFromRos.z, eps)
        assertEquals(1f, qWorldFromRos.w, eps)
    }

    @Test
    fun `flat REP-103 preset maps forward top-edge acceleration and gravity cleanly`() {
        // Phone accelerating forward (+2.5 m/s^2 along +Y_d), stationary gravity +9.80665 on +Z_d
        val androidAccel = Vec3(0f, 2.5f, OrientationMath.STANDARD_GRAVITY)
        val rosAccel = RosMountingMath.transformVector(androidAccel, RosMountingPreset.REP103_FLAT_TOP_FORWARD)
        assertEquals(2.5f, rosAccel.x, eps) // +X_ros Forward
        assertEquals(0f, rosAccel.y, eps)  // +Y_ros Left
        assertEquals(OrientationMath.STANDARD_GRAVITY, rosAccel.z, eps) // +Z_ros Up
    }

    @Test
    fun `upright REP-103 preset puts stationary upright gravity on +Z_ros and rear-cam on +X_ros`() {
        // Stationary Pixel 7 upright portrait: gravity reaction is (0, +9.80665, 0) in device frame
        val androidUpright = Vec3(0f, OrientationMath.STANDARD_GRAVITY, 0f)
        val rosUpright = RosMountingMath.transformVector(androidUpright, RosMountingPreset.REP103_UPRIGHT_REAR_CAM_FORWARD)
        assertEquals(0f, rosUpright.x, eps)
        assertEquals(0f, rosUpright.y, eps)
        assertEquals(OrientationMath.STANDARD_GRAVITY, rosUpright.z, eps)

        // Verify matrix consistency: R(qDeviceFromRos) * v_R == v_D
        val rDeviceFromRos = OrientationMath.quaternionToRotationMatrix(
            qx = RosMountingPreset.REP103_UPRIGHT_REAR_CAM_FORWARD.qDeviceFromRos.x,
            qy = RosMountingPreset.REP103_UPRIGHT_REAR_CAM_FORWARD.qDeviceFromRos.y,
            qz = RosMountingPreset.REP103_UPRIGHT_REAR_CAM_FORWARD.qDeviceFromRos.z,
            qw = RosMountingPreset.REP103_UPRIGHT_REAR_CAM_FORWARD.qDeviceFromRos.w,
        )
        val sampleDevice = Vec3(1.2f, -3.4f, 5.6f)
        val sampleRos = RosMountingMath.transformVector(sampleDevice, RosMountingPreset.REP103_UPRIGHT_REAR_CAM_FORWARD)
        val reconstructedDevice = OrientationMath.transformToWorld(rDeviceFromRos, sampleRos)
        assertEquals(sampleDevice.x, reconstructedDevice.x, eps)
        assertEquals(sampleDevice.y, reconstructedDevice.y, eps)
        assertEquals(sampleDevice.z, reconstructedDevice.z, eps)
    }

    @Test
    fun `landscape REP-103 preset puts ROTATION_90 gravity on +Z_ros and preserves quaternion-vector consistency`() {
        // Stationary landscape ROTATION_90 (power buttons UP): gravity reaction is (+9.80665, 0, 0)
        val androidLand = Vec3(OrientationMath.STANDARD_GRAVITY, 0f, 0f)
        val rosLand = RosMountingMath.transformVector(androidLand, RosMountingPreset.REP103_LANDSCAPE_REAR_CAM_FORWARD)
        assertEquals(0f, rosLand.x, eps)
        assertEquals(0f, rosLand.y, eps)
        assertEquals(OrientationMath.STANDARD_GRAVITY, rosLand.z, eps)

        // Verify R(qDeviceFromRos) * v_R == v_D for all presets
        val sampleDevice = Vec3(-2.1f, 4.3f, 7.8f)
        for (preset in RosMountingPreset.entries) {
            val r = OrientationMath.quaternionToRotationMatrix(
                preset.qDeviceFromRos.x,
                preset.qDeviceFromRos.y,
                preset.qDeviceFromRos.z,
                preset.qDeviceFromRos.w,
            )
            val vRos = RosMountingMath.transformVector(sampleDevice, preset)
            val roundTrip = OrientationMath.transformToWorld(r, vRos)
            assertEquals("X mismatch for $preset", sampleDevice.x, roundTrip.x, eps)
            assertEquals("Y mismatch for $preset", sampleDevice.y, roundTrip.y, eps)
            assertEquals("Z mismatch for $preset", sampleDevice.z, roundTrip.z, eps)
        }
    }

    @Test
    fun `gnss speed and True-North bearing decompose accurately into ROS ENU velocity`() {
        val north = RosMountingMath.gnssSpeedBearingToEnuVelocity(10f, 0f)
        assertEquals(0f, north.x, eps)
        assertEquals(10f, north.y, eps)

        val east = RosMountingMath.gnssSpeedBearingToEnuVelocity(10f, 90f)
        assertEquals(10f, east.x, eps)
        assertEquals(0f, east.y, eps)

        val south = RosMountingMath.gnssSpeedBearingToEnuVelocity(10f, 180f)
        assertEquals(0f, south.x, eps)
        assertEquals(-10f, south.y, eps)

        val west = RosMountingMath.gnssSpeedBearingToEnuVelocity(10f, 270f)
        assertEquals(-10f, west.x, eps)
        assertEquals(0f, west.y, eps)

        val stationary = RosMountingMath.gnssSpeedBearingToEnuVelocity(0f, null)
        assertEquals(0f, stationary.x, eps)
        assertEquals(0f, stationary.y, eps)
    }

    @Test
    fun `Quat fromRotationVector reconstructs missing w component accurately`() {
        val q = Quat.fromRotationVector(0f, 0f, invSqrt2, null)
        assertEquals(0f, q.x, eps)
        assertEquals(0f, q.y, eps)
        assertEquals(invSqrt2, q.z, eps)
        assertEquals(invSqrt2, q.w, eps)
    }
}
