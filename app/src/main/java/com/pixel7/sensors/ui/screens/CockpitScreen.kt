package com.pixel7.sensors.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.pixel7.sensors.domain.logging.LoggingConfig
import com.pixel7.sensors.domain.logging.SavedLogInfo
import com.pixel7.sensors.domain.math.GnssMath
import com.pixel7.sensors.domain.math.OrientationMath
import com.pixel7.sensors.domain.model.EnvironmentSnapshot
import com.pixel7.sensors.domain.model.GnssSnapshot
import com.pixel7.sensors.domain.model.ImuSnapshot
import com.pixel7.sensors.domain.model.MagneticQuality
import com.pixel7.sensors.domain.model.MagnetometerSnapshot
import com.pixel7.sensors.domain.model.OrientationSnapshot
import com.pixel7.sensors.domain.model.Vec3
import com.pixel7.sensors.ui.components.ArtificialHorizon
import com.pixel7.sensors.ui.components.CockpitCard
import com.pixel7.sensors.ui.components.CompassRose
import com.pixel7.sensors.ui.components.DataLoggerCard
import com.pixel7.sensors.ui.components.StatusPill
import com.pixel7.sensors.ui.theme.CockpitColors
import com.pixel7.sensors.ui.theme.CockpitTextStyles
import com.pixel7.sensors.ui.theme.Pixel7CockpitTheme
import java.util.Locale

