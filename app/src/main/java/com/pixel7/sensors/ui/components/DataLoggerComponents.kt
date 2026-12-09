package com.pixel7.sensors.ui.components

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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.pixel7.sensors.domain.logging.CsvLogFormatter
import com.pixel7.sensors.domain.logging.LogFileFormat
import com.pixel7.sensors.domain.logging.LoggingConfig
import com.pixel7.sensors.domain.logging.LoggingRateHz
import com.pixel7.sensors.domain.logging.LoggingSensorGroups
import com.pixel7.sensors.domain.logging.LoggingSessionState
import com.pixel7.sensors.domain.logging.LoggingStatus
import com.pixel7.sensors.domain.logging.SavedLogInfo
import com.pixel7.sensors.ui.theme.CockpitColors
import com.pixel7.sensors.ui.theme.CockpitTextStyles
import com.pixel7.sensors.ui.theme.Pixel7CockpitTheme
import java.util.Locale

@Composable
fun ActiveLoggingStrip(
    session: LoggingSessionState,
    onStopLogging: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = if (session.status == LoggingStatus.FINALIZING) {
        "FINALIZING ${session.activeFormat.label}..."
    } else {
        String.format(
            Locale.US,
            "REC %s · %d Hz · %s · %,d rows · %s",
            session.activeFormat.label,
            session.activeRateHz,
            CsvLogFormatter.formatDurationMmSs(session.elapsedMs),
            session.rowsWritten,
            CsvLogFormatter.formatByteSize(session.bytesWritten),
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(CockpitColors.SignalRed.copy(alpha = 0.16f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(CockpitColors.SignalRed),
            )
            Text(
                text = label,
                style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.TextPrimary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            StatusPill(
                text = "CFG",
                accentColor = CockpitColors.TextSecondary,
                onClick = onOpenSettings,
            )
            StatusPill(
                text = "STOP",
                accentColor = CockpitColors.SignalRed,
                onClick = onStopLogging,
            )
        }
        HorizontalDivider(color = CockpitColors.SignalRed.copy(alpha = 0.45f))
    }
}

@Composable
fun DataLoggerCard(
    config: LoggingConfig,
    session: LoggingSessionState,
    hasFineLocationPermission: Boolean,
    onStartLogging: () -> Unit,
    onStopLogging: () -> Unit,
    onUpdateConfig: (LoggingConfig) -> Unit,
    onOpenSettings: () -> Unit,
    onRequestLocationPermission: () -> Unit,
    onAnalyzeSavedLog: (SavedLogInfo) -> Unit,
    onShareSavedLog: (SavedLogInfo) -> Unit,
    onSaveAsSavedLog: (SavedLogInfo) -> Unit,
    onDismissSavedLog: () -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isBusy = session.isBusy
    val borderColor = when {
        session.isRecording -> CockpitColors.SignalRed.copy(alpha = 0.65f)
        session.status == LoggingStatus.ERROR -> CockpitColors.WarningOrange.copy(alpha = 0.65f)
        else -> CockpitColors.CardBorder
    }

    CockpitCard(
        modifier = modifier.fillMaxWidth(),
        borderColor = borderColor,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("SENSOR DATA LOGGER", style = CockpitTextStyles.LabelMicro)
                val subText = if (session.isRecording) {
                    "LOGGING ${session.activeFormat.label} · ${CsvLogFormatter.formatDurationMmSs(session.elapsedMs)} · ${session.activeRateHz} Hz"
                } else if (session.status == LoggingStatus.FINALIZING) {
                    "FINALIZING DOWNLOADS ${session.activeFormat.label}..."
                } else {
                    "${config.format.label} · ${config.rate.label} · ${config.sensors.enabledCount}/5 GROUPS"
                }
                Text(
                    text = subText,
                    style = CockpitTextStyles.TabularSmall.copy(
                        color = if (session.isRecording) CockpitColors.SignalRed else CockpitColors.AxisZ,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            StatusPill(
                text = "SENSORS",
                accentColor = CockpitColors.Amber,
                onClick = onOpenSettings,
            )
        }

        if (!isBusy) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("FORMAT", style = CockpitTextStyles.LabelMicro)
                val formats = LogFileFormat.entries
                ToggleChipGroup(
                    options = formats.map { it.label },
                    selectedIndex = formats.indexOf(config.format).coerceAtLeast(0),
                    onSelect = { idx -> onUpdateConfig(config.copy(format = formats[idx])) },
                    activeColor = CockpitColors.AxisZ,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("RATE", style = CockpitTextStyles.LabelMicro)
                val rates = LoggingRateHz.entries
                ToggleChipGroup(
                    options = rates.map { "${it.hz}" },
                    selectedIndex = rates.indexOf(config.rate).coerceAtLeast(0),
                    onSelect = { idx -> onUpdateConfig(config.copy(rate = rates[idx])) },
                    activeColor = CockpitColors.Amber,
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AxisMetricTile(
                    label = "ROWS",
                    value = String.format(Locale.US, "%,d", session.rowsWritten),
                    accentColor = CockpitColors.TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                AxisMetricTile(
                    label = "SIZE",
                    value = CsvLogFormatter.formatByteSize(session.bytesWritten),
                    accentColor = CockpitColors.AxisZ,
                    modifier = Modifier.weight(1f),
                )
                AxisMetricTile(
                    label = "RATE",
                    value = String.format(Locale.US, "%.0fHz", session.measuredHz),
                    accentColor = CockpitColors.AxisY,
                    modifier = Modifier.weight(1f),
                )
                AxisMetricTile(
                    label = "GPS FIX",
                    value = session.gnssFixesLogged.toString(),
                    accentColor = CockpitColors.Amber,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        if (config.sensors.gnss && !hasFineLocationPermission) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(CockpitColors.WarningOrange.copy(alpha = 0.12f))
                    .border(1.dp, CockpitColors.WarningOrange.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "GPS permission off — IMU/sensors still log",
                    style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.WarningOrange),
                    modifier = Modifier.weight(1f),
                )
                StatusPill(
                    text = "GRANT GPS",
                    accentColor = CockpitColors.WarningOrange,
                    onClick = onRequestLocationPermission,
                )
            }
        }

        Button(
            onClick = { if (isBusy) onStopLogging() else onStartLogging() },
            enabled = session.status != LoggingStatus.FINALIZING,
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (isBusy) CockpitColors.SignalRed else CockpitColors.Amber,
                contentColor = if (isBusy) CockpitColors.TextPrimary else CockpitColors.OledBlack,
            ),
        ) {
            val buttonLabel = when (session.status) {
                LoggingStatus.RECORDING -> "■ STOP & SAVE ${session.activeFormat.label}"
                LoggingStatus.FINALIZING -> "SAVING ${session.activeFormat.label}..."
                LoggingStatus.IDLE, LoggingStatus.ERROR -> "● START ${config.format.label} LOGGING"
            }
            Text(
                text = buttonLabel,
                style = CockpitTextStyles.TabularMedium.copy(
                    color = if (isBusy) CockpitColors.TextPrimary else CockpitColors.OledBlack,
                ),
            )
        }

        if (!session.lastError.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(CockpitColors.SignalRed.copy(alpha = 0.14f))
                    .border(1.dp, CockpitColors.SignalRed.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = session.lastError,
                    style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.SignalRed),
                    modifier = Modifier.weight(1f),
                )
                StatusPill(
                    text = "OK",
                    accentColor = CockpitColors.SignalRed,
                    onClick = onDismissError,
                )
            }
        }

        val saved = session.lastSavedLog
        if (saved != null && !isBusy) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(CockpitColors.SuccessGreen.copy(alpha = 0.09f))
                    .border(1.dp, CockpitColors.SuccessGreen.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "SAVED: ${saved.displayName}",
                    style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.SuccessGreen),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${saved.relativePath}/ · ${String.format(Locale.US, "%,d", saved.rowCount)} rows · ${CsvLogFormatter.formatByteSize(saved.bytesWritten)} · ${CsvLogFormatter.formatDurationMmSs(saved.durationMs)}",
                    style = CockpitTextStyles.TabularSmall,
                )
                if (!session.exportNotice.isNullOrBlank()) {
                    Text(
                        text = session.exportNotice,
                        style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.AxisZ),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusPill(
                        text = "ANALYZE",
                        accentColor = CockpitColors.SuccessGreen,
                        onClick = { onAnalyzeSavedLog(saved) },
                    )
                    StatusPill(
                        text = "SHARE",
                        accentColor = CockpitColors.Amber,
                        onClick = { onShareSavedLog(saved) },
                    )
                    StatusPill(
                        text = "SAVE AS",
                        accentColor = CockpitColors.AxisZ,
                        onClick = { onSaveAsSavedLog(saved) },
                    )
                    Spacer(Modifier.weight(1f))
                    StatusPill(
                        text = "HIDE",
                        accentColor = CockpitColors.TextSecondary,
                        onClick = onDismissSavedLog,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DataLoggerSettingsSheet(
    config: LoggingConfig,
    isRecording: Boolean,
    onUpdateConfig: (LoggingConfig) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CockpitColors.SurfaceDark,
        contentColor = CockpitColors.TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("DATA LOGGER SETTINGS", style = CockpitTextStyles.TabularMedium)
                    Text(
                        text = "${config.format.label} · SI units · Pixel 7 device frame",
                        style = CockpitTextStyles.TabularSmall,
                    )
                }
                StatusPill(
                    text = "DONE",
                    accentColor = CockpitColors.Amber,
                    onClick = onDismiss,
                )
            }

            if (isRecording) {
                Text(
                    text = "Stop active recording to change format, rate, or sensor groups.",
                    style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.WarningOrange),
                )
            }

            Column(
                modifier = Modifier.alpha(if (isRecording) 0.5f else 1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("OUTPUT FILE FORMAT", style = CockpitTextStyles.LabelMicro)
                val formats = LogFileFormat.entries
                ToggleChipGroup(
                    options = formats.map { "${it.label} (.${it.extension})" },
                    selectedIndex = formats.indexOf(config.format).coerceAtLeast(0),
                    onSelect = { idx ->
                        if (!isRecording) onUpdateConfig(config.copy(format = formats[idx]))
                    },
                    activeColor = CockpitColors.AxisZ,
                )
            }

            Column(
                modifier = Modifier.alpha(if (isRecording) 0.5f else 1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("SAMPLING TIMESTEP RATE", style = CockpitTextStyles.LabelMicro)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LoggingRateHz.entries.forEach { rate ->
                        val selected = rate == config.rate
                        val shape = RoundedCornerShape(10.dp)
                        Box(
                            modifier = Modifier
                                .clip(shape)
                                .background(
                                    if (selected) CockpitColors.Amber else CockpitColors.CardSurface,
                                )
                                .border(
                                    1.dp,
                                    if (selected) CockpitColors.Amber else CockpitColors.CardBorder,
                                    shape,
                                )
                                .then(
                                    if (!isRecording) {
                                        Modifier.clickable { onUpdateConfig(config.copy(rate = rate)) }
                                    } else {
                                        Modifier
                                    },
                                )
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                        ) {
                            Text(
                                text = rate.label,
                                style = CockpitTextStyles.TabularSmall.copy(
                                    color = if (selected) CockpitColors.OledBlack else CockpitColors.TextPrimary,
                                ),
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = CockpitColors.CardBorder)

            Text("LOGGED SENSOR CHANNELS", style = CockpitTextStyles.LabelMicro)
            val s = config.sensors
            SensorGroupToggleRow(
                title = "IMU (Accel, Linear, Gravity, Gyro)",
                subtitle = "Ax/Ay/Az, lin_accel, gravity (m/s²), gyro (rad/s)",
                checked = s.imu,
                enabled = !isRecording && (!s.imu || s.enabledCount > 1),
                onToggle = { onUpdateConfig(config.copy(sensors = s.copy(imu = it))) },
            )
            SensorGroupToggleRow(
                title = "GNSS (Position, Speed, Bearing, Sats)",
                subtitle = "Lat, Lon, Alt, raw/filtered speed (m/s), L5 & gnss_updated",
                checked = s.gnss,
                enabled = !isRecording && (!s.gnss || s.enabledCount > 1),
                onToggle = { onUpdateConfig(config.copy(sensors = s.copy(gnss = it))) },
            )
            SensorGroupToggleRow(
                title = "Orientation (Quaternion & Heading)",
                subtitle = "quat_x/y/z/w, mag/true heading, pitch, roll (deg)",
                checked = s.orientation,
                enabled = !isRecording && (!s.orientation || s.enabledCount > 1),
                onToggle = { onUpdateConfig(config.copy(sensors = s.copy(orientation = it))) },
            )
            SensorGroupToggleRow(
                title = "Magnetometer (3-Axis Flux)",
                subtitle = "mag_x/y/z (µT), |B| norm, sensor accuracy",
                checked = s.magnetometer,
                enabled = !isRecording && (!s.magnetometer || s.enabledCount > 1),
                onToggle = { onUpdateConfig(config.copy(sensors = s.copy(magnetometer = it))) },
            )
            SensorGroupToggleRow(
                title = "Barometer & Environment",
                subtitle = "Pressure (hPa), ISA alt, variometer, light (lx), proximity",
                checked = s.environment,
                enabled = !isRecording && (!s.environment || s.enabledCount > 1),
                onToggle = { onUpdateConfig(config.copy(sensors = s.copy(environment = it))) },
            )

            Text(
                text = "Saves locally to Downloads/${com.pixel7.sensors.data.logging.LogFileRepository.RELATIVE_SUBDIR}/ with ISO-8601 UTC + monotonic timestamps. Continues recording with screen off via local foreground service.",
                style = CockpitTextStyles.TabularSmall,
            )
        }
    }
}

@Composable
private fun SensorGroupToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.55f),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.TextPrimary))
            Text(subtitle, style = CockpitTextStyles.TabularSmall)
        }
        Switch(
            checked = checked,
            onCheckedChange = onToggle,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = CockpitColors.OledBlack,
                checkedTrackColor = CockpitColors.Amber,
                uncheckedThumbColor = CockpitColors.TextSecondary,
                uncheckedTrackColor = CockpitColors.CardSurface,
            ),
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun ActiveLoggingStripPreview() {
    Pixel7CockpitTheme {
        ActiveLoggingStrip(
            session = LoggingSessionState(
                status = LoggingStatus.RECORDING,
                activeFileName = "pixel7_log_20261209_121500.csv",
                activeRateHz = 50,
                elapsedMs = 84_000L,
                rowsWritten = 4_200L,
                bytesWritten = 1_480_000L,
                measuredHz = 50.0f,
                gnssFixesLogged = 84L,
            ),
            onStopLogging = {},
            onOpenSettings = {},
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun DataLoggerCardIdleAndSavedPreview() {
    Pixel7CockpitTheme {
        DataLoggerCard(
            config = LoggingConfig(rate = LoggingRateHz.HZ_50, sensors = LoggingSensorGroups()),
            session = LoggingSessionState(
                status = LoggingStatus.IDLE,
                lastSavedLog = SavedLogInfo(
                    displayName = "pixel7_log_20261209_120105.csv",
                    relativePath = "Download/Pixel7Cockpit",
                    contentUriString = "content://media/external/downloads/1",
                    rowCount = 3000L,
                    bytesWritten = 1_056_400L,
                    durationMs = 60_000L,
                    rateHz = 50,
                ),
            ),
            hasFineLocationPermission = true,
            onStartLogging = {},
            onStopLogging = {},
            onUpdateConfig = {},
            onOpenSettings = {},
            onRequestLocationPermission = {},
            onAnalyzeSavedLog = {},
            onShareSavedLog = {},
            onSaveAsSavedLog = {},
            onDismissSavedLog = {},
            onDismissError = {},
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun DataLoggerCardRecordingPreview() {
    Pixel7CockpitTheme {
        DataLoggerCard(
            config = LoggingConfig(rate = LoggingRateHz.HZ_100),
            session = LoggingSessionState(
                status = LoggingStatus.RECORDING,
                activeFileName = "pixel7_log_20261209_121500.xlsx",
                activeRateHz = 100,
                activeFormat = LogFileFormat.XLSX,
                elapsedMs = 32_500L,
                rowsWritten = 3_250L,
                bytesWritten = 440_200L,
                measuredHz = 99.8f,
                gnssFixesLogged = 32L,
            ),
            hasFineLocationPermission = true,
            onStartLogging = {},
            onStopLogging = {},
            onUpdateConfig = {},
            onOpenSettings = {},
            onRequestLocationPermission = {},
            onAnalyzeSavedLog = {},
            onShareSavedLog = {},
            onSaveAsSavedLog = {},
            onDismissSavedLog = {},
            onDismissError = {},
        )
    }
}
