package com.pixel7.sensors.ui.screens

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.pixel7.sensors.data.logging.StoredLogFile
import com.pixel7.sensors.domain.analysis.AnalysisSignalGroup
import com.pixel7.sensors.domain.analysis.ChannelStats
import com.pixel7.sensors.domain.analysis.GpsColorMetric
import com.pixel7.sensors.domain.analysis.LogAnalysisReport
import com.pixel7.sensors.domain.analysis.LogAnalyticsEngine
import com.pixel7.sensors.domain.analysis.ParsedTelemetryLog
import com.pixel7.sensors.domain.logging.CsvLogFormatter
import com.pixel7.sensors.domain.logging.LogFileFormat
import com.pixel7.sensors.domain.math.GnssMath
import com.pixel7.sensors.domain.model.SpeedUnit
import com.pixel7.sensors.ui.components.AxisMetricTile
import com.pixel7.sensors.ui.components.ChartSeries
import com.pixel7.sensors.ui.components.CockpitCard
import com.pixel7.sensors.ui.components.GForceScatterCanvas
import com.pixel7.sensors.ui.components.GpsTrackCanvas
import com.pixel7.sensors.ui.components.InteractiveTimeSeriesChart
import com.pixel7.sensors.ui.components.StatusPill
import com.pixel7.sensors.ui.components.ToggleChipGroup
import com.pixel7.sensors.ui.theme.CockpitColors
import com.pixel7.sensors.ui.theme.CockpitTextStyles
import com.pixel7.sensors.ui.theme.Pixel7CockpitTheme
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private const val RAD_TO_DEG_F = (180.0 / PI).toFloat()

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LogAnalyzerScreen(
    analyzer: LogAnalyzerUiState,
    speedUnit: SpeedUnit,
    gyroInDegrees: Boolean,
    maskCoordinates: Boolean,
    onOpenFilePicker: () -> Unit,
    onRefreshRecentLogs: () -> Unit,
    onSelectRecentLog: (StoredLogFile) -> Unit,
    onSetSpeedUnit: (SpeedUnit) -> Unit,
    onClearError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val report = analyzer.report

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 1. File Loader & Recent Downloads Card
        CockpitCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("OFFLINE LOG ANALYZER (.XLSX / .CSV)", style = CockpitTextStyles.LabelMicro)
                    Text(
                        text = report?.let {
                            "${it.log.displayName} · ${it.log.sourceFormat.label} · %,d rows".format(
                                Locale.US,
                                it.log.rowCount,
                            )
                        } ?: "Load a recorded XLSX/CSV file to inspect signals & GPS track",
                        style = CockpitTextStyles.TabularSmall.copy(
                            color = if (report != null) CockpitColors.AxisZ else CockpitColors.TextSecondary,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                StatusPill(
                    text = "REFRESH",
                    accentColor = CockpitColors.TextSecondary,
                    onClick = onRefreshRecentLogs,
                )
            }

            Button(
                onClick = onOpenFilePicker,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CockpitColors.Amber,
                    contentColor = CockpitColors.OledBlack,
                ),
            ) {
                Text(
                    text = "OPEN .XLSX OR .CSV FILE",
                    style = CockpitTextStyles.TabularMedium.copy(color = CockpitColors.OledBlack),
                )
            }

            if (analyzer.recentLogs.isNotEmpty()) {
                Text("RECENT LOGS (DOWNLOADS/PIXEL7COCKPIT)", style = CockpitTextStyles.LabelMicro)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    analyzer.recentLogs.take(5).forEach { file ->
                        val isLoaded = analyzer.loadedUriString == file.uri.toString()
                        val isXlsx = file.displayName.endsWith(".xlsx", ignoreCase = true)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (isLoaded) CockpitColors.Amber.copy(alpha = 0.12f)
                                    else CockpitColors.SurfaceDark,
                                )
                                .border(
                                    1.dp,
                                    if (isLoaded) CockpitColors.Amber.copy(alpha = 0.55f)
                                    else CockpitColors.CardBorder,
                                    RoundedCornerShape(8.dp),
                                )
                                .clickable { onSelectRecentLog(file) }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = file.displayName,
                                    style = CockpitTextStyles.TabularSmall.copy(
                                        color = if (isLoaded) CockpitColors.Amber else CockpitColors.TextPrimary,
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = CsvLogFormatter.formatByteSize(file.sizeBytes),
                                    style = CockpitTextStyles.TabularSmall,
                                )
                            }
                            StatusPill(
                                text = if (isXlsx) "XLSX" else "CSV",
                                accentColor = if (isXlsx) CockpitColors.AxisY else CockpitColors.AxisZ,
                            )
                        }
                    }
                }
            }

            if (analyzer.isLoading) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = CockpitColors.Amber,
                    trackColor = CockpitColors.TrackMuted,
                )
                Text(
                    text = "Parsing telemetry file & computing statistics...",
                    style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.Amber),
                )
            }

            if (!analyzer.errorMessage.isNullOrBlank()) {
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
                        text = analyzer.errorMessage,
                        style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.SignalRed),
                        modifier = Modifier.weight(1f),
                    )
                    StatusPill(
                        text = "OK",
                        accentColor = CockpitColors.SignalRed,
                        onClick = onClearError,
                    )
                }
            }
        }

        if (report == null) {
            if (!analyzer.isLoading) {
                CockpitCard(modifier = Modifier.fillMaxWidth()) {
                    Text("PRELIMINARY ANALYSIS CAPABILITIES", style = CockpitTextStyles.LabelMicro)
                    Text(
                        text = "• Signal vs Time Plots: 3-axis Accelerometer, Linear Accel, Gyroscope, Orientation (Heading/Pitch/Roll), Speed/Altitude, Magnetometer (with 20–75 µT envelope), and Barometer/Light.",
                        style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.TextPrimary),
                    )
                    Text(
                        text = "• Interactive Zoom & Touch Scrubbing: Zoom into any time window, scrub charts with live cursor readout, and inspect Min / Mean / Max / RMS statistics.",
                        style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.TextPrimary),
                    )
                    Text(
                        text = "• Offline 2D GPS Track & Friction Circle: Equal-aspect ENU route plot color-coded by speed/altitude/L5 lock plus automatic Peak & Anomaly detection.",
                        style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.TextPrimary),
                    )
                }
            }
            return@Column
        }

        val log = report.log
        val summary = report.summary

        var selectedGroup by remember(report) { mutableStateOf(log.firstAvailableGroup()) }
        var gpsColorMetric by remember(report) { mutableStateOf(GpsColorMetric.SPEED) }
        var zoomRange by remember(report) { mutableStateOf(0f..1f) }
        var cursorFrac by remember(report) { mutableStateOf<Float?>(null) }

        val n = log.rowCount
        val startIdx = (zoomRange.start * (n - 1)).toInt().coerceIn(0, (n - 1).coerceAtLeast(0))
        val endIdx = (zoomRange.endInclusive * (n - 1)).toInt().coerceIn(startIdx, (n - 1).coerceAtLeast(0))
        val tStartSec = log.relTimeSec[startIdx]
        val tEndSec = log.relTimeSec[endIdx]

        val cursorRow = cursorFrac?.let { frac ->
            val targetT = tStartSec + frac * (tEndSec - tStartSec)
            LogAnalyticsEngine.findNearestRowIndex(log.relTimeSec, targetT, startIdx, endIdx)
        }
        val activeGpsIdx = cursorRow?.let { row ->
            LogAnalyticsEngine.findNearestGpsPointIndex(report.gpsTrack, log.relTimeSec[row])
        }

        // 2. Session Summary KPIs Card
        CockpitCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("SESSION OVERVIEW", style = CockpitTextStyles.LabelMicro)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusPill(
                        text = speedUnit.label,
                        accentColor = CockpitColors.Amber,
                        onClick = {
                            val entries = SpeedUnit.entries
                            onSetSpeedUnit(entries[(entries.indexOf(speedUnit) + 1) % entries.size])
                        },
                    )
                    Text(
                        text = log.startIsoUtc ?: log.sourceFormat.label,
                        style = CockpitTextStyles.TabularSmall,
                    )
                }
            }

            if (log.wasTruncated) {
                Text(
                    text = "Note: Large workbook capped at %,d rows for smooth mobile rendering.".format(
                        Locale.US,
                        n,
                    ),
                    style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.WarningOrange),
                )
            }

            val distText = if (summary.totalDistanceM >= 1000.0) {
                String.format(Locale.US, "%.2f km", summary.totalDistanceM / 1000.0)
            } else {
                String.format(Locale.US, "%.0f m", summary.totalDistanceM)
            }
            val maxSpdDisp = GnssMath.convertSpeed(summary.maxSpeedMps, speedUnit)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AxisMetricTile(
                    label = "DURATION",
                    value = CsvLogFormatter.formatDurationMmSs((summary.durationSec * 1000).toLong()),
                    accentColor = CockpitColors.TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                AxisMetricTile(
                    label = "RATE",
                    value = String.format(Locale.US, "%.1f Hz", summary.effectiveHz),
                    accentColor = CockpitColors.AxisZ,
                    modifier = Modifier.weight(1f),
                )
                AxisMetricTile(
                    label = "DIST",
                    value = distText,
                    accentColor = CockpitColors.AxisY,
                    modifier = Modifier.weight(1f),
                )
                AxisMetricTile(
                    label = "MAX ${speedUnit.label}",
                    value = String.format(Locale.US, "%.1f", maxSpdDisp),
                    accentColor = CockpitColors.Amber,
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AxisMetricTile(
                    label = "PEAK G",
                    value = String.format(Locale.US, "%.2fg", summary.peakTotalG),
                    accentColor = CockpitColors.AxisX,
                    modifier = Modifier.weight(1f),
                )
                AxisMetricTile(
                    label = "PEAK ω",
                    value = String.format(Locale.US, "%.0f°/s", summary.peakGyroDegPerSec),
                    accentColor = CockpitColors.AxisY,
                    modifier = Modifier.weight(1f),
                )
                AxisMetricTile(
                    label = "GAIN/LOSS",
                    value = String.format(Locale.US, "+%.0f/-%.0fm", summary.elevationGainM, summary.elevationLossM),
                    accentColor = CockpitColors.AxisZ,
                    modifier = Modifier.weight(1f),
                )
                AxisMetricTile(
                    label = "GNSS / L5",
                    value = "${summary.gnssFixCount}·${String.format(Locale.US, "%.0f%%", summary.l5LockPct)}",
                    accentColor = CockpitColors.Amber,
                    modifier = Modifier.weight(1f),
                )
            }

            Text(
                text = String.format(
                    Locale.US,
                    "dt avg %.1f ms · max %.1f ms · %d gap(s) · Mag anomaly %.1f%%",
                    summary.meanDtMs,
                    summary.maxDtMs,
                    summary.gapCount,
                    summary.magInterferencePct,
                ),
                style = CockpitTextStyles.TabularSmall,
            )
        }

        // 3. Signal-vs-Time Inspector Card (Zoom + Crosshair + Plots + Stats)
        CockpitCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("SIGNAL VS TIME", style = CockpitTextStyles.LabelMicro)
                if (zoomRange.start > 0.005f || zoomRange.endInclusive < 0.995f) {
                    StatusPill(
                        text = "RESET ZOOM",
                        accentColor = CockpitColors.Amber,
                        onClick = {
                            zoomRange = 0f..1f
                            cursorFrac = null
                        },
                    )
                } else {
                    Text(
                        text = String.format(Locale.US, "%.1fs – %.1fs (%,d pts)", tStartSec, tEndSec, endIdx - startIdx + 1),
                        style = CockpitTextStyles.TabularSmall,
                    )
                }
            }

            // Signal Group Selector
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AnalysisSignalGroup.entries.forEach { group ->
                    val available = log.isGroupAvailable(group)
                    val selected = group == selectedGroup
                    val shape = RoundedCornerShape(8.dp)
                    Box(
                        modifier = Modifier
                            .alpha(if (available) 1f else 0.38f)
                            .clip(shape)
                            .background(
                                if (selected) CockpitColors.Amber else CockpitColors.SurfaceDark,
                            )
                            .border(
                                1.dp,
                                if (selected) CockpitColors.Amber else CockpitColors.CardBorder,
                                shape,
                            )
                            .then(
                                if (available) {
                                    Modifier.clickable { selectedGroup = group }
                                } else {
                                    Modifier
                                },
                            )
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = group.label,
                            style = CockpitTextStyles.TabularSmall.copy(
                                color = if (selected) CockpitColors.OledBlack else CockpitColors.TextPrimary,
                            ),
                        )
                    }
                }
            }

            // Time-Window Zoom Scrubber
            Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
                RangeSlider(
                    value = zoomRange,
                    onValueChange = { next ->
                        val minSpan = 0.01f
                        if ((next.endInclusive - next.start) >= minSpan) {
                            zoomRange = next
                        }
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = CockpitColors.Amber,
                        activeTrackColor = CockpitColors.Amber,
                        inactiveTrackColor = CockpitColors.TrackMuted,
                    ),
                )
            }

            // Speed unit selector directly above Speed-vs-Time plot
            if (selectedGroup == AnalysisSignalGroup.SPEED_ALT) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("SPEED UNIT", style = CockpitTextStyles.LabelMicro)
                    val speedUnits = SpeedUnit.entries
                    ToggleChipGroup(
                        options = speedUnits.map { it.label },
                        selectedIndex = speedUnits.indexOf(speedUnit).coerceAtLeast(0),
                        onSelect = { idx -> onSetSpeedUnit(speedUnits[idx]) },
                        activeColor = CockpitColors.Amber,
                    )
                }
            }

            // Render Chart(s) & Stats for selected signal group
            val spec = remember(report, selectedGroup, startIdx, endIdx, speedUnit, gyroInDegrees) {
                buildSignalPlotSpec(
                    log = log,
                    group = selectedGroup,
                    startIdx = startIdx,
                    endIdx = endIdx,
                    speedUnit = speedUnit,
                    gyroInDegrees = gyroInDegrees,
                )
            }

            // Legend row
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                spec.primarySeries.forEach { s ->
                    Text("● ${s.label}", style = CockpitTextStyles.TabularSmall.copy(color = s.color))
                }
            }

            InteractiveTimeSeriesChart(
                series = spec.primarySeries,
                tStartSec = tStartSec,
                tEndSec = tEndSec,
                unit = spec.primaryUnit,
                cursorFrac = cursorFrac,
                onCursorChanged = { cursorFrac = it },
                referenceBand = spec.primaryRefBand,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(178.dp),
            )

            if (spec.secondarySeries.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    spec.secondarySeries.forEach { s ->
                        Text("● ${s.label}", style = CockpitTextStyles.TabularSmall.copy(color = s.color))
                    }
                }
                InteractiveTimeSeriesChart(
                    series = spec.secondarySeries,
                    tStartSec = tStartSec,
                    tEndSec = tEndSec,
                    unit = spec.secondaryUnit,
                    cursorFrac = cursorFrac,
                    onCursorChanged = { cursorFrac = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(145.dp),
                )
            }

            // Live Touch Cursor Readout
            if (cursorRow != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(CockpitColors.Amber.copy(alpha = 0.12f))
                        .border(1.dp, CockpitColors.Amber.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = buildCursorSummaryText(
                            log = log,
                            row = cursorRow,
                            group = selectedGroup,
                            speedUnit = speedUnit,
                            gyroInDegrees = gyroInDegrees,
                        ),
                        style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.Amber),
                        modifier = Modifier.weight(1f),
                    )
                    StatusPill(
                        text = "CLEAR",
                        accentColor = CockpitColors.Amber,
                        onClick = { cursorFrac = null },
                    )
                }
            } else {
                Text(
                    text = "Tip: Tap or drag across any chart to inspect exact values & GPS position.",
                    style = CockpitTextStyles.TabularSmall,
                )
            }

            // Windowed Channel Statistics Table
            if (spec.stats.isNotEmpty()) {
                HorizontalDivider(color = CockpitColors.CardBorder)
                Text("WINDOW STATISTICS (${String.format(Locale.US, "%.1fs–%.1fs", tStartSec, tEndSec)})", style = CockpitTextStyles.LabelMicro)
                StatsHeaderRow()
                spec.stats.forEach { stat ->
                    StatsDataRow(stat)
                }
            }
        }

        // 4. Offline 2D GPS Trajectory Card
        CockpitCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("GPS TRAJECTORY (LOCAL ENU)", style = CockpitTextStyles.LabelMicro)
                if (report.gpsTrack.isNotEmpty()) {
                    ToggleChipGroup(
                        options = GpsColorMetric.entries.map { it.label },
                        selectedIndex = GpsColorMetric.entries.indexOf(gpsColorMetric),
                        onSelect = { gpsColorMetric = GpsColorMetric.entries[it] },
                        activeColor = CockpitColors.AxisZ,
                    )
                }
            }

            if (report.gpsTrack.isEmpty()) {
                Text(
                    text = "No valid GPS fixes recorded in this file.",
                    style = CockpitTextStyles.TabularSmall,
                )
            } else {
                GpsTrackCanvas(
                    track = report.gpsTrack,
                    colorMetric = gpsColorMetric,
                    activeTrackIndex = activeGpsIdx,
                    speedUnit = speedUnit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(210.dp),
                )

                val avgSpdDisp = GnssMath.convertSpeed(summary.avgMovingSpeedMps, speedUnit)
                val maxSpdDisp = GnssMath.convertSpeed(summary.maxSpeedMps, speedUnit)
                val accText = summary.meanHorizAccM?.let { String.format(Locale.US, "±%.1f m", it) } ?: "---"
                val satsText = summary.meanSatsUsed?.let { String.format(Locale.US, "%.1f", it) } ?: "---"

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AxisMetricTile("AVG MOV", String.format(Locale.US, "%.1f %s", avgSpdDisp, speedUnit.label), CockpitColors.SuccessGreen, Modifier.weight(1f))
                    AxisMetricTile("MAX SPD", String.format(Locale.US, "%.1f %s", maxSpdDisp, speedUnit.label), CockpitColors.Amber, Modifier.weight(1f))
                    AxisMetricTile("H-ACC", accText, CockpitColors.AxisZ, Modifier.weight(1f))
                    AxisMetricTile("AVG SAT", satsText, CockpitColors.TextPrimary, Modifier.weight(1f))
                }

                val inspectedPt = report.gpsTrack[activeGpsIdx ?: 0]
                val coordStr = if (maskCoordinates) {
                    String.format(
                        Locale.US,
                        "%.2f••••, %.2f•••• (Masked)",
                        inspectedPt.latDeg,
                        inspectedPt.lonDeg,
                    )
                } else {
                    String.format(
                        Locale.US,
                        "%.6f, %.6f",
                        inspectedPt.latDeg,
                        inspectedPt.lonDeg,
                    )
                }
                Text(
                    text = "${if (activeGpsIdx != null) "Cursor Fix" else "Start Fix"}: $coordStr · E=${String.format(Locale.US, "%+.1f", inspectedPt.eastMeters)}m N=${String.format(Locale.US, "%+.1f", inspectedPt.northMeters)}m",
                    style = CockpitTextStyles.TabularSmall,
                )
            }
        }

        // 5. G-Force Envelope & Detected Peak Events
        if (report.gForceScatter.isNotEmpty()) {
            CockpitCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (log.hasLinearAccel) "HORIZONTAL G-FORCE ENVELOPE (LINEAR)" else "HORIZONTAL ACCEL ENVELOPE (TOTAL)",
                        style = CockpitTextStyles.LabelMicro,
                    )
                    Text(
                        text = String.format(Locale.US, "PEAK %.2f g", summary.peakTotalG),
                        style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.Amber),
                    )
                }
                val activeG = cursorRow?.let { row ->
                    val sx = if (log.hasLinearAccel) log.linAccelX[row] else log.accelX[row]
                    val sy = if (log.hasLinearAccel) log.linAccelY[row] else log.accelY[row]
                    if (sx.isFinite() && sy.isFinite()) {
                        com.pixel7.sensors.domain.analysis.GForceScatterPoint(row, sx / 9.80665f, sy / 9.80665f)
                    } else null
                }
                GForceScatterCanvas(
                    points = report.gForceScatter,
                    activePoint = activeG,
                    modifier = Modifier
                        .size(180.dp)
                        .align(Alignment.CenterHorizontally),
                )
            }
        }

        if (report.events.isNotEmpty()) {
            CockpitCard(modifier = Modifier.fillMaxWidth()) {
                Text("DETECTED PEAKS & DIAGNOSTICS (TAP TO JUMP)", style = CockpitTextStyles.LabelMicro)
                report.events.forEachIndexed { idx, ev ->
                    if (idx > 0) HorizontalDivider(color = CockpitColors.TrackMuted)
                    val accent = if (ev.isWarning) CockpitColors.WarningOrange else CockpitColors.AxisZ
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (log.isGroupAvailable(ev.signalGroup)) {
                                    selectedGroup = ev.signalGroup
                                }
                                zoomRange = 0f..1f
                                val dur = (log.relTimeSec.last() - log.relTimeSec.first()).coerceAtLeast(1e-6)
                                cursorFrac = ((ev.relTimeSec - log.relTimeSec.first()) / dur)
                                    .toFloat()
                                    .coerceIn(0f, 1f)
                            }
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = ev.title,
                                style = CockpitTextStyles.TabularSmall.copy(color = accent),
                            )
                            Text(
                                text = ev.detail,
                                style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.TextPrimary),
                            )
                        }
                        StatusPill(
                            text = "JUMP",
                            accentColor = accent,
                        )
                    }
                }
            }
        }
    }
}

