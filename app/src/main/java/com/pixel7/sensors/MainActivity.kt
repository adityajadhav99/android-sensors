package com.pixel7.sensors

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.PowerManager
import android.view.Surface
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.SatelliteAlt
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Timeline
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pixel7.sensors.domain.model.CockpitTab
import com.pixel7.sensors.domain.model.CompassPostureMode
import com.pixel7.sensors.domain.model.DisplayRotation
import com.pixel7.sensors.domain.model.SpeedUnit
import com.pixel7.sensors.domain.ros.RosConfig
import com.pixel7.sensors.domain.ros.RosConnectionState
import com.pixel7.sensors.ros.RosFeatureFactory
import com.pixel7.sensors.ui.components.StatusPill
import com.pixel7.sensors.ui.screens.CockpitScreen
import com.pixel7.sensors.ui.screens.CockpitUiState
import com.pixel7.sensors.ui.screens.CockpitViewModel
import com.pixel7.sensors.ui.screens.CompassScreen
import com.pixel7.sensors.ui.screens.GnssScreen
import com.pixel7.sensors.ui.screens.ImuScreen
import com.pixel7.sensors.ui.screens.SensorsDiagnosticsScreen
import com.pixel7.sensors.ui.theme.CockpitColors
import com.pixel7.sensors.ui.theme.CockpitTextStyles
import com.pixel7.sensors.ui.theme.Pixel7CockpitTheme
import java.util.Locale

class MainActivity : ComponentActivity() {

    private val viewModel: CockpitViewModel by viewModels()

    private lateinit var displayManager: DisplayManager

    // Catches all display rotation changes, including direct 90 <-> 270 flips
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (display?.displayId == displayId) {
                syncCurrentDisplayRotation()
            }
        }
    }

    // Automatically scales sensor & UI rates down when Pixel 7 enters Battery Saver mode
    private val powerSaveReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            viewModel.refreshPowerSaveMode()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK),
        )
        syncCurrentDisplayRotation()

        setContent {
            Pixel7CockpitTheme {
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()

                LaunchedEffect(uiState.preferences.keepScreenOn) {
                    if (uiState.preferences.keepScreenOn) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                }

                val permissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions(),
                ) {
                    viewModel.onLocationPermissionResult()
                }

                val notificationPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission(),
                ) {
                    // Proceed regardless: Foreground Service still runs cleanly even if notification is dismissed
                    viewModel.startRosPublishing()
                }

                val requestLocationPermissions = {
                    permissionLauncher.launch(
                        arrayOf(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION,
                        ),
                    )
                }

                val startRosWithNotificationCheck = {
                    if (uiState.rosEnabled &&
                        ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.POST_NOTIFICATIONS,
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        viewModel.startRosPublishing()
                    }
                }

                Pixel7CockpitApp(
                    state = uiState,
                    onTabSelected = viewModel::setActiveTab,
                    onRequestLocationPermission = requestLocationPermissions,
                    onToggleAwake = { viewModel.setKeepScreenOn(!uiState.preferences.keepScreenOn) },
                    onCycleSpeedUnit = viewModel::cycleSpeedUnit,
                    onSetSpeedUnit = viewModel::setSpeedUnit,
                    onSetUseTrueNorth = viewModel::setUseTrueNorth,
                    onSetPostureMode = viewModel::setPostureMode,
                    onTareHorizon = viewModel::tareHorizon,
                    onClearTare = viewModel::clearHorizonTare,
                    onResetPeakG = viewModel::resetPeakGLoad,
                    onResetPeakSpeed = viewModel::resetPeakSpeed,
                    onSetShowLinearAccel = viewModel::setShowLinearAccel,
                    onSetGyroInDegrees = viewModel::setGyroInDegrees,
                    onSetQnhHpa = viewModel::setQnhHpa,
                    onSyncQnhFromGnss = viewModel::syncQnhFromGnssAltitude,
                    onSetMaskCoordinates = viewModel::setMaskCoordinates,
                    onUpdateRosConfig = viewModel::updateRosConfig,
                    onStartRosPublishing = startRosWithNotificationCheck,
                    onStopRosPublishing = viewModel::stopRosPublishing,
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        displayManager.registerDisplayListener(displayListener, null)
        registerReceiver(
            powerSaveReceiver,
            IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
            Context.RECEIVER_NOT_EXPORTED,
        )
        syncCurrentDisplayRotation()
        viewModel.refreshPowerSaveMode()
    }

    override fun onResume() {
        super.onResume()
        syncCurrentDisplayRotation()
        viewModel.onLocationPermissionResult()
    }

    override fun onStop() {
        displayManager.unregisterDisplayListener(displayListener)
        runCatching { unregisterReceiver(powerSaveReceiver) }
        super.onStop()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        syncCurrentDisplayRotation()
    }

    private fun syncCurrentDisplayRotation() {
        val rotation = when (display?.rotation) {
            Surface.ROTATION_90 -> DisplayRotation.ROTATION_90
            Surface.ROTATION_180 -> DisplayRotation.ROTATION_180
            Surface.ROTATION_270 -> DisplayRotation.ROTATION_270
            else -> DisplayRotation.ROTATION_0
        }
        viewModel.updateDisplayRotation(rotation)
    }
}

