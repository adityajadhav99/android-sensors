package com.pixel7.sensors.data

import android.content.Context
import com.pixel7.sensors.data.location.LocalGnssSource
import com.pixel7.sensors.data.location.RawGnssEvent
import com.pixel7.sensors.data.sensors.Pixel7SensorSource
import com.pixel7.sensors.data.sensors.RawSensorEvent
import com.pixel7.sensors.data.sensors.SensorHardwareAvailability
import com.pixel7.sensors.domain.model.HardwareSensorInfo
import com.pixel7.sensors.domain.model.SensorHardwareNames
import com.pixel7.sensors.domain.model.SensorSubscriptionProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Application-scoped shared telemetry coordinator.
 *
 * Computes the union SensorSubscriptionProfile of:
 *   - Foreground Cockpit UI (null when app is in background)
 *   - Opt-in ROS Publisher Service (null when ROS publishing is stopped)
 *   - Opt-in CSV Data Logger Service (null when logging is stopped)
 *
 * Benefits:
 *  1. Zero duplicate SensorManager / LocationManager registrations across concurrent consumers.
 *  2. Zero battery overhead when background services are OFF: identical tab-selective teardown.
 *  3. Seamless screen-off continuation: UI demand clears to null while active services keep needed streams alive.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TelemetryHub private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val sensorSource = Pixel7SensorSource(appContext)
    val gnssSource = LocalGnssSource(appContext)

    val availability: SensorHardwareAvailability = sensorSource.checkAvailability()
    val hardwareNames: SensorHardwareNames = sensorSource.readHardwareNames()
    val hardwareInventory: List<HardwareSensorInfo> = sensorSource.getHardwareSensorInventory()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val uiProfileFlow = MutableStateFlow<SensorSubscriptionProfile?>(null)
    private val rosProfileFlow = MutableStateFlow<SensorSubscriptionProfile?>(null)
    private val loggingProfileFlow = MutableStateFlow<SensorSubscriptionProfile?>(null)
    private val gnssRestartTrigger = MutableStateFlow(0)

    val mergedProfile: StateFlow<SensorSubscriptionProfile?> = combine(
        uiProfileFlow,
        rosProfileFlow,
        loggingProfileFlow,
    ) { ui, ros, log ->
        listOfNotNull(ui, ros, log).reduceOrNull { acc, p -> acc.merge(p) }
    }
        .distinctUntilChanged()
        .stateIn(scope = scope, started = SharingStarted.Eagerly, initialValue = null)

    private val _rawSensors = MutableSharedFlow<RawSensorEvent>(
        replay = 0,
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val rawSensors: SharedFlow<RawSensorEvent> = _rawSensors.asSharedFlow()

    private val _rawGnss = MutableSharedFlow<RawGnssEvent>(
        replay = 0,
        extraBufferCapacity = 32,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val rawGnss: SharedFlow<RawGnssEvent> = _rawGnss.asSharedFlow()

    @Volatile
    var latestGnssFix: RawGnssEvent.FixUpdate? = null
        private set

    @Volatile
    var latestGnssSatellites: RawGnssEvent.SatellitesUpdate? = null
        private set

    init {
        // Single hardware SensorManager subscription driven by mergedProfile
        scope.launch {
            mergedProfile
                .flatMapLatest { profile ->
                    if (profile == null || profile.activeSensorChannelCount == 0) {
                        emptyFlow()
                    } else {
                        sensorSource.observeSensors(profile)
                    }
                }
                .collect { event ->
                    _rawSensors.tryEmit(event)
                }
        }

        // Single AOSP LocationManager subscription driven by mergedProfile.gnss
        scope.launch {
            combine(
                mergedProfile.map { it?.gnss == true }.distinctUntilChanged(),
                gnssRestartTrigger,
            ) { needGnss, _ -> needGnss }
                .flatMapLatest { needGnss ->
                    if (needGnss) gnssSource.observeGnss() else emptyFlow()
                }
                .collect { event ->
                    when (event) {
                        is RawGnssEvent.FixUpdate -> latestGnssFix = event
                        is RawGnssEvent.SatellitesUpdate -> latestGnssSatellites = event
                        is RawGnssEvent.ProviderStatus -> Unit
                    }
                    _rawGnss.tryEmit(event)
                }
        }
    }

    fun setUiProfile(profile: SensorSubscriptionProfile?) {
        uiProfileFlow.value = profile
    }

    fun setRosProfile(profile: SensorSubscriptionProfile?) {
        rosProfileFlow.value = profile
    }

    fun setLoggingProfile(profile: SensorSubscriptionProfile?) {
        loggingProfileFlow.value = profile
    }

    fun restartGnssIfNeeded() {
        gnssRestartTrigger.value += 1
    }

    companion object {
        @Volatile
        private var instance: TelemetryHub? = null

        fun getInstance(context: Context): TelemetryHub =
            instance ?: synchronized(this) {
                instance ?: TelemetryHub(context).also { instance = it }
            }
    }
}
