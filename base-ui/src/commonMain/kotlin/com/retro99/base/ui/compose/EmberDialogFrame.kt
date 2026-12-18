package com.retro99.base.ui.compose

import com.retro99.base.ui.replay.noSessionReplayInReader
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.general_close

/** Dialog widths of the wide web (design/WEB_WIDE_LAYOUTS_DESIGN.md §3): S 400, M 560, L 640. */
enum class EmberDialogSize(val width: Dp) { S(400.dp), M(560.dp), L(640.dp) }

/**
 * A bottom sheet's content as a centred modal dialog, for the wide web ([LocalWebPointerLayout]).
 * Radius 24, the themed scrim, a 40 "×" Close at the top right, at most the window less 96 tall,
 * the [footer] under a hairline. Esc and "×" close it; a click outside closes it unless
 * [dismissOnClickOutside] is false (a dialog that holds unsaved input). The sheet's content keeps
 * its own title and padding.
 */
@Composable
fun EmberDialogFrame(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    size: EmberDialogSize = EmberDialogSize.M,
    dismissOnClickOutside: Boolean = true,
    footer: (@Composable () -> Unit)? = null,
    /** False for a form with its own Cancel: Cancel is then the one way to close it besides Esc and a click outside. */
    showClose: Boolean = true,
    alignEnd: Boolean = false,
    onBack: () -> Unit = onDismiss,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = Ember.colors
    val eink = Ember.style.isEink
    val night = colors.bg.luminance() < 0.5f
    val shape = RoundedCornerShape(if (alignEnd) 0.dp else 24.dp)
    val scrim = when {
        eink -> Color.Transparent
        night -> Color(0x9E0A0705) // rgba(10,7,5,.62)
        else -> Color(0x59221A13) // rgba(34,26,19,.35)
    }
    Popup(
        popupPositionProvider = WindowOriginPositionProvider,
        onDismissRequest = onBack,
        properties = PopupProperties(focusable = true, dismissOnClickOutside = false, clippingEnabled = false),
    ) {
        BoxWithConstraints(
            Modifier.fillMaxSize().noSessionReplayInReader().background(scrim)
                .pointerInput(dismissOnClickOutside) { detectTapGestures { if (dismissOnClickOutside) onDismiss() } },
            contentAlignment = if (alignEnd) Alignment.CenterEnd else Alignment.Center,
        ) {
            val edge = when {
                eink -> Modifier.border(2.dp, colors.line, shape)
                night -> Modifier.border(1.dp, colors.chipBorder, shape)
                else -> Modifier
            }
            Column(
                modifier = Modifier
                    .then(if (alignEnd) Modifier.fillMaxHeight() else Modifier.padding(horizontal = 24.dp))
                    .widthIn(max = size.width)
                    .then(modifier)
                    .fillMaxWidth()
                    .then(if (alignEnd) Modifier else Modifier.heightIn(max = (maxHeight - 96.dp).coerceAtLeast(160.dp)))
                    .clipFill(colors.surface, shape)
                    .then(edge)
                    // Taps on the dialog itself are not a click outside.
                    .pointerInput(Unit) { detectTapGestures { } },
            ) {
                Box(Modifier.weight(1f, fill = false)) {
                    Column(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp), content = content)
                    if (showClose) {
                        val close = stringResource(StringRes.general_close)
                        EmberTooltip(close, Modifier.align(Alignment.TopEnd).padding(top = 12.dp, end = 12.dp)) {
                            IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp).emberFocusRing(CircleShape)) {
                                Icon(Icons.Filled.Close, close, tint = colors.ink2)
                            }
                        }
                    }
                }
                if (footer != null) {
                    HorizontalDivider(thickness = Ember.style.border, color = colors.line)
                    Box(Modifier.fillMaxWidth().padding(bottom = 12.dp)) { footer() }
                }
            }
        }
    }
}

/** Puts a popup at the window's top left; the dialog's content fills the window. */
private object WindowOriginPositionProvider : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset = IntOffset.Zero
}
