package com.retro99.parrot

import androidx.compose.ui.uikit.OnFocusBehavior
import androidx.compose.ui.window.ComposeUIViewController
import com.retro99.parrot.di.initKoin
import com.retro99.reader.ui.reader.supertonicDebugPreview
import org.koin.mp.KoinPlatform

fun MainViewController() = ComposeUIViewController(
    configure = {
        ensureKoin()
        // Screens make room for the keyboard themselves (imePadding), as on Android. Compose's
        // own lift-above-keyboard fought that and froze the app in a measure loop as soon as
        // a text field below the keyboard got focus (Connect a server, 2026-10-16).
        onFocusBehavior = OnFocusBehavior.DoNothing
    },
) {
    // Debug builds only: `-ParrotSupertonicPreview terms|pack` for screenshots (R10), `-ParrotAudiobookMiniSelfTest <dir>`.
    val preview = supertonicDebugPreview() ?: audiobookMiniPlayerSelfTest()
    if (preview != null) preview() else App(overlay = { IncomingBookBridge.Overlay() })
}

/**
 * Starts Koin once. A background launch (the `tts-prepare` BG task) has no window, so the
 * app's graph is started from Swift there, and the window that may come later reuses it.
 */
fun ensureKoin() {
    if (KoinPlatform.getKoinOrNull() == null) initKoin()
}
