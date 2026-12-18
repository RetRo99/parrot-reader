package com.retro99.base.ui.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

/** Sets `--parrot-focus-ring`, the colour of the bridge's focus outline, again on every mode switch. */
@Composable
internal actual fun ShareFocusRingColor(accent: Color) {
    LaunchedEffect(accent) { setFocusRingColor("#" + (accent.toArgb() and 0xFFFFFF).toString(16).padStart(6, '0')) }
}

private fun setFocusRingColor(color: String): Unit =
    js("document.documentElement.style.setProperty('--parrot-focus-ring', color)")