private data class SignalPlotSpec(
    val primarySeries: List<ChartSeries>,
    val primaryUnit: String,
    val primaryRefBand: Pair<Float, Float>? = null,
    val secondarySeries: List<ChartSeries> = emptyList(),
    val secondaryUnit: String = "",
    val stats: List<ChannelStats> = emptyList(),
)

private fun buildSignalPlotSpec(
    log: ParsedTelemetryLog,
    group: AnalysisSignalGroup,
    startIdx: Int,
    endIdx: Int,
    speedUnit: SpeedUnit,
    gyroInDegrees: Boolean,
): SignalPlotSpec {
    val t = log.relTimeSec
    return when (group) {
        AnalysisSignalGroup.ACCEL -> {
            val s = listOf(
                ChartSeries("Ax", CockpitColors.AxisX, LogAnalyticsEngine.downsampleMinMax(t, log.accelX, startIdx, endIdx)),
                ChartSeries("Ay", CockpitColors.AxisY, LogAnalyticsEngine.downsampleMinMax(t, log.accelY, startIdx, endIdx)),
                ChartSeries("Az", CockpitColors.AxisZ, LogAnalyticsEngine.downsampleMinMax(t, log.accelZ, startIdx, endIdx)),
            )
            val stats = listOfNotNull(
                LogAnalyticsEngine.computeChannelStats(log.accelX, startIdx, endIdx, "Ax", "m/s²"),
                LogAnalyticsEngine.computeChannelStats(log.accelY, startIdx, endIdx, "Ay", "m/s²"),
                LogAnalyticsEngine.computeChannelStats(log.accelZ, startIdx, endIdx, "Az", "m/s²"),
                LogAnalyticsEngine.computeChannelStats(log.accelMagG, startIdx, endIdx, "|A|", "g"),
            )
            SignalPlotSpec(primarySeries = s, primaryUnit = "m/s²", stats = stats)
        }

        AnalysisSignalGroup.LINEAR_ACCEL -> {
            val s = listOf(
                ChartSeries("LAx", CockpitColors.AxisX, LogAnalyticsEngine.downsampleMinMax(t, log.linAccelX, startIdx, endIdx)),
                ChartSeries("LAy", CockpitColors.AxisY, LogAnalyticsEngine.downsampleMinMax(t, log.linAccelY, startIdx, endIdx)),
                ChartSeries("LAz", CockpitColors.AxisZ, LogAnalyticsEngine.downsampleMinMax(t, log.linAccelZ, startIdx, endIdx)),
            )
            val stats = listOfNotNull(
                LogAnalyticsEngine.computeChannelStats(log.linAccelX, startIdx, endIdx, "LAx", "m/s²"),
                LogAnalyticsEngine.computeChannelStats(log.linAccelY, startIdx, endIdx, "LAy", "m/s²"),
                LogAnalyticsEngine.computeChannelStats(log.linAccelZ, startIdx, endIdx, "LAz", "m/s²"),
            )
            SignalPlotSpec(primarySeries = s, primaryUnit = "m/s²", stats = stats)
        }

        AnalysisSignalGroup.GYRO -> {
            val scale = if (gyroInDegrees) RAD_TO_DEG_F else 1f
            val unit = if (gyroInDegrees) "°/s" else "rad/s"
            val s = listOf(
                ChartSeries("ωx", CockpitColors.AxisX, LogAnalyticsEngine.downsampleMinMax(t, log.gyroXRad, startIdx, endIdx, scale = scale)),
                ChartSeries("ωy", CockpitColors.AxisY, LogAnalyticsEngine.downsampleMinMax(t, log.gyroYRad, startIdx, endIdx, scale = scale)),
                ChartSeries("ωz", CockpitColors.AxisZ, LogAnalyticsEngine.downsampleMinMax(t, log.gyroZRad, startIdx, endIdx, scale = scale)),
            )
            val stats = listOfNotNull(
                LogAnalyticsEngine.computeChannelStats(log.gyroXRad, startIdx, endIdx, "ωx", unit, scale),
                LogAnalyticsEngine.computeChannelStats(log.gyroYRad, startIdx, endIdx, "ωy", unit, scale),
                LogAnalyticsEngine.computeChannelStats(log.gyroZRad, startIdx, endIdx, "ωz", unit, scale),
            )
            SignalPlotSpec(primarySeries = s, primaryUnit = unit, stats = stats)
        }

        AnalysisSignalGroup.ORIENTATION -> {
            val headingArr = if (log.headingTrueDeg.any { it.isFinite() }) log.headingTrueDeg else log.headingMagDeg
            val s = listOf(
                ChartSeries("Pitch", CockpitColors.AxisX, LogAnalyticsEngine.downsampleMinMax(t, log.pitchDeg, startIdx, endIdx)),
                ChartSeries("Roll", CockpitColors.AxisY, LogAnalyticsEngine.downsampleMinMax(t, log.rollDeg, startIdx, endIdx)),
                ChartSeries("Heading", CockpitColors.Amber, LogAnalyticsEngine.downsampleMinMax(t, headingArr, startIdx, endIdx)),
            )
            val stats = listOfNotNull(
                LogAnalyticsEngine.computeChannelStats(log.pitchDeg, startIdx, endIdx, "Pitch", "°"),
                LogAnalyticsEngine.computeChannelStats(log.rollDeg, startIdx, endIdx, "Roll", "°"),
                LogAnalyticsEngine.computeChannelStats(headingArr, startIdx, endIdx, "Hdg", "°"),
            )
            SignalPlotSpec(primarySeries = s, primaryUnit = "°", stats = stats)
        }

        AnalysisSignalGroup.SPEED_ALT -> {
            val speedScale = GnssMath.convertSpeed(1f, speedUnit)
            val speedArr = if (log.gpsSpeedFilteredMps.any { it.isFinite() }) log.gpsSpeedFilteredMps else log.gpsSpeedRawMps
            val primary = listOf(
                ChartSeries("Speed (${speedUnit.label})", CockpitColors.Amber, LogAnalyticsEngine.downsampleMinMax(t, speedArr, startIdx, endIdx, scale = speedScale)),
            )
            val gpsAltFloat = FloatArray(log.rowCount) { i ->
                val v = log.gpsAltWgs84M[i]
                if (v.isFinite()) v.toFloat() else Float.NaN
            }
            val secondary = buildList {
                if (log.hasGpsAlt) {
                    add(ChartSeries("GPS Alt", CockpitColors.AxisZ, LogAnalyticsEngine.downsampleMinMax(t, gpsAltFloat, startIdx, endIdx)))
                }
                if (log.hasBarometer) {
                    add(ChartSeries("Baro Alt", CockpitColors.AxisY, LogAnalyticsEngine.downsampleMinMax(t, log.baroAltM, startIdx, endIdx)))
                }
            }
            val stats = listOfNotNull(
                LogAnalyticsEngine.computeChannelStats(speedArr, startIdx, endIdx, "Speed", speedUnit.label, speedScale),
                LogAnalyticsEngine.computeChannelStats(gpsAltFloat, startIdx, endIdx, "GPS Alt", "m"),
                LogAnalyticsEngine.computeChannelStats(log.baroAltM, startIdx, endIdx, "Baro Alt", "m"),
                LogAnalyticsEngine.computeChannelStats(log.gpsHorizAccM, startIdx, endIdx, "H-Acc", "m"),
            )
            SignalPlotSpec(
                primarySeries = primary,
                primaryUnit = speedUnit.label,
                secondarySeries = secondary,
                secondaryUnit = "m",
                stats = stats,
            )
        }

        AnalysisSignalGroup.MAG -> {
            val s = listOf(
                ChartSeries("Bx", CockpitColors.AxisX, LogAnalyticsEngine.downsampleMinMax(t, log.magXUt, startIdx, endIdx)),
                ChartSeries("By", CockpitColors.AxisY, LogAnalyticsEngine.downsampleMinMax(t, log.magYUt, startIdx, endIdx)),
                ChartSeries("Bz", CockpitColors.AxisZ, LogAnalyticsEngine.downsampleMinMax(t, log.magZUt, startIdx, endIdx)),
                ChartSeries("|B|", CockpitColors.Amber, LogAnalyticsEngine.downsampleMinMax(t, log.magNormUt, startIdx, endIdx)),
            )
            val stats = listOfNotNull(
                LogAnalyticsEngine.computeChannelStats(log.magXUt, startIdx, endIdx, "Bx", "µT"),
                LogAnalyticsEngine.computeChannelStats(log.magYUt, startIdx, endIdx, "By", "µT"),
                LogAnalyticsEngine.computeChannelStats(log.magZUt, startIdx, endIdx, "Bz", "µT"),
                LogAnalyticsEngine.computeChannelStats(log.magNormUt, startIdx, endIdx, "|B|", "µT"),
            )
            SignalPlotSpec(
                primarySeries = s,
                primaryUnit = "µT",
                primaryRefBand = 20f to 75f,
                stats = stats,
            )
        }

        AnalysisSignalGroup.BARO_ENV -> {
            val primary = buildList {
                if (log.hasBarometer) {
                    add(ChartSeries("Pressure", CockpitColors.AxisZ, LogAnalyticsEngine.downsampleMinMax(t, log.pressureHpa, startIdx, endIdx)))
                } else if (log.hasLight) {
                    add(ChartSeries("Light", CockpitColors.Amber, LogAnalyticsEngine.downsampleMinMax(t, log.lightLux, startIdx, endIdx)))
                }
            }
            val secondary = buildList {
                if (log.hasBarometer && log.variometerMps.any { it.isFinite() }) {
                    add(ChartSeries("Variometer", CockpitColors.AxisY, LogAnalyticsEngine.downsampleMinMax(t, log.variometerMps, startIdx, endIdx)))
                }
                if (log.hasBarometer && log.hasLight) {
                    // Pressure was primary; light stats still shown below
                }
            }
            val stats = listOfNotNull(
                LogAnalyticsEngine.computeChannelStats(log.pressureHpa, startIdx, endIdx, "Press", "hPa"),
                LogAnalyticsEngine.computeChannelStats(log.baroAltM, startIdx, endIdx, "BaroAlt", "m"),
                LogAnalyticsEngine.computeChannelStats(log.variometerMps, startIdx, endIdx, "Vario", "m/s"),
                LogAnalyticsEngine.computeChannelStats(log.lightLux, startIdx, endIdx, "Light", "lx"),
                LogAnalyticsEngine.computeChannelStats(log.proximityCm, startIdx, endIdx, "Prox", "cm"),
            )
            SignalPlotSpec(
                primarySeries = primary,
                primaryUnit = if (log.hasBarometer) "hPa" else "lx",
                secondarySeries = secondary,
                secondaryUnit = "m/s",
                stats = stats,
            )
        }
    }
}

