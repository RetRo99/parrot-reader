package com.retro99.saved.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.max

/**
 * [start] and [end] side by side while [start]'s longest word still fits beside [end]; otherwise
 * [end] drops under it, at the right edge. Narrow screens with large text (German at 1.3x on
 * 320 dp, QA-BUG-0441) then wrap at spaces instead of breaking a word.
 */
@Composable
internal fun WholeWordRow(modifier: Modifier = Modifier, start: @Composable () -> Unit, end: @Composable () -> Unit) {
    Layout(
        content = {
            Box(Modifier.layoutId("start")) { start() }
            Box(Modifier.layoutId("end")) { end() }
        },
        modifier = modifier,
    ) { measurables, constraints ->
        val s = measurables.first { it.layoutId == "start" }
        val e = measurables.first { it.layoutId == "end" }
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val ep = e.measure(loose)
        val width = constraints.maxWidth
        val gap = if (ep.width == 0) 0 else 12.dp.roundToPx()
        val below = 8.dp.roundToPx() // no spacing token exists in Ember; 8 dp is the row gap used around it
        val sideBySide = ep.width == 0 || s.minIntrinsicWidth(Int.MAX_VALUE) + gap + ep.width <= width
        val sp = s.measure(loose.copy(maxWidth = if (sideBySide) max(0, width - ep.width - gap) else width))
        val content = if (sideBySide) max(sp.height, ep.height) else sp.height + below + ep.height
        val height = content.coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(width, height) {
            if (sideBySide) {
                sp.placeRelative(0, Alignment.CenterVertically.align(sp.height, height))
                ep.placeRelative(width - ep.width, Alignment.CenterVertically.align(ep.height, height))
            } else {
                sp.placeRelative(0, 0)
                ep.placeRelative(width - ep.width, sp.height + below)
            }
        }
    }
}

/** Two buttons side by side at equal width while each one's longest word fits in its half; otherwise stacked full width. */
@Composable
internal fun EqualButtonsRow(modifier: Modifier = Modifier, first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit) {
    Layout(content = { first(Modifier.fillMaxWidth()); second(Modifier.fillMaxWidth()) }, modifier = modifier) { items, constraints ->
        val gap = 12.dp.roundToPx()
        val width = constraints.maxWidth
        val half = (width - gap) / 2
        val fits = items.all { it.minIntrinsicWidth(Int.MAX_VALUE) <= half }
        if (fits) {
            val tall = items.maxOf { it.minIntrinsicHeight(half) }
            val placed = items.map { it.measure(Constraints.fixed(half, tall)) }
            val height = placed.maxOf { it.height }
            layout(width, height) {
                placed[0].placeRelative(0, 0)
                placed[1].placeRelative(half + gap, 0)
            }
        } else {
            val placed = items.map { it.measure(Constraints(minWidth = width, maxWidth = width)) }
            layout(width, placed.sumOf { it.height } + gap) {
                placed[0].placeRelative(0, 0)
                placed[1].placeRelative(0, placed[0].height + gap)
            }
        }
    }
}
