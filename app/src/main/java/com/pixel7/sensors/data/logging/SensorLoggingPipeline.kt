package com.pixel7.sensors.data.logging

import android.content.Context
import android.os.SystemClock
import com.pixel7.sensors.data.TelemetryHub
import com.pixel7.sensors.data.location.RawGnssEvent
import com.pixel7.sensors.data.sensors.RawSensorEvent
import com.pixel7.sensors.domain.logging.CsvLogFormatter
import com.pixel7.sensors.domain.logging.CsvRowSample
import com.pixel7.sensors.domain.logging.LogFileFormat
import com.pixel7.sensors.domain.logging.LoggingConfig
import com.pixel7.sensors.domain.logging.LoggingSessionState
import com.pixel7.sensors.domain.logging.LoggingStatus
import com.pixel7.sensors.domain.logging.SavedLogInfo
import com.pixel7.sensors.domain.logging.XlsxWorkbookWriter
import com.pixel7.sensors.domain.math.BarometerMath
import com.pixel7.sensors.domain.math.GnssMath
import com.pixel7.sensors.domain.math.MagneticMath
import com.pixel7.sensors.domain.math.OrientationMath
import com.pixel7.sensors.domain.math.Quat
import com.pixel7.sensors.domain.math.RosClockMapper
import com.pixel7.sensors.domain.math.RosClockMode
import com.pixel7.sensors.domain.model.Vec3
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.time.ZonedDateTime
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

private class CountingOutputStream(
    private val delegate: OutputStream,
    private val counter: AtomicLong,
) : OutputStream() {
    override fun write(b: Int) {
        delegate.write(b)
        counter.incrementAndGet()
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        delegate.write(b, off, len)
        counter.addAndGet(len.toLong())
    }

    override fun flush() = delegate.flush()
    override fun close() = delegate.close()
}

/**
 * Synchronized multi-sensor XLSX / CSV recording pipeline for Google Pixel 7.
 *
 * Consumes shared hardware streams from [TelemetryHub], maintains latest-sample state per channel
 * in memory, samples at a fixed user-chosen rate (1..100 Hz) in standard SI units and Pixel 7
 * device coordinates, and streams rows asynchronously to MediaStore Downloads.
 */