private fun buildCursorSummaryText(
    log: ParsedTelemetryLog,
    row: Int,
    group: AnalysisSignalGroup,
    speedUnit: SpeedUnit,
    gyroInDegrees: Boolean,
): String {
    val tStr = String.format(Locale.US, "t=%.2fs", log.relTimeSec[row])
    fun fmt(v: Float, p: String = "%.2f"): String = if (v.isFinite()) String.format(Locale.US, p, v) else "--"
    fun fmtD(v: Double, p: String = "%.1f"): String = if (v.isFinite()) String.format(Locale.US, p, v) else "--"

    return when (group) {
        AnalysisSignalGroup.ACCEL ->
            "$tStr · Ax=${fmt(log.accelX[row])} Ay=${fmt(log.accelY[row])} Az=${fmt(log.accelZ[row])} (${fmt(log.accelMagG[row])}g)"

        AnalysisSignalGroup.LINEAR_ACCEL ->
            "$tStr · LAx=${fmt(log.linAccelX[row])} LAy=${fmt(log.linAccelY[row])} LAz=${fmt(log.linAccelZ[row])} m/s²"

        AnalysisSignalGroup.GYRO -> {
            val scale = if (gyroInDegrees) RAD_TO_DEG_F else 1f
            val u = if (gyroInDegrees) "°/s" else "rad/s"
            "$tStr · ω=(${fmt(log.gyroXRad[row] * scale)}, ${fmt(log.gyroYRad[row] * scale)}, ${fmt(log.gyroZRad[row] * scale)}) $u"
        }

        AnalysisSignalGroup.ORIENTATION -> {
            val hdg = if (log.headingTrueDeg[row].isFinite()) log.headingTrueDeg[row] else log.headingMagDeg[row]
            "$tStr · Hdg=${fmt(hdg, "%.1f")}° Pitch=${fmt(log.pitchDeg[row], "%.1f")}° Roll=${fmt(log.rollDeg[row], "%.1f")}°"
        }

        AnalysisSignalGroup.SPEED_ALT -> {
            val rawSpd = if (log.gpsSpeedFilteredMps[row].isFinite()) log.gpsSpeedFilteredMps[row] else log.gpsSpeedRawMps[row]
            val dispSpd = if (rawSpd.isFinite()) GnssMath.convertSpeed(rawSpd, speedUnit) else Float.NaN
            "$tStr · Spd=${fmt(dispSpd, "%.1f")} ${speedUnit.label} · GPS=${fmtD(log.gpsAltWgs84M[row])}m Baro=${fmt(log.baroAltM[row], "%.1f")}m"
        }

        AnalysisSignalGroup.MAG ->
            "$tStr · B=(${fmt(log.magXUt[row], "%.1f")}, ${fmt(log.magYUt[row], "%.1f")}, ${fmt(log.magZUt[row], "%.1f")}) |B|=${fmt(log.magNormUt[row], "%.1f")} µT"

        AnalysisSignalGroup.BARO_ENV ->
            "$tStr · P=${fmt(log.pressureHpa[row], "%.2f")} hPa · Vario=${fmt(log.variometerMps[row], "%+.2f")} m/s · Lux=${fmt(log.lightLux[row], "%.0f")}"
    }
}

