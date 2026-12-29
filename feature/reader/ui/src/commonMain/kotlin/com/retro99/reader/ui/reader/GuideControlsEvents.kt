package com.retro99.reader.ui.reader

/**
 * What the first-time guide hears when the reader's controls are up. Controls already up when the reader opens (always-on
 * bars, a screen reader) are "controls" only: the person did not use the middle tap zone, so the tap-zones hint stays (QA-BUG-2671).
 */
internal fun guideControlsEvents(previous: Boolean?, now: Boolean, persistent: Boolean = false): List<String> = when {
    !now || previous == true -> emptyList()
    previous == null || persistent -> listOf("controls")
    else -> listOf("controls:toggled", "controls")
}
