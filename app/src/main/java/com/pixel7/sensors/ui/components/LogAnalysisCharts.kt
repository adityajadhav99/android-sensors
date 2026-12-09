package com.pixel7.sensors.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixel7.sensors.domain.analysis.GForceScatterPoint
import com.pixel7.sensors.domain.analysis.GpsColorMetric
import com.pixel7.sensors.domain.analysis.GpsTrackPoint
import com.pixel7.sensors.domain.analysis.PlotPoint
import com.pixel7.sensors.domain.math.GnssMath
import com.pixel7.sensors.domain.model.SpeedUnit
import com.pixel7.sensors.ui.theme.CockpitColors
import com.pixel7.sensors.ui.theme.Pixel7CockpitTheme
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class ChartSeries(
    val label: String,
    val color: Color,
    val points: List<PlotPoint>,
)

/**
 * Interactive multi-channel signal-vs-time OLED Compose Canvas with touch crosshair scrubbing
 * and zero per-frame Path allocations.
 */
@Composable
fun InteractiveTimeSeriesChart(
    series: List<ChartSeries>,
    tStartSec: Double,
    tEndSec: Double,
    unit: String,
    cursorFrac: Float?,
    onCursorChanged: (Float?) -> Unit,
    modifier: Modifier = Modifier,
    referenceBand: Pair<Float, Float>? = null,
) {
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val leftPadDp = 50.dp
    val rightPadDp = 8.dp
    val topPadDp = 8.dp
    val bottomPadDp = 20.dp
    val leftPadPx = with(density) { leftPadDp.toPx() }
    val rightPadPx = with(density) { rightPadDp.toPx() }

    var canvasWidthPx by remember { mutableFloatStateOf(1f) }
    val pathPool = remember { List(MAX_SERIES_PATHS) { Path() } }
    val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f) }

    val (yMin, yMax) = remember(series, referenceBand) {
        var minV = Float.POSITIVE_INFINITY
        var maxV = Float.NEGATIVE_INFINITY
        for (s in series) {
            for (pt in s.points) {
                val y = pt.yValue
                if (!y.isFinite()) continue
                if (y < minV) minV = y
                if (y > maxV) maxV = y
            }
        }
        if (!minV.isFinite() || !maxV.isFinite()) {
            -1f to 1f
        } else {
            if (referenceBand != null) {
                // Keep band subtly visible if data is nearby
                if (abs(minV - referenceBand.first) < 40f) minV = minOf(minV, referenceBand.first)
                if (abs(maxV - referenceBand.second) < 40f) maxV = maxOf(maxV, referenceBand.second)
            }
            val span = maxV - minV
            if (span < 1e-4f) {
                val pad = maxOf(1f, abs(maxV) * 0.1f)
                (minV - pad) to (maxV + pad)
            } else {
                val pad = span * 0.1f
                (minV - pad) to (maxV + pad)
            }
        }
    }

    val yMid = (yMin + yMax) * 0.5f
    val tMid = (tStartSec + tEndSec) * 0.5

    val axisStyle = remember {
        TextStyle(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            fontSize = 10.sp,
            fontFeatureSettings = "tnum",
            color = CockpitColors.TextSecondary,
        )
    }
    val labels = remember(textMeasurer, yMin, yMid, yMax, tStartSec, tMid, tEndSec, unit) {
        arrayOf(
            textMeasurer.measure(formatAxisValue(yMax), axisStyle),
            textMeasurer.measure(formatAxisValue(yMid), axisStyle),
            textMeasurer.measure(formatAxisValue(yMin), axisStyle),
            textMeasurer.measure(String.format(Locale.US, "%.1fs", tStartSec), axisStyle),
            textMeasurer.measure(String.format(Locale.US, "%.1fs", tMid), axisStyle),
            textMeasurer.measure(String.format(Locale.US, "%.1fs", tEndSec), axisStyle),
            textMeasurer.measure(unit, axisStyle),
        )
    }

    fun xToFrac(xPx: Float): Float {
        val plotW = (canvasWidthPx - leftPadPx - rightPadPx).coerceAtLeast(1f)
        return ((xPx - leftPadPx) / plotW).coerceIn(0f, 1f)
    }

    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(CockpitColors.OledBlack)
            .onSizeChanged { canvasWidthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    onCursorChanged(xToFrac(offset.x))
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset -> onCursorChanged(xToFrac(offset.x)) },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        onCursorChanged(xToFrac(change.position.x))
                    },
                )
            },
    ) {
        val left = leftPadDp.toPx()
        val right = (size.width - rightPadDp.toPx()).coerceAtLeast(left + 10f)
        val top = topPadDp.toPx()
        val bottom = (size.height - bottomPadDp.toPx()).coerceAtLeast(top + 10f)
        val plotW = (right - left).coerceAtLeast(1f)
        val plotH = (bottom - top).coerceAtLeast(1f)
        val ySpan = (yMax - yMin).coerceAtLeast(1e-4f)

        fun valToY(v: Float): Float {
            val norm = ((v - yMin) / ySpan).coerceIn(0f, 1f)
            return bottom - norm * plotH
        }

        // Optional reference band (e.g. 20..75 uT normal geomagnetic field)
        if (referenceBand != null) {
            val bandTop = valToY(referenceBand.second)
            val bandBot = valToY(referenceBand.first)
            if (bandBot > bandTop) {
                drawRect(
                    color = CockpitColors.SuccessGreen.copy(alpha = 0.08f),
                    topLeft = Offset(left, bandTop),
                    size = Size(plotW, bandBot - bandTop),
                )
            }
        }

        // Plot border & horizontal gridlines
        drawLine(CockpitColors.CardBorder, Offset(left, top), Offset(right, top), 1.dp.toPx())
        drawLine(CockpitColors.TrackMuted, Offset(left, top + plotH * 0.5f), Offset(right, top + plotH * 0.5f), 0.75.dp.toPx())
        drawLine(CockpitColors.CardBorder, Offset(left, bottom), Offset(right, bottom), 1.dp.toPx())
        drawLine(CockpitColors.CardBorder, Offset(left, top), Offset(left, bottom), 1.dp.toPx())

        if (0f in yMin..yMax) {
            val zeroY = valToY(0f)
            drawLine(
                color = CockpitColors.TextSecondary.copy(alpha = 0.45f),
                start = Offset(left, zeroY),
                end = Offset(right, zeroY),
                strokeWidth = 1.dp.toPx(),
                pathEffect = dashEffect,
            )
        }

        // Y-axis tick labels
        drawText(labels[0], topLeft = Offset(4.dp.toPx(), top))
        drawText(
            labels[1],
            topLeft = Offset(4.dp.toPx(), top + plotH * 0.5f - labels[1].size.height * 0.5f),
        )
        drawText(
            labels[2],
            topLeft = Offset(4.dp.toPx(), (bottom - labels[2].size.height).coerceAtLeast(top)),
        )
        if (unit.isNotBlank()) {
            drawText(
                labels[6],
                topLeft = Offset(4.dp.toPx(), bottom + 3.dp.toPx()),
            )
        }

        // X-axis time labels
        drawText(labels[3], topLeft = Offset(left, bottom + 3.dp.toPx()))
        drawText(
            labels[4],
            topLeft = Offset(left + plotW * 0.5f - labels[4].size.width * 0.5f, bottom + 3.dp.toPx()),
        )
        drawText(
            labels[5],
            topLeft = Offset((right - labels[5].size.width).coerceAtLeast(left), bottom + 3.dp.toPx()),
        )

        // Signal curves
        val lineStroke = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val count = minOf(series.size, pathPool.size)
        for (sIdx in 0 until count) {
            val pts = series[sIdx].points
            if (pts.size < 2) continue
            val path = pathPool[sIdx]
            path.reset()
            for (i in pts.indices) {
                val pt = pts[i]
                val px = left + pt.xFrac.coerceIn(0f, 1f) * plotW
                val py = valToY(pt.yValue)
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            drawPath(path = path, color = series[sIdx].color, style = lineStroke)
        }

        // Interactive crosshair & sample markers
        if (cursorFrac != null) {
            val cFrac = cursorFrac.coerceIn(0f, 1f)
            val cx = left + cFrac * plotW
            drawLine(
                color = CockpitColors.Amber,
                start = Offset(cx, top),
                end = Offset(cx, bottom),
                strokeWidth = 1.4.dp.toPx(),
            )
            for (sIdx in 0 until count) {
                val nearest = findNearestPlotPoint(series[sIdx].points, cFrac) ?: continue
                val py = valToY(nearest.yValue)
                drawCircle(
                    color = CockpitColors.OledBlack,
                    radius = 4.5.dp.toPx(),
                    center = Offset(cx, py),
                )
                drawCircle(
                    color = series[sIdx].color,
                    radius = 3.2.dp.toPx(),
                    center = Offset(cx, py),
                )
            }
        }
    }
}

