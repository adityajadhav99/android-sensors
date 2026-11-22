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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.pixel7.sensors.domain.math.GnssMath
import com.pixel7.sensors.domain.model.FrequencyBand
import com.pixel7.sensors.domain.model.GnssConstellation
import com.pixel7.sensors.domain.model.GnssSnapshot
import com.pixel7.sensors.domain.model.SatelliteInfo
import com.pixel7.sensors.domain.model.SpeedUnit
import com.pixel7.sensors.ui.components.AxisMetricTile
import com.pixel7.sensors.ui.components.CockpitCard
import com.pixel7.sensors.ui.components.GnssSkyplot
import com.pixel7.sensors.ui.components.SpeedometerDial
import com.pixel7.sensors.ui.components.StatusPill
import com.pixel7.sensors.ui.components.ToggleChipGroup
import com.pixel7.sensors.ui.theme.CockpitColors
import com.pixel7.sensors.ui.theme.CockpitTextStyles
import com.pixel7.sensors.ui.theme.Pixel7CockpitTheme
import java.util.Locale

@Composable
fun GnssScreen(
    state: CockpitUiState,
    onRequestLocationPermission: () -> Unit,
    onSetSpeedUnit: (SpeedUnit) -> Unit,
    onResetPeakSpeed: () -> Unit,
    onSetMaskCoordinates: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val gnss = state.gnss
    val prefs = state.preferences
    val displaySpeed = GnssMath.convertSpeed(gnss.filteredSpeedMps, prefs.speedUnit)
    val displayPeak = GnssMath.convertSpeed(gnss.peakSpeedMps, prefs.speedUnit)

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Permission banner when precise location is not granted
        if (!gnss.hasFinePermission) {
            CockpitCard(
                modifier = Modifier.fillMaxWidth(),
                borderColor = CockpitColors.WarningOrange,
            ) {
                Text(
                    text = if (gnss.hasCoarsePermission) {
                        "APPROXIMATE LOCATION ONLY — PRECISE GPS REQUIRED"
                    } else {
                        "FOREGROUND GNSS PERMISSION REQUIRED"
                    },
                    style = CockpitTextStyles.LabelMicro.copy(color = CockpitColors.WarningOrange),
                )
                Text(
                    text = "Grant foreground Precise Location to read Pixel 7's Broadcom BCM47765 dual-band L1/L5 speedometer, satellite skyplot, and offline True North declination. Data stays 100% on-device with zero network permissions.",
                    style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.TextPrimary),
                )
                Button(
                    onClick = onRequestLocationPermission,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CockpitColors.Amber,
                        contentColor = CockpitColors.OledBlack,
                    ),
                ) {
                    Text("Enable Local GNSS")
                }
            }
        }

        // Unit selector & Peak speed reset
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToggleChipGroup(
                options = SpeedUnit.entries.map { it.label },
                selectedIndex = SpeedUnit.entries.indexOf(prefs.speedUnit),
                onSelect = { onSetSpeedUnit(SpeedUnit.entries[it]) },
                activeColor = CockpitColors.Amber,
            )
            StatusPill(
                text = String.format(Locale.US, "PEAK %.1f ↺", displayPeak),
                accentColor = CockpitColors.AxisZ,
                onClick = onResetPeakSpeed,
            )
        }

        // Radial Speedometer Card
        CockpitCard(modifier = Modifier.fillMaxWidth()) {
            val accLabel = when {
                !gnss.hasFinePermission -> "PERMISSION NEEDED"
                !gnss.isProviderEnabled -> "GPS PROVIDER OFF"
                !gnss.hasFix -> "ACQUIRING SATELLITES..."
                gnss.isStationaryClamped ->
                    String.format(Locale.US, "STATIONARY (RAW %.2f m/s)", gnss.rawSpeedMps)
                gnss.speedAccuracyMps != null ->
                    String.format(Locale.US, "±%.2f m/s · DOPPLER", gnss.speedAccuracyMps)
                else -> "3D FIX ACTIVE"
            }
            SpeedometerDial(
                displaySpeed = displaySpeed,
                unit = prefs.speedUnit,
                maxScale = prefs.speedUnit.defaultMaxScale,
                accuracyLabel = accLabel,
                modifier = Modifier
                    .size(228.dp)
                    .align(Alignment.CenterHorizontally),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val altStr = gnss.altitudeWgs84M?.let { String.format(Locale.US, "%.1f m", it) } ?: "---"
                val cogStr = gnss.courseOverGroundDeg?.let { String.format(Locale.US, "%03.0f°", it) } ?: "---"
                val hAccStr = gnss.horizontalAccuracyM?.let { String.format(Locale.US, "±%.1f m", it) } ?: "---"

                AxisMetricTile("WGS84 ALT", altStr, CockpitColors.AxisZ, Modifier.weight(1f))
                AxisMetricTile("COG TRUE", cogStr, CockpitColors.Amber, Modifier.weight(1f))
                AxisMetricTile("H-ACC", hAccStr, CockpitColors.SuccessGreen, Modifier.weight(1f))
            }
        }

        // Dual-Band L1/L5 Polar Skyplot Card
        CockpitCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("BCM47765 POLAR SKYPLOT", style = CockpitTextStyles.LabelMicro)
                StatusPill(
                    text = if (gnss.hasL5Lock) {
                        "L1+L5 DUAL · ${gnss.usedSatelliteCount}/${gnss.satellites.size}"
                    } else {
                        "L1 · ${gnss.usedSatelliteCount}/${gnss.satellites.size} SAT"
                    },
                    accentColor = if (gnss.hasL5Lock) CockpitColors.AxisZ else CockpitColors.Amber,
                )
            }

            GnssSkyplot(
                satellites = gnss.satellites,
                modifier = Modifier
                    .size(236.dp)
                    .align(Alignment.CenterHorizontally),
            )

            Text(
                text = "● GPS   ◆ GALILEO   ■ GLONASS   ▲ BDS/NavIC   ◯ Cyan Halo = L5",
                style = CockpitTextStyles.TabularSmall,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }

        // Local Position & Offline Declination Card (Masked by default for screen privacy)
        CockpitCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("LOCAL FIX & WMM DECLINATION", style = CockpitTextStyles.LabelMicro)
                StatusPill(
                    text = if (prefs.maskCoordinates) "SHOW COORDS" else "MASK COORDS",
                    accentColor = CockpitColors.TextSecondary,
                    onClick = { onSetMaskCoordinates(!prefs.maskCoordinates) },
                )
            }
            val coordLine = when {
                gnss.latitudeDeg == null || gnss.longitudeDeg == null -> "Waiting for 3D GNSS fix..."
                prefs.maskCoordinates -> "Coordinates masked (local RAM only — tap SHOW COORDS)"
                else -> String.format(
                    Locale.US,
                    "Lat %+.6f°   Lon %+.6f°",
                    gnss.latitudeDeg,
                    gnss.longitudeDeg,
                )
            }
            Text(coordLine, style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.TextPrimary))
            val declStr = gnss.declinationDeg?.let {
                val ew = if (it >= 0f) "East" else "West"
                String.format(Locale.US, "%+.2f° (%s) · Offline GeomagneticField", it, ew)
            } ?: "Pending fix"
            val vAccStr = gnss.verticalAccuracyM?.let { String.format(Locale.US, "±%.1f m", it) } ?: "---"
            Text("Declination: $declStr", style = CockpitTextStyles.TabularSmall)
            Text("Vertical Accuracy (WGS84): $vAccStr", style = CockpitTextStyles.TabularSmall)
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun GnssScreenPreview() {
    Pixel7CockpitTheme {
        GnssScreen(
            state = CockpitUiState(
                gnss = GnssSnapshot(
                    hasFinePermission = true,
                    isProviderEnabled = true,
                    hasFix = true,
                    filteredSpeedMps = 13.5f,
                    speedAccuracyMps = 0.2f,
                    isStationaryClamped = false,
                    peakSpeedMps = 18.0f,
                    courseOverGroundDeg = 45f,
                    altitudeWgs84M = 82.4,
                    horizontalAccuracyM = 2.1f,
                    verticalAccuracyM = 3.4f,
                    declinationDeg = 3.8f,
                    usedSatelliteCount = 12,
                    hasL5Lock = true,
                    satellites = listOf(
                        SatelliteInfo(GnssConstellation.GPS, 1, 25f, 68f, 42f, true, FrequencyBand.L5),
                        SatelliteInfo(GnssConstellation.GALILEO, 9, 130f, 52f, 40f, true, FrequencyBand.L5),
                        SatelliteInfo(GnssConstellation.GLONASS, 4, 240f, 34f, 32f, true, FrequencyBand.L1),
                    ),
                ),
            ),
            onRequestLocationPermission = {},
            onSetSpeedUnit = {},
            onResetPeakSpeed = {},
            onSetMaskCoordinates = {},
        )
    }
}
