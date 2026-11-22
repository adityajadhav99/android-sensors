package com.pixel7.sensors.domain.math

import com.pixel7.sensors.domain.model.CompassPostureMode
import com.pixel7.sensors.domain.model.DisplayRotation
import com.pixel7.sensors.domain.model.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class OrientationMathTest {

    private val tol = 0.05f

    private fun degToRad(deg: Double): Float = (deg * PI / 180.0).toFloat()

    @Test
    fun `T1 flat face-up pointing Magnetic North yields 0 azimuth 0 pitch 0 roll`() {
        val r = OrientationMath.identity3x3()
        val e = OrientationMath.getOrientation(r)
        assertEquals(0f, OrientationMath.normalizeAzimuthDeg(e.azimuthRad), tol)
        assertEquals(0f, OrientationMath.radToDeg(e.pitchRad), tol)
        assertEquals(0f, OrientationMath.radToDeg(e.rollRad), tol)
    }

    @Test
    fun `T2 flat face-up rotated 90 deg CW pointing East yields 90 deg azimuth`() {
        // Columns: +X_d = South (0,-1,0), +Y_d = East (1,0,0), +Z_d = Up (0,0,1)
        val r = floatArrayOf(
            0f, 1f, 0f,
            -1f, 0f, 0f,
            0f, 0f, 1f,
        )
        val e = OrientationMath.getOrientation(r)
        assertEquals(90f, OrientationMath.normalizeAzimuthDeg(e.azimuthRad), tol)
        assertEquals(0f, OrientationMath.radToDeg(e.pitchRad), tol)
        assertEquals(0f, OrientationMath.radToDeg(e.rollRad), tol)
    }

    @Test
    fun `T3 flat face-up pointing South yields 180 deg azimuth`() {
        val r = floatArrayOf(
            -1f, 0f, 0f,
            0f, -1f, 0f,
            0f, 0f, 1f,
        )
        val e = OrientationMath.getOrientation(r)
        assertEquals(180f, OrientationMath.normalizeAzimuthDeg(e.azimuthRad), tol)
    }

    @Test
    fun `T4 flat face-up pointing West yields 270 deg azimuth`() {
        val r = floatArrayOf(
            0f, -1f, 0f,
            1f, 0f, 0f,
            0f, 0f, 1f,
        )
        val e = OrientationMath.getOrientation(r)
        assertEquals(270f, OrientationMath.normalizeAzimuthDeg(e.azimuthRad), tol)
    }

    @Test
    fun `T5 tilting Pixel 7 top edge UP 30 deg produces NEGATIVE raw pitch and POSITIVE elevation`() {
        val c = cos(degToRad(30.0))
        val s = sin(degToRad(30.0))
        // Columns: X=(1,0,0), Y=(0,cos30,+sin30), Z=(0,-sin30,cos30)
        val r = floatArrayOf(
            1f, 0f, 0f,
            0f, c, -s,
            0f, s, c,
        )
        val e = OrientationMath.getOrientation(r)
        val rawPitchDeg = OrientationMath.radToDeg(e.pitchRad)
        assertEquals(0f, OrientationMath.normalizeAzimuthDeg(e.azimuthRad), tol)
        assertEquals(-30f, rawPitchDeg, tol)
        assertEquals(30f, OrientationMath.toAviationElevationDeg(rawPitchDeg), tol)
        assertEquals(0f, OrientationMath.radToDeg(e.rollRad), tol)
    }

    @Test
    fun `T6 tilting Pixel 7 top edge DOWN 30 deg produces POSITIVE raw pitch`() {
        val c = cos(degToRad(30.0))
        val s = sin(degToRad(30.0))
        val r = floatArrayOf(
            1f, 0f, 0f,
            0f, c, s,
            0f, -s, c,
        )
        val e = OrientationMath.getOrientation(r)
        assertEquals(30f, OrientationMath.radToDeg(e.pitchRad), tol)
    }

    @Test
    fun `T7 tilting right button edge DOWN 30 deg produces POSITIVE roll`() {
        val c = cos(degToRad(30.0))
        val s = sin(degToRad(30.0))
        // Columns: X=(cos30,0,-sin30), Y=(0,1,0), Z=(+sin30,0,cos30)
        val r = floatArrayOf(
            c, 0f, s,
            0f, 1f, 0f,
            -s, 0f, c,
        )
        val e = OrientationMath.getOrientation(r)
        assertEquals(0f, OrientationMath.radToDeg(e.pitchRad), tol)
        assertEquals(30f, OrientationMath.radToDeg(e.rollRad), tol)
    }

    @Test
    fun `T8 tilting left edge DOWN 30 deg produces NEGATIVE roll`() {
        val c = cos(degToRad(30.0))
        val s = sin(degToRad(30.0))
        val r = floatArrayOf(
            c, 0f, -s,
            0f, 1f, 0f,
            s, 0f, c,
        )
        val e = OrientationMath.getOrientation(r)
        assertEquals(-30f, OrientationMath.radToDeg(e.rollRad), tol)
    }

    @Test
    fun `landscape ROTATION_90 remaps screen top buttons pointing North to 0 deg azimuth`() {
        // Pixel 7 rotated 90 deg CCW flat on table so power/volume buttons (+X_d) point North (0,1,0)
        // and selfie camera (+Y_d) points West (-1,0,0)
        val inR = floatArrayOf(
            0f, -1f, 0f,
            1f, 0f, 0f,
            0f, 0f, 1f,
        )
        val (outR, posture) = OrientationMath.remapForPosture(
            inR = inR,
            displayRotation = DisplayRotation.ROTATION_90,
            postureMode = CompassPostureMode.FLAT,
        )
        val e = OrientationMath.getOrientation(outR)
        assertEquals(CompassPostureMode.FLAT, posture)
        assertEquals(0f, OrientationMath.normalizeAzimuthDeg(e.azimuthRad), tol)
        assertEquals(0f, OrientationMath.radToDeg(e.pitchRad), tol)
        assertEquals(0f, OrientationMath.radToDeg(e.rollRad), tol)
    }

    @Test
    fun `landscape ROTATION_270 remaps screen top left edge pointing North to 0 deg azimuth`() {
        // Pixel 7 rotated 90 deg CW flat so +X_d (buttons, now bottom) points South (0,-1,0)
        // and +Y_d (camera, now right) points East (1,0,0)
        val inR = floatArrayOf(
            0f, 1f, 0f,
            -1f, 0f, 0f,
            0f, 0f, 1f,
        )
        val (outR, _) = OrientationMath.remapForPosture(
            inR = inR,
            displayRotation = DisplayRotation.ROTATION_270,
            postureMode = CompassPostureMode.FLAT,
        )
        val e = OrientationMath.getOrientation(outR)
        assertEquals(0f, OrientationMath.normalizeAzimuthDeg(e.azimuthRad), tol)
    }

    @Test
    fun `upright camera sighting portrait pointing rear camera North yields 0 deg azimuth without gimbal lock`() {
        // Upright vertical portrait: +X_d=East(1,0,0), +Y_d=Up(0,0,1), +Z_d=South(0,-1,0) => -Z_d (camera) points North!
        val inR = floatArrayOf(
            1f, 0f, 0f,
            0f, 0f, -1f,
            0f, 1f, 0f,
        )
        val (outR, posture) = OrientationMath.remapForPosture(
            inR = inR,
            displayRotation = DisplayRotation.ROTATION_0,
            postureMode = CompassPostureMode.AUTO,
            previousEffectivePosture = CompassPostureMode.FLAT,
        )
        val e = OrientationMath.getOrientation(outR)
        assertEquals(CompassPostureMode.UPRIGHT, posture)
        assertEquals(0f, OrientationMath.normalizeAzimuthDeg(e.azimuthRad), tol)
        assertEquals(0f, OrientationMath.radToDeg(e.pitchRad), tol)
        assertEquals(0f, OrientationMath.radToDeg(e.rollRad), tol)
    }

    @Test
    fun `upright camera sighting landscape ROTATION_90 pointing rear camera North yields 0 deg azimuth`() {
        // Landscape 90 CCW upright: +X_d(buttons)=Up(0,0,1), +Y_d(cam)=West(-1,0,0), +Z_d(screen)=South(0,-1,0)
        val inR = floatArrayOf(
            0f, -1f, 0f,
            0f, 0f, -1f,
            1f, 0f, 0f,
        )
        val (outR, posture) = OrientationMath.remapForPosture(
            inR = inR,
            displayRotation = DisplayRotation.ROTATION_90,
            postureMode = CompassPostureMode.UPRIGHT,
        )
        val e = OrientationMath.getOrientation(outR)
        assertEquals(CompassPostureMode.UPRIGHT, posture)
        assertEquals(0f, OrientationMath.normalizeAzimuthDeg(e.azimuthRad), tol)
    }

    @Test
    fun `quaternion rotation around -Z by 90 deg matches East heading`() {
        // Rotation around -Z by 90 deg (i.e. +Z by -90 deg): qz = sin(-45 deg), qw = cos(-45 deg)
        val half = degToRad(-45.0)
        val r = OrientationMath.quaternionToRotationMatrix(0f, 0f, sin(half), cos(half))
        val e = OrientationMath.getOrientation(r)
        assertEquals(90f, OrientationMath.normalizeAzimuthDeg(e.azimuthRad), tol)
    }

    @Test
    fun `accel and mag fallback matrix matches flat North and guards free fall`() {
        // Flat face-up pointing North in Northern Hemisphere: accel=(0,0,+9.81), mag=(0,+25,-40)
        val r = OrientationMath.computeRotationMatrixFromGravityAndMag(
            accel = Vec3(0f, 0f, 9.80665f),
            mag = Vec3(0f, 25f, -40f),
        )
        assertNotNull(r)
        val e = OrientationMath.getOrientation(r!!)
        assertEquals(0f, OrientationMath.normalizeAzimuthDeg(e.azimuthRad), tol)
        assertEquals(0f, OrientationMath.radToDeg(e.pitchRad), tol)
        assertEquals(0f, OrientationMath.radToDeg(e.rollRad), tol)

        // Free-fall should return null safely
        val freeFall = OrientationMath.computeRotationMatrixFromGravityAndMag(
            accel = Vec3(0f, 0f, 0f),
            mag = Vec3(0f, 25f, -40f),
        )
        assertNull(freeFall)
    }
}
