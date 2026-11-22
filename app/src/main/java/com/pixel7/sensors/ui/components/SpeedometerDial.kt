package com.pixel7.sensors.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.pixel7.sensors.domain.model.SpeedUnit
import com.pixel7.sensors.ui.theme.CockpitColors
import com.pixel7.sensors.ui.theme.CockpitTextStyles
import com.pixel7.sensors.ui.theme.Pixel7CockpitTheme
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 270-degree radial GNSS speedometer with tabular readout and stationary/accuracy indicator.
 */
@Composable
fun SpeedometerDial(
    displaySpeed: Float,
    unit: SpeedUnit,
    maxScale: Float,
    accuracyLabel: String,
    modifier: Modifier = Modifier,
) {
    val fraction = (displaySpeed / maxScale.coerceAtLeast(1f)).coerceIn(0f, 1f)

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = 12.dp.toPx()
            val pad = strokePx + 6.dp.toPx()
            val arcSize = size.minDimension - pad * 2f
            val topLeft = Offset((size.width - arcSize) / 2f, (size.height - arcSize) / 2f)
            val startAngle = 135f
            val totalSweep = 270f

            // Background track
            drawArc(
                color = CockpitColors.TrackMuted,
                startAngle = startAngle,
                sweepAngle = totalSweep,
                useCenter = false,
                topLeft = topLeft,
                size = Size(arcSize, arcSize),
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )

            // Active speed arc
            val activeColor = when {
                fraction > 0.85f -> CockpitColors.SignalRed
                fraction > 0.65f -> CockpitColors.WarningOrange
                else -> CockpitColors.Amber
            }
            if (fraction > 0.002f) {
                drawArc(
                    color = activeColor,
                    startAngle = startAngle,
                    sweepAngle = totalSweep * fraction,
                    useCenter = false,
                    topLeft = topLeft,
                    size = Size(arcSize, arcSize),
                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )
            }

            // Radial scale ticks
            val cx = size.width / 2f
            val cy = size.height / 2f
            val innerR = arcSize / 2f - strokePx * 0.9f
            val outerR = arcSize / 2f - strokePx * 0.45f
            for (i in 0..10) {
                val deg = startAngle + (totalSweep * i / 10f)
                val rad = deg * PI / 180.0
                drawLine(
                    color = if (i % 2 == 0) CockpitColors.TextSecondary else CockpitColors.CardBorder,
                    start = Offset(cx + cos(rad).toFloat() * innerR, cy + sin(rad).toFloat() * innerR),
                    end = Offset(cx + cos(rad).toFloat() * outerR, cy + sin(rad).toFloat() * outerR),
                    strokeWidth = if (i % 2 == 0) 2.dp.toPx() else 1.dp.toPx(),
                )
            }
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = String.format(Locale.US, "%.1f", displaySpeed),
                style = CockpitTextStyles.TabularHero,
            )
            Text(
                text = unit.label,
                style = CockpitTextStyles.TabularMedium.copy(color = CockpitColors.Amber),
            )
            Text(
                text = accuracyLabel,
                style = CockpitTextStyles.TabularSmall,
            )
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun SpeedometerDialPreview() {
    Pixel7CockpitTheme {
        SpeedometerDial(
            displaySpeed = 48.6f,
            unit = SpeedUnit.KMH,
            maxScale = 120f,
            accuracyLabel = "±0.2 m/s · 3D FIX",
            modifier = Modifier.size(220.dp),
        )
    }
}