/**
 * 100% offline 2D ENU tangent-plane GNSS trajectory map with metric scale bar,
 * color-coding (Speed / Altitude / L1+L5 lock), and live time-cursor marker.
 */
@Composable
fun GpsTrackCanvas(
    track: List<GpsTrackPoint>,
    colorMetric: GpsColorMetric,
    activeTrackIndex: Int?,
    speedUnit: SpeedUnit,
    modifier: Modifier = Modifier,
) {
    val textMeasurer = rememberTextMeasurer()

    val bounds = remember(track, colorMetric) {
        if (track.isEmpty()) {
            TrackBounds(0.0, 10.0, 0.0, 10.0, 0f, 1f, 0f, 1f)
        } else {
            var minE = Double.POSITIVE_INFINITY
            var maxE = Double.NEGATIVE_INFINITY
            var minN = Double.POSITIVE_INFINITY
            var maxN = Double.NEGATIVE_INFINITY
            var minSpd = Float.POSITIVE_INFINITY
            var maxSpd = Float.NEGATIVE_INFINITY
            var minAlt = Float.POSITIVE_INFINITY
            var maxAlt = Float.NEGATIVE_INFINITY

            for (pt in track) {
                if (pt.eastMeters < minE) minE = pt.eastMeters
                if (pt.eastMeters > maxE) maxE = pt.eastMeters
                if (pt.northMeters < minN) minN = pt.northMeters
                if (pt.northMeters > maxN) maxN = pt.northMeters
                if (pt.speedMps < minSpd) minSpd = pt.speedMps
                if (pt.speedMps > maxSpd) maxSpd = pt.speedMps
                if (pt.altitudeM.isFinite()) {
                    if (pt.altitudeM < minAlt) minAlt = pt.altitudeM
                    if (pt.altitudeM > maxAlt) maxAlt = pt.altitudeM
                }
            }
            if ((maxE - minE) < 10.0) {
                val midE = (minE + maxE) * 0.5
                minE = midE - 5.0
                maxE = midE + 5.0
            }
            if ((maxN - minN) < 10.0) {
                val midN = (minN + maxN) * 0.5
                minN = midN - 5.0
                maxN = midN + 5.0
            }
            if (!minSpd.isFinite() || !maxSpd.isFinite()) {
                minSpd = 0f
                maxSpd = 1f
            } else if ((maxSpd - minSpd) < 0.2f) {
                maxSpd = minSpd + 0.5f
            }
            if (!minAlt.isFinite() || !maxAlt.isFinite()) {
                minAlt = 0f
                maxAlt = 1f
            } else if ((maxAlt - minAlt) < 1.0f) {
                maxAlt = minAlt + 2.0f
            }
            TrackBounds(minE, maxE, minN, maxN, minSpd, maxSpd, minAlt, maxAlt)
        }
    }

    val labelStyle = remember {
        TextStyle(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            fontSize = 10.sp,
            fontFeatureSettings = "tnum",
            color = CockpitColors.TextSecondary,
        )
    }

    val spanMeters = maxOf(bounds.maxE - bounds.minE, bounds.maxN - bounds.minN)
    val scaleBarMeters = remember(spanMeters) { chooseNiceScaleMeters(spanMeters) }

    val legendText = remember(colorMetric, bounds, speedUnit) {
        when (colorMetric) {
            GpsColorMetric.SPEED -> String.format(
                Locale.US,
                "%.1f–%.1f %s",
                GnssMath.convertSpeed(bounds.minSpeedMps, speedUnit),
                GnssMath.convertSpeed(bounds.maxSpeedMps, speedUnit),
                speedUnit.label,
            )

            GpsColorMetric.ALTITUDE -> String.format(
                Locale.US,
                "%.0f–%.0f m",
                bounds.minAltM,
                bounds.maxAltM,
            )

            GpsColorMetric.L5_LOCK -> "CYAN L1+L5 · AMBER L1"
        }
    }

    val northLayout = remember(textMeasurer) { textMeasurer.measure("N ↑", labelStyle) }
    val scaleLayout = remember(textMeasurer, scaleBarMeters) {
        val text = if (scaleBarMeters >= 1000) "${scaleBarMeters / 1000} km" else "$scaleBarMeters m"
        textMeasurer.measure(text, labelStyle)
    }
    val legendLayout = remember(textMeasurer, legendText) { textMeasurer.measure(legendText, labelStyle) }

    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(CockpitColors.OledBlack),
    ) {
        val pad = 16.dp.toPx()
        val usableW = (size.width - pad * 2f).coerceAtLeast(10f)
        val usableH = (size.height - pad * 2f).coerceAtLeast(10f)

        val spanE = (bounds.maxE - bounds.minE).coerceAtLeast(1.0)
        val spanN = (bounds.maxN - bounds.minN).coerceAtLeast(1.0)
        val scale = minOf(usableW / spanE.toFloat(), usableH / spanN.toFloat())
        val mapW = spanE.toFloat() * scale
        val mapH = spanN.toFloat() * scale
        val originLeft = (size.width - mapW) * 0.5f
        val originBottom = (size.height + mapH) * 0.5f

        // Subtle reference grid
        for (i in 1..3) {
            val gx = size.width * (i / 4f)
            val gy = size.height * (i / 4f)
            drawLine(CockpitColors.TrackMuted, Offset(gx, 0f), Offset(gx, size.height), 0.75.dp.toPx())
            drawLine(CockpitColors.TrackMuted, Offset(0f, gy), Offset(size.width, gy), 0.75.dp.toPx())
        }

        fun toScreen(pt: GpsTrackPoint): Offset = Offset(
            x = originLeft + ((pt.eastMeters - bounds.minE).toFloat() * scale),
            y = originBottom - ((pt.northMeters - bounds.minN).toFloat() * scale),
        )

        if (track.size >= 2) {
            val strokePx = 3.2.dp.toPx()
            for (i in 0 until track.lastIndex) {
                val p0 = track[i]
                val p1 = track[i + 1]
                val segColor = segmentColor(p1, colorMetric, bounds)
                drawLine(
                    color = segColor,
                    start = toScreen(p0),
                    end = toScreen(p1),
                    strokeWidth = strokePx,
                    cap = StrokeCap.Round,
                )
            }
        }

        if (track.isNotEmpty()) {
            val startPos = toScreen(track.first())
            val endPos = toScreen(track.last())
            drawCircle(CockpitColors.SuccessGreen, radius = 5.5.dp.toPx(), center = startPos)
            drawCircle(CockpitColors.OledBlack, radius = 2.dp.toPx(), center = startPos)

            drawCircle(CockpitColors.SignalRed, radius = 5.5.dp.toPx(), center = endPos)
            drawCircle(CockpitColors.OledBlack, radius = 2.dp.toPx(), center = endPos)
        }

        val activeIdx = activeTrackIndex?.takeIf { it in track.indices }
        if (activeIdx != null) {
            val activePos = toScreen(track[activeIdx])
            drawCircle(
                color = CockpitColors.Amber.copy(alpha = 0.28f),
                radius = 12.dp.toPx(),
                center = activePos,
            )
            drawCircle(
                color = CockpitColors.Amber,
                radius = 5.dp.toPx(),
                center = activePos,
            )
        }

        // North indicator, scale bar & legend
        drawText(northLayout, topLeft = Offset(10.dp.toPx(), 8.dp.toPx()))
        drawText(
            legendLayout,
            topLeft = Offset((size.width - legendLayout.size.width - 10.dp.toPx()).coerceAtLeast(10f), 8.dp.toPx()),
        )

        val barPx = (scaleBarMeters * scale).coerceIn(24f, usableW * 0.45f)
        val barX = 10.dp.toPx()
        val barY = size.height - 10.dp.toPx()
        drawLine(CockpitColors.TextSecondary, Offset(barX, barY), Offset(barX + barPx, barY), 1.5.dp.toPx())
        drawLine(CockpitColors.TextSecondary, Offset(barX, barY - 3.dp.toPx()), Offset(barX, barY + 1.dp.toPx()), 1.5.dp.toPx())
        drawLine(CockpitColors.TextSecondary, Offset(barX + barPx, barY - 3.dp.toPx()), Offset(barX + barPx, barY + 1.dp.toPx()), 1.5.dp.toPx())
        drawText(scaleLayout, topLeft = Offset(barX, (barY - scaleLayout.size.height - 3.dp.toPx()).coerceAtLeast(0f)))
    }
}

