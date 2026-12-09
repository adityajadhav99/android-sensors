package com.pixel7.sensors.data.logging

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.pixel7.sensors.MainActivity
import com.pixel7.sensors.R
import com.pixel7.sensors.data.TelemetryHub
import com.pixel7.sensors.domain.logging.CsvLogFormatter
import com.pixel7.sensors.domain.logging.LoggingConfig
import com.pixel7.sensors.domain.logging.LoggingSessionState
import com.pixel7.sensors.domain.logging.LoggingStatus
import com.pixel7.sensors.domain.logging.SavedLogInfo
import com.pixel7.sensors.domain.math.BarometerMath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Shared in-process runtime state bridge between [SensorLoggingService] and UI ViewModels.
 * Works identically in both 'airgapped' and 'robotics' flavors with zero network usage.
 */
object SensorLoggingRuntime {

    private val _sessionState = MutableStateFlow(LoggingSessionState())
    val sessionState: StateFlow<LoggingSessionState> = _sessionState.asStateFlow()

    internal val activeConfigFlow = MutableStateFlow(LoggingConfig())
    internal val activeQnhFlow = MutableStateFlow(BarometerMath.STANDARD_SEA_LEVEL_HPA)

    fun start(context: Context, config: LoggingConfig, qnhHpa: Float) {
        if (!config.sensors.anyEnabled) {
            _sessionState.update {
                it.copy(
                    status = LoggingStatus.ERROR,
                    lastError = "Enable at least one sensor group before logging.",
                )
            }
            return
        }
        activeConfigFlow.value = config
        activeQnhFlow.value = qnhHpa
        val intent = Intent(context.applicationContext, SensorLoggingService::class.java).apply {
            action = SensorLoggingService.ACTION_START
        }
        ContextCompat.startForegroundService(context.applicationContext, intent)
    }

    fun stop(context: Context) {
        val intent = Intent(context.applicationContext, SensorLoggingService::class.java).apply {
            action = SensorLoggingService.ACTION_STOP
        }
        runCatching {
            context.applicationContext.startService(intent)
        }
    }

    fun dismissSavedBanner() {
        _sessionState.update { it.copy(lastSavedLog = null, exportNotice = null) }
    }

    fun setExportNotice(notice: String?) {
        _sessionState.update { it.copy(exportNotice = notice) }
    }

    fun dismissError() {
        _sessionState.update {
            if (it.status == LoggingStatus.ERROR) {
                it.copy(status = LoggingStatus.IDLE, lastError = null)
            } else {
                it.copy(lastError = null)
            }
        }
    }

    internal fun updateStats(state: LoggingSessionState) {
        val prevSaved = _sessionState.value.lastSavedLog
        _sessionState.value = state.copy(
            lastSavedLog = state.lastSavedLog ?: prevSaved,
        )
    }

    internal fun markFinalizing() {
        _sessionState.update {
            it.copy(status = LoggingStatus.FINALIZING)
        }
    }

    internal fun completeStop(saved: SavedLogInfo?, errorMessage: String? = null) {
        _sessionState.value = LoggingSessionState(
            status = if (errorMessage != null) LoggingStatus.ERROR else LoggingStatus.IDLE,
            lastError = errorMessage,
            lastSavedLog = saved ?: _sessionState.value.lastSavedLog,
        )
    }
}

/**
 * Opt-in local-only Foreground Service enabling screen-off / background multi-sensor CSV
 * recording to Downloads/Pixel7Cockpit/. Strictly android:exported="false".
 */
class SensorLoggingService : Service() {

    private lateinit var telemetryHub: TelemetryHub
    private lateinit var notificationManager: NotificationManager

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var pipeline: SensorLoggingPipeline? = null
    private var lastNotifUpdateMs: Long = 0L

    override fun onCreate() {
        super.onCreate()
        telemetryHub = TelemetryHub.getInstance(applicationContext)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopLoggingAndSelf(errorMessage = null)
                return START_NOT_STICKY
            }

            ACTION_START, null -> {
                val cfg = SensorLoggingRuntime.activeConfigFlow.value
                val qnh = SensorLoggingRuntime.activeQnhFlow.value
                startOrRestartLogging(cfg, qnh)
                return START_NOT_STICKY
            }

