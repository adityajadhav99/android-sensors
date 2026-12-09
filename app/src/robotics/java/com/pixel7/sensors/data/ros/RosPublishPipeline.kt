package com.pixel7.sensors.data.ros

import android.os.SystemClock
import com.pixel7.sensors.data.TelemetryHub
import com.pixel7.sensors.data.location.RawGnssEvent
import com.pixel7.sensors.data.sensors.RawSensorEvent
import com.pixel7.sensors.domain.math.GnssMath
import com.pixel7.sensors.domain.math.MagneticMath
import com.pixel7.sensors.domain.math.Quat
import com.pixel7.sensors.domain.math.RosClockMapper
import com.pixel7.sensors.domain.math.RosMountingMath
import com.pixel7.sensors.domain.model.Vec3
import com.pixel7.sensors.domain.ros.RosBridgeJsonSerializer
import com.pixel7.sensors.domain.ros.RosConfig
import com.pixel7.sensors.domain.ros.RosConnectionState
import com.pixel7.sensors.domain.ros.RosTelemetryStats
import com.pixel7.sensors.domain.ros.RosTopicId
import com.pixel7.sensors.domain.ros.RosTopicStats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.EnumMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

private data class OutboundRosFrame(
    val topicId: RosTopicId,
    val resolvedTopic: String,
    val json: String,
)

/**
 * Non-blocking, hardware-timestamped ROS 2 / ROS 1 telemetry publishing pipeline.
 *
 * Subscribes directly to [TelemetryHub] shared raw hardware streams, applies REP-103 mounting
 * transforms and monotonic-anchored timestamps, and streams JSON frames through a bounded
 * DROP_OLDEST channel so Wi-Fi hiccups never stall sensor callbacks or UI frames.
 */
