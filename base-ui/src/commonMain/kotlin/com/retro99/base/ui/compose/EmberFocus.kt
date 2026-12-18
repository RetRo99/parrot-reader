package com.retro99.base.ui.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val FOCUS_RING_WIDTH = 2.dp

/**
 * Keyboard focus ring (token `size-focus-ring`) and hand cursor for one clickable Ember control.
 * Put it before the control's `clip` and `clickable`: it watches the focus of the first
 * focusable after it, and draws outside the control's bounds.
 *
 * The 2dp `accent` ring follows [shape] at [offset] from the control's edge, and shows only
 * while the control has focus from the keyboard, never from touch or a mouse click. It draws on
 * its own, not through the ripple, so e-ink (which has no ripples) shows it too. A negative
 * [offset] draws it inside, for controls whose container clips them (rows in a card, tabs).
 *
 * The hand cursor shows while [enabled].
 */
@Composable
fun Modifier.emberFocusRing(shape: Shape, enabled: Boolean = true, offset: Dp = 2.dp): Modifier {
    var focused by remember { mutableStateOf(false) }
    val keyboard = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val color = Ember.colors.accent
    return this
        .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
        .onFocusChanged { focused = it.isFocused }
        .drawWithContent {
            drawContent()
            if (showsFocusRing(focused, keyboard)) drawRing(shape, color, offset)
        }
}

/**
 * Hands [accent] to a focus ring the platform draws itself, outside Compose: on the web the
 * screen-reader bridge's outline (screen-reader.mjs), since Tab moves the browser's focus there.
 */
@Composable
internal expect fun ShareFocusRingColor(accent: Color)

/** The ring is for keyboard users only: touch and mouse focus show nothing. */
internal fun showsFocusRing(focused: Boolean, keyboard: Boolean): Boolean = focused && keyboard

private fun DrawScope.drawRing(shape: Shape, color: Color, offset: Dp) {
    val stroke = FOCUS_RING_WIDTH.toPx()
    // The stroke is centred on the outline, so grow it by half the stroke past the offset.
    val grow = offset.toPx() + stroke / 2
    val outline = shape.createOutline(Size(size.width + 2 * grow, size.height + 2 * grow), layoutDirection, this)
    translate(-grow, -grow) { drawOutline(outline, color, style = Stroke(stroke)) }
}
