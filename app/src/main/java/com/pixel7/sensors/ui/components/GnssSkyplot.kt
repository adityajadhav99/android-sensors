package com.pixel7.sensors.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixel7.sensors.domain.model.FrequencyBand
import com.pixel7.sensors.domain.model.GnssConstellation
import com.pixel7.sensors.domain.model.SatelliteInfo
import com.pixel7.sensors.ui.theme.CockpitColors
import com.pixel7.sensors.ui.theme.Pixel7CockpitTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val ELEVATION_RING_FRACS = floatArrayOf(1.0f, 0.667f, 0.333f)

/**
 * Zero-allocation North-up polar GNSS satellite skyplot for Pixel 7 BCM47765 L1/L5 diagnostics.
 * Pre-measures N/E/S/W labels once outside Canvas for smooth rendering.
 */
@Composable
fun GnssSkyplot(
    satellites: List<SatelliteInfo>,
    modifier: Modifier = Modifier,
) {
    val textMeasurer = rememberTextMeasurer()
    val shapePath = remember { Path() }
    val dirLayouts = remember(textMeasurer) {
        val dirStyle = TextStyle(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 11.sp,
            color = CockpitColors.TextSecondary,
        )
        arrayOf(
            textMeasurer.measure("N", dirStyle),
            textMeasurer.measure("S", dirStyle),
            textMeasurer.measure("E", dirStyle),
            textMeasurer.measure("W", dirStyle),
        )
    }

    Canvas(modifier = modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val radius = size.minDimension * 0.41f
        val ringStroke = Stroke(width = 1.dp.toPx())

        for (i in ELEVATION_RING_FRACS.indices) {
            drawCircle(
                color = CockpitColors.CardBorder,
                radius = radius * ELEVATION_RING_FRACS[i],
                center = Offset(cx, cy),
                style = ringStroke,
            )
        }
        drawLine(CockpitColors.TrackMuted, Offset(cx - radius, cy), Offset(cx + radius, cy), 1.dp.toPx())
        drawLine(CockpitColors.TrackMuted, Offset(cx, cy - radius), Offset(cx, cy + radius), 1.dp.toPx())

        val labelOffset = radius + 11.dp.toPx()
        val nLayout = dirLayouts[0]
        val sLayout = dirLayouts[1]
        val eLayout = dirLayouts[2]
        val wLayout = dirLayouts[3]
        drawText(nLayout, topLeft = Offset(cx - nLayout.size.width / 2f, cy - labelOffset - nLayout.size.height / 2f))
        drawText(sLayout, topLeft = Offset(cx - sLayout.size.width / 2f, cy + labelOffset - sLayout.size.height / 2f))
        drawText(eLayout, topLeft = Offset(cx + labelOffset - eLayout.size.width / 2f, cy - eLayout.size.height / 2f))
        drawText(wLayout, topLeft = Offset(cx - labelOffset - wLayout.size.width / 2f, cy - wLayout.size.height / 2f))

        val r = 4.5.dp.toPx()
        val l5HaloR = 8.dp.toPx()
        val l5Stroke = Stroke(width = 1.2.dp.toPx())
        val satStroke = Stroke(width = 1.6.dp.toPx())
        val l5Color = CockpitColors.AxisZ.copy(alpha = 0.6f)

        for (idx in satellites.indices) {
            val sat = satellites[idx]
            val rad = (sat.azimuthDeg - 90f) * PI / 180.0
            val dist = ((90f - sat.elevationDeg.coerceIn(0f, 90f)) / 90f) * radius
            val sx = cx + cos(rad).toFloat() * dist
            val sy = cy + sin(rad).toFloat() * dist
            val center = Offset(sx, sy)

            val signalColor = when {
                sat.cn0DbHz >= 38f -> CockpitColors.SuccessGreen
                sat.cn0DbHz >= 28f -> CockpitColors.Amber
                sat.cn0DbHz >= 18f -> CockpitColors.WarningOrange
                else -> CockpitColors.SignalRed
            }

            if (sat.frequencyBand == FrequencyBand.L5) {
                drawCircle(color = l5Color, radius = l5HaloR, center = center, style = l5Stroke)
            }

            when (sat.constellation) {
                GnssConstellation.GPS -> {
                    if (sat.usedInFix) drawCircle(signalColor, r, center)
                    else drawCircle(signalColor, r, center, style = satStroke)
                }

                GnssConstellation.GLONASS -> {
                    val tl = Offset(sx - r, sy - r)
                    val sz = Size(r * 2f, r * 2f)
                    if (sat.usedInFix) drawRect(signalColor, tl, sz)
                    else drawRect(signalColor, tl, sz, style = satStroke)
                }

                GnssConstellation.GALILEO -> {
                    shapePath.reset()
                    shapePath.moveTo(sx, sy - r * 1.2f)
                    shapePath.lineTo(sx + r * 1.2f, sy)
                    shapePath.lineTo(sx, sy + r * 1.2f)
                    shapePath.lineTo(sx - r * 1.2f, sy)
                    shapePath.close()
                    if (sat.usedInFix) drawPath(shapePath, signalColor)
                    else drawPath(shapePath, signalColor, style = satStroke)
                }

                else -> {
                    shapePath.reset()
                    shapePath.moveTo(sx, sy - r * 1.25f)
                    shapePath.lineTo(sx + r * 1.15f, sy + r)
                    shapePath.lineTo(sx - r * 1.15f, sy + r)
                    shapePath.close()
                    if (sat.usedInFix) drawPath(shapePath, signalColor)
                    else drawPath(shapePath, signalColor, style = satStroke)
                }
            }
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun GnssSkyplotPreview() {
    Pixel7CockpitTheme {
        GnssSkyplot(
            satellites = listOf(
                SatelliteInfo(GnssConstellation.GPS, 1, 25f, 68f, 42f, true, FrequencyBand.L5),
                SatelliteInfo(GnssConstellation.GALILEO, 12, 110f, 52f, 39f, true, FrequencyBand.L5),
                SatelliteInfo(GnssConstellation.GLONASS, 4, 210f, 36f, 31f, true, FrequencyBand.L1),
                SatelliteInfo(GnssConstellation.BEIDOU, 22, 305f, 20f, 24f, false, FrequencyBand.L1),
            ),
            modifier = Modifier.size(220.dp),
        )
    }
}
