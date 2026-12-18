package com.retro99.reader.ui.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import com.retro99.base.ui.compose.StatusBarWishes

/**
 * Composable effect that hides the system bars (status bar, navigation bar)
 * when the composable is in the composition, and restores them when disposed.
 *
 * This is used in the reader screen to provide an immersive reading experience.
 */
@Composable
expect fun HideSystemBars()

/**
 * While in the composition, the status bar's icons are dark ([dark]) or light, for a bar whose colour is not the app's
 * (the page-coloured top bar, QA-BUG-2455). The wish goes to [StatusBarWishes], the one owner of the style: the app's
 * window effect uses it while it is set and its theme after, so it cannot be overwritten, and it is a no-op where there
 * is no status bar to tint.
 */
@Composable
fun StatusBarIcons(dark: Boolean) {
    val owner = remember { Any() }
    DisposableEffect(dark) {
        StatusBarWishes.set(owner, dark)
        onDispose {}
    }
    DisposableEffect(owner) { onDispose { StatusBarWishes.clear(owner) } }
}

/**
 * Composable effect that keeps the device display awake while [enabled].
 */
@Composable
expect fun KeepScreenOn(enabled: Boolean)

