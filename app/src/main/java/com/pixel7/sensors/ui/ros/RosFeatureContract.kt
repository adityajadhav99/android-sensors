package com.pixel7.sensors.ui.ros

import android.content.Context
import com.pixel7.sensors.domain.ros.RosConfig
import com.pixel7.sensors.domain.ros.RosTelemetryStats
import kotlinx.coroutines.flow.StateFlow

/**
 * Flavor-isolated contract decoupling the core Cockpit UI from robotics networking.
 *
 * - airgapped flavor binds a zero-op implementation with zero sockets and zero FGS references.
 * - robotics flavor binds the LAN-only rosbridge WebSocket + Foreground Service publisher.
 */
interface RosFeatureController {
    val isSupported: Boolean
    val telemetryState: StateFlow<RosTelemetryStats>

    fun startPublishing(context: Context, config: RosConfig)
    fun stopPublishing(context: Context)
    fun updateConfigWhileRunning(context: Context, config: RosConfig)
}
