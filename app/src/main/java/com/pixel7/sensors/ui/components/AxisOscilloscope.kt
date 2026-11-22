package com.pixel7.sensors.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.pixel7.sensors.domain.model.WaveformSnapshot
import com.pixel7.sensors.ui.theme.CockpitColors
import com.pixel7.sensors.ui.theme.Pixel7CockpitTheme
import kotlin.math.sin

/**
 * Zero-allocation 3-axis scrolling oscilloscope for Pixel 7 Accelerometer & Gyroscope streams.
 * Reuses pre-allocated Path objects across frames for smooth 60-90 Hz OLED rendering.
 */
@Composable
fun AxisOscilloscope(
    waveform: WaveformSnapshot,
    minValue: Float,
    maxValue: Float,
    modifier: Modifier = Modifier,
) {
    val pathX = remember { Path() }
    val pathY = remember { Path() }
    val pathZ = remember { Path() }

    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(CockpitColors.OledBlack),
    ) {
        val w = size.width
        val h = size.height
        val range = (maxValue - minValue).coerceAtLeast(1e-3f)

        // Horizontal reference gridlines (25%, 50%/zero, 75%)
        val zeroY = h - ((0f - minValue) / range) * h
        drawLine(
            color = CockpitColors.CardBorder,
            start = Offset(0f, zeroY.coerceIn(0f, h)),
            end = Offset(w, zeroY.coerceIn(0f, h)),
            strokeWidth = 1.dp.toPx(),
        )
        drawLine(CockpitColors.TrackMuted, Offset(0f, h * 0.25f), Offset(w, h * 0.25f), 0.75.dp.toPx())
        drawLine(CockpitColors.TrackMuted, Offset(0f, h * 0.75f), Offset(w, h * 0.75f), 0.75.dp.toPx())

        val stroke = Stroke(width = 1.6.dp.toPx())

        fun drawChannel(samples: List<Float>, path: Path, color: Color) {
            if (samples.size < 2) return
            path.reset()
            val denom = (samples.size - 1).toFloat()
            val padY = 4.dp.toPx()
            val usableH = (h - padY * 2f).coerceAtLeast(1f)
            for (i in samples.indices) {
                val x = (i / denom) * w
                val clamped = samples[i].coerceIn(minValue, maxValue)
                val y = h - padY - ((clamped - minValue) / range) * usableH
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path = path, color = color, style = stroke)
        }

        drawChannel(waveform.x, pathX, CockpitColors.AxisX)
        drawChannel(waveform.y, pathY, CockpitColors.AxisY)
        drawChannel(waveform.z, pathZ, CockpitColors.AxisZ)
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun AxisOscilloscopePreview() {
    val xs = List(60) { i -> sin(i * 0.25f) * 3f }
    val ys = List(60) { i -> sin(i * 0.18f + 1.2f) * 2f }
    val zs = List(60) { 9.81f }
    Pixel7CockpitTheme {
        AxisOscilloscope(
            waveform = WaveformSnapshot(xs, ys, zs),
            minValue = -15f,
            maxValue = 15f,
            modifier = Modifier
                .fillMaxWidth()
                .height(96.dp),
        )
    }
}