@Composable
private fun StatsHeaderRow() {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text("CH", style = CockpitTextStyles.LabelMicro, modifier = Modifier.weight(1.2f))
        Text("MIN", style = CockpitTextStyles.LabelMicro, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
        Text("MEAN", style = CockpitTextStyles.LabelMicro, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
        Text("MAX", style = CockpitTextStyles.LabelMicro, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
        Text("RMS", style = CockpitTextStyles.LabelMicro, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun StatsDataRow(stat: ChannelStats) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "${stat.label} (${stat.unit})",
            style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.TextPrimary),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1.2f),
        )
        Text(formatStatVal(stat.min), style = CockpitTextStyles.TabularSmall, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
        Text(formatStatVal(stat.mean), style = CockpitTextStyles.TabularSmall, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
        Text(formatStatVal(stat.max), style = CockpitTextStyles.TabularSmall, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
        Text(formatStatVal(stat.rms), style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.AxisZ), textAlign = TextAlign.End, modifier = Modifier.weight(1f))
    }
}

private fun formatStatVal(v: Float): String {
    val av = abs(v)
    return when {
        av >= 1000f -> String.format(Locale.US, "%.0f", v)
        av >= 100f -> String.format(Locale.US, "%.1f", v)
        else -> String.format(Locale.US, "%.2f", v)
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun LogAnalyzerScreenPreview() {
    val n = 100
    val times = DoubleArray(n) { it * 0.2 }
    val ax = FloatArray(n) { sin(it * 0.2f) * 2.5f }
    val ay = FloatArray(n) { cos(it * 0.15f) * 1.8f }
    val az = FloatArray(n) { 9.81f + sin(it * 0.3f) * 0.4f }
    val magG = FloatArray(n) { 1.0f + abs(sin(it * 0.2f)) * 0.2f }
    val spd = FloatArray(n) { 4.0f + sin(it * 0.1f) * 2.5f }
    val lats = DoubleArray(n) { 37.42 + it * 0.00005 }
    val lons = DoubleArray(n) { -122.08 + sin(it * 0.08) * 0.0002 }
    val alts = DoubleArray(n) { 30.0 + it * 0.1 }
    val emptyF = FloatArray(n) { Float.NaN }
    val parsed = ParsedTelemetryLog(
        displayName = "pixel7_log_20261209_123000.xlsx",
        sourceFormat = LogFileFormat.XLSX,
        rowCount = n,
        wasTruncated = false,
        startIsoUtc = "2026-12-09T07:00:00.000Z",
        recognizedColumns = listOf("rel_time_s", "accel_x_mps2", "gps_lat_deg", "gps_lon_deg"),
        relTimeSec = times,
        accelX = ax,
        accelY = ay,
        accelZ = az,
        accelMagG = magG,
        linAccelX = ax,
        linAccelY = ay,
        linAccelZ = emptyF,
        gyroXRad = emptyF,
        gyroYRad = emptyF,
        gyroZRad = emptyF,
        headingMagDeg = emptyF,
        headingTrueDeg = emptyF,
        pitchDeg = emptyF,
        rollDeg = emptyF,
        magXUt = emptyF,
        magYUt = emptyF,
        magZUt = emptyF,
        magNormUt = emptyF,
        gnssUpdated = BooleanArray(n) { it % 5 == 0 },
        gpsLatDeg = lats,
        gpsLonDeg = lons,
        gpsAltWgs84M = alts,
        gpsSpeedRawMps = spd,
        gpsSpeedFilteredMps = spd,
        gpsBearingDeg = emptyF,
        gpsHorizAccM = FloatArray(n) { 3.1f },
        gpsSatsUsed = FloatArray(n) { 18f },
        gpsHasL5 = BooleanArray(n) { true },
        pressureHpa = emptyF,
        baroAltM = emptyF,
        variometerMps = emptyF,
        lightLux = emptyF,
        proximityCm = emptyF,
        hasAccel = true,
        hasLinearAccel = true,
        hasGyro = false,
        hasOrientation = false,
        hasMagnetometer = false,
        hasGpsCoords = true,
        hasGpsSpeed = true,
        hasGpsAlt = true,
        hasBarometer = false,
        hasLight = false,
    )
    val report = LogAnalyticsEngine.analyze(parsed)
    Pixel7CockpitTheme {
        LogAnalyzerScreen(
            analyzer = LogAnalyzerUiState(report = report),
            speedUnit = SpeedUnit.KMH,
            gyroInDegrees = true,
            maskCoordinates = true,
            onOpenFilePicker = {},
            onRefreshRecentLogs = {},
            onSelectRecentLog = {},
            onSetSpeedUnit = {},
            onClearError = {},
        )
    }
}
