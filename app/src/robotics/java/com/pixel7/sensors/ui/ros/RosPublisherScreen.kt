package com.pixel7.sensors.ui.ros

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.pixel7.sensors.domain.math.RosClockMode
import com.pixel7.sensors.domain.math.RosMountingPreset
import com.pixel7.sensors.domain.ros.LanAddressPolicy
import com.pixel7.sensors.domain.ros.LanValidationResult
import com.pixel7.sensors.domain.ros.RosConfig
import com.pixel7.sensors.domain.ros.RosConnectionState
import com.pixel7.sensors.domain.ros.RosProtocolVersion
import com.pixel7.sensors.domain.ros.RosTelemetryStats
import com.pixel7.sensors.domain.ros.RosTopicId
import com.pixel7.sensors.domain.ros.RosTopicStats
import com.pixel7.sensors.ui.components.CockpitCard
import com.pixel7.sensors.ui.components.StatusPill
import com.pixel7.sensors.ui.components.ToggleChipGroup
import com.pixel7.sensors.ui.theme.CockpitColors
import com.pixel7.sensors.ui.theme.CockpitTextStyles
import com.pixel7.sensors.ui.theme.Pixel7CockpitTheme
import java.util.Locale

private val IMU_RATE_OPTIONS = listOf(10, 25, 50, 100)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RosPublisherScreen(
    config: RosConfig,
    telemetry: RosTelemetryStats,
    hasFineLocationPermission: Boolean,
    onUpdateConfig: (RosConfig) -> Unit,
    onStartPublishing: () -> Unit,
    onStopPublishing: () -> Unit,
    onRequestLocationPermission: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var hostInput by remember { mutableStateOf(config.host) }
    var portInput by remember { mutableStateOf(config.port.toString()) }
    var namespaceInput by remember { mutableStateOf(config.namespace) }
    var frameIdInput by remember { mutableStateOf(config.frameId) }
    var tfParentInput by remember { mutableStateOf(config.tfParentFrameId) }

    LaunchedEffect(config.host) {
        if (config.host != hostInput.trim()) hostInput = config.host
    }
    LaunchedEffect(config.port) {
        if (config.port.toString() != portInput.trim()) portInput = config.port.toString()
    }
    LaunchedEffect(config.namespace) {
        if (config.namespace != namespaceInput) namespaceInput = config.namespace
    }
    LaunchedEffect(config.frameId) {
        if (config.frameId != frameIdInput) frameIdInput = config.frameId
    }
    LaunchedEffect(config.tfParentFrameId) {
        if (config.tfParentFrameId != tfParentInput) tfParentInput = config.tfParentFrameId
    }

    val liveLanValidation = remember(hostInput, config.allowCgnatVpn) {
        LanAddressPolicy.validateHostString(hostInput, config.allowCgnatVpn)
    }

    val stateColor = when (telemetry.connectionState) {
        RosConnectionState.STREAMING -> CockpitColors.SuccessGreen
        RosConnectionState.CONNECTING, RosConnectionState.RECONNECTING -> CockpitColors.Amber
        RosConnectionState.ERROR -> CockpitColors.SignalRed
        RosConnectionState.IDLE -> CockpitColors.TextSecondary
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 1. Master Control & Live Throughput HUD Card
        CockpitCard(
            modifier = Modifier.fillMaxWidth(),
            borderColor = if (telemetry.isPublishingActive) stateColor.copy(alpha = 0.65f) else CockpitColors.CardBorder,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("ROSBRIDGE WEBSOCKET PUBLISHER", style = CockpitTextStyles.LabelMicro)
                StatusPill(text = telemetry.connectionState.label, accentColor = stateColor)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = String.format(Locale.US, "%.0f msg/s", telemetry.totalHz),
                        style = CockpitTextStyles.TabularLarge.copy(color = stateColor),
                    )
                    Text(
                        text = String.format(
                            Locale.US,
                            "TX %.1f KB/s · %d sent · %d drop",
                            telemetry.txKBps,
                            telemetry.totalMessagesSent,
                            telemetry.droppedFrames,
                        ),
                        style = CockpitTextStyles.TabularSmall,
                    )
                }

                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    StatusPill(
                        text = if (telemetry.isForegroundServiceActive) "FGS SCREEN-OFF ON" else "LAN-ONLY POLICY",
                        accentColor = if (telemetry.isForegroundServiceActive) CockpitColors.AxisZ else CockpitColors.SuccessGreen,
                    )
                    Text(
                        text = config.endpointUri,
                        style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.TextPrimary),
                    )
                }
            }

            val displayedError = telemetry.lastError ?: (liveLanValidation as? LanValidationResult.Rejected)?.reason
            if (displayedError != null) {
                Text(
                    text = displayedError,
                    style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.SignalRed),
                )
            }

            Button(
                onClick = {
                    if (telemetry.isPublishingActive) {
                        onStopPublishing()
                    } else {
                        onStartPublishing()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (telemetry.isPublishingActive) CockpitColors.SignalRed else CockpitColors.SuccessGreen,
                    contentColor = CockpitColors.OledBlack,
                ),
            ) {
                Text(
                    text = if (telemetry.isPublishingActive) {
                        "STOP ROS PUBLISHING"
                    } else {
                        "START ROS PUBLISHING (${config.topics.enabledTopics().size} TOPICS)"
                    },
                    style = CockpitTextStyles.TabularMedium.copy(color = CockpitColors.OledBlack),
                )
            }
        }

        // 2. Endpoint & Transport Security Card
        CockpitCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("LOCAL LAN / USB ENDPOINT", style = CockpitTextStyles.LabelMicro)
                ToggleChipGroup(
                    options = RosProtocolVersion.entries.map { it.label },
                    selectedIndex = RosProtocolVersion.entries.indexOf(config.protocolVersion),
                    onSelect = { idx ->
                        onUpdateConfig(config.copy(protocolVersion = RosProtocolVersion.entries[idx]))
                    },
                    activeColor = CockpitColors.AxisZ,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatusPill(
                    text = "USB ADB (127.0.0.1)",
                    accentColor = CockpitColors.Amber,
                    onClick = {
                        hostInput = "127.0.0.1"
                        portInput = "9090"
                        onUpdateConfig(config.copy(host = "127.0.0.1", port = 9090, useTls = false))
                    },
                )
                StatusPill(
                    text = "LAN (192.168.1.100)",
                    accentColor = CockpitColors.AxisZ,
                    onClick = {
                        hostInput = "192.168.1.100"
                        portInput = "9090"
                        onUpdateConfig(config.copy(host = "192.168.1.100", port = 9090))
                    },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CockpitTextField(
                    value = hostInput,
                    onValueChange = { value ->
                        hostInput = value
                        onUpdateConfig(config.copy(host = value.trim()))
                    },
                    label = "Robot Host (LAN / .local / 127.0.0.1)",
                    isError = liveLanValidation is LanValidationResult.Rejected,
                    modifier = Modifier.weight(2.2f),
                )
                CockpitTextField(
                    value = portInput,
                    onValueChange = { value ->
                        val digits = value.filter { it.isDigit() }.take(5)
                        portInput = digits
                        digits.toIntOrNull()?.takeIf { it in 1..65535 }?.let { validPort ->
                            onUpdateConfig(config.copy(port = validPort))
                        }
                    },
                    label = "Port",
                    keyboardType = KeyboardType.Number,
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ToggleChipGroup(
                    options = listOf("ws:// LAN", "wss:// TLS"),
                    selectedIndex = if (config.useTls) 1 else 0,
                    onSelect = { idx -> onUpdateConfig(config.copy(useTls = idx == 1)) },
                    activeColor = CockpitColors.Amber,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("VPN 100.64/10", style = CockpitTextStyles.TabularSmall)
                    Switch(
                        checked = config.allowCgnatVpn,
                        onCheckedChange = { onUpdateConfig(config.copy(allowCgnatVpn = it)) },
                        colors = switchColors(),
                    )
                }
            }
        }

        // 3. Coordinate Frame (REP-103), Namespace & Clock Card
        CockpitCard(modifier = Modifier.fillMaxWidth()) {
            Text("REP-103 MOUNTING FRAME & CLOCK", style = CockpitTextStyles.LabelMicro)

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                RosMountingPreset.entries.forEach { preset ->
                    val selected = config.mountingPreset == preset
                    SelectableChip(
                        label = preset.shortLabel,
                        selected = selected,
                        accentColor = CockpitColors.Amber,
                        onClick = { onUpdateConfig(config.copy(mountingPreset = preset)) },
                    )
                }
            }

            Text(
                text = "Axis map: ${config.mountingPreset.axisSummary}",
                style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.AxisZ),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CockpitTextField(
                    value = namespaceInput,
                    onValueChange = { value ->
                        namespaceInput = value
                        onUpdateConfig(config.copy(namespace = value.trim()))
                    },
                    label = "Namespace",
                    modifier = Modifier.weight(1f),
                )
                CockpitTextField(
                    value = frameIdInput,
                    onValueChange = { value ->
                        frameIdInput = value
                        onUpdateConfig(config.copy(frameId = value.trim()))
                    },
                    label = "frame_id",
                    modifier = Modifier.weight(1.2f),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CockpitTextField(
                    value = tfParentInput,
                    onValueChange = { value ->
                        tfParentInput = value
                        onUpdateConfig(config.copy(tfParentFrameId = value.trim()))
                    },
                    label = "TF Parent Frame",
                    modifier = Modifier.weight(1f),
                )
                Column(
                    modifier = Modifier.weight(1.2f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("IMU / TF RATE (≤200 Hz)", style = CockpitTextStyles.LabelMicro)
                    ToggleChipGroup(
                        options = IMU_RATE_OPTIONS.map { "$it" },
                        selectedIndex = IMU_RATE_OPTIONS.indexOf(config.sanitizedImuRateHz).coerceAtLeast(0),
                        onSelect = { idx -> onUpdateConfig(config.copy(imuRateHz = IMU_RATE_OPTIONS[idx])) },
                        activeColor = CockpitColors.AxisY,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("HEADER STAMP CLOCK", style = CockpitTextStyles.LabelMicro)
                ToggleChipGroup(
                    options = RosClockMode.entries.map { it.label },
                    selectedIndex = RosClockMode.entries.indexOf(config.clockMode),
                    onSelect = { idx ->
                        onUpdateConfig(config.copy(clockMode = RosClockMode.entries[idx]))
                    },
                    activeColor = CockpitColors.AxisZ,
                )
            }
        }

        // 4. Per-Topic Toggles & Live Publish Diagnostics Card
        CockpitCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("PUBLISHED ROS TOPICS", style = CockpitTextStyles.LabelMicro)
                Text(
                    text = "${config.topics.enabledTopics().size} / ${RosTopicId.entries.size} ENABLED",
                    style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.AxisZ),
                )
            }

            if (config.topics.anyGnssEnabled && !hasFineLocationPermission) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(CockpitColors.WarningOrange.copy(alpha = 0.14f))
                        .border(1.dp, CockpitColors.WarningOrange.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                        .padding(8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "GNSS topics need Fine Location",
                        style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.WarningOrange),
                    )
                    StatusPill(
                        text = "GRANT GPS",
                        accentColor = CockpitColors.WarningOrange,
                        onClick = onRequestLocationPermission,
                    )
                }
            }

            RosTopicId.entries.forEachIndexed { idx, topicId ->
                if (idx > 0) HorizontalDivider(color = CockpitColors.TrackMuted)
                val enabled = config.topics.isEnabled(topicId)
                val stats = telemetry.perTopic[topicId] ?: RosTopicStats()
                val resolvedTopic = topicId.resolvedTopicName(config.namespace)
                val msgType = topicId.messageTypeFor(config.protocolVersion)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = resolvedTopic,
                            style = CockpitTextStyles.TabularMedium.copy(
                                color = if (enabled) CockpitColors.TextPrimary else CockpitColors.TextSecondary,
                            ),
                        )
                        Text(
                            text = "${topicId.displayName} · $msgType",
                            style = CockpitTextStyles.TabularSmall,
                        )
                        if (telemetry.isPublishingActive && enabled) {
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "LIVE %.1f Hz · %d msgs",
                                    stats.measuredHz,
                                    stats.publishedCount,
                                ),
                                style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.SuccessGreen),
                            )
                        }
                    }

                    Switch(
                        checked = enabled,
                        onCheckedChange = { checked ->
                            onUpdateConfig(config.copy(topics = config.topics.withTopic(topicId, checked)))
                        },
                        colors = switchColors(),
                    )
                }
            }
        }

        // 5. Robot-Side Quick-Start Commands Card
        CockpitCard(modifier = Modifier.fillMaxWidth()) {
            Text("ROBOT-SIDE QUICK START (ROS 2)", style = CockpitTextStyles.LabelMicro)
            val imuTopic = RosTopicId.IMU_DATA.resolvedTopicName(config.namespace)
            Text(
                text = "1. Robot: ros2 launch rosbridge_server rosbridge_websocket_launch.xml",
                style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.TextPrimary),
            )
            Text(
                text = "2. USB Tunnel (optional): adb reverse tcp:${config.port} tcp:${config.port}",
                style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.AxisZ),
            )
            Text(
                text = "3. Verify: ros2 topic hz $imuTopic",
                style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.SuccessGreen),
            )
        }

        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun CockpitTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Ascii,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, style = CockpitTextStyles.LabelMicro) },
        singleLine = true,
        isError = isError,
        textStyle = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.TextPrimary),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = CockpitColors.Amber,
            unfocusedBorderColor = CockpitColors.CardBorder,
            errorBorderColor = CockpitColors.SignalRed,
            focusedContainerColor = CockpitColors.SurfaceDark,
            unfocusedContainerColor = CockpitColors.SurfaceDark,
            cursorColor = CockpitColors.Amber,
        ),
        modifier = modifier,
    )
}