/**
 * 2D lateral vs longitudinal G-force friction circle plot across an entire logged session.
 */
@Composable
fun GForceScatterCanvas(
    points: List<GForceScatterPoint>,
    activePoint: GForceScatterPoint?,
    modifier: Modifier = Modifier,
) {
    val textMeasurer = rememberTextMeasurer()
    val maxG = remember(points) {
        var peak = 0.5f
        for (p in points) {
            val r = sqrt(p.xG * p.xG + p.yG * p.yG)
            if (r.isFinite() && r > peak) peak = r
        }
        when {
            peak <= 0.45f -> 0.5f
            peak <= 0.90f -> 1.0f
            peak <= 1.40f -> 1.5f
            peak <= 1.90f -> 2.0f
            else -> 3.0f
        }
    }

    val labelStyle = remember {
        TextStyle(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            fontSize = 10.sp,
            color = CockpitColors.TextSecondary,
        )
    }
    val maxLabel = remember(textMeasurer, maxG) {
        textMeasurer.measure(String.format(Locale.US, "%.1fg", maxG), labelStyle)
    }

    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(CockpitColors.OledBlack),
    ) {
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        val radius = size.minDimension * 0.42f
        val ringStroke = Stroke(width = 1.dp.toPx())

        drawCircle(CockpitColors.CardBorder, radius, Offset(cx, cy), style = ringStroke)
        drawCircle(CockpitColors.TrackMuted, radius * 0.5f, Offset(cx, cy), style = ringStroke)
        drawLine(CockpitColors.TrackMuted, Offset(cx - radius, cy), Offset(cx + radius, cy), 1.dp.toPx())
        drawLine(CockpitColors.TrackMuted, Offset(cx, cy - radius), Offset(cx, cy + radius), 1.dp.toPx())

        drawText(maxLabel, topLeft = Offset(cx + 4.dp.toPx(), (cy - radius + 2.dp.toPx()).coerceAtLeast(0f)))

        val dotR = 2.4.dp.toPx()
        for (p in points) {
            val px = cx + (p.xG / maxG).coerceIn(-1.05f, 1.05f) * radius
            val py = cy - (p.yG / maxG).coerceIn(-1.05f, 1.05f) * radius
            drawCircle(
                color = CockpitColors.AxisZ.copy(alpha = 0.55f),
                radius = dotR,
                center = Offset(px, py),
            )
        }

        if (activePoint != null) {
            val ax = cx + (activePoint.xG / maxG).coerceIn(-1.05f, 1.05f) * radius
            val ay = cy - (activePoint.yG / maxG).coerceIn(-1.05f, 1.05f) * radius
            drawCircle(CockpitColors.Amber.copy(alpha = 0.3f), 9.dp.toPx(), Offset(ax, ay))
            drawCircle(CockpitColors.Amber, 4.dp.toPx(), Offset(ax, ay))
        }
    }
}

