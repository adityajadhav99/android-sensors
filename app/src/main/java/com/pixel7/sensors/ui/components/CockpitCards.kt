package com.pixel7.sensors.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.pixel7.sensors.ui.theme.CockpitColors
import com.pixel7.sensors.ui.theme.CockpitTextStyles

@Composable
fun CockpitCard(
    modifier: Modifier = Modifier,
    borderColor: Color = CockpitColors.CardBorder,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = CockpitColors.CardSurface,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

@Composable
fun StatusPill(
    text: String,
    accentColor: Color,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(accentColor.copy(alpha = 0.14f))
            .border(1.dp, accentColor.copy(alpha = 0.45f), shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = CockpitTextStyles.TabularSmall.copy(color = accentColor),
        )
    }
}

@Composable
fun ToggleChipGroup(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    activeColor: Color = CockpitColors.Amber,
) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(CockpitColors.SurfaceDark)
            .border(1.dp, CockpitColors.CardBorder, shape),
    ) {
        options.forEachIndexed { idx, label ->
            val selected = idx == selectedIndex
            Box(
                modifier = Modifier
                    .background(if (selected) activeColor else Color.Transparent)
                    .clickable { onSelect(idx) }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = CockpitTextStyles.TabularSmall.copy(
                        color = if (selected) CockpitColors.OledBlack else CockpitColors.TextSecondary,
                    ),
                )
            }
        }
    }
}

@Composable
fun AxisMetricTile(
    label: String,
    value: String,
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(CockpitColors.SurfaceDark)
            .border(1.dp, CockpitColors.CardBorder, RoundedCornerShape(10.dp))
            .padding(vertical = 8.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = label,
            style = CockpitTextStyles.TabularSmall.copy(color = accentColor),
        )
        Text(
            text = value,
            style = CockpitTextStyles.TabularMedium,
        )
    }
}

@Composable
fun Pixel7AxisLegend(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(CockpitColors.SurfaceDark)
            .border(1.dp, CockpitColors.CardBorder, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("+X Right (Btns)", style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.AxisX))
        Text("+Y Top (Cam)", style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.AxisY))
        Text("+Z Out Glass", style = CockpitTextStyles.TabularSmall.copy(color = CockpitColors.AxisZ))
    }
}