class SensorLoggingPipeline(
    context: Context,
    private val telemetryHub: TelemetryHub,
    private val config: LoggingConfig,
    private val qnhHpa: Float,
    private val onStatsUpdated: (LoggingSessionState) -> Unit,
    private val onFatalError: (String) -> Unit,
) {
    private val appContext = context.applicationContext
    private val pipelineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sampleChannel = Channel<CsvRowSample>(
        capacity = SAMPLE_QUEUE_CAPACITY,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    private val clockMapper = RosClockMapper(
        initialWallClockEpochNs = System.currentTimeMillis() * 1_000_000L,
        initialElapsedRealtimeNs = SystemClock.elapsedRealtimeNanos(),
    )

    private val isStopped = AtomicBoolean(false)
    private val finalizeMutex = Mutex()
    private val rowsWritten = AtomicLong(0L)
    private val bytesWritten = AtomicLong(0L)
    private val gnssFixesLogged = AtomicLong(0L)

    @Volatile
    private var pendingFile: PendingLogFile? = null

    @Volatile
    private var countingStream: CountingOutputStream? = null

    @Volatile
    private var xlsxWriter: XlsxWorkbookWriter? = null

    @Volatile
    private var sessionStartElapsedNs: Long = 0L

    @Volatile
    private var cachedSavedInfo: SavedLogInfo? = null

    private var sensorCollectorJob: Job? = null
    private var gnssCollectorJob: Job? = null
    private var tickerJob: Job? = null
    private var writerJob: Job? = null
    private var statsJob: Job? = null

    // Latest cached sensor values (guarded by stateLock; O(1) updates only)
    private val stateLock = Any()
    private var accelTotal: Vec3? = null
    private var accelLinear: Vec3? = null
    private var gravity: Vec3? = null
    private var gyroRad: Vec3? = null

    private var latestQuat: Quat? = null
    private var headingMagDeg: Float? = null
    private var pitchDeg: Float? = null
    private var rollDeg: Float? = null

    private var magVec: Vec3? = null
    private var magAccuracy: Int? = null

    private var pressureHpa: Float? = null
    private var baroAltM: Float? = null
    private var prevBaroAltM: Float? = null
    private var prevBaroTimestampNs: Long = 0L
    private var variometerMps: Float? = null
    private var lightLux: Float? = null
    private var proximityCm: Float? = null

    private var hasGnssFix: Boolean = false
    private var gnssDirty: Boolean = false
    private var gnssElapsedNs: Long? = null
    private var latDeg: Double? = null
    private var lonDeg: Double? = null
    private var altWgs84M: Double? = null
    private var speedRawMps: Float? = null
    private var speedFilteredMps: Float? = null
    private var speedAccMps: Float? = null
    private var bearingDeg: Float? = null
    private var horizAccM: Float? = null
    private var vertAccM: Float? = null
    private var satsUsed: Int? = null
    private var hasL5Lock: Boolean? = null
    private var declinationDeg: Float? = null

    fun start() {
        val nowLocal = ZonedDateTime.now()
        val fileName = CsvLogFormatter.buildFileName(
            year = nowLocal.year,
            month = nowLocal.monthValue,
            day = nowLocal.dayOfMonth,
            hour = nowLocal.hour,
            minute = nowLocal.minute,
            second = nowLocal.second,
            extension = config.format.extension,
        )

        pipelineScope.launch(Dispatchers.IO) {
            val opened = try {
                val file = LogFileRepository.openPendingLogFile(
                    context = appContext,
                    fileName = fileName,
                    mimeType = config.format.mimeType,
                )
                val counted = CountingOutputStream(file.outputStream, bytesWritten)
                countingStream = counted

                when (config.format) {
                    LogFileFormat.CSV -> {
                        val headerBytes = (CsvLogFormatter.HEADER_LINE + "\n").toByteArray(StandardCharsets.UTF_8)
                        counted.write(headerBytes)
                        counted.flush()
                    }

                    LogFileFormat.XLSX -> {
                        val writer = XlsxWorkbookWriter(counted)
                        writer.flush()
                        xlsxWriter = writer
                    }
                }
                file
            } catch (t: Throwable) {
                if (!isStopped.get()) {
                    onFatalError(t.message ?: "Unable to open ${config.format.label} log file")
                }
                return@launch
            }

            if (isStopped.get()) {
                runCatching { xlsxWriter?.close() }
                runCatching { countingStream?.close() ?: opened.outputStream.close() }
                LogFileRepository.deletePendingFile(appContext, opened.uri)
                return@launch
            }

            pendingFile = opened
            sessionStartElapsedNs = SystemClock.elapsedRealtimeNanos()

            hydrateInitialGnssState()

            onStatsUpdated(
                LoggingSessionState(
                    status = LoggingStatus.RECORDING,
                    activeFileName = opened.displayName,
                    activeRateHz = config.rate.hz,
                    activeFormat = config.format,
                    elapsedMs = 0L,
                    rowsWritten = 0L,
                    bytesWritten = bytesWritten.get(),
                    measuredHz = 0f,
                    gnssFixesLogged = 0L,
                ),
            )

            sensorCollectorJob = pipelineScope.launch {
                telemetryHub.rawSensors.collect { event ->
                    handleSensorEvent(event)
                }
            }

            gnssCollectorJob = pipelineScope.launch {
                telemetryHub.rawGnss.collect { event ->
                    handleGnssEvent(event)
                }
            }

            writerJob = pipelineScope.launch(Dispatchers.IO) {
                runWriterLoop()
            }

            tickerJob = pipelineScope.launch {
                runSamplingTicker(sessionStartElapsedNs)
            }

            statsJob = pipelineScope.launch {
                runStatsLoop(opened.displayName)
            }
        }
    }

    suspend fun stopAndFinalize(): SavedLogInfo? = finalizeMutex.withLock {
        cachedSavedInfo?.let { return@withLock it }
        isStopped.set(true)

        tickerJob?.cancel()
        sensorCollectorJob?.cancel()
        gnssCollectorJob?.cancel()
        statsJob?.cancel()
        sampleChannel.close()

        runCatching { writerJob?.join() }

        val file = pendingFile
        val elapsedMs = if (sessionStartElapsedNs > 0L) {
            ((SystemClock.elapsedRealtimeNanos() - sessionStartElapsedNs) / 1_000_000L).coerceAtLeast(0L)
        } else {
            0L
        }

        var saved: SavedLogInfo? = null
        if (file != null) {
            withContext(Dispatchers.IO) {
                runCatching { xlsxWriter?.close() }
                runCatching {
                    val s = countingStream ?: file.outputStream
                    s.flush()
                    s.close()
                }
                LogFileRepository.finalizePendingFile(appContext, file.uri)
            }
            saved = SavedLogInfo(
                displayName = file.displayName,
                relativePath = file.relativePath,
                contentUriString = file.uri.toString(),
                rowCount = rowsWritten.get(),
                bytesWritten = bytesWritten.get(),
                durationMs = elapsedMs,
                rateHz = config.rate.hz,
                format = config.format,
                mimeType = config.format.mimeType,
            )
            cachedSavedInfo = saved
        }

        pipelineScope.cancel()
        saved
    }

    private fun hydrateInitialGnssState() {
        if (!config.sensors.gnss || !telemetryHub.gnssSource.hasFinePermission()) return
        val sat = telemetryHub.latestGnssSatellites
        val fix = telemetryHub.latestGnssFix
        synchronized(stateLock) {
            if (sat != null) {
                satsUsed = sat.usedCount
                hasL5Lock = sat.hasL5Lock
            }
            if (fix != null) {
                declinationDeg = fix.declinationDeg
                applyGnssFixLocked(fix, markUpdated = false)
            }
        }
    }

    private fun handleSensorEvent(event: RawSensorEvent) {
        synchronized(stateLock) {
            when (event) {
                is RawSensorEvent.RotationVector -> {
                    if (!config.sensors.orientation) return
                    latestQuat = Quat.fromRotationVector(event.qx, event.qy, event.qz, event.qw)
                    val r = OrientationMath.quaternionToRotationMatrix(
                        qx = event.qx,
                        qy = event.qy,
                        qz = event.qz,
                        qw = event.qw,
                    )
                    updateDeviceOrientationLocked(r)
                }

                is RawSensorEvent.Accelerometer -> {
                    accelTotal = event.vec
                    if (config.sensors.orientation && !telemetryHub.availability.hasRotationVector) {
                        val mag = magVec
                        if (mag != null) {
                            OrientationMath.computeRotationMatrixFromGravityAndMag(event.vec, mag)?.let { r ->
                                updateDeviceOrientationLocked(r)
                            }
                        }
                    }
                }

                is RawSensorEvent.LinearAcceleration -> {
                    if (config.sensors.imu) accelLinear = event.vec
                }

                is RawSensorEvent.Gravity -> {
                    if (config.sensors.imu) gravity = event.vec
                }

                is RawSensorEvent.Gyroscope -> {
                    if (config.sensors.imu) gyroRad = event.vec
                }

                is RawSensorEvent.MagneticField -> {
                    magVec = event.vec
                    magAccuracy = event.accuracy
                    if (config.sensors.orientation && !telemetryHub.availability.hasRotationVector) {
                        val accel = accelTotal
                        if (accel != null) {
                            OrientationMath.computeRotationMatrixFromGravityAndMag(accel, event.vec)?.let { r ->
                                updateDeviceOrientationLocked(r)
                            }
                        }
                    }
                }

                is RawSensorEvent.MagneticAccuracy -> {
                    magAccuracy = event.accuracy
                }

                is RawSensorEvent.Pressure -> {
                    if (!config.sensors.environment) return
                    pressureHpa = event.hpa
                    val alt = BarometerMath.isaAltitudeMeters(event.hpa, qnhHpa)
                    val prevAlt = prevBaroAltM
                    if (prevAlt != null && prevBaroTimestampNs > 0L) {
                        val dtSec = (event.timestampNs - prevBaroTimestampNs) / 1_000_000_000f
                        variometerMps = BarometerMath.computeVariometerMps(
                            previousAltitudeM = prevAlt,
                            currentAltitudeM = alt,
                            dtSeconds = dtSec,
                            previousRateMps = variometerMps ?: 0f,
                            alpha = 0.22f,
                        )
                    } else if (variometerMps == null) {
                        variometerMps = 0f
                    }
                    baroAltM = alt
                    prevBaroAltM = alt
                    prevBaroTimestampNs = event.timestampNs
                }

                is RawSensorEvent.AmbientLight -> {
                    if (config.sensors.environment) lightLux = event.lux
                }

                is RawSensorEvent.Proximity -> {
                    if (config.sensors.environment) proximityCm = event.distanceCm
                }
            }
        }
    }

    private fun updateDeviceOrientationLocked(r: FloatArray) {
        val euler = OrientationMath.getOrientation(r)
        headingMagDeg = OrientationMath.normalizeAzimuthDeg(euler.azimuthRad)
        pitchDeg = OrientationMath.radToDeg(euler.pitchRad)
        rollDeg = OrientationMath.radToDeg(euler.rollRad)
    }

    private fun handleGnssEvent(event: RawGnssEvent) {
        if (!config.sensors.gnss) return
        synchronized(stateLock) {
            when (event) {
                is RawGnssEvent.FixUpdate -> applyGnssFixLocked(event, markUpdated = true)
                is RawGnssEvent.SatellitesUpdate -> {
                    satsUsed = event.usedCount
                    hasL5Lock = event.hasL5Lock
                }
                is RawGnssEvent.ProviderStatus -> Unit
            }
        }
    }

    private fun applyGnssFixLocked(fix: RawGnssEvent.FixUpdate, markUpdated: Boolean) {
        hasGnssFix = true
        if (markUpdated) {
            gnssDirty = true
        }
        gnssElapsedNs = if (fix.elapsedRealtimeNanos > 0L) {
            fix.elapsedRealtimeNanos
        } else {
            SystemClock.elapsedRealtimeNanos()
        }
        latDeg = fix.latitudeDeg
        lonDeg = fix.longitudeDeg
        altWgs84M = fix.altitudeWgs84M
        speedRawMps = if (fix.hasSpeed) fix.rawSpeedMps else null
        val (filtered, _) = GnssMath.filterStationarySpeed(
            rawSpeedMps = fix.rawSpeedMps,
            hasSpeed = fix.hasSpeed,
            speedAccuracyMps = fix.speedAccuracyMps,
        )
        speedFilteredMps = if (fix.hasSpeed) filtered else null
        speedAccMps = fix.speedAccuracyMps
        bearingDeg = GnssMath.filterCourseOverGround(
            bearingDeg = fix.bearingDeg,
            hasBearing = fix.hasBearing,
            filteredSpeedMps = filtered,
        )
        horizAccM = fix.horizontalAccuracyM
        vertAccM = fix.verticalAccuracyM
        if (fix.declinationDeg != null) {
            declinationDeg = fix.declinationDeg
        }
    }

    private fun snapshotRow(nowElapsedNs: Long, startElapsedNs: Long): CsvRowSample {
        val stamp = clockMapper.mapHardwareTimestamp(nowElapsedNs, RosClockMode.EPOCH_ANCHORED)
        val epochNs = stamp.sec * 1_000_000_000L + stamp.nanosec
        val relTimeSec = ((nowElapsedNs - startElapsedNs).coerceAtLeast(0L)) / 1_000_000_000.0

        return synchronized(stateLock) {
            val isFreshGnss = config.sensors.gnss && gnssDirty
            if (isFreshGnss) {
                gnssDirty = false
                gnssFixesLogged.incrementAndGet()
            }

            val decl = declinationDeg
            val magHeading = if (config.sensors.orientation) headingMagDeg else null
            val trueHeading = if (magHeading != null && decl != null) {
                MagneticMath.toTrueNorth(magHeading, decl)
            } else {
                null
            }

            val q = if (config.sensors.orientation) latestQuat else null
            val mag = if (config.sensors.magnetometer) magVec else null
            val useGnssFix = config.sensors.gnss && hasGnssFix

            CsvRowSample(
                epochNs = epochNs,
                elapsedRealtimeNs = nowElapsedNs,
                relTimeSec = relTimeSec,
                accelTotal = if (config.sensors.imu) accelTotal else null,
                accelLinear = if (config.sensors.imu) accelLinear else null,
                gravity = if (config.sensors.imu) gravity else null,
                gyroRadPerSec = if (config.sensors.imu) gyroRad else null,
                quatX = q?.x,
                quatY = q?.y,
                quatZ = q?.z,
                quatW = q?.w,
                headingMagDeg = magHeading,
                headingTrueDeg = trueHeading,
                pitchDeg = if (config.sensors.orientation) pitchDeg else null,
                rollDeg = if (config.sensors.orientation) rollDeg else null,
                magMicroTesla = mag,
                magNormMicroTesla = mag?.magnitude,
                magAccuracy = if (config.sensors.magnetometer) magAccuracy else null,
                gnssEnabled = config.sensors.gnss,
                gnssUpdated = isFreshGnss,
                gnssElapsedNs = if (useGnssFix) gnssElapsedNs else null,
                latDeg = if (useGnssFix) latDeg else null,
                lonDeg = if (useGnssFix) lonDeg else null,
                altWgs84M = if (useGnssFix) altWgs84M else null,
                speedRawMps = if (useGnssFix) speedRawMps else null,
                speedFilteredMps = if (useGnssFix) speedFilteredMps else null,
                speedAccMps = if (useGnssFix) speedAccMps else null,
                bearingDeg = if (useGnssFix) bearingDeg else null,
                horizAccM = if (useGnssFix) horizAccM else null,
                vertAccM = if (useGnssFix) vertAccM else null,
                satsUsed = if (config.sensors.gnss) satsUsed else null,
                hasL5 = if (config.sensors.gnss) hasL5Lock else null,
                pressureHpa = if (config.sensors.environment) pressureHpa else null,
                baroAltM = if (config.sensors.environment) baroAltM else null,
                variometerMps = if (config.sensors.environment) variometerMps else null,
                lightLux = if (config.sensors.environment) lightLux else null,
                proximityCm = if (config.sensors.environment) proximityCm else null,
            )
        }
    }

    private suspend fun runSamplingTicker(startElapsedNs: Long) {
        val periodNs = config.rate.periodNs
        var tickIndex = 0L

        while (pipelineScope.isActive && !isStopped.get()) {
            val targetNs = startElapsedNs + tickIndex * periodNs
            val nowNs = SystemClock.elapsedRealtimeNanos()
            val waitNs = targetNs - nowNs
            if (waitNs > 1_000_000L) {
                delay(waitNs / 1_000_000L)
            }
            if (!pipelineScope.isActive || isStopped.get()) break

            val sampleElapsedNs = SystemClock.elapsedRealtimeNanos()
            val rowSample = snapshotRow(sampleElapsedNs, startElapsedNs)
            sampleChannel.trySend(rowSample)

            tickIndex++
            val behindNs = sampleElapsedNs - targetNs
            if (behindNs > periodNs * 2L) {
                tickIndex += behindNs / periodNs
            }
        }
    }

    private suspend fun runWriterLoop() {
        val stream = countingStream ?: return
        val csvBuilder = StringBuilder(384)
        var lastFlushMs = SystemClock.elapsedRealtime()
        try {
            for (sample in sampleChannel) {
                when (config.format) {
                    LogFileFormat.CSV -> {
                        val line = CsvLogFormatter.formatRow(sample, csvBuilder) + "\n"
                        stream.write(line.toByteArray(StandardCharsets.UTF_8))
                    }

                    LogFileFormat.XLSX -> {
                        xlsxWriter?.writeRow(sample)
                    }
                }
                rowsWritten.incrementAndGet()

                val nowMs = SystemClock.elapsedRealtime()
                if (nowMs - lastFlushMs >= FLUSH_INTERVAL_MS) {
                    when (config.format) {
                        LogFileFormat.CSV -> stream.flush()
                        LogFileFormat.XLSX -> xlsxWriter?.flush()
                    }
                    lastFlushMs = nowMs
                }
            }
            when (config.format) {
                LogFileFormat.CSV -> stream.flush()
                LogFileFormat.XLSX -> xlsxWriter?.flush()
            }
        } catch (_: CancellationException) {
            runCatching {
                when (config.format) {
                    LogFileFormat.CSV -> stream.flush()
                    LogFileFormat.XLSX -> xlsxWriter?.flush()
                }
            }
        } catch (e: IOException) {
            if (!isStopped.get()) {
                isStopped.set(true)
                onFatalError(e.message ?: "Disk write failure while logging ${config.format.label}")
            }
        }
    }

    private suspend fun runStatsLoop(fileName: String) {
        var prevTickMs = SystemClock.elapsedRealtime()
        var prevRows = rowsWritten.get()
        while (pipelineScope.isActive && !isStopped.get()) {
            delay(STATS_INTERVAL_MS)
            if (isStopped.get()) break

            val nowMs = SystemClock.elapsedRealtime()
            val dtSec = ((nowMs - prevTickMs).coerceAtLeast(100L)) / 1000f
            val totalRows = rowsWritten.get()
            val deltaRows = (totalRows - prevRows).coerceAtLeast(0L)
            prevTickMs = nowMs
            prevRows = totalRows

            val elapsedMs = ((SystemClock.elapsedRealtimeNanos() - sessionStartElapsedNs) / 1_000_000L)
                .coerceAtLeast(0L)

            onStatsUpdated(
                LoggingSessionState(
                    status = LoggingStatus.RECORDING,
                    activeFileName = fileName,
                    activeRateHz = config.rate.hz,
                    activeFormat = config.format,
                    elapsedMs = elapsedMs,
                    rowsWritten = totalRows,
                    bytesWritten = bytesWritten.get(),
                    measuredHz = deltaRows / dtSec,
                    gnssFixesLogged = gnssFixesLogged.get(),
                ),
            )
        }
    }

    companion object {
        private const val SAMPLE_QUEUE_CAPACITY = 512
        private const val FLUSH_INTERVAL_MS = 2_000L
        private const val STATS_INTERVAL_MS = 500L
    }
}
