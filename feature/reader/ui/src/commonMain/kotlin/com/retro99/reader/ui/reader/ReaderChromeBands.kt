package com.retro99.reader.ui.reader

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Windows shorter than this (a phone sideways) get the reader's one-band chrome (QA-BUG-2292, 2379). */
internal val BAND_CHROME_BELOW = 480.dp

internal fun bandChrome(height: Dp): Boolean = height < BAND_CHROME_BELOW

/** The heights the reader's controls take at the top and the bottom while shown, without system insets. */
internal data class ChromeBands(val top: Dp, val bottom: Dp) {
    val total: Dp get() = top + bottom
}

/** Sideways: a 48dp top bar and one 72dp band. Upright: the stacked toolbar and panel as they were. */
internal fun chromeBands(height: Dp): ChromeBands =
    if (bandChrome(height)) ChromeBands(top = 48.dp, bottom = 72.dp) else ChromeBands(top = 65.dp, bottom = 280.dp)

internal enum class ChromeTapTarget { PAGE, TOP_BAR, BOTTOM_BAND }

/** What a tap [y] down a window [height] high lands on while the controls are shown. */
internal fun chromeTapTarget(y: Dp, height: Dp): ChromeTapTarget {
    val bands = chromeBands(height)
    return when {
        y < bands.top -> ChromeTapTarget.TOP_BAR
        y > height - bands.bottom -> ChromeTapTarget.BOTTOM_BAND
        else -> ChromeTapTarget.PAGE
    }
}
