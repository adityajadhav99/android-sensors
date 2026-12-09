package com.pixel7.sensors.data.ros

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
import com.pixel7.sensors.domain.ros.LanAddressPolicy
import com.pixel7.sensors.domain.ros.LanValidationResult
import com.pixel7.sensors.domain.ros.RosConfig
import com.pixel7.sensors.domain.ros.RosConnectionState
import com.pixel7.sensors.domain.ros.RosTelemetryStats
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Shared in-process state bridge between [RosPublisherService] and the UI ViewModel.
 */
object RosPublisherRuntime {
    private val _telemetry = MutableStateFlow(RosTelemetryStats())
    val telemetry: StateFlow<RosTelemetryStats> = _telemetry.asStateFlow()

    internal val activeConfigFlow = MutableStateFlow(RosConfig())

    internal fun updateTelemetry(stats: RosTelemetryStats) {
        _telemetry.value = stats
    }

    internal fun reportRejected(endpoint: String, reason: String) {
        _telemetry.value = RosTelemetryStats(
            connectionState = RosConnectionState.ERROR,
            isPublishingActive = false,
            isForegroundServiceActive = false,
            activeEndpoint = endpoint,
            lastError = reason,
        )
    }

    internal fun resetIdle(lastError: String? = null) {
        _telemetry.value = RosTelemetryStats(
            connectionState = if (lastError == null) RosConnectionState.IDLE else RosConnectionState.ERROR,
            isPublishingActive = false,
            isForegroundServiceActive = false,
            lastError = lastError,
        )
    }
}

/**
 * Opt-in Foreground Service for continuous ROS 2 / ROS 1 publishing while the Pixel 7 screen
 * is locked or mounted headless on a robot.
 *
 * Strictly android:exported="false". Starts ONLY on explicit user action and stops cleanly
 * via notification action button, UI Stop button, or Android 15 FGS timeout callback.
 */
class RosPublisherService : Service() {