private data class TrackBounds(
    val minE: Double,
    val maxE: Double,
    val minN: Double,
    val maxN: Double,
    val minSpeedMps: Float,
    val maxSpeedMps: Float,
    val minAltM: Float,
    val maxAltM: Float,
)

private fun segmentColor(
    pt: GpsTrackPoint,
    metric: GpsColorMetric,
    bounds: TrackBounds,
): Color = when (metric) {
    GpsColorMetric.SPEED -> {
        val t = ((pt.speedMps - bounds.minSpeedMps) / (bounds.maxSpeedMps - bounds.minSpeedMps).coerceAtLeast(0.1f))
            .coerceIn(0f, 1f)
        when {
            t < 0.33f -> lerp(CockpitColors.AxisZ, CockpitColors.SuccessGreen, t / 0.33f)
            t < 0.67f -> lerp(CockpitColors.SuccessGreen, CockpitColors.Amber, (t - 0.33f) / 0.34f)
            else -> lerp(CockpitColors.Amber, CockpitColors.SignalRed, (t - 0.67f) / 0.33f)
        }
    }

    GpsColorMetric.ALTITUDE -> {
        if (!pt.altitudeM.isFinite()) {
            CockpitColors.TextSecondary
        } else {
            val t = ((pt.altitudeM - bounds.minAltM) / (bounds.maxAltM - bounds.minAltM).coerceAtLeast(0.5f))
                .coerceIn(0f, 1f)
            lerp(CockpitColors.AxisZ, CockpitColors.Amber, t)
        }
    }

    GpsColorMetric.L5_LOCK -> if (pt.hasL5) CockpitColors.AxisZ else CockpitColors.Amber
}