            else -> return START_NOT_STICKY
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopLoggingAndSelf(errorMessage = "Foreground service time limit reached; log saved cleanly.")
    }

    override fun onDestroy() {
        telemetryHub.setLoggingProfile(null)
        val activePipeline = pipeline
        pipeline = null
        if (activePipeline != null) {
            val saved = runCatching {
                runBlocking(Dispatchers.IO) { activePipeline.stopAndFinalize() }
            }.getOrNull()
            SensorLoggingRuntime.completeStop(saved)
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startOrRestartLogging(config: LoggingConfig, qnhHpa: Float) {
        if (pipeline != null) return

        val initial = LoggingSessionState(
            status = LoggingStatus.RECORDING,
            activeRateHz = config.rate.hz,
            activeFormat = config.format,
        )
        SensorLoggingRuntime.updateStats(initial)
        promoteForeground(config, initial)

        val profile = config.toSensorSubscriptionProfile(
            hasRotationVector = telemetryHub.availability.hasRotationVector,
            hasLinearAcceleration = telemetryHub.availability.hasLinearAcceleration,
            hasGravity = telemetryHub.availability.hasGravity,
            hasBarometer = telemetryHub.availability.hasBarometer,
            hasLight = telemetryHub.availability.hasLight,
            hasProximity = telemetryHub.availability.hasProximity,
        )
        telemetryHub.setLoggingProfile(profile)

        val newPipeline = SensorLoggingPipeline(
            context = applicationContext,
            telemetryHub = telemetryHub,
            config = config,
            qnhHpa = qnhHpa,
            onStatsUpdated = { stats ->
                SensorLoggingRuntime.updateStats(stats)
                val now = System.currentTimeMillis()
                if (now - lastNotifUpdateMs >= NOTIFICATION_UPDATE_INTERVAL_MS) {
                    lastNotifUpdateMs = now
                    notificationManager.notify(
                        NOTIFICATION_ID,
                        buildNotification(config, stats),
                    )
                }
            },
            onFatalError = { errorMsg ->
                stopLoggingAndSelf(errorMessage = errorMsg)
            },
        )
        pipeline = newPipeline
        newPipeline.start()
    }

    private fun stopLoggingAndSelf(errorMessage: String?) {
        val activePipeline = pipeline
        pipeline = null
        telemetryHub.setLoggingProfile(null)
        SensorLoggingRuntime.markFinalizing()

        serviceScope.launch {
            withContext(NonCancellable) {
                val saved = runCatching { activePipeline?.stopAndFinalize() }.getOrNull()
                SensorLoggingRuntime.completeStop(saved, errorMessage)
                ServiceCompat.stopForeground(this@SensorLoggingService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun promoteForeground(config: LoggingConfig, state: LoggingSessionState) {
        val includeLocationType = config.sensors.gnss && telemetryHub.gnssSource.hasFinePermission()
        val fgsType = if (includeLocationType) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        }
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(config, state),
            fgsType,
        )
    }

    private fun ensureNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "CSV Sensor Data Logger",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Displays active CSV sensor logging duration, row count, and Stop control."
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun buildNotification(config: LoggingConfig, state: LoggingSessionState): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = Intent(this, SensorLoggingService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val statusLine = String.format(
            Locale.US,
            "%s · %,d rows · %s",
            CsvLogFormatter.formatDurationMmSs(state.elapsedMs),
            state.rowsWritten,
            CsvLogFormatter.formatByteSize(state.bytesWritten),
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Recording ${config.format.label} (${config.rate.label})")
            .setContentText(statusLine)
            .setSubText(state.activeFileName ?: "Downloads/${LogFileRepository.RELATIVE_SUBDIR}/")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentPendingIntent)
            .addAction(0, "STOP REC", stopPendingIntent)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "pixel7_csv_logger"
        private const val NOTIFICATION_ID = 7095
        private const val NOTIFICATION_UPDATE_INTERVAL_MS = 1_500L

        internal const val ACTION_START = "com.pixel7.sensors.logging.ACTION_START"
        internal const val ACTION_STOP = "com.pixel7.sensors.logging.ACTION_STOP"
    }
}