class RosPublishPipeline(
    private val telemetryHub: TelemetryHub,
    private val configFlow: StateFlow<RosConfig>,
    private val onStatsUpdated: (RosTelemetryStats) -> Unit,
) {
    private val pipelineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val outboundQueue = Channel<OutboundRosFrame>(
        capacity = QUEUE_CAPACITY,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    private val pendingQueueDepth = AtomicInteger(0)
    private val droppedFrames = AtomicLong(0L)
    private val totalMessagesSent = AtomicLong(0L)
    private val windowBytesSent = AtomicLong(0L)
    private val windowTotalMsgs = AtomicLong(0L)

    private val statsLock = Any()
    private val perTopicTotals = EnumMap<RosTopicId, Long>(RosTopicId::class.java)
    private val perTopicWindowCounts = EnumMap<RosTopicId, Long>(RosTopicId::class.java)

    private val clockMapper = RosClockMapper(
        initialWallClockEpochNs = System.currentTimeMillis() * 1_000_000L,
        initialElapsedRealtimeNs = SystemClock.elapsedRealtimeNanos(),
    )

    // Latest cached IMU sub-sensor state for clean synchronized sensor_msgs/Imu output
    private val sensorStateLock = Any()
    private var latestOrientationRaw: Quat? = null
    private var latestOrientationAccRad: Float? = null
    private var latestAccelRaw: Vec3? = null
    private var latestGyroRaw: Vec3? = null
    private var lastImuPublishNs: Long = 0L
    private var lastTfPublishNs: Long = 0L

    @Volatile
    private var connectionState: RosConnectionState = RosConnectionState.CONNECTING

    @Volatile
    private var lastError: String? = null

    @Volatile
    private var reconnectCount: Int = 0

    @Volatile
    private var activeClient: LocalLanWebSocketClient? = null

    @Volatile
    private var isStopped = false

    private var writerJob: Job? = null

    fun start() {
        // 1. Collect raw hardware sensor events from shared TelemetryHub
        pipelineScope.launch {
            telemetryHub.rawSensors.collect { event ->
                handleSensorEvent(event, configFlow.value)
            }
        }

        // 2. Collect raw AOSP GNSS events from shared TelemetryHub
        pipelineScope.launch {
            telemetryHub.rawGnss.collect { event ->
                handleGnssEvent(event, configFlow.value)
            }
        }

        // 3. Dedicated I/O WebSocket connection + reconnect + advertise + writer loop
        writerJob = pipelineScope.launch(Dispatchers.IO) {
            runConnectionLoop()
        }

        // 4. Lightweight 2 Hz telemetry throughput & Hz stats emitter
        pipelineScope.launch {
            var lastTickMs = SystemClock.elapsedRealtime()
            while (isActive && !isStopped) {
                delay(STATS_INTERVAL_MS)
                val nowMs = SystemClock.elapsedRealtime()
                val elapsedSec = ((nowMs - lastTickMs).coerceAtLeast(100L)) / 1000f
                lastTickMs = nowMs

                val bytesInWindow = windowBytesSent.getAndSet(0L)
                val msgsInWindow = windowTotalMsgs.getAndSet(0L)
                val perTopicSnapshot = synchronized(statsLock) {
                    val map = LinkedHashMap<RosTopicId, RosTopicStats>(RosTopicId.entries.size)
                    for (id in RosTopicId.entries) {
                        val total = perTopicTotals[id] ?: 0L
                        val win = perTopicWindowCounts.put(id, 0L) ?: 0L
                        map[id] = RosTopicStats(
                            publishedCount = total,
                            measuredHz = win / elapsedSec,
                        )
                    }
                    map
                }

                onStatsUpdated(
                    RosTelemetryStats(
                        connectionState = connectionState,
                        isPublishingActive = !isStopped,
                        isForegroundServiceActive = !isStopped,
                        activeEndpoint = configFlow.value.endpointUri,
                        totalMessagesSent = totalMessagesSent.get(),
                        totalHz = msgsInWindow / elapsedSec,
                        txKBps = (bytesInWindow / 1024f) / elapsedSec,
                        droppedFrames = droppedFrames.get(),
                        reconnectCount = reconnectCount,
                        lastError = lastError,
                        perTopic = perTopicSnapshot,
                    ),
                )
            }
        }
    }

    fun stop() {
        if (isStopped) return
        isStopped = true
        val client = activeClient
        val currentCfg = configFlow.value
        // Best-effort quick unadvertise & RFC 6455 close off main thread
        CoroutineScope(Dispatchers.IO).launch {
            withTimeoutOrNull(750L) {
                if (client != null && client.isConnected) {
                    for (topicId in currentCfg.topics.enabledTopics()) {
                        runCatching {
                            client.sendText(
                                RosBridgeJsonSerializer.buildUnadvertiseJson(
                                    topicId.resolvedTopicName(currentCfg.namespace),
                                ),
                            )
                        }
                    }
                }
                client?.closeGracefully()
            }
        }
        pipelineScope.cancel()
        outboundQueue.close()
    }

    private fun enqueue(topicId: RosTopicId, resolvedTopic: String, json: String) {
        if (connectionState != RosConnectionState.STREAMING || isStopped) return
        val depth = pendingQueueDepth.incrementAndGet()
        if (depth > QUEUE_CAPACITY) {
            pendingQueueDepth.decrementAndGet()
            droppedFrames.incrementAndGet()
        }
        outboundQueue.trySend(OutboundRosFrame(topicId, resolvedTopic, json))
    }

    private fun handleSensorEvent(event: RawSensorEvent, config: RosConfig) {
        if (connectionState != RosConnectionState.STREAMING) return
        val minImuIntervalNs = 1_000_000_000L / config.sanitizedImuRateHz.toLong()

        when (event) {
            is RawSensorEvent.RotationVector -> {
                val qRaw = Quat.fromRotationVector(event.qx, event.qy, event.qz, event.qw)
                var shouldPublishTf = false
                var shouldFallbackImu = false
                synchronized(sensorStateLock) {
                    latestOrientationRaw = qRaw
                    latestOrientationAccRad = event.estimatedAccuracyRad
                    if (config.topics.tf && (event.timestampNs - lastTfPublishNs) >= minImuIntervalNs) {
                        lastTfPublishNs = event.timestampNs
                        shouldPublishTf = true
                    }
                    if (!telemetryHub.availability.hasGyroscope &&
                        !telemetryHub.availability.hasAccelerometer &&
                        config.topics.imuData &&
                        (event.timestampNs - lastImuPublishNs) >= minImuIntervalNs
                    ) {
                        lastImuPublishNs = event.timestampNs
                        shouldFallbackImu = true
                    }
                }
                if (shouldPublishTf) {
                    val qRos = RosMountingMath.transformOrientation(qRaw, config.mountingPreset)
                    val stamp = clockMapper.mapHardwareTimestamp(event.timestampNs, config.clockMode)
                    val topic = RosTopicId.TF.resolvedTopicName(config.namespace)
                    val json = RosBridgeJsonSerializer.buildTfOrientationPublishJson(
                        topic = topic,
                        parentFrameId = config.tfParentFrameId.ifBlank { "odom" },
                        childFrameId = config.frameId.ifBlank { "pixel7_imu_link" },
                        stamp = stamp,
                        version = config.protocolVersion,
                        orientation = qRos,
                    )
                    enqueue(RosTopicId.TF, topic, json)
                }
                if (shouldFallbackImu) {
                    emitImuSample(event.timestampNs, config)
                }
            }

            is RawSensorEvent.Accelerometer -> {
                var triggerImu = false
                synchronized(sensorStateLock) {
                    latestAccelRaw = event.vec
                    if (!telemetryHub.availability.hasGyroscope &&
                        config.topics.imuData &&
                        (event.timestampNs - lastImuPublishNs) >= minImuIntervalNs
                    ) {
                        lastImuPublishNs = event.timestampNs
                        triggerImu = true
                    }
                }
                if (triggerImu) {
                    emitImuSample(event.timestampNs, config)
                }
            }

            is RawSensorEvent.Gyroscope -> {
                var triggerImu = false
                synchronized(sensorStateLock) {
                    latestGyroRaw = event.vec
                    if (config.topics.imuData && (event.timestampNs - lastImuPublishNs) >= minImuIntervalNs) {
                        lastImuPublishNs = event.timestampNs
                        triggerImu = true
                    }
                }
                if (triggerImu) {
                    emitImuSample(event.timestampNs, config)
                }
            }

            is RawSensorEvent.MagneticField -> {
                if (!config.topics.imuMag) return
                val quality = MagneticMath.evaluateQuality(event.vec, event.accuracy)
                val magRos = RosMountingMath.transformVector(event.vec, config.mountingPreset)
                val stamp = clockMapper.mapHardwareTimestamp(event.timestampNs, config.clockMode)
                val topic = RosTopicId.IMU_MAG.resolvedTopicName(config.namespace)
                val json = RosBridgeJsonSerializer.buildMagneticFieldPublishJson(
                    topic = topic,
                    frameId = config.frameId.ifBlank { "pixel7_imu_link" },
                    stamp = stamp,
                    version = config.protocolVersion,
                    fieldMicroTesla = magRos,
                    quality = quality,
                )
                enqueue(RosTopicId.IMU_MAG, topic, json)
            }

            is RawSensorEvent.Pressure -> {
                if (!config.topics.baroPressure) return
                val stamp = clockMapper.mapHardwareTimestamp(event.timestampNs, config.clockMode)
                val topic = RosTopicId.BARO_PRESSURE.resolvedTopicName(config.namespace)
                val json = RosBridgeJsonSerializer.buildFluidPressurePublishJson(
                    topic = topic,
                    frameId = config.frameId.ifBlank { "pixel7_imu_link" },
                    stamp = stamp,
                    version = config.protocolVersion,
                    pressureHpa = event.hpa,
                )
                enqueue(RosTopicId.BARO_PRESSURE, topic, json)
            }

            is RawSensorEvent.AmbientLight -> {
                if (!config.topics.envIlluminance) return
                val stamp = clockMapper.mapHardwareTimestamp(event.timestampNs, config.clockMode)
                val topic = RosTopicId.ENV_ILLUMINANCE.resolvedTopicName(config.namespace)
                val json = RosBridgeJsonSerializer.buildIlluminancePublishJson(
                    topic = topic,
                    frameId = config.frameId.ifBlank { "pixel7_imu_link" },
                    stamp = stamp,
                    version = config.protocolVersion,
                    lux = event.lux,
                )
                enqueue(RosTopicId.ENV_ILLUMINANCE, topic, json)
            }

            is RawSensorEvent.Proximity -> {
                if (!config.topics.envProximity) return
                val stamp = clockMapper.mapHardwareTimestamp(event.timestampNs, config.clockMode)
                val topic = RosTopicId.ENV_PROXIMITY.resolvedTopicName(config.namespace)
                val json = RosBridgeJsonSerializer.buildProximityRangePublishJson(
                    topic = topic,
                    frameId = config.frameId.ifBlank { "pixel7_imu_link" },
                    stamp = stamp,
                    version = config.protocolVersion,
                    distanceCm = event.distanceCm,
                    maxRangeCm = event.maxRangeCm,
                )
                enqueue(RosTopicId.ENV_PROXIMITY, topic, json)
            }

            is RawSensorEvent.LinearAcceleration,
            is RawSensorEvent.Gravity,
            is RawSensorEvent.MagneticAccuracy,
            -> Unit
        }
    }

    private fun emitImuSample(timestampNs: Long, config: RosConfig) {
        val (qRaw, qAcc, gyroRaw, accelRaw) = synchronized(sensorStateLock) {
            ImuCacheSnapshot(latestOrientationRaw, latestOrientationAccRad, latestGyroRaw, latestAccelRaw)
        }
        val qRos = qRaw?.let { RosMountingMath.transformOrientation(it, config.mountingPreset) }
        val gyroRos = gyroRaw?.let { RosMountingMath.transformVector(it, config.mountingPreset) }
        val accelRos = accelRaw?.let { RosMountingMath.transformVector(it, config.mountingPreset) }
        val stamp = clockMapper.mapHardwareTimestamp(timestampNs, config.clockMode)
        val topic = RosTopicId.IMU_DATA.resolvedTopicName(config.namespace)

        val json = RosBridgeJsonSerializer.buildImuPublishJson(
            topic = topic,
            frameId = config.frameId.ifBlank { "pixel7_imu_link" },
            stamp = stamp,
            version = config.protocolVersion,
            orientation = qRos,
            orientationStdRad = qAcc,
            angularVelocityRadPerSec = gyroRos,
            linearAccelProperMps2 = accelRos,
        )
        enqueue(RosTopicId.IMU_DATA, topic, json)
    }

    private fun handleGnssEvent(event: RawGnssEvent, config: RosConfig) {
        if (connectionState != RosConnectionState.STREAMING) return
        if (event !is RawGnssEvent.FixUpdate) return

        val tsNs = if (event.elapsedRealtimeNanos > 0L) {
            event.elapsedRealtimeNanos
        } else {
            SystemClock.elapsedRealtimeNanos()
        }
        val stamp = clockMapper.mapHardwareTimestamp(tsNs, config.clockMode)
        val frameId = config.frameId.ifBlank { "pixel7_imu_link" }

        if (config.topics.gpsFix) {
            val topic = RosTopicId.GPS_FIX.resolvedTopicName(config.namespace)
            val json = RosBridgeJsonSerializer.buildNavSatFixPublishJson(
                topic = topic,
                frameId = frameId,
                stamp = stamp,
                version = config.protocolVersion,
                hasFix = true,
                serviceBitmask = event.serviceBitmask,
                latitudeDeg = event.latitudeDeg,
                longitudeDeg = event.longitudeDeg,
                altitudeWgs84M = event.altitudeWgs84M,
                horizontalAccuracyM = event.horizontalAccuracyM,
                verticalAccuracyM = event.verticalAccuracyM,
            )
            enqueue(RosTopicId.GPS_FIX, topic, json)
        }

        if (config.topics.gpsVel) {
            val (clampedSpeed, _) = GnssMath.filterStationarySpeed(
                rawSpeedMps = event.rawSpeedMps,
                hasSpeed = event.hasSpeed,
                speedAccuracyMps = event.speedAccuracyMps,
            )
            val cog = GnssMath.filterCourseOverGround(
                bearingDeg = event.bearingDeg,
                hasBearing = event.hasBearing,
                filteredSpeedMps = clampedSpeed,
            )
            val enuVel = RosMountingMath.gnssSpeedBearingToEnuVelocity(
                speedMps = clampedSpeed,
                bearingDeg = cog,
            )
            val topic = RosTopicId.GPS_VEL.resolvedTopicName(config.namespace)
            val json = RosBridgeJsonSerializer.buildGnssVelocityPublishJson(
                topic = topic,
                frameId = config.tfParentFrameId.ifBlank { "odom" },
                stamp = stamp,
                version = config.protocolVersion,
                enuVelocityMps = enuVel,
                speedAccuracyMps = event.speedAccuracyMps,
            )
            enqueue(RosTopicId.GPS_VEL, topic, json)
        }
    }

    private suspend fun runConnectionLoop() {
        var backoffMs = INITIAL_BACKOFF_MS
        while (pipelineScope.isActive && !isStopped) {
            val cfg = configFlow.value
            val client = LocalLanWebSocketClient()
            activeClient = client

            connectionState = if (reconnectCount == 0) {
                RosConnectionState.CONNECTING
            } else {
                RosConnectionState.RECONNECTING
            }

            try {
                client.connect(
                    rawHost = cfg.host,
                    port = cfg.port,
                    useTls = cfg.useTls,
                    allowCgnatVpn = cfg.allowCgnatVpn,
                )

                val advertised = EnumMap<RosTopicId, String>(RosTopicId::class.java)
                syncAdvertisements(client, advertised, cfg)

                backoffMs = INITIAL_BACKOFF_MS
                lastError = null
                connectionState = RosConnectionState.STREAMING

                // Launch reader coroutine for incoming server Ping/Close frames
                val readerJob = pipelineScope.launch(Dispatchers.IO) {
                    client.runReaderLoop()
                }

                // Track connection parameters so host/port/TLS edits trigger a clean reconnect
                val connectedHost = cfg.host.trim()
                val connectedPort = cfg.port
                val connectedTls = cfg.useTls
                val connectedCgnat = cfg.allowCgnatVpn

                try {
                    while (pipelineScope.isActive && !isStopped && client.isConnected) {
                        val liveCfg = configFlow.value
                        if (liveCfg.host.trim() != connectedHost ||
                            liveCfg.port != connectedPort ||
                            liveCfg.useTls != connectedTls ||
                            liveCfg.allowCgnatVpn != connectedCgnat
                        ) {
                            break
                        }

                        syncAdvertisements(client, advertised, liveCfg)

                        val frame = withTimeoutOrNull(250L) { outboundQueue.receive() } ?: continue
                        pendingQueueDepth.decrementAndGet().coerceAtLeast(0)

                        if (advertised[frame.topicId] != frame.resolvedTopic) continue

                        val bytesWritten = client.sendText(frame.json)
                        totalMessagesSent.incrementAndGet()
                        windowTotalMsgs.incrementAndGet()
                        windowBytesSent.addAndGet(bytesWritten.toLong())
                        synchronized(statsLock) {
                            perTopicTotals[frame.topicId] = (perTopicTotals[frame.topicId] ?: 0L) + 1L
                            perTopicWindowCounts[frame.topicId] = (perTopicWindowCounts[frame.topicId] ?: 0L) + 1L
                        }
                    }
                } finally {
                    readerJob.cancel()
                    client.closeGracefully()
                }
            } catch (e: CancellationException) {
                client.closeGracefully()
                throw e
            } catch (e: LanPolicyViolationException) {
                client.closeGracefully()
                lastError = e.message ?: "Endpoint blocked by LAN-only security policy."
                connectionState = RosConnectionState.ERROR
                // Policy violations do not auto-retry until user edits host/port
                delay(1500L)
                continue
            } catch (e: IOException) {
                client.closeGracefully()
                lastError = e.message ?: "Unable to connect to ${cfg.endpointUri}"
                connectionState = RosConnectionState.RECONNECTING
                reconnectCount++
            }

            if (pipelineScope.isActive && !isStopped) {
                delay(backoffMs)
                backoffMs = (backoffMs * 2L).coerceAtMost(MAX_BACKOFF_MS)
            }
        }
    }

    @Throws(IOException::class)
    private fun syncAdvertisements(
        client: LocalLanWebSocketClient,
        advertised: MutableMap<RosTopicId, String>,
        config: RosConfig,
    ) {
        val desired = LinkedHashMap<RosTopicId, String>()
        for (id in config.topics.enabledTopics()) {
            desired[id] = id.resolvedTopicName(config.namespace)
        }

        // Unadvertise disabled or renamed topics
        val toRemove = advertised.entries.filter { (id, name) -> desired[id] != name }.toList()
        for ((id, oldName) in toRemove) {
            client.sendText(RosBridgeJsonSerializer.buildUnadvertiseJson(oldName))
            advertised.remove(id)
        }

        // Advertise newly enabled or renamed topics
        for ((id, targetName) in desired) {
            if (advertised[id] != targetName) {
                val adv = RosBridgeJsonSerializer.buildAdvertiseJson(
                    topic = targetName,
                    topicId = id,
                    version = config.protocolVersion,
                )
                client.sendText(adv)
                advertised[id] = targetName
            }
        }
    }

    private data class ImuCacheSnapshot(
        val orientation: Quat?,
        val orientationAccRad: Float?,
        val gyro: Vec3?,
        val accel: Vec3?,
    )

    companion object {
        private const val QUEUE_CAPACITY = 64
        private const val STATS_INTERVAL_MS = 500L
        private const val INITIAL_BACKOFF_MS = 1_000L
        private const val MAX_BACKOFF_MS = 10_000L
    }
}
