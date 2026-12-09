package com.pixel7.sensors.domain.ros

import com.pixel7.sensors.domain.math.Quat
import com.pixel7.sensors.domain.math.RosTimeStamp
import com.pixel7.sensors.domain.model.MagneticQuality
import com.pixel7.sensors.domain.model.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RosBridgeJsonSerializerTest {

    private val stamp = RosTimeStamp(sec = 1_732_285_969L, nanosec = 123_456_789L)

    private fun extractNumber(json: String, field: String): Double {
        val match = Regex("\"$field\":\\s*([-+]?[0-9]*\\.?[0-9]+(?:[eE][-+]?[0-9]+)?)").find(json)
            ?: throw AssertionError("Numeric field '$field' not found in JSON: $json")
        return match.groupValues[1].toDouble()
    }

    @Test
    fun `advertise emits ROS 2 vs ROS 1 type strings accurately`() {
        val ros2 = RosBridgeJsonSerializer.buildAdvertiseJson(
            topic = "/pixel7/imu/data",
            topicId = RosTopicId.IMU_DATA,
            version = RosProtocolVersion.ROS2,
        )
        assertTrue(ros2.contains("\"op\":\"advertise\""))
        assertTrue(ros2.contains("\"type\":\"sensor_msgs/msg/Imu\""))

        val ros1 = RosBridgeJsonSerializer.buildAdvertiseJson(
            topic = "/pixel7/imu/data",
            topicId = RosTopicId.IMU_DATA,
            version = RosProtocolVersion.ROS1,
        )
        assertTrue(ros1.contains("\"type\":\"sensor_msgs/Imu\""))
    }

    @Test
    fun `imu json carries proper acceleration unit quaternion and REP-145 unavailable covariance`() {
        val json = RosBridgeJsonSerializer.buildImuPublishJson(
            topic = "/pixel7/imu/data",
            frameId = "pixel7_imu_link",
            stamp = stamp,
            version = RosProtocolVersion.ROS2,
            orientation = null,
            orientationStdRad = null,
            angularVelocityRadPerSec = Vec3(0.01f, -0.02f, 0.03f),
            linearAccelProperMps2 = Vec3(0f, 0f, 9.80665f),
        )
        assertTrue(json.contains("\"op\":\"publish\""))
        assertTrue(json.contains("\"sec\":1732285969,\"nanosec\":123456789"))
        assertTrue(json.contains("\"orientation_covariance\":[-1.0,0.0,0.0,0.0,0.0,0.0,0.0,0.0,0.0]"))
        assertTrue(json.contains("9.80665"))
        assertFalse(json.contains("NaN"))
    }

    @Test
    fun `magnetic field converts microtesla to Tesla and barometer converts hPa to Pascals`() {
        val magJson = RosBridgeJsonSerializer.buildMagneticFieldPublishJson(
            topic = "/pixel7/imu/mag",
            frameId = "pixel7_imu_link",
            stamp = stamp,
            version = RosProtocolVersion.ROS2,
            fieldMicroTesla = Vec3(25.0f, 0f, -40.0f),
            quality = MagneticQuality.HIGH,
        )
        assertEquals(2.5e-5, extractNumber(magJson, "x"), 1e-10)
        assertEquals(0.0, extractNumber(magJson, "y"), 1e-10)
        assertEquals(-4.0e-5, extractNumber(magJson, "z"), 1e-10)

        val baroJson = RosBridgeJsonSerializer.buildFluidPressurePublishJson(
            topic = "/pixel7/baro/pressure",
            frameId = "pixel7_imu_link",
            stamp = stamp,
            version = RosProtocolVersion.ROS2,
            pressureHpa = 1013.25f,
        )
        assertEquals(101325.0, extractNumber(baroJson, "fluid_pressure"), 1e-2)
    }

    @Test
    fun `proximity converts cm to meters illuminance emits lux and navsatfix populates diagonal covariance`() {
        val rangeJson = RosBridgeJsonSerializer.buildProximityRangePublishJson(
            topic = "/pixel7/env/proximity",
            frameId = "pixel7_imu_link",
            stamp = stamp,
            version = RosProtocolVersion.ROS2,
            distanceCm = 5.0f,
            maxRangeCm = 5.0f,
        )
        assertTrue(rangeJson.contains("\"radiation_type\":1"))
        assertEquals(0.05, extractNumber(rangeJson, "range"), 1e-5)
        assertEquals(0.05, extractNumber(rangeJson, "max_range"), 1e-5)

        val luxJson = RosBridgeJsonSerializer.buildIlluminancePublishJson(
            topic = "/pixel7/env/illuminance",
            frameId = "pixel7_imu_link",
            stamp = stamp,
            version = RosProtocolVersion.ROS2,
            lux = 425.5f,
        )
        assertEquals(425.5, extractNumber(luxJson, "illuminance"), 1e-2)

        val gpsJson = RosBridgeJsonSerializer.buildNavSatFixPublishJson(
            topic = "/pixel7/gps/fix",
            frameId = "pixel7_imu_link",
            stamp = stamp,
            version = RosProtocolVersion.ROS2,
            hasFix = true,
            serviceBitmask = RosBridgeJsonSerializer.NAVSAT_SERVICE_GPS or RosBridgeJsonSerializer.NAVSAT_SERVICE_GALILEO,
            latitudeDeg = 37.4220,
            longitudeDeg = -122.0841,
            altitudeWgs84M = 32.5,
            horizontalAccuracyM = 3.0f,
            verticalAccuracyM = 4.0f,
        )
        assertTrue(gpsJson.contains("\"status\":0,\"service\":9"))
        assertTrue(gpsJson.contains("\"position_covariance_type\":2"))
        assertEquals(37.4220, extractNumber(gpsJson, "latitude"), 1e-6)
        assertEquals(-122.0841, extractNumber(gpsJson, "longitude"), 1e-6)
        assertEquals(32.5, extractNumber(gpsJson, "altitude"), 1e-3)
    }

    @Test
    fun `gnss velocity emits 36-element covariance and ENU linear velocity`() {
        val velJson = RosBridgeJsonSerializer.buildGnssVelocityPublishJson(
            topic = "/pixel7/gps/vel",
            frameId = "odom",
            stamp = stamp,
            version = RosProtocolVersion.ROS2,
            enuVelocityMps = Vec3(3.0f, 4.0f, 0f),
            speedAccuracyMps = 0.5f,
        )
        assertEquals(3.0, extractNumber(velJson, "x"), 1e-5)
        assertEquals(4.0, extractNumber(velJson, "y"), 1e-5)
        val covMatch = Regex("\"covariance\":\\[([^\\]]+)\\]").find(velJson)
            ?: throw AssertionError("Missing covariance array: $velJson")
        val elements = covMatch.groupValues[1].split(',')
        assertEquals(36, elements.size)
        assertEquals(0.25, elements[0].toDouble(), 1e-6)
        assertEquals(0.25, elements[7].toDouble(), 1e-6)
        assertEquals(1.0, elements[14].toDouble(), 1e-6)
    }

    @Test
    fun `tf message uses ROS 1 secs nsecs header format and sanitizes NaN values`() {
        val tfJson = RosBridgeJsonSerializer.buildTfOrientationPublishJson(
            topic = "/tf",
            parentFrameId = "odom",
            childFrameId = "pixel7_imu_link",
            stamp = stamp,
            version = RosProtocolVersion.ROS1,
            orientation = Quat(Float.NaN, 0f, 0f, 1f),
        )
        assertTrue(tfJson.contains("\"seq\":0,\"stamp\":{\"secs\":1732285969,\"nsecs\":123456789}"))
        assertTrue(tfJson.contains("\"child_frame_id\":\"pixel7_imu_link\""))
        assertFalse(tfJson.contains("NaN"))
        assertFalse(tfJson.contains("Infinity"))
    }
}
