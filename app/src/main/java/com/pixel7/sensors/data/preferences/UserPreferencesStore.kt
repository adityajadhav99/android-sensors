package com.pixel7.sensors.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.pixel7.sensors.domain.math.BarometerMath
import com.pixel7.sensors.domain.model.CompassPostureMode
import com.pixel7.sensors.domain.model.SpeedUnit
import com.pixel7.sensors.domain.model.UserPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.userPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "cockpit_ui_prefs",
)

/**
 * Local-only DataStore persisting non-sensitive UI display preferences exclusively
 * (units, QNH calibration, True/Mag North toggle, awake flag). Never persists GPS trails.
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
    }
}
