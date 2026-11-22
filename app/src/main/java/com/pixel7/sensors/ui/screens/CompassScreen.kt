package com.pixel7.sensors.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.pixel7.sensors.domain.math.OrientationMath
import com.pixel7.sensors.domain.model.CompassPostureMode
import com.pixel7.sensors.domain.model.MagneticQuality
import com.pixel7.sensors.domain.model.MagnetometerSnapshot
import com.pixel7.sensors.domain.model.OrientationSnapshot
import com.pixel7.sensors.domain.model.Vec3
import com.pixel7.sensors.ui.components.AxisMetricTile
import com.pixel7.sensors.ui.components.CockpitCard
import com.pixel7.sensors.ui.components.CompassRose
import com.pixel7.sensors.ui.components.Pixel7AxisLegend
import com.pixel7.sensors.ui.components.StatusPill
import com.pixel7.sensors.ui.components.ToggleChipGroup
import com.pixel7.sensors.ui.theme.CockpitColors
import com.pixel7.sensors.ui.theme.CockpitTextStyles
import com.pixel7.sensors.ui.theme.Pixel7CockpitTheme
import java.util.Locale

@Composable
fun CompassScreen(
    state: CockpitUiState,
    onSetUseTrueNorth: (Boolean) -> Unit,
    onSetPostureMode: (CompassPostureMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val prefs = state.preferences
    val orient = state.orientation
    val mag = state.magnetometer
    val activeHeading = orient.activeHeadingDeg(prefs.useTrueNorth)
    val cardinal = OrientationMath.cardinalDirection(activeHeading)
    val isTrueActive = prefs.useTrueNorth && orient.hasDeclination

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Controls row: TRUE/MAG North & AUTO/FLAT/UPRIGHT posture
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToggleChipGroup(
                options = listOf("TRUE N", "MAG N"),
                selectedIndex = if (prefs.useTrueNorth) 0 else 1,
                onSelect = { onSetUseTrueNorth(it == 0) },
                activeColor = CockpitColors.Amber,
            )

            ToggleChipGroup(
                options = listOf("AUTO", "FLAT", "UPRIGHT"),
                selectedIndex = CompassPostureMode.entries.indexOf(prefs.postureMode),
                onSelect = { onSetPostureMode(CompassPostureMode.entries[it]) },
                activeColor = CockpitColors.AxisZ,
            )
        }

        // Main Precision Compass Rose Card
        CockpitCard(modifier = Modifier.fillMaxWidth()) {
            CompassRose(
                headingDeg = activeHeading,
                quality = mag.quality,
                compact = false,
                modifier = Modifier
                    .size(264.dp)
                    .align(Alignment.CenterHorizontally),
            )
            Text(
                text = String.format(Locale.US, "%03.0f° %s", activeHeading, cardinal),
                style = CockpitTextStyles.TabularHero,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            val subtitle = if (orient.hasDeclination) {
                val sign = if (orient.declinationDeg >= 0f) "+" else ""
                val ew = if (orient.declinationDeg >= 0f) "E" else "W"
                String.format(
                    Locale.US,
                    "%s · MAG %03.0f° · DECL %s%.1f°%s · %s",
                    if (isTrueActive) "TRUE NORTH" else "MAGNETIC NORTH",
                    orient.magneticHeadingDeg,
                    sign,
                    orient.declinationDeg,
                    ew,
                    orient.effectivePosture.name,
                )
            } else {
                String.format(
                    Locale.US,
                    "MAGNETIC NORTH (NO GPS FIX FOR DECL) · %s",
                    orient.effectivePosture.name,
                )
            }
            Text(
                text = subtitle,
                style = CockpitTextStyles.TabularSmall,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }

        // Calibration / Ferromagnetic Interference Banner
        if (mag.needsCalibration) {
            CockpitCard(
                modifier = Modifier.fillMaxWidth(),
                borderColor = CockpitColors.WarningOrange,
            ) {
                val title = if (mag.quality == MagneticQuality.INTERFERENCE) {
                    "FERROMAGNETIC INTERFERENCE DETECTED"
                } else {
                    "MAGNETOMETER CALIBRATION RECOMMENDED"
                }
                Text(
                    text = title,
                    style = CockpitTextStyles.LabelMicro.copy(color = CockpitColors.WarningOrange),
                )
                Text(
                    text = "Move your Pixel 7 away from metal/magnetic mounts and wave it smoothly in a figure-8 motion across all 3 axes until the outer ring turns green (normal Earth field: 25–65 µT).",
                    style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.TextPrimary),
                )
            }
        }

        // Magnetometer 3-Axis Vector & Dip Diagnostics
        CockpitCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${state.hardwareNames.magnetometer.uppercase(Locale.US)} (µT)",
                    style = CockpitTextStyles.LabelMicro,
                )
                val badgeColor = when (mag.quality) {
                    MagneticQuality.HIGH -> CockpitColors.SuccessGreen
                    MagneticQuality.MEDIUM -> CockpitColors.Amber
                    MagneticQuality.LOW, MagneticQuality.UNRELIABLE -> CockpitColors.WarningOrange
                    MagneticQuality.INTERFERENCE -> CockpitColors.SignalRed
                }
                StatusPill(
                    text = String.format(Locale.US, "%s · %.1f µT", mag.quality.name, mag.magnitudeMicroTesla),
                    accentColor = badgeColor,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AxisMetricTile(
                    label = "Bx",
                    value = String.format(Locale.US, "%+.1f", mag.fieldMicroTesla.x),
                    accentColor = CockpitColors.AxisX,
                    modifier = Modifier.weight(1f),
                )
                AxisMetricTile(
                    label = "By",
                    value = String.format(Locale.US, "%+.1f", mag.fieldMicroTesla.y),
                    accentColor = CockpitColors.AxisY,
                    modifier = Modifier.weight(1f),
                )
                AxisMetricTile(
                    label = "Bz",
                    value = String.format(Locale.US, "%+.1f", mag.fieldMicroTesla.z),
                    accentColor = CockpitColors.AxisZ,
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val dipStr = mag.dipAngleDeg?.let { String.format(Locale.US, "%+.1f°", it) } ?: "---"
                Text("Dip (Inclination): $dipStr", style = CockpitTextStyles.TabularSmall)
                val accStr = orient.headingAccuracyDeg?.let { String.format(Locale.US, "±%.1f°", it) } ?: "---"
                Text("RotVec Acc: $accStr", style = CockpitTextStyles.TabularSmall)
            }
        }

        Pixel7AxisLegend()
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun CompassScreenPreview() {
    Pixel7CockpitTheme {
        CompassScreen(
            state = CockpitUiState(
                orientation = OrientationSnapshot(
                    magneticHeadingDeg = 41f,
                    trueHeadingDeg = 44.8f,
                    declinationDeg = 3.8f,
                    hasDeclination = true,
                    headingAccuracyDeg = 4.5f,
                ),
                magnetometer = MagnetometerSnapshot(
                    fieldMicroTesla = Vec3(18.4f, 22.1f, -36.1f),
                    magnitudeMicroTesla = 46.2f,
                    dipAngleDeg = 51.4f,
                    quality = MagneticQuality.HIGH,
                ),
            ),
            onSetUseTrueNorth = {},
            onSetPostureMode = {},
        )
    }
}
