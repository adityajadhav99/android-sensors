package com.pixel7.sensors.ros

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.pixel7.sensors.data.ros.RosPublisherRuntime
import com.pixel7.sensors.data.ros.RosPublisherService
import com.pixel7.sensors.domain.ros.RosConfig
import com.pixel7.sensors.domain.ros.RosTelemetryStats
import com.pixel7.sensors.ui.ros.RosFeatureController
import com.pixel7.sensors.ui.ros.RosPublisherScreen
import kotlinx.coroutines.flow.StateFlow

/**
 * Robotics flavor binding: connects UI to the LAN-only rosbridge WebSocket + opt-in Foreground Service.
 */
object RosFeatureFactory {

    val controller: RosFeatureController = object : RosFeatureController {
        override val isSupported: Boolean = true
        override val telemetryState: StateFlow<RosTelemetryStats> = RosPublisherRuntime.telemetry

        override fun startPublishing(context: Context, config: RosConfig) {
            RosPublisherService.start(context, config)
        }

        override fun stopPublishing(context: Context) {
            RosPublisherService.stop(context)
        }

        override fun updateConfigWhileRunning(context: Context, config: RosConfig) {
            RosPublisherService.updateLiveConfig(context, config)
        }
    }

    @Composable
    fun RosTabContent(
        config: RosConfig,
        telemetry: RosTelemetryStats,
        hasFineLocationPermission: Boolean,
        onUpdateConfig: (RosConfig) -> Unit,
        onStartPublishing: () -> Unit,
        onStopPublishing: () -> Unit,
        onRequestLocationPermission: () -> Unit,
        modifier: Modifier = Modifier,
    ) {
        RosPublisherScreen(
            config = config,
            telemetry = telemetry,
            hasFineLocationPermission = hasFineLocationPermission,
            onUpdateConfig = onUpdateConfig,
            onStartPublishing = onStartPublishing,
            onStopPublishing = onStopPublishing,
            onRequestLocationPermission = onRequestLocationPermission,
            modifier = modifier,
        )
    }
}
