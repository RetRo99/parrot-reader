package com.retro99.saved.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Equal-width items (give each `Modifier.weight(1f)`) on as few lines as keep every label whole:
 * when the widest label would be cut at an equal share, fewer items go on each line.
 * [chrome] is an item's width besides its label (padding, icon, gaps).
 */
@Composable
internal fun EqualWidthFlowRow(
    labels: List<String>,
    labelStyle: TextStyle,
    chrome: Dp,
    modifier: Modifier = Modifier,
    spacing: Dp = 8.dp,
    content: @Composable FlowRowScope.() -> Unit,
) {
    val measurer = rememberTextMeasurer()
    val style = LocalTextStyle.current.merge(labelStyle)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val perRow = with(LocalDensity.current) {
            val widest = labels.maxOfOrNull { measurer.measure(AnnotatedString(it), style, maxLines = 1).size.width } ?: 0
            equalItemsPerRow(labels.size, widest + chrome.toPx(), spacing.toPx(), maxWidth.toPx())
        }
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing),
            verticalArrangement = Arrangement.spacedBy(spacing),
            maxItemsInEachRow = perRow,
            content = content,
        )
    }
}

/** How many items [widestItem] wide, [spacing] apart, fit on a line [maxWidth] wide: 1 to [count]. */
internal fun equalItemsPerRow(count: Int, widestItem: Float, spacing: Float, maxWidth: Float): Int {
    val fits = ((maxWidth + spacing) / (widestItem + spacing)).toInt().coerceIn(1, maxOf(count, 1))
    // Rows as even as the line count allows: four items that fit three at a time go two and two, not three and one.
    val rows = (count + fits - 1) / fits
    return if (count <= 0) fits else (count + rows - 1) / rows
}
