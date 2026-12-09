package com.pixel7.sensors.ui.screens

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.PowerManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pixel7.sensors.BuildConfig
import com.pixel7.sensors.data.TelemetryHub
import com.pixel7.sensors.data.analysis.LogAnalysisRepository
import com.pixel7.sensors.data.location.RawGnssEvent
import com.pixel7.sensors.data.logging.LogFileRepository
import com.pixel7.sensors.data.logging.SensorLoggingRuntime
import com.pixel7.sensors.data.logging.StoredLogFile
import com.pixel7.sensors.data.preferences.UserPreferencesStore
import com.pixel7.sensors.data.sensors.RawSensorEvent
import com.pixel7.sensors.domain.analysis.LogAnalysisReport
import com.pixel7.sensors.domain.logging.CsvLogFormatter
import com.pixel7.sensors.domain.logging.LoggingConfig
import com.pixel7.sensors.domain.logging.LoggingSessionState
import com.pixel7.sensors.domain.math.AngleFilter
import com.pixel7.sensors.domain.math.BarometerMath
import com.pixel7.sensors.domain.math.FloatRingBuffer
import com.pixel7.sensors.domain.math.GnssMath
import com.pixel7.sensors.domain.math.MagneticMath
import com.pixel7.sensors.domain.math.OrientationMath
import com.pixel7.sensors.domain.model.CockpitTab
import com.pixel7.sensors.domain.model.CompassPostureMode
import com.pixel7.sensors.domain.model.DisplayRotation
import com.pixel7.sensors.domain.model.EnvironmentSnapshot
import com.pixel7.sensors.domain.model.GForcePoint
import com.pixel7.sensors.domain.model.GnssSnapshot
import com.pixel7.sensors.domain.model.HardwareSensorInfo
import com.pixel7.sensors.domain.model.ImuSnapshot
import com.pixel7.sensors.domain.model.MagnetometerSnapshot
import com.pixel7.sensors.domain.model.OrientationSnapshot
import com.pixel7.sensors.domain.model.SatelliteInfo
import com.pixel7.sensors.domain.model.SensorHardwareNames
import com.pixel7.sensors.domain.model.SensorProfilePolicy
import com.pixel7.sensors.domain.model.SensorSubscriptionProfile
import com.pixel7.sensors.domain.model.SpeedUnit
import com.pixel7.sensors.domain.model.UserPreferences
import com.pixel7.sensors.domain.model.Vec3
import com.pixel7.sensors.domain.model.WaveformSnapshot
import com.pixel7.sensors.domain.ros.RosConfig
import com.pixel7.sensors.domain.ros.RosTelemetryStats
import com.pixel7.sensors.ros.RosFeatureFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class LogAnalyzerUiState(
    val isLoading: Boolean = false,
    val loadedUriString: String? = null,
    val report: LogAnalysisReport? = null,
    val recentLogs: List<StoredLogFile> = emptyList(),
    val errorMessage: String? = null,
)

data class CockpitUiState(
    val orientation: OrientationSnapshot = OrientationSnapshot(),
    val imu: ImuSnapshot = ImuSnapshot(),
    val magnetometer: MagnetometerSnapshot = MagnetometerSnapshot(),
    val gnss: GnssSnapshot = GnssSnapshot(),
    val environment: EnvironmentSnapshot = EnvironmentSnapshot(),
    val preferences: UserPreferences = UserPreferences(),
    val displayRotation: DisplayRotation = DisplayRotation.ROTATION_0,
    val hardwareNames: SensorHardwareNames = SensorHardwareNames(),
    val hardwareInventory: List<HardwareSensorInfo> = emptyList(),
    val activeSensorChannels: Int = 0,
    val isGnssActive: Boolean = false,
    val isPowerSaveMode: Boolean = false,
    val rosEnabled: Boolean = BuildConfig.ROS_ENABLED,
    val rosConfig: RosConfig = RosConfig(),
    val rosTelemetry: RosTelemetryStats = RosTelemetryStats(),
    val loggingConfig: LoggingConfig = LoggingConfig(),
    val loggingSession: LoggingSessionState = LoggingSessionState(),
    val analyzer: LogAnalyzerUiState = LogAnalyzerUiState(),
)

