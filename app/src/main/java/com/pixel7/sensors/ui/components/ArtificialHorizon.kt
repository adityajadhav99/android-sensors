package com.pixel7.sensors.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.pixel7.sensors.ui.theme.CockpitColors
import com.pixel7.sensors.ui.theme.Pixel7CockpitTheme

/**
 * Aviation Artificial Horizon / Inclinometer aligned to Pixel 7 AOSP sign conventions:
 *   - [elevationDeg] = -rawPitchDeg (tilting Pixel 7 top edge UP => elevation > 0 => horizon drops DOWN showing sky)
 *   - [rollDeg] = rawRollDeg (tilting right/button edge DOWN => roll > 0 => horizon rotates CCW by -rollDeg)
 */
@Composable
fun ArtificialHorizon(
    elevationDeg: Float,
    rollDeg: Float,
    modifier: Modifier = Modifier,
) {
    val clipCircle = remember { Path() }

    Canvas(modifier = modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val radius = size.minDimension * 0.46f
        val pxPerDeg = radius / 45f
        val clampedElev = elevationDeg.coerceIn(-60f, 60f)

        clipCircle.reset()
        clipCircle.addOval(
            Rect(
                left = cx - radius,
                top = cy - radius,
                right = cx + radius,
                bottom = cy + radius,
            ),
        )

        clipPath(clipCircle) {
            rotate(degrees = -rollDeg, pivot = Offset(cx, cy)) {
                translate(left = 0f, top = clampedElev * pxPerDeg) {
                    val span = size.maxDimension * 2.5f
                    // Sky upper half
                    drawRect(
                        color = CockpitColors.SkyBlue,
                        topLeft = Offset(cx - span, cy - span),
                        size = Size(span * 2f, span),
                    )
                    // Ground lower half
                    drawRect(
                        color = CockpitColors.GroundBrown,
                        topLeft = Offset(cx - span, cy),
                        size = Size(span * 2f, span),
                    )
                    // Crisp artificial horizon line
                    drawLine(
                        color = Color.White,
                        start = Offset(cx - span, cy),
                        end = Offset(cx + span, cy),
                        strokeWidth = 2.dp.toPx(),
                    )
                    // Pitch ladder ticks (+/-10, +/-20, +/-30 deg)
                    for (deg in -30..30 step 10) {
                        if (deg == 0) continue
                        val y = cy - deg * pxPerDeg
                        val halfW = if (deg % 20 == 0) radius * 0.34f else radius * 0.20f
                        drawLine(
                            color = Color.White.copy(alpha = 0.72f),
                            start = Offset(cx - halfW, y),
                            end = Offset(cx + halfW, y),
                            strokeWidth = 1.2.dp.toPx(),
                        )
                    }
                }
            }
        }

        // Fixed center aircraft reticle
        val wingOuter = radius * 0.44f
        val wingInner = radius * 0.14f
        val drop = radius * 0.10f
        val stroke = 2.2.dp.toPx()
        drawLine(CockpitColors.Amber, Offset(cx - wingOuter, cy), Offset(cx - wingInner, cy), stroke)
        drawLine(CockpitColors.Amber, Offset(cx - wingInner, cy), Offset(cx - wingInner, cy + drop), stroke)
        drawLine(CockpitColors.Amber, Offset(cx + wingOuter, cy), Offset(cx + wingInner, cy), stroke)
        drawLine(CockpitColors.Amber, Offset(cx + wingInner, cy), Offset(cx + wingInner, cy + drop), stroke)
        drawCircle(CockpitColors.Amber, radius = 2.5.dp.toPx(), center = Offset(cx, cy))

        // Outer bezel ring
        drawCircle(
            color = CockpitColors.CardBorder,
            radius = radius,
            center = Offset(cx, cy),
            style = Stroke(width = 2.dp.toPx()),
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun ArtificialHorizonPreview() {
    Pixel7CockpitTheme {
        ArtificialHorizon(
            elevationDeg = 12f,
            rollDeg = 8f,
            modifier = Modifier.size(160.dp),
        )
    }
}
