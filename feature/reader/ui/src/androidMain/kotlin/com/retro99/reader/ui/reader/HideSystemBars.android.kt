package com.retro99.reader.ui.reader

import android.app.Activity
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Android implementation of HideSystemBars.
 * Uses WindowInsetsController to hide the status bar and navigation bar,
 * providing an immersive fullscreen experience for the reader.
 */
@Composable
actual fun HideSystemBars() {
    val view = LocalView.current

    DisposableEffect(Unit) {
        val window = (view.context as? Activity)?.window ?: return@DisposableEffect onDispose {}
        val insetsController = WindowCompat.getInsetsController(window, view)

        // Store original system UI visibility state
        val originalSystemBarsBehavior = insetsController.systemBarsBehavior

        // Hide system bars
        insetsController.apply {
            hide(WindowInsetsCompat.Type.statusBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        onDispose {
            // Restore system bars
            insetsController.apply {
                show(WindowInsetsCompat.Type.statusBars())
                systemBarsBehavior = originalSystemBarsBehavior
            }
        }
    }
}

// One counter per window, so the reader and the export can overlap in either order.
private val keepScreenOnCounters = java.util.WeakHashMap<android.view.Window, KeepScreenOnCounter>()

@Composable
actual fun KeepScreenOn(enabled: Boolean) {
    val view = LocalView.current

    DisposableEffect(enabled) {
        val window = (view.context as? Activity)?.window
        if (!enabled || window == null) return@DisposableEffect onDispose {}
        val counter = keepScreenOnCounters.getOrPut(window) {
            val ref = java.lang.ref.WeakReference(window) // a strong ref would pin the key
            KeepScreenOnCounter(
                alreadyOn = {
                    ref.get()?.attributes?.flags?.and(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0
                },
            ) { on ->
                val w = ref.get() ?: return@KeepScreenOnCounter
                if (on) w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        val release = counter.acquire()
        onDispose { release() }
    }
}
