package com.retro99.reader.ui.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect

// A browser tab has no status bar to hide, which is all Android hides. The Fullscreen API is left
// alone: the browser allows it only from a press, and this is asked from a setting.
@Composable
actual fun HideSystemBars() {}

private fun jsKeepAwake(by: Int) {
    js("globalThis.parrotShell.keepAwake(by)")
}

// A Screen Wake Lock, held by the page while anything asks for it (shell.js).
@Composable
actual fun KeepScreenOn(enabled: Boolean) {
    DisposableEffect(enabled) {
        if (enabled) jsKeepAwake(1)
        onDispose { if (enabled) jsKeepAwake(-1) }
    }
}