@Composable
private fun SelectableChip(
    label: String,
    selected: Boolean,
    accentColor: Color,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) accentColor else CockpitColors.SurfaceDark)
            .border(1.dp, if (selected) accentColor else CockpitColors.CardBorder, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            style = CockpitTextStyles.TabularSmall.copy(
                color = if (selected) CockpitColors.OledBlack else CockpitColors.TextSecondary,
            ),
        )
    }
}

@Composable
private fun switchColors() = SwitchDefaults.colors(
    checkedThumbColor = CockpitColors.OledBlack,
    checkedTrackColor = CockpitColors.SuccessGreen,
    uncheckedThumbColor = CockpitColors.TextSecondary,
    uncheckedTrackColor = CockpitColors.SurfaceDark,
    uncheckedBorderColor = CockpitColors.CardBorder,
)

@Preview(showBackground = true, backgroundColor = 0xFF000000, widthDp = 412, heightDp = 915)
@Composable
private fun RosPublisherScreenPreview() {
    Pixel7CockpitTheme {
        RosPublisherScreen(
            config = RosConfig(host = "192.168.1.42", port = 9090),
            telemetry = RosTelemetryStats(
                connectionState = RosConnectionState.STREAMING,
                isPublishingActive = true,
                isForegroundServiceActive = true,
                activeEndpoint = "ws://192.168.1.42:9090",
                totalMessagesSent = 4820L,
                totalHz = 130f,
                txKBps = 48.6f,
                droppedFrames = 0L,
                perTopic = mapOf(
                    RosTopicId.IMU_DATA to RosTopicStats(2500L, 50.0f),
                    RosTopicId.IMU_MAG to RosTopicStats(1250L, 25.0f),
                    RosTopicId.BARO_PRESSURE to RosTopicStats(250L, 5.0f),
                    RosTopicId.TF to RosTopicStats(2500L, 50.0f),
                ),
            ),
            hasFineLocationPermission = true,
            onUpdateConfig = {},
            onStartPublishing = {},
            onStopPublishing = {},
            onRequestLocationPermission = {},
        )
    }
}