@Composable
fun CockpitScreen(
    state: CockpitUiState,
    onCycleSpeedUnit: () -> Unit,
    onRequestLocationPermission: () -> Unit,
    onStartLogging: () -> Unit,
    onStopLogging: () -> Unit,
    onUpdateLoggingConfig: (LoggingConfig) -> Unit,
    onOpenLoggingSettings: () -> Unit,
    onAnalyzeSavedLog: (SavedLogInfo) -> Unit,
    onShareSavedLog: (SavedLogInfo) -> Unit,
    onSaveAsSavedLog: (SavedLogInfo) -> Unit,
    onDismissSavedLog: () -> Unit,
    onDismissLoggingError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val prefs = state.preferences
    val heading = state.orientation.activeHeadingDeg(prefs.useTrueNorth)
    val cardinal = OrientationMath.cardinalDirection(heading)
    val isTrueActive = prefs.useTrueNorth && state.orientation.hasDeclination

    val displaySpeed = GnssMath.convertSpeed(state.gnss.filteredSpeedMps, prefs.speedUnit)
    val displayPeak = GnssMath.convertSpeed(state.gnss.peakSpeedMps, prefs.speedUnit)

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Row 1: Compact Compass + Attitude Horizon
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CockpitCard(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("HEADING", style = CockpitTextStyles.LabelMicro)
                    Text(
                        text = if (isTrueActive) "TRUE N" else "MAG N",
                        style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.Amber),
                    )
                }
                CompassRose(
                    headingDeg = heading,
                    quality = state.magnetometer.quality,
                    compact = true,
                    modifier = Modifier
                        .size(134.dp)
                        .align(Alignment.CenterHorizontally),
                )
                Text(
                    text = String.format(Locale.US, "%03.0f° %s", heading, cardinal),
                    style = CockpitTextStyles.TabularLarge,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
                Text(
                    text = if (state.orientation.hasDeclination) {
                        val sign = if (state.orientation.declinationDeg >= 0f) "+" else ""
                        val dir = if (state.orientation.declinationDeg >= 0f) "E" else "W"
                        String.format(Locale.US, "DECL %s%.1f°%s", sign, state.orientation.declinationDeg, dir)
                    } else {
                        "MAG ONLY (NO FIX)"
                    },
                    style = CockpitTextStyles.TabularSmall,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
            }

            CockpitCard(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("ATTITUDE", style = CockpitTextStyles.LabelMicro)
                    Text(
                        text = state.orientation.effectivePosture.name,
                        style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.AxisZ),
                    )
                }
                ArtificialHorizon(
                    elevationDeg = state.orientation.elevationDeg,
                    rollDeg = state.orientation.taredRollDeg,
                    modifier = Modifier
                        .size(134.dp)
                        .align(Alignment.CenterHorizontally),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = String.format(Locale.US, "P %+.0f°", state.orientation.taredPitchDeg),
                        style = CockpitTextStyles.TabularMedium,
                    )
                    Text(
                        text = String.format(Locale.US, "R %+.0f°", state.orientation.taredRollDeg),
                        style = CockpitTextStyles.TabularMedium,
                    )
                }
                Text(
                    text = String.format(Locale.US, "ELEV %+.1f°", state.orientation.elevationDeg),
                    style = CockpitTextStyles.TabularSmall,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
            }
        }

        // Row 2: GNSS Ground Speed HUD Card
        CockpitCard(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onCycleSpeedUnit),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("GNSS GROUND SPEED (TAP UNIT)", style = CockpitTextStyles.LabelMicro)
                if (!state.gnss.hasFinePermission) {
                    StatusPill(
                        text = "GRANT GPS",
                        accentColor = CockpitColors.WarningOrange,
                        onClick = onRequestLocationPermission,
                    )
                } else {
                    val statusText = when {
                        !state.gnss.isProviderEnabled -> "GPS OFF"
                        !state.gnss.hasFix -> "SEARCHING (${state.gnss.satellites.size} SAT)"
                        state.gnss.isStationaryClamped -> "STATIONARY · 3D FIX"
                        state.gnss.speedAccuracyMps != null ->
                            String.format(Locale.US, "±%.1f m/s · 3D FIX", state.gnss.speedAccuracyMps)
                        else -> "3D FIX"
                    }
                    Text(
                        text = statusText,
                        style = CockpitTextStyles.TabularSmall.copy(
                            color = if (state.gnss.hasFix) CockpitColors.SuccessGreen else CockpitColors.Amber,
                        ),
                    )
                }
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
                        text = String.format(Locale.US, "%.1f", displaySpeed),
                        style = CockpitTextStyles.TabularHero.copy(color = CockpitColors.Amber),
                    )
                    Text(
                        text = prefs.speedUnit.label,
                        style = CockpitTextStyles.TabularMedium.copy(color = CockpitColors.TextSecondary),
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }

                Column(horizontalAlignment = Alignment.End) {
                    val cogText = state.gnss.courseOverGroundDeg?.let {
                        String.format(Locale.US, "%03.0f°", it)
                    } ?: "---"
                    Text("COG $cogText", style = CockpitTextStyles.TabularSmall)
                    Text(
                        text = String.format(Locale.US, "PEAK %.1f %s", displayPeak, prefs.speedUnit.label),
                        style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.AxisZ),
                    )
                }
            }
        }

        // Row 2b: Synchronized Multi-Sensor CSV Data Logger
        DataLoggerCard(
            config = state.loggingConfig,
            session = state.loggingSession,
            hasFineLocationPermission = state.gnss.hasFinePermission,
            onStartLogging = onStartLogging,
            onStopLogging = onStopLogging,
            onUpdateConfig = onUpdateLoggingConfig,
            onOpenSettings = onOpenLoggingSettings,
            onRequestLocationPermission = onRequestLocationPermission,
            onAnalyzeSavedLog = onAnalyzeSavedLog,
            onShareSavedLog = onShareSavedLog,
            onSaveAsSavedLog = onSaveAsSavedLog,
            onDismissSavedLog = onDismissSavedLog,
            onDismissError = onDismissLoggingError,
        )

        // Row 3: IMU Summary + Barometer/Mag Summary
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CockpitCard(modifier = Modifier.weight(1f)) {
                Text("IMU ACCEL (m/s²)", style = CockpitTextStyles.LabelMicro)
                MetricLine("Ax", String.format(Locale.US, "%+.2f", state.imu.accelTotal.x), CockpitColors.AxisX)
                MetricLine("Ay", String.format(Locale.US, "%+.2f", state.imu.accelTotal.y), CockpitColors.AxisY)
                MetricLine("Az", String.format(Locale.US, "%+.2f", state.imu.accelTotal.z), CockpitColors.AxisZ)
                HorizontalDivider(color = CockpitColors.CardBorder)
                MetricLine("Load", String.format(Locale.US, "%.2f g", state.imu.totalGLoad), CockpitColors.Amber)
            }

            CockpitCard(modifier = Modifier.weight(1f)) {
                Text("BARO & MAG", style = CockpitTextStyles.LabelMicro)
                val pressStr = state.environment.pressureHpa?.let {
                    String.format(Locale.US, "%.1f hPa", it)
                } ?: "---"
                val altStr = state.environment.baroAltitudeM?.let {
                    String.format(Locale.US, "%+.1f m", it)
                } ?: "---"
                MetricLine("Press", pressStr, CockpitColors.TextPrimary)
                MetricLine("Baro", altStr, CockpitColors.AxisZ)
                MetricLine(
                    "Vario",
                    String.format(Locale.US, "%+.1f m/s", state.environment.variometerMps),
                    CockpitColors.AxisY,
                )
                HorizontalDivider(color = CockpitColors.CardBorder)
                val magColor = if (state.magnetometer.needsCalibration) {
                    CockpitColors.SignalRed
                } else {
                    CockpitColors.SuccessGreen
                }
                MetricLine(
                    "|B|",
                    String.format(Locale.US, "%.1f µT", state.magnetometer.magnitudeMicroTesla),
                    magColor,
                )
            }
        }

        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun MetricLine(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = CockpitTextStyles.TabularSmall)
        Text(value, style = CockpitTextStyles.TabularMedium.copy(color = valueColor))
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun CockpitScreenPreview() {
    Pixel7CockpitTheme {
        CockpitScreen(
            state = CockpitUiState(
                orientation = OrientationSnapshot(
                    magneticHeadingDeg = 41f,
                    trueHeadingDeg = 44.8f,
                    declinationDeg = 3.8f,
                    hasDeclination = true,
                    taredPitchDeg = -12f,
                    taredRollDeg = 6f,
                    elevationDeg = 12f,
                ),
                imu = ImuSnapshot(accelTotal = Vec3(0.42f, 2.10f, 9.54f), totalGLoad = 1.00f),
                magnetometer = MagnetometerSnapshot(
                    magnitudeMicroTesla = 46.2f,
                    quality = MagneticQuality.HIGH,
                ),
                gnss = GnssSnapshot(
                    hasFinePermission = true,
                    isProviderEnabled = true,
                    hasFix = true,
                    filteredSpeedMps = 13.5f,
                    speedAccuracyMps = 0.2f,
                    isStationaryClamped = false,
                    peakSpeedMps = 17.3f,
                    courseOverGroundDeg = 45f,
                ),
                environment = EnvironmentSnapshot(
                    pressureHpa = 1004.2f,
                    baroAltitudeM = 75.6f,
                    variometerMps = 0.2f,
                ),
            ),
            onCycleSpeedUnit = {},
            onRequestLocationPermission = {},
            onStartLogging = {},
            onStopLogging = {},
            onUpdateLoggingConfig = {},
            onOpenLoggingSettings = {},
            onAnalyzeSavedLog = {},
            onShareSavedLog = {},
            onSaveAsSavedLog = {},
            onDismissSavedLog = {},
            onDismissLoggingError = {},
        )
    }
}
