package com.retro99.onboarding.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The shell's main button and its links; each step draws it right under its own [StepZones] controls. */
internal val LocalStepFooter = compositionLocalOf<@Composable () -> Unit> { {} }

/** True from 840dp: the choices and the main button move beside the preview (design: onboarding-theme-sizes). */
internal val LocalStepWide = compositionLocalOf { false }

/** Where each zone of a phone step sits, in dp from the top of the step area (pure, so a test can pin the thumb-zone rule). */
internal data class ZoneHeights(val preview: Int, val total: Int)

/**
 * The preview's height: what is left of [available] once [top] and the controls ([gapAbove] included) have taken theirs,
 * never less than [previewMin]. The middle gives way first; the choices never shrink (one-handed rule).
 */
internal fun zoneHeights(available: Int, top: Int, gapAbove: Int, controls: Int, previewMin: Int): ZoneHeights {
    val fixed = top + gapAbove + controls
    val preview = maxOf(previewMin, available - fixed)
    return ZoneHeights(preview, fixed + preview)
}

/**
 * One setup step in the three zones of the one-handed rule: read-only [top] (title and one line), the [preview] of the
 * choice in the middle (it takes the space that is left) and the [controls] that answer the step right above the main
 * button. Wide: the preview on the left, title, controls and button in one column on the right.
 */
@Composable
internal fun StepZones(
    top: @Composable () -> Unit,
    preview: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    previewMin: Dp = 96.dp,
    /** False: the preview is only as tall as its content and the controls follow it (a short card must not leave a gap above them). */
    previewFills: Boolean = true,
    controls: @Composable () -> Unit = {},
) {
    val footer = LocalStepFooter.current
    if (LocalStepWide.current) {
        Row(modifier.fillMaxSize().padding(24.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Box(Modifier.weight(1f).fillMaxHeight()) { preview() }
            Column(Modifier.width(400.dp).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                top()
                controls()
                footer()
            }
        }
    } else {
        Column(modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val available = maxHeight
                // Scrolls only when even the smallest preview does not fit (huge text); the main button stays put either way.
                Box(Modifier.fillMaxSize().testTag("step-scroll").verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
                    PhoneZones(Modifier.widthIn(max = 600.dp).fillMaxWidth().heightIn(min = available), previewMin = previewMin, previewFills = previewFills, top, preview, controls)
                }
            }
            footer()
        }
    }
}

@Composable
private fun PhoneZones(
    modifier: Modifier,
    previewMin: Dp,
    previewFills: Boolean,
    top: @Composable () -> Unit,
    preview: @Composable () -> Unit,
    controls: @Composable () -> Unit,
) {
    // A short phone (QA-BUG-2870 at large text, QA-BUG-2923 at font 1.0) gives the choices and the sample every dp it can: tighter gaps between the zones.
    val gapDp = if (isShortScreen()) 8.dp else 12.dp
    Layout(
        content = {
            Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { top() }
            Box(Modifier.padding(horizontal = 20.dp)) { preview() }
            Box(Modifier.padding(horizontal = 20.dp)) { controls() }
        },
        modifier = modifier,
    ) { measurables, c ->
        val loose = Constraints(maxWidth = c.maxWidth)
        val top = measurables[0].measure(loose)
        val controls = measurables[2].measure(loose)
        val gap = gapDp.roundToPx()
        val gaps = gap + if (controls.height > 0) gap else 0
        val natural = if (previewFills) null else measurables[1].measure(Constraints(maxWidth = c.maxWidth))
        val h = if (natural == null) zoneHeights(c.minHeight, top.height, gaps, controls.height, previewMin.roundToPx())
        else ZoneHeights(natural.height, maxOf(c.minHeight, top.height + gaps + natural.height + controls.height))
        val preview = natural ?: measurables[1].measure(Constraints.fixed(c.maxWidth, h.preview))
        layout(c.maxWidth, h.total) {
            top.place(0, 0)
            preview.place(0, top.height + gap)
            val previewEnd = top.height + gap + h.preview
            controls.place(0, previewEnd + gap)
        }
    }
}

/** Phones shorter than 780dp (the 5.8-inch class): steps drop what they can spare so the choices keep their size. */
@Composable
internal fun isShortScreen(): Boolean = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } < 780.dp
