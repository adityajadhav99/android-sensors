package com.pixel7.sensors

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.net.Uri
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Analytics
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.SatelliteAlt
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Timeline
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pixel7.sensors.data.logging.LogFileRepository
import com.pixel7.sensors.data.logging.StoredLogFile
import com.pixel7.sensors.domain.logging.CsvLogFormatter
import com.pixel7.sensors.domain.logging.LogFileFormat
import com.pixel7.sensors.domain.logging.LoggingConfig
import com.pixel7.sensors.domain.logging.SavedLogInfo
import com.pixel7.sensors.domain.model.CockpitTab
import com.pixel7.sensors.domain.model.CompassPostureMode
import com.pixel7.sensors.domain.model.DisplayRotation
import com.pixel7.sensors.domain.model.SpeedUnit
import com.pixel7.sensors.domain.ros.RosConfig
import com.pixel7.sensors.domain.ros.RosConnectionState
import com.pixel7.sensors.ros.RosFeatureFactory
import com.pixel7.sensors.ui.components.ActiveLoggingStrip
import com.pixel7.sensors.ui.components.DataLoggerSettingsSheet
import com.pixel7.sensors.ui.components.StatusPill
import com.pixel7.sensors.ui.screens.CockpitScreen
import com.pixel7.sensors.ui.screens.CockpitUiState
import com.pixel7.sensors.ui.screens.CockpitViewModel
import com.pixel7.sensors.ui.screens.CompassScreen
import com.pixel7.sensors.ui.screens.GnssScreen
import com.pixel7.sensors.ui.screens.ImuScreen
import com.pixel7.sensors.ui.screens.LogAnalyzerScreen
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

                val logNotificationPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission(),
                ) {
                    // Proceed regardless: local Recording Foreground Service runs cleanly even if notification is dismissed
                    viewModel.startLogging()
                }

                val saveAsCsvLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.CreateDocument(LogFileFormat.CSV.mimeType),
                ) { destUri ->
                    if (destUri != null) {
                        viewModel.exportSavedLogToUri(destUri)
                    }
                }

                val saveAsXlsxLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.CreateDocument(LogFileFormat.XLSX.mimeType),
                ) { destUri ->
                    if (destUri != null) {
                        viewModel.exportSavedLogToUri(destUri)
                    }
                }

                val openLogFileLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument(),
                ) { selectedUri ->
                    if (selectedUri != null) {
                        viewModel.loadLogForAnalysis(selectedUri)
                    }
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

                val startLoggingWithNotificationCheck = {
                    if (ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.POST_NOTIFICATIONS,
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        logNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        viewModel.startLogging()
                    }
                }

                val shareSavedLog: (SavedLogInfo) -> Unit = { saved ->
                    runCatching {
                        val intent = LogFileRepository.buildShareIntent(
                            context = this@MainActivity,
                            contentUri = Uri.parse(saved.contentUriString),
                            displayName = saved.displayName,
                            mimeType = saved.mimeType,
                        )
                        startActivity(intent)
                    }
                }

                val saveAsSavedLog: (SavedLogInfo) -> Unit = { saved ->
                    runCatching {
                        if (saved.format == LogFileFormat.XLSX) {
                            saveAsXlsxLauncher.launch(saved.displayName)
                        } else {
                            saveAsCsvLauncher.launch(saved.displayName)
                        }
                    }
                }

                val openLogPicker: () -> Unit = {
                    runCatching {
                        openLogFileLauncher.launch(
                            arrayOf(
                                LogFileFormat.XLSX.mimeType,
                                LogFileFormat.CSV.mimeType,
                                "text/comma-separated-values",
                                "text/plain",
                                "application/vnd.ms-excel",
                                "application/octet-stream",
                            ),
                        )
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
                    onStartLogging = startLoggingWithNotificationCheck,
                    onStopLogging = viewModel::stopLogging,
                    onUpdateLoggingConfig = viewModel::updateLoggingConfig,
                    onAnalyzeSavedLog = { saved ->
                        viewModel.loadLogForAnalysis(Uri.parse(saved.contentUriString), saved.displayName)
                    },
                    onShareSavedLog = shareSavedLog,
                    onSaveAsSavedLog = saveAsSavedLog,
                    onDismissSavedLog = viewModel::dismissSavedLogBanner,
                    onDismissLoggingError = viewModel::dismissLoggingError,
                    onOpenLogPicker = openLogPicker,
                    onRefreshRecentLogs = viewModel::refreshRecentLogs,
                    onSelectRecentLog = { file -> viewModel.loadLogForAnalysis(file.uri, file.displayName) },
                    onClearAnalyzerError = viewModel::clearAnalyzerError,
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
    CockpitTab.ANALYZE -> Icons.Rounded.Analytics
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
    onStartLogging: () -> Unit,
    onStopLogging: () -> Unit,
    onUpdateLoggingConfig: (LoggingConfig) -> Unit,
    onAnalyzeSavedLog: (SavedLogInfo) -> Unit,
    onShareSavedLog: (SavedLogInfo) -> Unit,
    onSaveAsSavedLog: (SavedLogInfo) -> Unit,
    onDismissSavedLog: () -> Unit,
    onDismissLoggingError: () -> Unit,
    onOpenLogPicker: () -> Unit,
    onRefreshRecentLogs: () -> Unit,
    onSelectRecentLog: (StoredLogFile) -> Unit,
    onClearAnalyzerError: () -> Unit,
) {
    val visibleTabs = CockpitTab.visibleTabs(state.rosEnabled)
    var selectedTabIndex by rememberSaveable { mutableIntStateOf(0) }
    var showLoggerSettingsSheet by rememberSaveable { mutableStateOf(false) }
    val clampedIndex = selectedTabIndex.coerceIn(0, visibleTabs.lastIndex)
    val activeTab = visibleTabs[clampedIndex]

    LaunchedEffect(activeTab) {
        onTabSelected(activeTab)
    }

    Scaffold(
        containerColor = CockpitColors.OledBlack,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CockpitColors.SurfaceDark)
                    .statusBarsPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = activeTab.title,
                        style = CockpitTextStyles.TabularMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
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
                            text = if (state.loggingSession.isBusy) {
                                "■ ${CsvLogFormatter.formatDurationMmSs(state.loggingSession.elapsedMs)}"
                            } else {
                                "● REC"
                            },
                            accentColor = CockpitColors.SignalRed,
                            onClick = {
                                if (state.loggingSession.isBusy) {
                                    onStopLogging()
                                } else {
                                    onStartLogging()
                                }
                            },
                        )

                        StatusPill(
                            text = if (state.preferences.keepScreenOn) "AWAKE" else "AUTO",
                            accentColor = if (state.preferences.keepScreenOn) CockpitColors.Amber else CockpitColors.TextSecondary,
                            onClick = onToggleAwake,
                        )
                    }
                }
                HorizontalDivider(color = CockpitColors.CardBorder)
                if (state.loggingSession.isBusy) {
                    ActiveLoggingStrip(
                        session = state.loggingSession,
                        onStopLogging = onStopLogging,
                        onOpenSettings = { showLoggerSettingsSheet = true },
                    )
                }
            }
        },
        bottomBar = {
            CockpitBottomBar(
                tabs = visibleTabs,
                selectedIndex = clampedIndex,
                onSelectIndex = { selectedTabIndex = it },
            )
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
                onStartLogging = onStartLogging,
                onStopLogging = onStopLogging,
                onUpdateLoggingConfig = onUpdateLoggingConfig,
                onOpenLoggingSettings = { showLoggerSettingsSheet = true },
                onAnalyzeSavedLog = { saved ->
                    onAnalyzeSavedLog(saved)
                    val analyzeIdx = visibleTabs.indexOf(CockpitTab.ANALYZE)
                    if (analyzeIdx >= 0) selectedTabIndex = analyzeIdx
                },
                onShareSavedLog = onShareSavedLog,
                onSaveAsSavedLog = onSaveAsSavedLog,
                onDismissSavedLog = onDismissSavedLog,
                onDismissLoggingError = onDismissLoggingError,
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

            CockpitTab.ANALYZE -> LogAnalyzerScreen(
                analyzer = state.analyzer,
                speedUnit = state.preferences.speedUnit,
                gyroInDegrees = state.preferences.gyroInDegrees,
                maskCoordinates = state.preferences.maskCoordinates,
                onOpenFilePicker = onOpenLogPicker,
                onRefreshRecentLogs = onRefreshRecentLogs,
                onSelectRecentLog = onSelectRecentLog,
                onSetSpeedUnit = onSetSpeedUnit,
                onClearError = onClearAnalyzerError,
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

    if (showLoggerSettingsSheet) {
        DataLoggerSettingsSheet(
            config = state.loggingConfig,
            isRecording = state.loggingSession.isBusy,
            onUpdateConfig = onUpdateLoggingConfig,
            onDismiss = { showLoggerSettingsSheet = false },
        )
    }
}

@Composable
private fun CockpitBottomBar(
    tabs: List<CockpitTab>,
    selectedIndex: Int,
    onSelectIndex: (Int) -> Unit,
) {
    Surface(
        color = CockpitColors.SurfaceDark,
        tonalElevation = 0.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(color = CockpitColors.CardBorder)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEachIndexed { idx, tab ->
                    val selected = idx == selectedIndex
                    val tint = if (selected) CockpitColors.Amber else CockpitColors.TextSecondary
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelectIndex(idx) }
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (selected) CockpitColors.Amber.copy(alpha = 0.16f) else androidx.compose.ui.graphics.Color.Transparent,
                                )
                                .padding(horizontal = 10.dp, vertical = 3.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = tab.icon(),
                                contentDescription = tab.label,
                                tint = tint,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Text(
                            text = tab.label,
                            style = CockpitTextStyles.TabularSmall.copy(
                                fontSize = if (tabs.size > 6) 9.5.sp else 10.sp,
                                color = tint,
                            ),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}
