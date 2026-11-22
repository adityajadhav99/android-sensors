package com.pixel7.sensors.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixel7.sensors.domain.model.MagneticQuality
import com.pixel7.sensors.ui.theme.CockpitColors
import com.pixel7.sensors.ui.theme.Pixel7CockpitTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private data class MeasuredCompassLabel(
    val cosAngle: Float,
    val sinAngle: Float,
    val layout: TextLayoutResult,
)

private val TICK_COS = FloatArray(72) { i -> cos(((i * 5) - 90) * PI / 180.0).toFloat() }
private val TICK_SIN = FloatArray(72) { i -> sin(((i * 5) - 90) * PI / 180.0).toFloat() }
private val TICK_MUTED_COLOR = Color(0xFF3A4452)

/**
 * 90 Hz zero-allocation heading-up aviation/marine compass rose for Google Pixel 7 OLED.
 * Pre-measures all cardinal TextLayoutResults and trigonometric tick vectors once outside Canvas.
 */
@Composable
fun CompassRose(
    headingDeg: Float,
    quality: MagneticQuality,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val textMeasurer = rememberTextMeasurer()
    val northPath = remember { Path() }
    val southPath = remember { Path() }
    val lubberPath = remember { Path() }

    val measuredLabels = remember(compact, textMeasurer) {
        val cardinalStyle = TextStyle(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = if (compact) 12.sp else 16.sp,
            color = CockpitColors.TextPrimary,
        )
        val northStyle = cardinalStyle.copy(color = CockpitColors.SignalRed)
        val interStyle = TextStyle(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            fontSize = 11.sp,
            color = CockpitColors.TextSecondary,
        )
        val specs = if (compact) {
            listOf(0 to "N", 90 to "E", 180 to "S", 270 to "W")
        } else {
            listOf(
                0 to "N", 45 to "NE", 90 to "E", 135 to "SE",
                180 to "S", 225 to "SW", 270 to "W", 315 to "NW",
            )
        }
        specs.map { (deg, text) ->
            val rad = (deg - 90) * PI / 180.0
            val style = when {
                text == "N" -> northStyle
                text.length == 1 -> cardinalStyle
                else -> interStyle
            }
            MeasuredCompassLabel(
                cosAngle = cos(rad).toFloat(),
                sinAngle = sin(rad).toFloat(),
                layout = textMeasurer.measure(text, style),
            )
        }
    }

    val ringColor = when (quality) {
        MagneticQuality.HIGH -> CockpitColors.SuccessGreen
        MagneticQuality.MEDIUM -> CockpitColors.Amber
        MagneticQuality.LOW, MagneticQuality.UNRELIABLE -> CockpitColors.WarningOrange
        MagneticQuality.INTERFERENCE -> CockpitColors.SignalRed
    }

    Canvas(modifier = modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val radius = size.minDimension * 0.43f

        // Outer calibration quality ring
        drawCircle(
            color = ringColor,
            radius = radius + if (compact) 4.dp.toPx() else 6.dp.toPx(),
            center = Offset(cx, cy),
            style = Stroke(width = if (compact) 2.dp.toPx() else 3.dp.toPx()),
        )

        // Inner dark dial face
        drawCircle(
            color = CockpitColors.SurfaceDark,
            radius = radius,
            center = Offset(cx, cy),
        )
        drawCircle(
            color = CockpitColors.CardBorder,
            radius = radius,
            center = Offset(cx, cy),
            style = Stroke(width = 1.dp.toPx()),
        )

        // Rotating degree bezel (CCW by headingDeg)
        rotate(degrees = -headingDeg, pivot = Offset(cx, cy)) {
            val stepIdx = if (compact) 3 else 1 // 15 deg vs 5 deg
            val cardinalTick = if (compact) 9.dp.toPx() else 14.dp.toPx()
            val majorTick = if (compact) 6.dp.toPx() else 10.dp.toPx()
            val minorTick = 5.dp.toPx()
            val outerR = radius - 1.dp.toPx()
            val cardStroke = 2.dp.toPx()
            val thinStroke = 1.dp.toPx()

            var i = 0
            while (i < 72) {
                val deg = i * 5
                val cosA = TICK_COS[i]
                val sinA = TICK_SIN[i]
                val isCardinal = deg % 90 == 0
                val isMajor = deg % 30 == 0
                val tickLen = when {
                    isCardinal -> cardinalTick
                    isMajor -> majorTick
                    else -> minorTick
                }
                val innerR = radius - tickLen
                drawLine(
                    color = when {
                        deg == 0 -> CockpitColors.SignalRed
                        isMajor -> CockpitColors.TextPrimary
                        else -> TICK_MUTED_COLOR
                    },
                    start = Offset(cx + cosA * innerR, cy + sinA * innerR),
                    end = Offset(cx + cosA * outerR, cy + sinA * outerR),
                    strokeWidth = if (isCardinal) cardStroke else thinStroke,
                )
                i += stepIdx
            }

            // Pre-measured cardinal & intercardinal labels (zero text measurement per frame)
            val labelRadius = radius - if (compact) 20.dp.toPx() else 30.dp.toPx()
            for (idx in measuredLabels.indices) {
                val item = measuredLabels[idx]
                val lx = cx + item.cosAngle * labelRadius
                val ly = cy + item.sinAngle * labelRadius
                drawText(
                    textLayoutResult = item.layout,
                    topLeft = Offset(lx - item.layout.size.width / 2f, ly - item.layout.size.height / 2f),
                )
            }

            // Center magnetic needle pointing North (0 deg on bezel)
            val needleLen = radius * 0.45f
            val needleHalfW = if (compact) 4.dp.toPx() else 6.5.dp.toPx()
            northPath.reset()
            northPath.moveTo(cx, cy - needleLen)
            northPath.lineTo(cx + needleHalfW, cy)
            northPath.lineTo(cx - needleHalfW, cy)
            northPath.close()
            drawPath(northPath, color = CockpitColors.SignalRed)

            southPath.reset()
            southPath.moveTo(cx, cy + needleLen)
            southPath.lineTo(cx + needleHalfW, cy)
            southPath.lineTo(cx - needleHalfW, cy)
            southPath.close()
            drawPath(southPath, color = TICK_MUTED_COLOR)
        }

        // Fixed top lubber triangle (heading index)
        val lubberH = if (compact) 6.dp.toPx() else 9.dp.toPx()
        val lubberW = if (compact) 5.dp.toPx() else 7.dp.toPx()
        val topY = cy - radius - if (compact) 2.dp.toPx() else 3.dp.toPx()
        lubberPath.reset()
        lubberPath.moveTo(cx, topY + lubberH)
        lubberPath.lineTo(cx - lubberW, topY - 2.dp.toPx())
        lubberPath.lineTo(cx + lubberW, topY - 2.dp.toPx())
        lubberPath.close()
        drawPath(lubberPath, color = CockpitColors.Amber)

        // Center pivot
        drawCircle(
            color = CockpitColors.Amber,
            radius = if (compact) 3.dp.toPx() else 4.5.dp.toPx(),
            center = Offset(cx, cy),
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun CompassRosePreview() {
    Pixel7CockpitTheme {
        CompassRose(
            headingDeg = 45f,
            quality = MagneticQuality.HIGH,
            modifier = Modifier.size(240.dp),
        )
    }
}