/**
 * Battery-optimized unidirectional telemetry ViewModel for Google Pixel 7 (panther).
 *
 * Shares hardware streams with optional ROS publishing via [TelemetryHub] so each physical
 * sensor and AOSP GNSS listener is registered at most once, while still tearing down 100% of
 * UI-driven subscriptions immediately on background (SharingStarted.WhileSubscribed(0)).
 */
class CockpitViewModel(application: Application) : AndroidViewModel(application) {

    private val telemetryHub = TelemetryHub.getInstance(application)
    private val gnssSource = telemetryHub.gnssSource
    private val prefsStore = UserPreferencesStore(application)
    private val rosController = RosFeatureFactory.controller
    private val powerManager = application.getSystemService(Context.POWER_SERVICE) as PowerManager

    private val availability = telemetryHub.availability
    private val hardwareNames = telemetryHub.hardwareNames
    private val inventory: List<HardwareSensorInfo> = telemetryHub.hardwareInventory

    private val activeTabFlow = MutableStateFlow(CockpitTab.COCKPIT)
    private val displayRotationFlow = MutableStateFlow(DisplayRotation.ROTATION_0)
    private val powerSaveModeFlow = MutableStateFlow(powerManager.isPowerSaveMode)
    private val hasCachedDeclinationFlow = MutableStateFlow(false)
    private val analyzerStateFlow = MutableStateFlow(LogAnalyzerUiState())

    private val stateLock = Any()

    // Mutable high-rate telemetry accumulator (ephemeral RAM only, guarded by stateLock)
    private var stateDirty = true
    private var activeProfile = SensorSubscriptionProfile()
    private var effectiveMergedProfile: SensorSubscriptionProfile? = null
    private var latestPrefs = UserPreferences()
    private var latestRosConfig = RosConfig()
    private var latestRosTelemetry = RosTelemetryStats()
    private var latestLoggingConfig = LoggingConfig()
    private var latestLoggingSession = SensorLoggingRuntime.sessionState.value
    private var latestAnalyzerState = LogAnalyzerUiState()
    private var latestDisplayRotation = DisplayRotation.ROTATION_0
    private var latestRotationMatrix: FloatArray? = null
    private var latestHeadingAccuracyDeg: Float? = null
    private var effectivePosture = CompassPostureMode.FLAT
    private var smoothedMagHeadingDeg = 0f
    private var hasSmoothedHeading = false
    private var rawPitchDeg = 0f
    private var rawRollDeg = 0f
    private var tarePitchDeg = 0f
    private var tareRollDeg = 0f

    private var accelTotal = Vec3()
    private var accelLinear = Vec3()
    private var gravity = Vec3()
    private var gyroRad = Vec3()
    private var peakGLoad = 0f

    private var magVec = Vec3()
    private var magAccuracy = MagneticMath.STATUS_UNRELIABLE

    private var pressureHpa: Float? = null
    private var baroAltM: Float? = null
    private var prevBaroAltM: Float? = null
    private var prevBaroTimestampNs: Long = 0L
    private var variometerMps = 0f
    private var lightLux: Float? = null
    private var proximityCm: Float? = null
    private var proximityMaxCm: Float? = null

    private var gpsProviderEnabled = gnssSource.isGpsProviderEnabled()
    private var hasFix = false
    private var rawSpeedMps = 0f
    private var filteredSpeedMps = 0f
    private var speedAccuracyMps: Float? = null
    private var isStationaryClamped = true
    private var peakSpeedMps = 0f
    private var courseOverGroundDeg: Float? = null
    private var altitudeWgs84M: Double? = null
    private var verticalAccuracyM: Float? = null
    private var horizontalAccuracyM: Float? = null
    private var latitudeDeg: Double? = null
    private var longitudeDeg: Double? = null
    private var satellites: List<SatelliteInfo> = emptyList()
    private var usedSatelliteCount = 0
    private var hasL5Lock = false
    private var declinationDeg: Float? = null

