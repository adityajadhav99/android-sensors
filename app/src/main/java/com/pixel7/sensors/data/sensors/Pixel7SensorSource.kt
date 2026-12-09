package com.pixel7.sensors.data.sensors

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import com.pixel7.sensors.domain.model.HardwareSensorInfo
import com.pixel7.sensors.domain.model.SensorHardwareNames
import com.pixel7.sensors.domain.model.SensorSubscriptionProfile
import com.pixel7.sensors.domain.model.Vec3
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

sealed interface RawSensorEvent {
    data class RotationVector(
        val qx: Float,
        val qy: Float,
        val qz: Float,
        val qw: Float?,
        val estimatedAccuracyRad: Float?,
        val timestampNs: Long,
    ) : RawSensorEvent

    data class Accelerometer(val vec: Vec3, val timestampNs: Long) : RawSensorEvent
    data class LinearAcceleration(val vec: Vec3, val timestampNs: Long) : RawSensorEvent
    data class Gravity(val vec: Vec3, val timestampNs: Long) : RawSensorEvent
    data class Gyroscope(val vec: Vec3, val timestampNs: Long) : RawSensorEvent
    data class MagneticField(val vec: Vec3, val accuracy: Int, val timestampNs: Long) : RawSensorEvent
    data class MagneticAccuracy(val accuracy: Int) : RawSensorEvent
    data class Pressure(val hpa: Float, val timestampNs: Long) : RawSensorEvent
    data class AmbientLight(val lux: Float, val timestampNs: Long) : RawSensorEvent
    data class Proximity(val distanceCm: Float, val maxRangeCm: Float, val timestampNs: Long) : RawSensorEvent
}

data class SensorHardwareAvailability(
    val hasRotationVector: Boolean,
    val hasAccelerometer: Boolean,
    val hasLinearAcceleration: Boolean,
    val hasGravity: Boolean,
    val hasGyroscope: Boolean,
    val hasMagnetometer: Boolean,
    val hasBarometer: Boolean,
    val hasLight: Boolean,
    val hasProximity: Boolean,
)

/**
 * Hardware SensorManager adapter optimized for Google Pixel 7 (panther):
 *   - Supports both LSM6DSV / LSM6DSR 6-axis IMU & ICP20100 / ICP10101 barometer revisions
 *   - Profile-driven selective registration: powers ONLY sensors needed by active consumers
 *   - Hardware FIFO batching (maxReportLatencyUs > 0) leverages Tensor G2 Context Hub (CHRE)
 *     in normal UI viewing, and switches to lowLatency (0 us report latency) when ROS streaming
 *   - Strictly honors the Android 12+ <= 200 Hz rate cap (samplingPeriodUs >= 5_000 us)
 *   - Unregisters 100% of listeners immediately when collection stops
 */
class Pixel7SensorSource(context: Context) {

