package com.retro99.base.ui.compose

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput

/**
 * A mouse right-click (the context-menu gesture on desktop and web) runs [onRightClick]. It is the
 * mouse twin of a long-press and leaves touch and primary clicks alone.
 */
fun Modifier.onRightClick(onRightClick: () -> Unit): Modifier = pointerInput(onRightClick) { // keyed: a stale action would open the wrong shelf after a reorder
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                event.changes.forEach { it.consume() }
                onRightClick()
            }
        }
    }
}