    // Bounded in-memory ring buffers (~5 seconds at ~20-25 Hz IMU capture stride)
    private val accelXBuf = FloatRingBuffer(SCOPE_CAPACITY)
    private val accelYBuf = FloatRingBuffer(SCOPE_CAPACITY)
    private val accelZBuf = FloatRingBuffer(SCOPE_CAPACITY)
    private val gyroXBuf = FloatRingBuffer(SCOPE_CAPACITY)
    private val gyroYBuf = FloatRingBuffer(SCOPE_CAPACITY)
    private val gyroZBuf = FloatRingBuffer(SCOPE_CAPACITY)
    private val gTrailXBuf = FloatRingBuffer(G_TRAIL_CAPACITY)
    private val gTrailYBuf = FloatRingBuffer(G_TRAIL_CAPACITY)

    private val subscriptionProfileFlow = combine(
        activeTabFlow,
        hasCachedDeclinationFlow,
        powerSaveModeFlow,
    ) { tab, hasDecl, eco ->
        SensorProfilePolicy.profileFor(
            tab = tab,
            hasRotationVector = availability.hasRotationVector,
            hasCachedDeclination = hasDecl,
            powerSaveMode = eco,
        )
    }.distinctUntilChanged()

    val uiState: StateFlow<CockpitUiState> = channelFlow {
        try {
            // Hydrate latest GNSS fix/satellites if TelemetryHub was already running for ROS FGS
            synchronized(stateLock) {
                gpsProviderEnabled = gnssSource.isGpsProviderEnabled()
                telemetryHub.latestGnssFix?.let { handleGnssEvent(it) }
                telemetryHub.latestGnssSatellites?.let { handleGnssEvent(it) }
                stateDirty = true
            }

            // 1. Observe local UI preferences
            launch {
                prefsStore.preferences.collect { prefs ->
                    synchronized(stateLock) {
                        latestPrefs = prefs
                        pressureHpa?.let { p ->
                            baroAltM = BarometerMath.isaAltitudeMeters(p, prefs.qnhHpa)
                        }
                        stateDirty = true
                    }
                }
            }

            // 1b. Observe local CSV logger preferences and active logging runtime
            launch {
                prefsStore.loggingConfig.collect { logCfg ->
                    synchronized(stateLock) {
                        latestLoggingConfig = logCfg
                        stateDirty = true
                    }
                }
            }
            launch {
                var lastSeenSavedUri: String? = SensorLoggingRuntime.sessionState.value.lastSavedLog?.contentUriString
                SensorLoggingRuntime.sessionState.collect { session ->
                    val newSavedUri = session.lastSavedLog?.contentUriString
                    val savedChanged = newSavedUri != null && newSavedUri != lastSeenSavedUri && !session.isBusy
                    if (savedChanged) {
                        lastSeenSavedUri = newSavedUri
                    }
                    synchronized(stateLock) {
                        latestLoggingSession = session
                        stateDirty = true
                    }
                    if (savedChanged) {
                        refreshRecentLogs()
                    }
                }
            }
            launch {
                analyzerStateFlow.collect { analyzerUi ->
                    synchronized(stateLock) {
                        latestAnalyzerState = analyzerUi
                        stateDirty = true
                    }
                }
            }

            // 2. Observe local ROS endpoint/topic preferences (robotics flavor)
            if (rosController.isSupported) {
                launch {
                    prefsStore.rosConfig.collect { rosCfg ->
                        synchronized(stateLock) {
                            latestRosConfig = rosCfg
                            stateDirty = true
                        }
                    }
                }
                launch {
                    rosController.telemetryState.collect { rosStats ->
                        synchronized(stateLock) {
                            latestRosTelemetry = rosStats
                            stateDirty = true
                        }
                    }
                }
            }

            // 3. Observe display rotation changes
            launch {
                displayRotationFlow.collect { rot ->
                    synchronized(stateLock) {
                        latestDisplayRotation = rot
                        stateDirty = true
                    }
                }
            }

            // 4. Push foreground tab profile demand to shared TelemetryHub
            launch {
                subscriptionProfileFlow.collect { profile ->
                    synchronized(stateLock) {
                        activeProfile = profile
                        stateDirty = true
                    }
                    telemetryHub.setUiProfile(profile)
                }
            }

            // 5. Track actual merged hardware profile (UI ∪ ROS) for Diagnostics display
            launch {
                telemetryHub.mergedProfile.collect { merged ->
                    synchronized(stateLock) {
                        effectiveMergedProfile = merged
                        stateDirty = true
                    }
                }
            }

            // 6. Collect shared hardware sensor stream from TelemetryHub
            launch {
                telemetryHub.rawSensors.collect { event ->
                    synchronized(stateLock) {
                        handleSensorEvent(event)
                        stateDirty = true
                    }
                }
            }

            // 7. Collect shared AOSP GNSS stream from TelemetryHub
            launch {
                telemetryHub.rawGnss.collect { event ->
                    synchronized(stateLock) {
                        handleGnssEvent(event)
                        stateDirty = true
                    }
                }
            }

            // 8. Adaptive dirty-gated UI emission (zero wasted recompositions on static ticks)
            var imuStrideCounter = 0
            while (isActive) {
                val intervalMs = synchronized(stateLock) { activeProfile.uiEmitIntervalMs }
                delay(intervalMs)

                val snapshot = synchronized(stateLock) {
                    if (activeProfile.captureWaveforms) {
                        imuStrideCounter++
                        if (imuStrideCounter % 2 == 0) {
                            appendTelemetryBuffers()
                            stateDirty = true
                        }
                    }
                    if (!stateDirty) {
                        null
                    } else {
                        stateDirty = false
                        buildUiSnapshot()
                    }
                }
                if (snapshot != null) {
                    send(snapshot)
                }
            }
        } finally {
            // Immediately release UI sensor demand on background (ROS FGS unaffected if active)
            telemetryHub.setUiProfile(null)
        }
    }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(stopTimeoutMillis = 0L),
            initialValue = CockpitUiState(
                hardwareNames = hardwareNames,
                hardwareInventory = inventory,
                isPowerSaveMode = powerManager.isPowerSaveMode,
                rosEnabled = rosController.isSupported,
                rosTelemetry = rosController.telemetryState.value,
                loggingSession = SensorLoggingRuntime.sessionState.value,
                gnss = GnssSnapshot(
                    hasFinePermission = gnssSource.hasFinePermission(),
                    hasCoarsePermission = gnssSource.hasCoarsePermission(),
                    isProviderEnabled = gnssSource.isGpsProviderEnabled(),
                ),
            ),
        )

    private fun handleSensorEvent(event: RawSensorEvent) {
        when (event) {
            is RawSensorEvent.RotationVector -> {
                val r = OrientationMath.quaternionToRotationMatrix(
                    qx = event.qx,
                    qy = event.qy,
                    qz = event.qz,
                    qw = event.qw,
                )
                latestHeadingAccuracyDeg = event.estimatedAccuracyRad?.let { OrientationMath.radToDeg(it) }
                updateOrientationFromMatrix(r)
            }

            is RawSensorEvent.Accelerometer -> {
                accelTotal = event.vec
                val gLoad = event.vec.magnitude / OrientationMath.STANDARD_GRAVITY
                if (gLoad > peakGLoad) peakGLoad = gLoad
                if (!availability.hasRotationVector) {
                    OrientationMath.computeRotationMatrixFromGravityAndMag(accelTotal, magVec)?.let { r ->
                        updateOrientationFromMatrix(r)
                    }
                }
            }

            is RawSensorEvent.LinearAcceleration -> {
                accelLinear = event.vec
            }

            is RawSensorEvent.Gravity -> {
                gravity = event.vec
            }

            is RawSensorEvent.Gyroscope -> {
                gyroRad = event.vec
            }

            is RawSensorEvent.MagneticField -> {
                magVec = event.vec
                magAccuracy = event.accuracy
                if (!availability.hasRotationVector) {
                    OrientationMath.computeRotationMatrixFromGravityAndMag(accelTotal, magVec)?.let { r ->
                        updateOrientationFromMatrix(r)
                    }
                }
            }

            is RawSensorEvent.MagneticAccuracy -> {
                magAccuracy = event.accuracy
            }

            is RawSensorEvent.Pressure -> {
                pressureHpa = event.hpa
                val alt = BarometerMath.isaAltitudeMeters(event.hpa, latestPrefs.qnhHpa)
                val prevAlt = prevBaroAltM
                if (prevAlt != null && prevBaroTimestampNs > 0L) {
                    val dtSec = (event.timestampNs - prevBaroTimestampNs) / 1_000_000_000f
                    variometerMps = BarometerMath.computeVariometerMps(
                        previousAltitudeM = prevAlt,
                        currentAltitudeM = alt,
                        dtSeconds = dtSec,
                        previousRateMps = variometerMps,
                        alpha = 0.22f,
                    )
                }
                baroAltM = alt
                prevBaroAltM = alt
                prevBaroTimestampNs = event.timestampNs
            }

            is RawSensorEvent.AmbientLight -> {
                lightLux = event.lux
            }

            is RawSensorEvent.Proximity -> {
                proximityCm = event.distanceCm
                proximityMaxCm = event.maxRangeCm
            }
        }
    }

    private fun updateOrientationFromMatrix(rawR: FloatArray) {
        latestRotationMatrix = rawR
        val (remapped, nextPosture) = OrientationMath.remapForPosture(
            inR = rawR,
            displayRotation = latestDisplayRotation,
            postureMode = latestPrefs.postureMode,
            previousEffectivePosture = effectivePosture,
        )
        effectivePosture = nextPosture
        val euler = OrientationMath.getOrientation(remapped)
        val targetMagHeading = OrientationMath.normalizeAzimuthDeg(euler.azimuthRad)
        smoothedMagHeadingDeg = if (!hasSmoothedHeading) {
            hasSmoothedHeading = true
            targetMagHeading
        } else {
            AngleFilter.smoothHeadingDeg(smoothedMagHeadingDeg, targetMagHeading, HEADING_SMOOTH_ALPHA)
        }
        rawPitchDeg = OrientationMath.radToDeg(euler.pitchRad)
        rawRollDeg = OrientationMath.radToDeg(euler.rollRad)
    }

    private fun handleGnssEvent(event: RawGnssEvent) {
        when (event) {
            is RawGnssEvent.ProviderStatus -> {
                gpsProviderEnabled = event.gpsEnabled
            }

            is RawGnssEvent.FixUpdate -> {
                hasFix = true
                rawSpeedMps = event.rawSpeedMps
                speedAccuracyMps = event.speedAccuracyMps
                val (clampedSpeed, wasClamped) = GnssMath.filterStationarySpeed(
                    rawSpeedMps = event.rawSpeedMps,
                    hasSpeed = event.hasSpeed,
                    speedAccuracyMps = event.speedAccuracyMps,
                )
                filteredSpeedMps = clampedSpeed
                isStationaryClamped = wasClamped
                if (clampedSpeed > peakSpeedMps) peakSpeedMps = clampedSpeed
                courseOverGroundDeg = GnssMath.filterCourseOverGround(
                    bearingDeg = event.bearingDeg,
                    hasBearing = event.hasBearing,
                    filteredSpeedMps = clampedSpeed,
                )
                altitudeWgs84M = event.altitudeWgs84M
                verticalAccuracyM = event.verticalAccuracyM
                horizontalAccuracyM = event.horizontalAccuracyM
                latitudeDeg = event.latitudeDeg
                longitudeDeg = event.longitudeDeg
                if (event.declinationDeg != null) {
                    declinationDeg = event.declinationDeg
                    if (!hasCachedDeclinationFlow.value) {
                        hasCachedDeclinationFlow.value = true
                    }
                }
            }

            is RawGnssEvent.SatellitesUpdate -> {
                satellites = event.satellites
                usedSatelliteCount = event.usedCount
                hasL5Lock = event.hasL5Lock
            }
        }
    }

    private fun appendTelemetryBuffers() {
        val displayedAccel = if (latestPrefs.showLinearAccel && availability.hasLinearAcceleration) {
            accelLinear
        } else {
            accelTotal
        }
        accelXBuf.push(displayedAccel.x)
        accelYBuf.push(displayedAccel.y)
        accelZBuf.push(displayedAccel.z)

        val displayedGyro = if (latestPrefs.gyroInDegrees) {
            OrientationMath.vec3RadToDeg(gyroRad)
        } else {
            gyroRad
        }
        gyroXBuf.push(displayedGyro.x)
        gyroYBuf.push(displayedGyro.y)
        gyroZBuf.push(displayedGyro.z)

        val gSource = if (availability.hasLinearAcceleration) accelLinear else accelTotal
        gTrailXBuf.push(gSource.x / OrientationMath.STANDARD_GRAVITY)
        gTrailYBuf.push(gSource.y / OrientationMath.STANDARD_GRAVITY)
    }

    private fun buildUiSnapshot(): CockpitUiState {
        val decl = declinationDeg ?: 0f
        val trueHeading = MagneticMath.toTrueNorth(smoothedMagHeadingDeg, decl)
        val taredPitch = rawPitchDeg - tarePitchDeg
        val taredRoll = rawRollDeg - tareRollDeg

        val magQuality = MagneticMath.evaluateQuality(magVec, magAccuracy)
        val dipAngle = latestRotationMatrix?.let { r ->
            MagneticMath.computeDipAngleDeg(OrientationMath.transformToWorld(r, magVec))
        }

        val captureWaveforms = activeProfile.captureWaveforms
        val accelWave = if (captureWaveforms) {
            WaveformSnapshot(accelXBuf.toOrderedList(), accelYBuf.toOrderedList(), accelZBuf.toOrderedList())
        } else {
            WaveformSnapshot()
        }
        val gyroWave = if (captureWaveforms) {
            WaveformSnapshot(gyroXBuf.toOrderedList(), gyroYBuf.toOrderedList(), gyroZBuf.toOrderedList())
        } else {
            WaveformSnapshot()
        }
        val trail = if (captureWaveforms) {
            val tx = gTrailXBuf.toOrderedList()
            val ty = gTrailYBuf.toOrderedList()
            List(minOf(tx.size, ty.size)) { i -> GForcePoint(tx[i], ty[i]) }
        } else {
            emptyList()
        }

        val proxMax = proximityMaxCm ?: 5f
        val proxDist = proximityCm
        val isNear = proxDist != null && proxDist < proxMax
        val reportedProfile = effectiveMergedProfile ?: activeProfile

        return CockpitUiState(
            orientation = OrientationSnapshot(
                magneticHeadingDeg = smoothedMagHeadingDeg,
                trueHeadingDeg = trueHeading,
                declinationDeg = decl,
                hasDeclination = declinationDeg != null,
                rawPitchDeg = rawPitchDeg,
                rawRollDeg = rawRollDeg,
                taredPitchDeg = taredPitch,
                taredRollDeg = taredRoll,
                elevationDeg = OrientationMath.toAviationElevationDeg(taredPitch),
                effectivePosture = effectivePosture,
                headingAccuracyDeg = latestHeadingAccuracyDeg,
                isAvailable = availability.hasRotationVector ||
                    (availability.hasAccelerometer && availability.hasMagnetometer),
            ),
            imu = ImuSnapshot(
                accelTotal = accelTotal,
                accelLinear = accelLinear,
                gravity = gravity,
                totalGLoad = accelTotal.magnitude / OrientationMath.STANDARD_GRAVITY,
                gyroRadPerSec = gyroRad,
                gyroDegPerSec = OrientationMath.vec3RadToDeg(gyroRad),
                accelWaveform = accelWave,
                gyroWaveform = gyroWave,
                gForceTrail = trail,
                peakGLoad = peakGLoad,
                hasAccel = availability.hasAccelerometer,
                hasLinearAccel = availability.hasLinearAcceleration,
                hasGyro = availability.hasGyroscope,
            ),
            magnetometer = MagnetometerSnapshot(
                fieldMicroTesla = magVec,
                magnitudeMicroTesla = magVec.magnitude,
                dipAngleDeg = dipAngle,
                quality = magQuality,
                needsCalibration = MagneticMath.needsCalibration(magQuality),
                isAvailable = availability.hasMagnetometer,
            ),
            gnss = GnssSnapshot(
                hasFinePermission = gnssSource.hasFinePermission(),
                hasCoarsePermission = gnssSource.hasCoarsePermission(),
                isProviderEnabled = gpsProviderEnabled,
                hasFix = hasFix,
                rawSpeedMps = rawSpeedMps,
                filteredSpeedMps = filteredSpeedMps,
                speedAccuracyMps = speedAccuracyMps,
                isStationaryClamped = isStationaryClamped,
                peakSpeedMps = peakSpeedMps,
                courseOverGroundDeg = courseOverGroundDeg,
                altitudeWgs84M = altitudeWgs84M,
                verticalAccuracyM = verticalAccuracyM,
                horizontalAccuracyM = horizontalAccuracyM,
                latitudeDeg = latitudeDeg,
                longitudeDeg = longitudeDeg,
                satellites = satellites,
                usedSatelliteCount = usedSatelliteCount,
                hasL5Lock = hasL5Lock,
                declinationDeg = declinationDeg,
            ),
            environment = EnvironmentSnapshot(
                pressureHpa = pressureHpa,
                baroAltitudeM = baroAltM,
                variometerMps = variometerMps,
                qnhHpa = latestPrefs.qnhHpa,
                lightLux = lightLux,
                proximityCm = proxDist,
                proximityMaxRangeCm = proximityMaxCm,
                isProximityNear = isNear,
                hasBarometer = availability.hasBarometer,
                hasLight = availability.hasLight,
                hasProximity = availability.hasProximity,
            ),
            preferences = latestPrefs,
            displayRotation = latestDisplayRotation,
            hardwareNames = hardwareNames,
            hardwareInventory = inventory,
            activeSensorChannels = reportedProfile.activeSensorChannelCount,
            isGnssActive = reportedProfile.gnss && gnssSource.hasFinePermission(),
            isPowerSaveMode = activeProfile.powerSaveMode,
            rosEnabled = rosController.isSupported,
            rosConfig = latestRosConfig,
            rosTelemetry = latestRosTelemetry,
            loggingConfig = latestLoggingConfig,
            loggingSession = latestLoggingSession,
            analyzer = latestAnalyzerState,
        )
    }

    // --- UI Actions ---

    fun setActiveTab(tab: CockpitTab) {
        activeTabFlow.value = tab
        if (tab == CockpitTab.ANALYZE) {
            refreshRecentLogs()
        }
    }

    fun updateDisplayRotation(rotation: DisplayRotation) {
        displayRotationFlow.value = rotation
    }

    fun refreshPowerSaveMode() {
        powerSaveModeFlow.value = powerManager.isPowerSaveMode
    }

    fun onLocationPermissionResult() {
        telemetryHub.restartGnssIfNeeded()
        if (rosController.isSupported) {
            val cfg = synchronized(stateLock) { latestRosConfig }
            rosController.updateConfigWhileRunning(getApplication(), cfg)
        }
        synchronized(stateLock) { stateDirty = true }
    }

    fun updateRosConfig(config: RosConfig) {
        if (!rosController.isSupported) return
        synchronized(stateLock) {
            latestRosConfig = config
            stateDirty = true
        }
        rosController.updateConfigWhileRunning(getApplication(), config)
        viewModelScope.launch { prefsStore.saveRosConfig(config) }
    }

    fun startRosPublishing() {
        if (!rosController.isSupported) return
        val cfg = synchronized(stateLock) { latestRosConfig }
        rosController.startPublishing(getApplication(), cfg)
    }

    fun stopRosPublishing() {
        if (!rosController.isSupported) return
        rosController.stopPublishing(getApplication())
    }

    fun updateLoggingConfig(config: LoggingConfig) {
        if (!config.sensors.anyEnabled) return
        synchronized(stateLock) {
            latestLoggingConfig = config
            stateDirty = true
        }
        viewModelScope.launch { prefsStore.saveLoggingConfig(config) }
    }

    fun startLogging() {
        val (cfg, qnh) = synchronized(stateLock) { latestLoggingConfig to latestPrefs.qnhHpa }
        SensorLoggingRuntime.start(getApplication(), cfg, qnh)
    }

    fun stopLogging() {
        SensorLoggingRuntime.stop(getApplication())
    }

    fun dismissSavedLogBanner() {
        SensorLoggingRuntime.dismissSavedBanner()
    }

    fun dismissLoggingError() {
        SensorLoggingRuntime.dismissError()
    }

    fun exportSavedLogToUri(destUri: Uri) {
        val sourceUriString = synchronized(stateLock) {
            latestLoggingSession.lastSavedLog?.contentUriString
        } ?: SensorLoggingRuntime.sessionState.value.lastSavedLog?.contentUriString
        if (sourceUriString.isNullOrBlank()) {
            SensorLoggingRuntime.setExportNotice("No recorded log file available.")
            return
        }
        val sourceUri = Uri.parse(sourceUriString)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    LogFileRepository.copyUriToDestination(getApplication(), sourceUri, destUri)
                }
            }
            result.onSuccess { bytes ->
                SensorLoggingRuntime.setExportNotice(
                    "Saved copy (${CsvLogFormatter.formatByteSize(bytes)})",
                )
            }.onFailure { err ->
                SensorLoggingRuntime.setExportNotice(
                    "Save failed: ${err.message ?: "I/O error"}",
                )
            }
        }
    }

    fun refreshRecentLogs() {
        viewModelScope.launch {
            val logs = withContext(Dispatchers.IO) {
                LogAnalysisRepository.listRecentLogs(getApplication())
            }
            analyzerStateFlow.update { it.copy(recentLogs = logs) }
        }
    }

    fun loadLogForAnalysis(uri: Uri, displayNameOverride: String? = null) {
        analyzerStateFlow.update {
            it.copy(
                isLoading = true,
                loadedUriString = uri.toString(),
                errorMessage = null,
            )
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.Default) {
                runCatching {
                    LogAnalysisRepository.loadAndAnalyze(
                        context = getApplication(),
                        uri = uri,
                        displayNameOverride = displayNameOverride,
                    )
                }
            }
            result.onSuccess { report ->
                analyzerStateFlow.update {
                    it.copy(
                        isLoading = false,
                        report = report,
                        errorMessage = null,
                    )
                }
            }.onFailure { err ->
                analyzerStateFlow.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = err.message ?: "Failed to parse telemetry file.",
                    )
                }
            }
        }
    }

    fun clearAnalyzerError() {
        analyzerStateFlow.update { it.copy(errorMessage = null) }
    }

    fun tareHorizon() {
        synchronized(stateLock) {
            tarePitchDeg = rawPitchDeg
            tareRollDeg = rawRollDeg
            stateDirty = true
        }
    }

    fun clearHorizonTare() {
        synchronized(stateLock) {
            tarePitchDeg = 0f
            tareRollDeg = 0f
            stateDirty = true
        }
    }

    fun resetPeakGLoad() {
        synchronized(stateLock) {
            peakGLoad = 0f
            stateDirty = true
        }
    }

    fun resetPeakSpeed() {
        synchronized(stateLock) {
            peakSpeedMps = 0f
            stateDirty = true
        }
    }

    fun setSpeedUnit(unit: SpeedUnit) {
        viewModelScope.launch { prefsStore.setSpeedUnit(unit) }
    }

    fun cycleSpeedUnit() {
        val current = synchronized(stateLock) { latestPrefs.speedUnit }
        val entries = SpeedUnit.entries
        val next = entries[(entries.indexOf(current) + 1) % entries.size]
        setSpeedUnit(next)
    }

    fun setUseTrueNorth(useTrue: Boolean) {
        viewModelScope.launch { prefsStore.setUseTrueNorth(useTrue) }
    }

    fun setPostureMode(mode: CompassPostureMode) {
        viewModelScope.launch { prefsStore.setPostureMode(mode) }
    }

    fun setShowLinearAccel(linear: Boolean) {
        viewModelScope.launch { prefsStore.setShowLinearAccel(linear) }
    }

    fun setGyroInDegrees(inDegrees: Boolean) {
        viewModelScope.launch { prefsStore.setGyroInDegrees(inDegrees) }
    }

    fun setQnhHpa(qnhHpa: Float) {
        viewModelScope.launch { prefsStore.setQnhHpa(qnhHpa) }
    }

    fun syncQnhFromGnssAltitude() {
        val (press, gnssAlt) = synchronized(stateLock) { pressureHpa to altitudeWgs84M }
        if (press != null && gnssAlt != null) {
            val solvedQnh = BarometerMath.solveQnhForKnownAltitude(press, gnssAlt.toFloat())
            setQnhHpa(solvedQnh)
        }
    }

    fun setKeepScreenOn(keepOn: Boolean) {
        viewModelScope.launch { prefsStore.setKeepScreenOn(keepOn) }
    }

    fun setMaskCoordinates(mask: Boolean) {
        viewModelScope.launch { prefsStore.setMaskCoordinates(mask) }
    }

    companion object {
        private const val HEADING_SMOOTH_ALPHA = 0.25f
        private const val SCOPE_CAPACITY = 100 // ~5 seconds at 20 Hz IMU buffer stride
        private const val G_TRAIL_CAPACITY = 28
    }
}
