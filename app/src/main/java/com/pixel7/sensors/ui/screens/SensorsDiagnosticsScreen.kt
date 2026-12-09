package com.pixel7.sensors.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.pixel7.sensors.domain.logging.CsvLogFormatter
import com.pixel7.sensors.domain.math.BarometerMath
import com.pixel7.sensors.domain.model.EnvironmentSnapshot
import com.pixel7.sensors.domain.model.HardwareSensorInfo
import com.pixel7.sensors.ui.components.CockpitCard
import com.pixel7.sensors.ui.components.StatusPill
import com.pixel7.sensors.ui.theme.CockpitColors
import com.pixel7.sensors.ui.theme.CockpitTextStyles
import com.pixel7.sensors.ui.theme.Pixel7CockpitTheme
import java.util.Locale

@Composable
fun SensorsDiagnosticsScreen(
    state: CockpitUiState,
    onSetQnhHpa: (Float) -> Unit,
    onSyncQnhFromGnss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val env = state.environment

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Barometric Altimeter & Variometer Card (uses real live Pixel 7 chip name e.g. ICP20100)
        CockpitCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = state.hardwareNames.barometer.uppercase(Locale.US),
                    style = CockpitTextStyles.LabelMicro,
                )
                StatusPill(
                    text = String.format(Locale.US, "QNH %.1f", env.qnhHpa),
                    accentColor = CockpitColors.AxisZ,
                    onClick = { onSetQnhHpa(BarometerMath.STANDARD_SEA_LEVEL_HPA) },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom,
            ) {
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = env.pressureHpa?.let { String.format(Locale.US, "%.2f", it) } ?: "---",
                        style = CockpitTextStyles.TabularLarge,
                    )
                    Text(
                        text = "hPa",
                        style = CockpitTextStyles.TabularSmall,
                        modifier = Modifier.padding(bottom = 3.dp),
                    )
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = env.baroAltitudeM?.let { String.format(Locale.US, "%+.1f m ISA", it) } ?: "---",
                        style = CockpitTextStyles.TabularMedium.copy(color = CockpitColors.AxisZ),
                    )
                    val varioColor = when {
                        env.variometerMps > 0.15f -> CockpitColors.SuccessGreen
                        env.variometerMps < -0.15f -> CockpitColors.WarningOrange
                        else -> CockpitColors.TextSecondary
                    }
                    Text(
                        text = String.format(Locale.US, "VARIO %+.2f m/s", env.variometerMps),
                        style = CockpitTextStyles.TabularSmall.copy(color = varioColor),
                    )
                }
            }

            // Local QNH Reference Slider + GNSS Sync Helper
            Slider(
                value = env.qnhHpa.coerceIn(950f, 1050f),
                onValueChange = onSetQnhHpa,
                valueRange = 950f..1050f,
                colors = SliderDefaults.colors(
                    thumbColor = CockpitColors.AxisZ,
                    activeTrackColor = CockpitColors.AxisZ,
                    inactiveTrackColor = CockpitColors.TrackMuted,
                ),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Sea-Level QNH (950–1050 hPa)", style = CockpitTextStyles.TabularSmall)
                if (state.gnss.altitudeWgs84M != null && env.pressureHpa != null) {
                    StatusPill(
                        text = "SYNC TO GNSS ALT",
                        accentColor = CockpitColors.Amber,
                        onClick = onSyncQnhFromGnss,
                    )
                }
            }
        }

        // Ambient Light & Proximity Cards
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CockpitCard(modifier = Modifier.weight(1f)) {
                Text("AMBIENT LIGHT", style = CockpitTextStyles.LabelMicro)
                Text(
                    text = env.lightLux?.let { String.format(Locale.US, "%.0f lx", it) } ?: "N/A",
                    style = CockpitTextStyles.TabularLarge.copy(color = CockpitColors.Amber),
                )
                Text(state.hardwareNames.ambientLight, style = CockpitTextStyles.TabularSmall)
            }

            CockpitCard(modifier = Modifier.weight(1f)) {
                Text("PROXIMITY", style = CockpitTextStyles.LabelMicro)
                val proxLabel = when {
                    !env.hasProximity -> "N/A"
                    env.proximityCm == null -> "---"
                    env.isProximityNear -> String.format(Locale.US, "NEAR (%.1f cm)", env.proximityCm)
                    else -> String.format(Locale.US, "FAR (%.1f cm)", env.proximityCm)
                }
                Text(
                    text = proxLabel,
                    style = CockpitTextStyles.TabularLarge.copy(
                        color = if (env.isProximityNear) CockpitColors.WarningOrange else CockpitColors.SuccessGreen,
                    ),
                )
                Text(state.hardwareNames.proximity, style = CockpitTextStyles.TabularSmall)
            }
        }

        // Security & Battery Optimization Card (flavor-accurate: Air-Gapped vs LAN-Only ROS)
        CockpitCard(
            modifier = Modifier.fillMaxWidth(),
            borderColor = if (state.rosEnabled) {
                CockpitColors.AxisZ.copy(alpha = 0.5f)
            } else {
                CockpitColors.SuccessGreen.copy(alpha = 0.5f)
            },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (state.rosEnabled) "LAN-ONLY ROBOTICS SECURITY & POWER" else "LOCAL-ONLY SECURITY & POWER",
                    style = CockpitTextStyles.LabelMicro.copy(
                        color = if (state.rosEnabled) CockpitColors.AxisZ else CockpitColors.SuccessGreen,
                    ),
                )
                StatusPill(
                    text = if (state.rosEnabled) "LAN-ONLY ROS" else "AIR-GAPPED",
                    accentColor = if (state.rosEnabled) CockpitColors.AxisZ else CockpitColors.SuccessGreen,
                )
            }
            if (state.rosEnabled) {
                Text(
                    text = "• Network Scope: RFC1918 / Loopback / .local ONLY (Public IPs Blocked)",
                    style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.TextPrimary),
                )
                Text(
                    text = "• ROS Publisher: ${state.rosTelemetry.connectionState.label} (${if (state.rosTelemetry.isForegroundServiceActive) "FGS Active" else "Opt-In Idle"})",
                    style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.TextPrimary),
                )
            } else {
                Text("• Network / INTERNET Permission: ABSENT", style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.TextPrimary))
            }
            Text("• Cloud Backup & Device Transfer: EXCLUDED", style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.TextPrimary))
            Text("• Location Engine: Pure AOSP LocationManager", style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.TextPrimary))
            Text("• Telemetry Persistence: Ephemeral RAM (Opt-In XLSX/CSV -> Downloads)", style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.TextPrimary))
            if (state.loggingSession.isRecording) {
                Text(
                    text = "• Data Logger: RECORDING ${state.loggingSession.activeFormat.label} ${state.loggingSession.activeRateHz} Hz (${CsvLogFormatter.formatDurationMmSs(state.loggingSession.elapsedMs)} · ${state.loggingSession.rowsWritten} rows)",
                    style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.SignalRed),
                )
            }
            Text(
                text = "• Active Power Profile: ${state.activeSensorChannels} sensors · GNSS ${if (state.isGnssActive) "ON" else "OFF"} · CHRE FIFO Batching${if (state.isPowerSaveMode) " · ECO" else ""}",
                style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.AxisZ),
            )
            Text("• Pixel 7 Absent Hardware: Ambient Temp & Humidity (N/A)", style = CockpitTextStyles.TabularSmall)
        }

        // Live Hardware Sensor Inventory
        CockpitCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("ONBOARD HARDWARE SENSOR INVENTORY", style = CockpitTextStyles.LabelMicro)
                Text("${state.hardwareInventory.size} SENSORS", style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.AxisZ))
            }

            if (state.hardwareInventory.isEmpty()) {
                Text("No sensors reported by SensorManager.", style = CockpitTextStyles.TabularSmall)
            } else {
                state.hardwareInventory.forEachIndexed { idx, sensor ->
                    if (idx > 0) HorizontalDivider(color = CockpitColors.TrackMuted)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = sensor.typeName,
                                style = CockpitTextStyles.TabularMedium,
                            )
                            val rateText = sensor.maxHz?.let {
                                String.format(Locale.US, "≤%.0f Hz · %.2f mA", it, sensor.powerMa)
                            } ?: String.format(Locale.US, "On-change · %.2f mA", sensor.powerMa)
                            Text(rateText, style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.AxisZ))
                        }
                        Text(
                            text = "${sensor.name} (${sensor.vendor})",
                            style = CockpitTextStyles.TabularSmall,
                        )
                        Text(
                            text = String.format(
                                Locale.US,
                                "Range %.2f · Res %.4f · WakeUp=%s",
                                sensor.maxRange,
                                sensor.resolution,
                                if (sensor.isWakeUp) "Yes" else "No",
                            ),
                            style = CockpitTextStyles.TabularSmall,
                        )
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun SensorsDiagnosticsScreenPreview() {
    Pixel7CockpitTheme {
        SensorsDiagnosticsScreen(
            state = CockpitUiState(
                environment = EnvironmentSnapshot(
                    pressureHpa = 1004.2f,
                    baroAltitudeM = 75.6f,
                    variometerMps = 0.25f,
                    qnhHpa = 1013.25f,
                    lightLux = 428f,
                    proximityCm = 5.0f,
                    proximityMaxRangeCm = 5.0f,
                    isProximityNear = false,
                ),
                hardwareInventory = listOf(
                    HardwareSensorInfo("LSM6DSR Accelerometer", "STMicroelectronics", 1, "Accelerometer", 0.17f, 0.0024f, 156.9f, 2500, 400f, false),
                    HardwareSensorInfo("MMC56X3X Magnetometer", "MEMSIC", 2, "Magnetometer", 0.30f, 0.00625f, 3000f, 10000, 100f, false),
                    HardwareSensorInfo("ICP10101 Barometer", "TDK-InvenSense", 6, "Barometer", 0.02f, 0.001f, 1100f, 40000, 25f, false),
                ),
            ),
            onSetQnhHpa = {},
            onSyncQnhFromGnss = {},
        )
    }
}