private fun chooseNiceScaleMeters(spanMeters: Double): Int {
    val target = spanMeters * 0.28
    val steps = intArrayOf(5, 10, 20, 50, 100, 200, 500, 1000, 2000, 5000, 10000)
    return steps.firstOrNull { it >= target } ?: 10000
}

private fun findNearestPlotPoint(points: List<PlotPoint>, targetFrac: Float): PlotPoint? {
    if (points.isEmpty()) return null
    var lo = 0
    var hi = points.lastIndex
    if (targetFrac <= points[lo].xFrac) return points[lo]
    if (targetFrac >= points[hi].xFrac) return points[hi]
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        val xf = points[mid].xFrac
        when {
            xf < targetFrac -> lo = mid + 1
            xf > targetFrac -> hi = mid - 1
            else -> return points[mid]
        }
    }
    return if (abs(points[lo].xFrac - targetFrac) <= abs(points[hi].xFrac - targetFrac)) points[lo] else points[hi]
}

private fun formatAxisValue(v: Float): String {
    val av = abs(v)
    return when {
        av >= 1000f -> String.format(Locale.US, "%.0f", v)
        av >= 100f -> String.format(Locale.US, "%.1f", v)
        av >= 10f -> String.format(Locale.US, "%.1f", v)
        else -> String.format(Locale.US, "%.2f", v)
    }
}

