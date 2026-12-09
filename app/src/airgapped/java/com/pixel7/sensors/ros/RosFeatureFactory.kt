package com.pixel7.sensors.ros

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.pixel7.sensors.domain.ros.RosConfig
import com.pixel7.sensors.domain.ros.RosTelemetryStats
import com.pixel7.sensors.ui.ros.RosFeatureController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Air-gapped flavor binding: zero networking, zero sockets, zero Foreground Service code.
 */
object RosFeatureFactory {

    val controller: RosFeatureController = object : RosFeatureController {
        override val isSupported: Boolean = false
        override val telemetryState: StateFlow<RosTelemetryStats> = MutableStateFlow(RosTelemetryStats())

        override fun startPublishing(context: Context, config: RosConfig) = Unit
        override fun stopPublishing(context: Context) = Unit
        override fun updateConfigWhileRunning(context: Context, config: RosConfig) = Unit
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
    ) = Unit
}