    private val sensorManager: SensorManager =
        context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    fun checkAvailability(): SensorHardwareAvailability = SensorHardwareAvailability(
        hasRotationVector = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) != null,
        hasAccelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null,
        hasLinearAcceleration = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION) != null,
        hasGravity = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY) != null,
        hasGyroscope = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null,
        hasMagnetometer = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD) != null,
        hasBarometer = sensorManager.getDefaultSensor(Sensor.TYPE_PRESSURE) != null,
        hasLight = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT) != null,
        hasProximity = sensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY) != null,
    )

    fun readHardwareNames(): SensorHardwareNames = SensorHardwareNames(
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.name ?: "Accelerometer",
        gyroscope = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.name ?: "Gyroscope",
        magnetometer = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)?.name ?: "Magnetometer",
        barometer = sensorManager.getDefaultSensor(Sensor.TYPE_PRESSURE)?.name ?: "Barometer",
        ambientLight = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT)?.name ?: "Ambient Light",
        proximity = sensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.name ?: "Proximity",
    )

    fun observeSensors(profile: SensorSubscriptionProfile): Flow<RawSensorEvent> = callbackFlow {
        if (profile.activeSensorChannelCount == 0) {
            awaitClose {}
            return@callbackFlow
        }

        val handlerThread = HandlerThread("Pixel7SensorThread").apply { start() }
        val handler = Handler(handlerThread.looper)

        val ecoScale = if (profile.powerSaveMode) 2 else 1
        val requestedImuPeriodUs = profile.imuSamplingPeriodUs
            ?.coerceAtLeast(SensorSubscriptionProfile.MIN_SAFE_SAMPLING_PERIOD_US)

        val imuPeriodUs = (requestedImuPeriodUs ?: PERIOD_IMU_US) * ecoScale
        val rotPeriodUs = minOf(PERIOD_ROT_VEC_US * ecoScale, imuPeriodUs)
            .coerceAtLeast(SensorSubscriptionProfile.MIN_SAFE_SAMPLING_PERIOD_US)
        val magPeriodUs = PERIOD_MAG_US * ecoScale
        val baroPeriodUs = PERIOD_BARO_US * ecoScale
        val envPeriodUs = PERIOD_ENV_US * ecoScale

        fun batchLatency(periodUs: Int): Int = if (profile.lowLatency) 0 else periodUs

        val rotVec = if (profile.rotationVector) sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) else null
        val accel = if (profile.accelerometer) sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) else null
        val linearAccel = if (profile.linearAcceleration) sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION) else null
        val gravity = if (profile.gravity) sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY) else null
        val gyro = if (profile.gyroscope) sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE) else null
        val mag = if (profile.magnetometer) sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD) else null
        val pressure = if (profile.barometer) sensorManager.getDefaultSensor(Sensor.TYPE_PRESSURE) else null
        val light = if (profile.light) sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT) else null
        val proximity = if (profile.proximity) sensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY) else null

        val proximityMaxRange = proximity?.maximumRange ?: 5f
        var currentMagAccuracy = SensorManager.SENSOR_STATUS_UNRELIABLE

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val v = event.values
                when (event.sensor.type) {
                    Sensor.TYPE_ROTATION_VECTOR -> {
                        if (v.size >= 3) {
                            val qw = if (v.size >= 4) v[3] else null
                            val acc = if (v.size >= 5 && v[4] >= 0f) v[4] else null
                            trySend(
                                RawSensorEvent.RotationVector(
                                    qx = v[0],
                                    qy = v[1],
                                    qz = v[2],
                                    qw = qw,
                                    estimatedAccuracyRad = acc,
                                    timestampNs = event.timestamp,
                                ),
                            )
                        }
                    }

                    Sensor.TYPE_ACCELEROMETER -> {
                        if (v.size >= 3) {
                            trySend(RawSensorEvent.Accelerometer(Vec3(v[0], v[1], v[2]), event.timestamp))
                        }
                    }

                    Sensor.TYPE_LINEAR_ACCELERATION -> {
                        if (v.size >= 3) {
                            trySend(RawSensorEvent.LinearAcceleration(Vec3(v[0], v[1], v[2]), event.timestamp))
                        }
                    }

                    Sensor.TYPE_GRAVITY -> {
                        if (v.size >= 3) {
                            trySend(RawSensorEvent.Gravity(Vec3(v[0], v[1], v[2]), event.timestamp))
                        }
                    }

                    Sensor.TYPE_GYROSCOPE -> {
                        if (v.size >= 3) {
                            trySend(RawSensorEvent.Gyroscope(Vec3(v[0], v[1], v[2]), event.timestamp))
                        }
                    }

                    Sensor.TYPE_MAGNETIC_FIELD -> {
                        if (v.size >= 3) {
                            currentMagAccuracy = event.accuracy
                            trySend(
                                RawSensorEvent.MagneticField(
                                    vec = Vec3(v[0], v[1], v[2]),
                                    accuracy = currentMagAccuracy,
                                    timestampNs = event.timestamp,
                                ),
                            )
                        }
                    }

                    Sensor.TYPE_PRESSURE -> {
                        if (v.isNotEmpty()) {
                            trySend(RawSensorEvent.Pressure(v[0], event.timestamp))
                        }
                    }

                    Sensor.TYPE_LIGHT -> {
                        if (v.isNotEmpty()) {
                            trySend(RawSensorEvent.AmbientLight(v[0], event.timestamp))
                        }
                    }

                    Sensor.TYPE_PROXIMITY -> {
                        if (v.isNotEmpty()) {
                            trySend(RawSensorEvent.Proximity(v[0], proximityMaxRange, event.timestamp))
                        }
                    }
                }
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {
                if (sensor.type == Sensor.TYPE_MAGNETIC_FIELD) {
                    currentMagAccuracy = accuracy
                    trySend(RawSensorEvent.MagneticAccuracy(accuracy))
                }
            }
        }

        rotVec?.let { sensorManager.registerListener(listener, it, rotPeriodUs, batchLatency(rotPeriodUs), handler) }
        accel?.let { sensorManager.registerListener(listener, it, imuPeriodUs, batchLatency(imuPeriodUs), handler) }
        linearAccel?.let { sensorManager.registerListener(listener, it, imuPeriodUs, batchLatency(imuPeriodUs), handler) }
        gravity?.let { sensorManager.registerListener(listener, it, imuPeriodUs, batchLatency(imuPeriodUs), handler) }
        gyro?.let { sensorManager.registerListener(listener, it, imuPeriodUs, batchLatency(imuPeriodUs), handler) }
        mag?.let { sensorManager.registerListener(listener, it, magPeriodUs, batchLatency(magPeriodUs), handler) }
        pressure?.let { sensorManager.registerListener(listener, it, baroPeriodUs, batchLatency(baroPeriodUs), handler) }
        light?.let { sensorManager.registerListener(listener, it, envPeriodUs, batchLatency(envPeriodUs), handler) }
        proximity?.let { sensorManager.registerListener(listener, it, envPeriodUs, batchLatency(envPeriodUs), handler) }

        awaitClose {
            sensorManager.unregisterListener(listener)
            handlerThread.quitSafely()
        }
    }

    fun getHardwareSensorInventory(): List<HardwareSensorInfo> {
        return sensorManager.getSensorList(Sensor.TYPE_ALL)
            .map { s ->
                val maxHz = if (s.minDelay > 0) 1_000_000f / s.minDelay.toFloat() else null
                HardwareSensorInfo(
                    name = s.name,
                    vendor = s.vendor,
                    type = s.type,
                    typeName = readableSensorType(s.type, s.stringType),
                    powerMa = s.power,
                    resolution = s.resolution,
                    maxRange = s.maximumRange,
                    minDelayUs = s.minDelay,
                    maxHz = maxHz,
                    isWakeUp = s.isWakeUpSensor,
                )
            }
            .sortedBy { it.type }
    }

    private fun readableSensorType(type: Int, stringType: String?): String = when (type) {
        Sensor.TYPE_ACCELEROMETER -> "Accelerometer"
        Sensor.TYPE_ACCELEROMETER_UNCALIBRATED -> "Accelerometer (Uncal)"
        Sensor.TYPE_GYROSCOPE -> "Gyroscope"
        Sensor.TYPE_GYROSCOPE_UNCALIBRATED -> "Gyroscope (Uncal)"
        Sensor.TYPE_MAGNETIC_FIELD -> "Magnetometer"
        Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED -> "Magnetometer (Uncal)"
        Sensor.TYPE_GRAVITY -> "Gravity (Fused)"
        Sensor.TYPE_LINEAR_ACCELERATION -> "Linear Acceleration"
        Sensor.TYPE_ROTATION_VECTOR -> "Rotation Vector"
        Sensor.TYPE_GAME_ROTATION_VECTOR -> "Game Rotation Vector"
        Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR -> "Geomagnetic Rotation"
        Sensor.TYPE_PRESSURE -> "Barometer"
        Sensor.TYPE_LIGHT -> "Ambient Light"
        Sensor.TYPE_PROXIMITY -> "Proximity"
        Sensor.TYPE_STEP_COUNTER -> "Step Counter"
        Sensor.TYPE_STEP_DETECTOR -> "Step Detector"
        Sensor.TYPE_SIGNIFICANT_MOTION -> "Significant Motion"
        else -> stringType?.substringAfterLast('.') ?: "Type $type"
    }

    companion object {
        private const val PERIOD_ROT_VEC_US = 16_666 // ~60 Hz smooth compass/horizon
        private const val PERIOD_IMU_US = 20_000     // 50 Hz (2x Nyquist, half AP interrupt load)
        private const val PERIOD_MAG_US = 40_000     // 25 Hz ambient magnetic field
        private const val PERIOD_BARO_US = 200_000   // 5 Hz barometric pressure
        private const val PERIOD_ENV_US = 500_000    // 2 Hz ambient light & proximity
    }
}
