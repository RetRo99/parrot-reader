@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.base.ui.compose

import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput

// The page's side is shell.js ("Links"): it shows the address and takes the new-tab presses.
private fun jsLinkEnter(address: String): Unit = js("globalThis.parrotShell?.link?.(address)")
private fun jsLinkLeave(address: String): Unit = js("globalThis.parrotShell?.unlink?.(address)")

/** Tells the page which link the pointer is over; the page does the rest. */
actual fun Modifier.siteLink(address: String?): Modifier = if (address == null) this else composed {
    DisposableEffect(address) { onDispose { jsLinkLeave(address) } }
    pointerHoverIcon(PointerIcon.Hand).pointerInput(address) {
        awaitPointerEventScope {
            while (true) {
                when (awaitPointerEvent(PointerEventPass.Initial).type) {
                    PointerEventType.Enter -> jsLinkEnter(address)
                    PointerEventType.Exit -> jsLinkLeave(address)
                }
            }
        }
    }
}
