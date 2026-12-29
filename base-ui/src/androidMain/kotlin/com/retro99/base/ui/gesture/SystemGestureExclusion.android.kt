package com.retro99.base.ui.gesture

import android.util.Log
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView

private const val TAG = "ScrubEdge"

actual fun Modifier.excludeFromSystemGestures(): Modifier = composed {
    val view = LocalView.current
    // Debug trail for QA-BUG-3491: where the slider is and which rects the window really holds; logged only when the bounds change.
    val last = remember { arrayOfNulls<Rect>(1) }
    Modifier
        .onGloballyPositioned {
            val bounds = it.boundsInWindow()
            if (bounds != last[0]) {
                last[0] = bounds
                Log.d(TAG, "slider bounds=$bounds windowRects=${view.systemGestureExclusionRects} attached=${view.isAttachedToWindow}")
            }
        }
        .systemGestureExclusion()
}
