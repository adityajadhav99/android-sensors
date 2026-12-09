package com.pixel7.sensors.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.pixel7.sensors.domain.logging.LogFileFormat
import com.pixel7.sensors.domain.logging.LoggingConfig
import com.pixel7.sensors.domain.logging.LoggingRateHz
import com.pixel7.sensors.domain.logging.LoggingSensorGroups
import com.pixel7.sensors.domain.math.BarometerMath
import com.pixel7.sensors.domain.math.RosClockMode
import com.pixel7.sensors.domain.math.RosMountingPreset
import com.pixel7.sensors.domain.model.CompassPostureMode
import com.pixel7.sensors.domain.model.SpeedUnit
import com.pixel7.sensors.domain.model.UserPreferences
import com.pixel7.sensors.domain.ros.RosConfig
import com.pixel7.sensors.domain.ros.RosProtocolVersion
import com.pixel7.sensors.domain.ros.RosTopicConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.userPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "cockpit_ui_prefs",
)

/**
 * Local-only DataStore persisting non-sensitive UI & ROS endpoint preferences exclusively
 * (units, QNH calibration, True/Mag North toggle, awake flag, ROS LAN target/topic toggles).
 * Never persists GPS coordinates or sensor trails, and excluded from cloud backup/device transfer.
 */
class UserPreferencesStore(context: Context) {

    private val dataStore = context.applicationContext.userPreferencesDataStore

    val preferences: Flow<UserPreferences> = dataStore.data.map { prefs ->
        UserPreferences(
            speedUnit = prefs[KEY_SPEED_UNIT]?.let { name ->
                SpeedUnit.entries.firstOrNull { it.name == name }
            } ?: SpeedUnit.KMH,
            useTrueNorth = prefs[KEY_TRUE_NORTH] ?: true,
            postureMode = prefs[KEY_POSTURE_MODE]?.let { name ->
                CompassPostureMode.entries.firstOrNull { it.name == name }
            } ?: CompassPostureMode.AUTO,
            showLinearAccel = prefs[KEY_SHOW_LINEAR_ACCEL] ?: false,
            gyroInDegrees = prefs[KEY_GYRO_IN_DEGREES] ?: true,
            qnhHpa = prefs[KEY_QNH_HPA] ?: BarometerMath.STANDARD_SEA_LEVEL_HPA,
            keepScreenOn = prefs[KEY_KEEP_SCREEN_ON] ?: false,
            maskCoordinates = prefs[KEY_MASK_COORDINATES] ?: true,
        )
    }

    val rosConfig: Flow<RosConfig> = dataStore.data.map { prefs ->
        RosConfig(
            host = prefs[KEY_ROS_HOST] ?: "127.0.0.1",
            port = prefs[KEY_ROS_PORT] ?: 9090,
            useTls = prefs[KEY_ROS_USE_TLS] ?: false,
            allowCgnatVpn = prefs[KEY_ROS_ALLOW_CGNAT] ?: false,
            protocolVersion = prefs[KEY_ROS_PROTOCOL]?.let { name ->
                RosProtocolVersion.entries.firstOrNull { it.name == name }
            } ?: RosProtocolVersion.ROS2,
            namespace = prefs[KEY_ROS_NAMESPACE] ?: "/pixel7",
            frameId = prefs[KEY_ROS_FRAME_ID] ?: "pixel7_imu_link",
            tfParentFrameId = prefs[KEY_ROS_TF_PARENT] ?: "odom",
            mountingPreset = prefs[KEY_ROS_MOUNTING]?.let { name ->
                RosMountingPreset.entries.firstOrNull { it.name == name }
            } ?: RosMountingPreset.REP103_FLAT_TOP_FORWARD,
            clockMode = prefs[KEY_ROS_CLOCK_MODE]?.let { name ->
                RosClockMode.entries.firstOrNull { it.name == name }
            } ?: RosClockMode.EPOCH_ANCHORED,
            imuRateHz = (prefs[KEY_ROS_IMU_RATE_HZ] ?: 50).coerceIn(5, 100),
            topics = RosTopicConfig(
                imuData = prefs[KEY_ROS_TOPIC_IMU] ?: true,
                imuMag = prefs[KEY_ROS_TOPIC_MAG] ?: true,
                gpsFix = prefs[KEY_ROS_TOPIC_GPS_FIX] ?: false,
                gpsVel = prefs[KEY_ROS_TOPIC_GPS_VEL] ?: false,
                baroPressure = prefs[KEY_ROS_TOPIC_BARO] ?: true,
                envIlluminance = prefs[KEY_ROS_TOPIC_LIGHT] ?: false,
                envProximity = prefs[KEY_ROS_TOPIC_PROX] ?: false,
                tf = prefs[KEY_ROS_TOPIC_TF] ?: true,
            ),
        )
    }

