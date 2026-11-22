package com.pixel7.sensors.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import com.pixel7.sensors.domain.model.GForcePoint
import com.pixel7.sensors.domain.model.ImuSnapshot
import com.pixel7.sensors.domain.model.OrientationSnapshot
import com.pixel7.sensors.domain.model.Vec3
import com.pixel7.sensors.domain.model.WaveformSnapshot
import com.pixel7.sensors.ui.components.ArtificialHorizon
import com.pixel7.sensors.ui.components.AxisMetricTile
import com.pixel7.sensors.ui.components.AxisOscilloscope
import com.pixel7.sensors.ui.components.CockpitCard
import com.pixel7.sensors.ui.components.GForceMeter
import com.pixel7.sensors.ui.components.Pixel7AxisLegend
import com.pixel7.sensors.ui.components.StatusPill
import com.pixel7.sensors.ui.components.ToggleChipGroup
import com.pixel7.sensors.ui.theme.CockpitColors
import com.pixel7.sensors.ui.theme.CockpitTextStyles
import com.pixel7.sensors.ui.theme.Pixel7CockpitTheme
import java.util.Locale
import kotlin.math.sin

@Composable
fun ImuScreen(
    state: CockpitUiState,
    onTareHorizon: () -> Unit,
    onClearTare: () -> Unit,
    onResetPeakG: () -> Unit,
    onSetShowLinearAccel: (Boolean) -> Unit,
    onSetGyroInDegrees: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val prefs = state.preferences
    val imu = state.imu
    val orient = state.orientation

    val activeAccel = if (prefs.showLinearAccel && imu.hasLinearAccel) imu.accelLinear else imu.accelTotal
    val activeGyro = if (prefs.gyroInDegrees) imu.gyroDegPerSec else imu.gyroRadPerSec
    val gyroUnit = if (prefs.gyroInDegrees) "°/s" else "rad/s"
    val gSource = if (imu.hasLinearAccel) imu.accelLinear else imu.accelTotal
    val latG = gSource.x / OrientationMath.STANDARD_GRAVITY
    val lonG = gSource.y / OrientationMath.STANDARD_GRAVITY

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Pixel7AxisLegend()

        // Row 1: Artificial Horizon + 2D G-Force Friction Circle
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
                    Text("HORIZON", style = CockpitTextStyles.LabelMicro)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        StatusPill(text = "TARE", accentColor = CockpitColors.AxisZ, onClick = onTareHorizon)
                        StatusPill(text = "0", accentColor = CockpitColors.TextSecondary, onClick = onClearTare)
                    }
                }
                ArtificialHorizon(
                    elevationDeg = orient.elevationDeg,
                    rollDeg = orient.taredRollDeg,
                    modifier = Modifier
                        .size(134.dp)
                        .align(Alignment.CenterHorizontally),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = String.format(Locale.US, "P %+.1f°", orient.taredPitchDeg),
                        style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.TextPrimary),
                    )
                    Text(
                        text = String.format(Locale.US, "R %+.1f°", orient.taredRollDeg),
                        style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.TextPrimary),
                    )
                }
            }

            CockpitCard(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("G-FORCE", style = CockpitTextStyles.LabelMicro)
                    StatusPill(
                        text = String.format(Locale.US, "PK %.2fg", imu.peakGLoad),
                        accentColor = CockpitColors.Amber,
                        onClick = onResetPeakG,
                    )
                }
                GForceMeter(
                    currentXG = latG,
                    currentYG = lonG,
                    trail = imu.gForceTrail,
                    modifier = Modifier
                        .size(134.dp)
                        .align(Alignment.CenterHorizontally),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = String.format(Locale.US, "X %+.2fg", latG),
                        style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.AxisX),
                    )
                    Text(
                        text = String.format(Locale.US, "Y %+.2fg", lonG),
                        style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.AxisY),
                    )
                }
            }
        }

        // Accelerometer 3-Axis Oscilloscope Card
        CockpitCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${state.hardwareNames.accelerometer.uppercase(Locale.US)} (m/s²)",
                    style = CockpitTextStyles.LabelMicro,
                )
                ToggleChipGroup(
                    options = listOf("TOTAL", "LINEAR"),
                    selectedIndex = if (prefs.showLinearAccel) 1 else 0,
                    onSelect = { onSetShowLinearAccel(it == 1) },
                    activeColor = CockpitColors.AxisY,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AxisMetricTile(
                    label = "Ax",
                    value = String.format(Locale.US, "%+.2f", activeAccel.x),
                    accentColor = CockpitColors.AxisX,
                    modifier = Modifier.weight(1f),
                )
                AxisMetricTile(
                    label = "Ay",
                    value = String.format(Locale.US, "%+.2f", activeAccel.y),
                    accentColor = CockpitColors.AxisY,
                    modifier = Modifier.weight(1f),
                )
                AxisMetricTile(
                    label = "Az",
                    value = String.format(Locale.US, "%+.2f", activeAccel.z),
                    accentColor = CockpitColors.AxisZ,
                    modifier = Modifier.weight(1f),
                )
            }

            AxisOscilloscope(
                waveform = imu.accelWaveform,
                minValue = if (prefs.showLinearAccel) -12f else -18f,
                maxValue = if (prefs.showLinearAccel) 12f else 18f,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = String.format(Locale.US, "|A| %.2f m/s² (%.2f g)", activeAccel.magnitude, imu.totalGLoad),
                    style = CockpitTextStyles.TabularSmall,
                )
                Text(
                    text = String.format(Locale.US, "g-vec (%.1f, %.1f, %.1f)", imu.gravity.x, imu.gravity.y, imu.gravity.z),
                    style = CockpitTextStyles.TabularSmall,
                )
            }
        }

        // Gyroscope 3-Axis Oscilloscope Card
        CockpitCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${state.hardwareNames.gyroscope.uppercase(Locale.US)} ($gyroUnit)",
                    style = CockpitTextStyles.LabelMicro,
                )
                ToggleChipGroup(
                    options = listOf("°/s", "rad/s"),
                    selectedIndex = if (prefs.gyroInDegrees) 0 else 1,
                    onSelect = { onSetGyroInDegrees(it == 0) },
                    activeColor = CockpitColors.Amber,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AxisMetricTile(
                    label = "ωx",
                    value = String.format(Locale.US, "%+.2f", activeGyro.x),
                    accentColor = CockpitColors.AxisX,
                    modifier = Modifier.weight(1f),
                )
                AxisMetricTile(
                    label = "ωy",
                    value = String.format(Locale.US, "%+.2f", activeGyro.y),
                    accentColor = CockpitColors.AxisY,
                    modifier = Modifier.weight(1f),
                )
                AxisMetricTile(
                    label = "ωz",
                    value = String.format(Locale.US, "%+.2f", activeGyro.z),
                    accentColor = CockpitColors.AxisZ,
                    modifier = Modifier.weight(1f),
                )
            }

            AxisOscilloscope(
                waveform = imu.gyroWaveform,
                minValue = if (prefs.gyroInDegrees) -180f else -3.5f,
                maxValue = if (prefs.gyroInDegrees) 180f else 3.5f,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp),
            )

            Text(
                text = String.format(Locale.US, "|ω| %.2f %s (CCW positive right-hand rule)", activeGyro.magnitude, gyroUnit),
                style = CockpitTextStyles.TabularSmall,
            )
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun ImuScreenPreview() {
    val wave = WaveformSnapshot(
        x = List(60) { i -> sin(i * 0.2f) * 2.5f },
        y = List(60) { i -> sin(i * 0.15f + 1f) * 1.8f },
        z = List(60) { 9.81f },
    )
    Pixel7CockpitTheme {
        ImuScreen(
            state = CockpitUiState(
                orientation = OrientationSnapshot(taredPitchDeg = -12f, taredRollDeg = 6f, elevationDeg = 12f),
                imu = ImuSnapshot(
                    accelTotal = Vec3(0.42f, 2.10f, 9.54f),
                    accelLinear = Vec3(0.35f, 1.80f, 0.10f),
                    gravity = Vec3(0.07f, 0.30f, 9.44f),
                    totalGLoad = 1.00f,
                    peakGLoad = 1.24f,
                    gyroDegPerSec = Vec3(4.2f, -1.8f, 12.5f),
                    accelWaveform = wave,
                    gyroWaveform = wave,
                    gForceTrail = listOf(GForcePoint(0.1f, 0.2f), GForcePoint(0.2f, 0.3f)),
                ),
            ),
            onTareHorizon = {},
            onClearTare = {},
            onResetPeakG = {},
            onSetShowLinearAccel = {},
            onSetGyroInDegrees = {},
        )
    }
}
