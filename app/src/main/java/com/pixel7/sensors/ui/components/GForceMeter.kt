package com.pixel7.sensors.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.pixel7.sensors.domain.model.GForcePoint
import com.pixel7.sensors.ui.theme.CockpitColors
import com.pixel7.sensors.ui.theme.Pixel7CockpitTheme

private val G_RING_FRACS = floatArrayOf(0.333f, 0.667f, 1.0f)

/**
 * 2D horizontal G-Force Friction Circle (0.5g, 1.0g, 1.5g concentric rings)
 * with fading historical trail and live G-vector indicator.
 */
@Composable
fun GForceMeter(
    currentXG: Float,
    currentYG: Float,
    trail: List<GForcePoint>,
    maxScaleG: Float = 1.5f,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val radius = size.minDimension * 0.45f
        val ringStroke = Stroke(width = 1.dp.toPx())

        // Concentric 0.5g, 1.0g, 1.5g rings
        for (idx in G_RING_FRACS.indices) {
            drawCircle(
                color = if (idx == 1) CockpitColors.CardBorder else CockpitColors.TrackMuted,
                radius = radius * G_RING_FRACS[idx],
                center = Offset(cx, cy),
                style = ringStroke,
            )
        }
        drawLine(CockpitColors.TrackMuted, Offset(cx - radius, cy), Offset(cx + radius, cy), 1.dp.toPx())
        drawLine(CockpitColors.TrackMuted, Offset(cx, cy - radius), Offset(cx, cy + radius), 1.dp.toPx())

        // Fading peak-hold trail
        if (trail.isNotEmpty()) {
            val count = trail.size.toFloat()
            trail.forEachIndexed { idx, pt ->
                val px = cx + (pt.xG.coerceIn(-maxScaleG, maxScaleG) / maxScaleG) * radius
                val py = cy - (pt.yG.coerceIn(-maxScaleG, maxScaleG) / maxScaleG) * radius
                val alpha = ((idx + 1) / count) * 0.5f
                drawCircle(
                    color = CockpitColors.Amber.copy(alpha = alpha),
                    radius = 2.5.dp.toPx(),
                    center = Offset(px, py),
                )
            }
        }

        // Live G-force vector & ball
        val liveX = cx + (currentXG.coerceIn(-maxScaleG, maxScaleG) / maxScaleG) * radius
        val liveY = cy - (currentYG.coerceIn(-maxScaleG, maxScaleG) / maxScaleG) * radius
        drawLine(
            color = CockpitColors.Amber,
            start = Offset(cx, cy),
            end = Offset(liveX, liveY),
            strokeWidth = 1.6.dp.toPx(),
        )
        drawCircle(
            color = CockpitColors.AxisX,
            radius = 5.5.dp.toPx(),
            center = Offset(liveX, liveY),
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun GForceMeterPreview() {
    Pixel7CockpitTheme {
        GForceMeter(
            currentXG = 0.35f,
            currentYG = 0.52f,
            trail = listOf(
                GForcePoint(0.1f, 0.2f),
                GForcePoint(0.2f, 0.35f),
                GForcePoint(0.3f, 0.45f),
            ),
            modifier = Modifier.size(150.dp),
        )
    }
}