    val loggingConfig: Flow<LoggingConfig> = dataStore.data.map { prefs ->
        LoggingConfig(
            format = LogFileFormat.fromName(prefs[KEY_LOG_FORMAT]),
            rate = LoggingRateHz.fromHz(prefs[KEY_LOG_RATE_HZ] ?: LoggingRateHz.HZ_50.hz),
            sensors = LoggingSensorGroups(
                imu = prefs[KEY_LOG_IMU] ?: true,
                gnss = prefs[KEY_LOG_GNSS] ?: true,
                orientation = prefs[KEY_LOG_ORIENTATION] ?: true,
                magnetometer = prefs[KEY_LOG_MAG] ?: true,
                environment = prefs[KEY_LOG_ENV] ?: true,
            ),
        )
    }

    suspend fun saveLoggingConfig(config: LoggingConfig) {
        dataStore.edit { prefs ->
            prefs[KEY_LOG_FORMAT] = config.format.name
            prefs[KEY_LOG_RATE_HZ] = config.rate.hz
            prefs[KEY_LOG_IMU] = config.sensors.imu
            prefs[KEY_LOG_GNSS] = config.sensors.gnss
            prefs[KEY_LOG_ORIENTATION] = config.sensors.orientation
            prefs[KEY_LOG_MAG] = config.sensors.magnetometer
            prefs[KEY_LOG_ENV] = config.sensors.environment
        }
    }

    suspend fun saveRosConfig(config: RosConfig) {
        dataStore.edit { prefs ->
            prefs[KEY_ROS_HOST] = config.host.trim()
            prefs[KEY_ROS_PORT] = config.port.coerceIn(1, 65535)
            prefs[KEY_ROS_USE_TLS] = config.useTls
            prefs[KEY_ROS_ALLOW_CGNAT] = config.allowCgnatVpn
            prefs[KEY_ROS_PROTOCOL] = config.protocolVersion.name
            prefs[KEY_ROS_NAMESPACE] = config.namespace.trim()
            prefs[KEY_ROS_FRAME_ID] = config.frameId.trim().ifEmpty { "pixel7_imu_link" }
            prefs[KEY_ROS_TF_PARENT] = config.tfParentFrameId.trim().ifEmpty { "odom" }
            prefs[KEY_ROS_MOUNTING] = config.mountingPreset.name
            prefs[KEY_ROS_CLOCK_MODE] = config.clockMode.name
            prefs[KEY_ROS_IMU_RATE_HZ] = config.sanitizedImuRateHz
            prefs[KEY_ROS_TOPIC_IMU] = config.topics.imuData
            prefs[KEY_ROS_TOPIC_MAG] = config.topics.imuMag
            prefs[KEY_ROS_TOPIC_GPS_FIX] = config.topics.gpsFix
            prefs[KEY_ROS_TOPIC_GPS_VEL] = config.topics.gpsVel
            prefs[KEY_ROS_TOPIC_BARO] = config.topics.baroPressure
            prefs[KEY_ROS_TOPIC_LIGHT] = config.topics.envIlluminance
            prefs[KEY_ROS_TOPIC_PROX] = config.topics.envProximity
            prefs[KEY_ROS_TOPIC_TF] = config.topics.tf
        }
    }

    suspend fun setSpeedUnit(unit: SpeedUnit) {
        dataStore.edit { it[KEY_SPEED_UNIT] = unit.name }
    }

    suspend fun setUseTrueNorth(useTrue: Boolean) {
        dataStore.edit { it[KEY_TRUE_NORTH] = useTrue }
    }