private const val MAX_SERIES_PATHS = 6

@Preview(showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun InteractiveTimeSeriesChartPreview() {
    val xs = List(80) { i -> PlotPoint(i / 79f, sin(i * 0.2f) * 3.5f) }
    val ys = List(80) { i -> PlotPoint(i / 79f, cos(i * 0.15f) * 2.2f) }
    val zs = List(80) { i -> PlotPoint(i / 79f, 9.81f + sin(i * 0.3f) * 0.6f) }
    Pixel7CockpitTheme {
        InteractiveTimeSeriesChart(
            series = listOf(
                ChartSeries("Ax", CockpitColors.AxisX, xs),
                ChartSeries("Ay", CockpitColors.AxisY, ys),
                ChartSeries("Az", CockpitColors.AxisZ, zs),
            ),
            tStartSec = 0.0,
            tEndSec = 16.0,
            unit = "m/s²",
            cursorFrac = 0.42f,
            onCursorChanged = {},
            modifier = Modifier
                .fillMaxWidth()
                .height(170.dp),
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun GpsTrackCanvasPreview() {
    val pts = List(24) { i ->
        GpsTrackPoint(
            rowIndex = i * 50,
            relTimeSec = i.toDouble(),
            eastMeters = i * 6.0,
            northMeters = sin(i * 0.35) * 28.0 + i * 2.5,
            latDeg = 37.42 + i * 0.0001,
            lonDeg = -122.08 + i * 0.0001,
            speedMps = 2f + (i % 10) * 0.8f,
            altitudeM = 30f + i * 0.5f,
            horizAccM = 3.2f,
            hasL5 = i % 3 != 0,
        )
    }
    Pixel7CockpitTheme {
        GpsTrackCanvas(
            track = pts,
            colorMetric = GpsColorMetric.SPEED,
            activeTrackIndex = 12,
            speedUnit = SpeedUnit.KMH,
            modifier = Modifier
                .fillMaxWidth()
                .height(180.dp),
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun GForceScatterCanvasPreview() {
    val pts = List(40) { i ->
        GForceScatterPoint(i, sin(i * 0.3f) * 0.45f, cos(i * 0.23f) * 0.35f)
    }
    Pixel7CockpitTheme {
        GForceScatterCanvas(
            points = pts,
            activePoint = pts[15],
            modifier = Modifier.size(160.dp),
        )
    }
}