private fun CockpitTab.icon(): ImageVector = when (this) {
    CockpitTab.COCKPIT -> Icons.Rounded.Speed
    CockpitTab.COMPASS -> Icons.Rounded.Explore
    CockpitTab.IMU -> Icons.Rounded.Timeline
    CockpitTab.GNSS -> Icons.Rounded.SatelliteAlt
    CockpitTab.SENSORS -> Icons.Rounded.Memory
    CockpitTab.ROS -> Icons.Rounded.Hub
}

@Composable
private fun Pixel7CockpitApp(
    state: CockpitUiState,
    onTabSelected: (CockpitTab) -> Unit,
    onRequestLocationPermission: () -> Unit,
    onToggleAwake: () -> Unit,
    onCycleSpeedUnit: () -> Unit,
    onSetSpeedUnit: (SpeedUnit) -> Unit,
    onSetUseTrueNorth: (Boolean) -> Unit,
    onSetPostureMode: (CompassPostureMode) -> Unit,
    onTareHorizon: () -> Unit,
    onClearTare: () -> Unit,
    onResetPeakG: () -> Unit,
    onResetPeakSpeed: () -> Unit,
    onSetShowLinearAccel: (Boolean) -> Unit,
    onSetGyroInDegrees: (Boolean) -> Unit,
    onSetQnhHpa: (Float) -> Unit,
    onSyncQnhFromGnss: () -> Unit,
    onSetMaskCoordinates: (Boolean) -> Unit,
    onUpdateRosConfig: (RosConfig) -> Unit,
    onStartRosPublishing: () -> Unit,
    onStopRosPublishing: () -> Unit,
) {
    val visibleTabs = CockpitTab.visibleTabs(state.rosEnabled)
    var selectedTabIndex by rememberSaveable { mutableIntStateOf(0) }
    val clampedIndex = selectedTabIndex.coerceIn(0, visibleTabs.lastIndex)
    val activeTab = visibleTabs[clampedIndex]

    LaunchedEffect(activeTab) {
        onTabSelected(activeTab)
    }

    Scaffold(
        containerColor = CockpitColors.OledBlack,
        topBar = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CockpitColors.SurfaceDark)
                    .statusBarsPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = activeTab.title,
                        style = CockpitTextStyles.TabularMedium,
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (state.isPowerSaveMode) {
                            StatusPill(text = "ECO", accentColor = CockpitColors.SuccessGreen)
                        }
                        val gnssText = when {
                            !state.gnss.hasFinePermission -> "NO GPS"
                            !state.isGnssActive -> "GPS IDLE"
                            state.gnss.hasL5Lock -> "L1+L5 · ${state.gnss.usedSatelliteCount}"
                            state.gnss.hasFix -> "L1 · ${state.gnss.usedSatelliteCount}"
                            else -> "WAIT SAT"
                        }
                        val gnssColor = when {
                            !state.gnss.hasFinePermission -> CockpitColors.WarningOrange
                            !state.isGnssActive -> CockpitColors.TextSecondary
                            state.gnss.hasL5Lock -> CockpitColors.AxisZ
                            state.gnss.hasFix -> CockpitColors.SuccessGreen
                            else -> CockpitColors.Amber
                        }
                        StatusPill(text = gnssText, accentColor = gnssColor)

                        if (!state.rosEnabled) {
                            StatusPill(text = "AIRGAP", accentColor = CockpitColors.SuccessGreen)
                        } else {
                            val rosTabIdx = visibleTabs.indexOf(CockpitTab.ROS)
                            val (rosPillText, rosPillColor) = when (state.rosTelemetry.connectionState) {
                                RosConnectionState.STREAMING ->
                                    String.format(Locale.US, "ROS %.0fHz", state.rosTelemetry.totalHz) to CockpitColors.SuccessGreen
                                RosConnectionState.CONNECTING, RosConnectionState.RECONNECTING ->
                                    "ROS SYNC" to CockpitColors.Amber
                                RosConnectionState.ERROR ->
                                    "ROS ERR" to CockpitColors.SignalRed
                                RosConnectionState.IDLE ->
                                    "LAN-ONLY" to CockpitColors.AxisZ
                            }
                            StatusPill(
                                text = rosPillText,
                                accentColor = rosPillColor,
                                onClick = { if (rosTabIdx >= 0) selectedTabIndex = rosTabIdx },
                            )
                        }

                        StatusPill(
                            text = if (state.preferences.keepScreenOn) "AWAKE" else "AUTO",
                            accentColor = if (state.preferences.keepScreenOn) CockpitColors.Amber else CockpitColors.TextSecondary,
                            onClick = onToggleAwake,
                        )
                    }
                }
                HorizontalDivider(
                    modifier = Modifier.align(Alignment.BottomCenter),
                    color = CockpitColors.CardBorder,
                )
            }
        },
        bottomBar = {
            val navLabelStyle = if (visibleTabs.size > 5) {
                CockpitTextStyles.TabularSmall.copy(fontSize = 10.sp)
            } else {
                CockpitTextStyles.TabularSmall
            }
            NavigationBar(
                containerColor = CockpitColors.SurfaceDark,
                tonalElevation = 0.dp,
            ) {
                visibleTabs.forEachIndexed { idx, tab ->
                    NavigationBarItem(
                        selected = idx == clampedIndex,
                        onClick = { selectedTabIndex = idx },
                        icon = { Icon(imageVector = tab.icon(), contentDescription = tab.label) },
                        label = { Text(tab.label, style = navLabelStyle, maxLines = 1, softWrap = false) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = CockpitColors.Amber,
                            selectedTextColor = CockpitColors.Amber,
                            unselectedIconColor = CockpitColors.TextSecondary,
                            unselectedTextColor = CockpitColors.TextSecondary,
                            indicatorColor = CockpitColors.Amber.copy(alpha = 0.14f),
                        ),
                    )
                }
            }
        },
    ) { innerPadding ->
        val contentMod = Modifier
            .fillMaxSize()
            .padding(innerPadding)

        when (activeTab) {
            CockpitTab.COCKPIT -> CockpitScreen(
                state = state,
                onCycleSpeedUnit = onCycleSpeedUnit,
                onRequestLocationPermission = onRequestLocationPermission,
                modifier = contentMod,
            )

            CockpitTab.COMPASS -> CompassScreen(
                state = state,
                onSetUseTrueNorth = onSetUseTrueNorth,
                onSetPostureMode = onSetPostureMode,
                modifier = contentMod,
            )

            CockpitTab.IMU -> ImuScreen(
                state = state,
                onTareHorizon = onTareHorizon,
                onClearTare = onClearTare,
                onResetPeakG = onResetPeakG,
                onSetShowLinearAccel = onSetShowLinearAccel,
                onSetGyroInDegrees = onSetGyroInDegrees,
                modifier = contentMod,
            )

            CockpitTab.GNSS -> GnssScreen(
                state = state,
                onRequestLocationPermission = onRequestLocationPermission,
                onSetSpeedUnit = onSetSpeedUnit,
                onResetPeakSpeed = onResetPeakSpeed,
                onSetMaskCoordinates = onSetMaskCoordinates,
                modifier = contentMod,
            )

            CockpitTab.SENSORS -> SensorsDiagnosticsScreen(
                state = state,
                onSetQnhHpa = onSetQnhHpa,
                onSyncQnhFromGnss = onSyncQnhFromGnss,
                modifier = contentMod,
            )

            CockpitTab.ROS -> RosFeatureFactory.RosTabContent(
                config = state.rosConfig,
                telemetry = state.rosTelemetry,
                hasFineLocationPermission = state.gnss.hasFinePermission,
                onUpdateConfig = onUpdateRosConfig,
                onStartPublishing = onStartRosPublishing,
                onStopPublishing = onStopRosPublishing,
                onRequestLocationPermission = onRequestLocationPermission,
                modifier = contentMod,
            )
        }
    }
}
