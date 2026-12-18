package com.retro99.parrot.android.qa

import android.util.Log
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.retro99.reader.ui.reader.ReaderPageTestHook
import kotlinx.coroutines.delay

/**
 * Debug builds only: while a read aloud highlight box is on the screen, a 2 dp node says so, which Maestro reads
 * (`assertVisible: "read-aloud highlight on screen"`). The highlight is drawn inside the page's WebView, whose DOM
 * Maestro cannot see.
 */
object ReaderHighlightTestHook : ReaderPageTestHook {
    @Composable
    override fun Overlay(highlightBoxesOnScreen: suspend () -> Int) {
        var boxes by remember(highlightBoxesOnScreen) { mutableIntStateOf(0) }
        LaunchedEffect(highlightBoxesOnScreen) {
            while (true) {
                val now = highlightBoxesOnScreen()
                if (now != boxes) Log.d("ParrotHighlightHook", "highlight boxes on screen: $boxes -> $now")
                boxes = now
                delay(POLL_MS)
            }
        }
        // The node stays and its description flips: a node added later was missing from the accessibility tree until the next input
        // event, so Maestro read "not visible" while the highlight was drawn (regfix-android, device log "ParrotHighlightHook").
        val said = if (boxes > 0) "read-aloud highlight on screen" else "no read-aloud highlight"
        Box(Modifier.size(2.dp).semantics { contentDescription = said })
    }

    private const val POLL_MS = 500L
}