    private lateinit var telemetryHub: TelemetryHub
    private lateinit var notificationManager: NotificationManager
    private var pipeline: RosPublishPipeline? = null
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
                stopPublishingAndSelf(lastError = null)
                return START_NOT_STICKY
            }

            ACTION_UPDATE_CONFIG -> {
                val cfg = RosPublisherRuntime.activeConfigFlow.value
                if (pipeline != null) {
                    applyRosSensorProfile(cfg)
                    promoteForeground(cfg, RosPublisherRuntime.telemetry.value)
                }
                return START_NOT_STICKY
            }

            ACTION_START, null -> {
                val cfg = RosPublisherRuntime.activeConfigFlow.value
                val hostCheck = LanAddressPolicy.validateHostString(cfg.host, cfg.allowCgnatVpn)
                val portCheck = LanAddressPolicy.validatePort(cfg.port)
                val rejection = (portCheck as? LanValidationResult.Rejected)
                    ?: (hostCheck as? LanValidationResult.Rejected)

                if (rejection != null) {
                    // Still call startForeground briefly before stopping if launched via startForegroundService
                    promoteForeground(
                        cfg,
                        RosTelemetryStats(
                            connectionState = RosConnectionState.ERROR,
                            activeEndpoint = cfg.endpointUri,
                            lastError = rejection.reason,
                        ),
                    )
                    RosPublisherRuntime.reportRejected(cfg.endpointUri, rejection.reason)
                    stopSelf()
                    return START_NOT_STICKY
                }

                startOrRestartPipeline(cfg)
                return START_NOT_STICKY
            }

            else -> return START_NOT_STICKY
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15+ graceful FGS timeout handler
        stopPublishingAndSelf("Foreground service time limit reached; ROS publisher stopped cleanly.")
    }

    override fun onDestroy() {
        pipeline?.stop()
        pipeline = null
        telemetryHub.setRosProfile(null)
        val current = RosPublisherRuntime.telemetry.value
        if (current.isPublishingActive || current.isForegroundServiceActive) {
            RosPublisherRuntime.resetIdle(current.lastError)
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startOrRestartPipeline(cfg: RosConfig) {
        pipeline?.stop()
        pipeline = null

        val initialStats = RosTelemetryStats(
            connectionState = RosConnectionState.CONNECTING,
            isPublishingActive = true,
            isForegroundServiceActive = true,
            activeEndpoint = cfg.endpointUri,
        )
        RosPublisherRuntime.updateTelemetry(initialStats)
        promoteForeground(cfg, initialStats)
        applyRosSensorProfile(cfg)

        val newPipeline = RosPublishPipeline(
            telemetryHub = telemetryHub,
            configFlow = RosPublisherRuntime.activeConfigFlow,
            onStatsUpdated = { stats ->
                RosPublisherRuntime.updateTelemetry(stats)
                val now = System.currentTimeMillis()
                if (now - lastNotifUpdateMs >= NOTIFICATION_UPDATE_INTERVAL_MS) {
                    lastNotifUpdateMs = now
                    notificationManager.notify(NOTIFICATION_ID, buildNotification(RosPublisherRuntime.activeConfigFlow.value, stats))
                }
            },
        )
        pipeline = newPipeline
        newPipeline.start()
    }

    private fun applyRosSensorProfile(cfg: RosConfig) {
        val profile = cfg.toSensorSubscriptionProfile(
            hasRotationVector = telemetryHub.availability.hasRotationVector,
        )
        telemetryHub.setRosProfile(profile)
    }

    private fun promoteForeground(cfg: RosConfig, stats: RosTelemetryStats) {
        val includeLocationType = cfg.topics.anyGnssEnabled && telemetryHub.gnssSource.hasFinePermission()
        val fgsType = if (includeLocationType) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        }
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(cfg, stats),
            fgsType,
        )
    }

    private fun stopPublishingAndSelf(lastError: String?) {
        pipeline?.stop()
        pipeline = null
        telemetryHub.setRosProfile(null)
        RosPublisherRuntime.resetIdle(lastError)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "ROS Sensor Telemetry Publisher",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Displays active local-LAN ROS topic publishing status and Stop control."
            setShowBadge(false)
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun buildNotification(cfg: RosConfig, stats: RosTelemetryStats): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = Intent(this, RosPublisherService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val topicCount = cfg.topics.enabledTopics().size
        val statusLine = when (stats.connectionState) {
            RosConnectionState.STREAMING -> String.format(
                Locale.US,
                "STREAMING %d topics · %.0f msg/s · %.1f KB/s",
                topicCount,
                stats.totalHz,
                stats.txKBps,
            )

            RosConnectionState.CONNECTING -> "Connecting to ${cfg.endpointUri}..."
            RosConnectionState.RECONNECTING -> "Reconnecting to ${cfg.endpointUri}..."
            RosConnectionState.ERROR -> stats.lastError ?: "ROS connection error"
            RosConnectionState.IDLE -> "Idle"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Pixel 7 ROS Publisher (${cfg.protocolVersion.label})")
            .setContentText(statusLine)
            .setSubText(cfg.endpointUri)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentPendingIntent)
            .addAction(0, "STOP ROS", stopPendingIntent)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "pixel7_ros_publisher"
        private const val NOTIFICATION_ID = 7090
        private const val NOTIFICATION_UPDATE_INTERVAL_MS = 1_500L

        private const val ACTION_START = "com.pixel7.sensors.ros.ACTION_START"
        private const val ACTION_STOP = "com.pixel7.sensors.ros.ACTION_STOP"
        private const val ACTION_UPDATE_CONFIG = "com.pixel7.sensors.ros.ACTION_UPDATE_CONFIG"

        fun start(context: Context, config: RosConfig) {
            RosPublisherRuntime.activeConfigFlow.value = config
            val hostCheck = LanAddressPolicy.validateHostString(config.host, config.allowCgnatVpn)
            val portCheck = LanAddressPolicy.validatePort(config.port)
            val rejection = (portCheck as? LanValidationResult.Rejected)
                ?: (hostCheck as? LanValidationResult.Rejected)
            if (rejection != null) {
                RosPublisherRuntime.reportRejected(config.endpointUri, rejection.reason)
                return
            }
            val intent = Intent(context.applicationContext, RosPublisherService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context.applicationContext, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context.applicationContext, RosPublisherService::class.java).apply {
                action = ACTION_STOP
            }
            context.applicationContext.startService(intent)
        }

        fun updateLiveConfig(context: Context, config: RosConfig) {
            RosPublisherRuntime.activeConfigFlow.value = config
            if (RosPublisherRuntime.telemetry.value.isPublishingActive) {
                val intent = Intent(context.applicationContext, RosPublisherService::class.java).apply {
                    action = ACTION_UPDATE_CONFIG
                }
                context.applicationContext.startService(intent)
            }
        }
    }
}