    suspend fun setPostureMode(mode: CompassPostureMode) {
        dataStore.edit { it[KEY_POSTURE_MODE] = mode.name }
    }

    suspend fun setShowLinearAccel(linear: Boolean) {
        dataStore.edit { it[KEY_SHOW_LINEAR_ACCEL] = linear }
    }

    suspend fun setGyroInDegrees(inDegrees: Boolean) {
        dataStore.edit { it[KEY_GYRO_IN_DEGREES] = inDegrees }
    }

    suspend fun setQnhHpa(qnhHpa: Float) {
        dataStore.edit { it[KEY_QNH_HPA] = qnhHpa.coerceIn(850f, 1100f) }
    }

    suspend fun setKeepScreenOn(keepOn: Boolean) {
        dataStore.edit { it[KEY_KEEP_SCREEN_ON] = keepOn }
    }

    suspend fun setMaskCoordinates(mask: Boolean) {
        dataStore.edit { it[KEY_MASK_COORDINATES] = mask }
    }

    companion object {
        private val KEY_SPEED_UNIT = stringPreferencesKey("speed_unit")
        private val KEY_TRUE_NORTH = booleanPreferencesKey("use_true_north")
        private val KEY_POSTURE_MODE = stringPreferencesKey("posture_mode")
        private val KEY_SHOW_LINEAR_ACCEL = booleanPreferencesKey("show_linear_accel")
        private val KEY_GYRO_IN_DEGREES = booleanPreferencesKey("gyro_in_degrees")
        private val KEY_QNH_HPA = floatPreferencesKey("qnh_hpa")
        private val KEY_KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        private val KEY_MASK_COORDINATES = booleanPreferencesKey("mask_coordinates")

        private val KEY_ROS_HOST = stringPreferencesKey("ros_host")
        private val KEY_ROS_PORT = intPreferencesKey("ros_port")
        private val KEY_ROS_USE_TLS = booleanPreferencesKey("ros_use_tls")
        private val KEY_ROS_ALLOW_CGNAT = booleanPreferencesKey("ros_allow_cgnat")
        private val KEY_ROS_PROTOCOL = stringPreferencesKey("ros_protocol")
        private val KEY_ROS_NAMESPACE = stringPreferencesKey("ros_namespace")
        private val KEY_ROS_FRAME_ID = stringPreferencesKey("ros_frame_id")
        private val KEY_ROS_TF_PARENT = stringPreferencesKey("ros_tf_parent")
        private val KEY_ROS_MOUNTING = stringPreferencesKey("ros_mounting")
        private val KEY_ROS_CLOCK_MODE = stringPreferencesKey("ros_clock_mode")
        private val KEY_ROS_IMU_RATE_HZ = intPreferencesKey("ros_imu_rate_hz")
        private val KEY_ROS_TOPIC_IMU = booleanPreferencesKey("ros_topic_imu")
        private val KEY_ROS_TOPIC_MAG = booleanPreferencesKey("ros_topic_mag")
        private val KEY_ROS_TOPIC_GPS_FIX = booleanPreferencesKey("ros_topic_gps_fix")
        private val KEY_ROS_TOPIC_GPS_VEL = booleanPreferencesKey("ros_topic_gps_vel")
        private val KEY_ROS_TOPIC_BARO = booleanPreferencesKey("ros_topic_baro")
        private val KEY_ROS_TOPIC_LIGHT = booleanPreferencesKey("ros_topic_light")
        private val KEY_ROS_TOPIC_PROX = booleanPreferencesKey("ros_topic_prox")
        private val KEY_ROS_TOPIC_TF = booleanPreferencesKey("ros_topic_tf")

        private val KEY_LOG_FORMAT = stringPreferencesKey("log_format")
        private val KEY_LOG_RATE_HZ = intPreferencesKey("log_rate_hz")
        private val KEY_LOG_IMU = booleanPreferencesKey("log_imu")
        private val KEY_LOG_GNSS = booleanPreferencesKey("log_gnss")
        private val KEY_LOG_ORIENTATION = booleanPreferencesKey("log_orientation")
        private val KEY_LOG_MAG = booleanPreferencesKey("log_mag")
        private val KEY_LOG_ENV = booleanPreferencesKey("log_env")
    }
}
