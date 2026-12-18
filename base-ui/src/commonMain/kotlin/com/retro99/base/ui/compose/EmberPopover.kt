package com.retro99.base.ui.compose

import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.base.ui.replay.noSessionReplayInReader
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

// Menus and popovers of the wide web (design/WEB_WIDE_LAYOUTS_DESIGN.md §3). Place one inside the
// Box that holds its button: the Popup anchors to that Box.

private val ANCHOR_GAP = 8.dp
private val WINDOW_MARGIN = 16.dp

/**
 * The anchor rule: below the button with an 8 gap and left edges lined up; right edges lined up
 * when it would pass the window's right edge minus [marginPx]; above the button when there is less
 * room below than its height + [marginPx] and more room above. It never covers its button unless
 * it is taller than both sides, and then it keeps [marginPx] from the window's edges.
 */
fun anchoredPopupOffset(anchor: IntRect, popup: IntSize, window: IntSize, gapPx: Int, marginPx: Int): IntOffset {
    val x = when {
        anchor.left + popup.width <= window.width - marginPx -> anchor.left
        else -> anchor.right - popup.width
    }.let {
        // Keep the side margin; when the popup is too wide for two margins, share the room.
        val lo = marginPx.coerceAtMost(((window.width - popup.width) / 2).coerceAtLeast(0))
        it.coerceIn(lo, (window.width - popup.width - lo).coerceAtLeast(lo))
    }
    val below = window.height - anchor.bottom - gapPx
    val above = anchor.top - gapPx
    val y = if (below < popup.height + marginPx && above > below) anchor.top - gapPx - popup.height else anchor.bottom + gapPx
    return IntOffset(x, y.coerceIn(0, (window.height - popup.height).coerceAtLeast(0)))
}

/** [anchoredPopupOffset] as a Compose position provider. */
class AnchorRulePositionProvider(private val gapPx: Int, private val marginPx: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset = anchoredPopupOffset(anchorBounds, popupContentSize, windowSize, gapPx, marginPx)
}

@Composable
private fun rememberAnchorRule(): AnchorRulePositionProvider {
    val density = LocalDensity.current
    return remember(density) { with(density) { AnchorRulePositionProvider(ANCHOR_GAP.roundToPx(), WINDOW_MARGIN.roundToPx()) } }
}

/** Ember's floating layer: surface, 1px chipBorder and a soft shadow; e-ink 2dp black, no shadow. */
@Composable
fun Modifier.emberFloatingSurface(shape: Shape): Modifier {
    val colors = Ember.colors
    if (Ember.style.isEink) return clip(shape).background(colors.surface).border(2.dp, colors.line, shape)
    val night = colors.bg.luminance() < 0.5f
    val shadowColor = if (night) Color.Black.copy(alpha = 0.55f) else Color(0x2E221A13)
    return shadow(if (night) 22.dp else 16.dp, shape, ambientColor = shadowColor, spotColor = shadowColor)
        .clipFill(colors.surface, shape).border(1.dp, colors.chipBorder, shape)
}

/** Holds whether a menu row already took the focus on open, so only the first chosen row does. */
private class MenuFocusClaim { var taken = false }
private val LocalMenuFocusClaim = compositionLocalOf<MenuFocusClaim?> { null }

/**
 * A menu by its button (wide web): a short list of [EmberMenuItem]s, 220–320 wide. Esc, a click
 * outside and Tab close it; Up and Down move between rows. On open the chosen row (or the first)
 * has the focus; on close the web's AriaStates.kt gives the focus back to the button.
 */
@Composable
fun EmberAnchoredMenu(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 240.dp,
    label: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    val focus = LocalFocusManager.current
    val claim = remember { MenuFocusClaim() }
    Popup(
        popupPositionProvider = rememberAnchorRule(),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        CompositionLocalProvider(LocalMenuFocusClaim provides claim) {
            Column(
                modifier = modifier
                    .noSessionReplayInReader()
                    .width(width)
                    .emberFloatingSurface(shape)
                    .semantics { if (label != null) paneTitle = label }
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.Tab -> { onDismiss(); true }
                            Key.DirectionDown -> focus.moveFocus(FocusDirection.Next)
                            Key.DirectionUp -> focus.moveFocus(FocusDirection.Previous)
                            else -> false
                        }
                    }
                    .padding(vertical = 8.dp),
                content = content,
            )
        }
    }
}

/**
 * One menu row, 40 tall. [selected] non-null makes it a radio row (the chosen one bold on the soft
 * fill); [destructive] draws it in the destructive colour. The row only acts: closing is the caller's.
 */
@Composable
fun EmberMenuItem(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean? = null,
    destructive: Boolean = false,
    subtitle: String? = null,
) {
    val colors = Ember.colors
    val chosen = selected == true
    val requester = remember { FocusRequester() }
    val claim = LocalMenuFocusClaim.current
    // The first chosen row takes the focus; a menu without radio rows focuses its first row.
    val first = remember {
        (claim != null && !claim.taken && (chosen || selected == null)).also { if (it) claim?.taken = true }
    }
    LaunchedEffect(Unit) {
        if (first) {
            withFrameNanos { }
            runCatching { requester.requestFocus() }
        }
    }
    val rowShape = RoundedCornerShape(0.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .focusRequester(requester)
            .then(if (chosen) Modifier.background(colors.navActive) else Modifier)
            .semantics {
                if (selected != null) this.selected = chosen
                // The state line is read as the row's state, so the row's name stays its title.
                if (subtitle != null) stateDescription = subtitle
            }
            .clickable(role = if (selected != null) Role.RadioButton else Role.Button, onClick = onClick)
            .emberFocusRing(rowShape, offset = (-2).dp)
            .padding(horizontal = 16.dp, vertical = if (subtitle != null) 6.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(
                text = text,
                style = Ember.type.meta.copy(
                    fontSize = 15.sp,
                    fontWeight = when {
                        chosen -> FontWeight.Bold
                        destructive -> FontWeight.SemiBold
                        else -> FontWeight.Normal
                    },
                ),
                color = when {
                    destructive -> colors.destructive
                    chosen -> colors.navActiveContent
                    else -> colors.ink
                },
            )
            if (subtitle != null) Text(
                text = subtitle,
                modifier = Modifier.noSessionReplay().clearAndSetSemantics {},
                style = Ember.type.meta.copy(fontSize = 13.sp),
                color = if (chosen) readableOnNavActive(colors, colors.ink2) else colors.ink2,
            )
        }
    }
}

/** A menu's header line or eyebrow: 13, ink2. */
@Composable
fun EmberMenuHeader(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 6.dp),
        style = Ember.type.meta.copy(fontSize = 13.sp),
        color = Ember.colors.ink2,
    )
}

/** The hairline before a menu's destructive rows. */
@Composable
fun EmberMenuDivider() {
    HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), thickness = Ember.style.border, color = Ember.colors.line)
}

/**
 * A popover by its button (wide web): 360 wide, radius 20, the controls that belong to the button.
 * It scrolls inside when taller than the window. Esc and a click outside close it; on open its
 * first control has the focus (AriaStates.kt on the web).
 */
@Composable
fun EmberPopover(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    width: Dp = 360.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    Popup(
        popupPositionProvider = rememberAnchorRule(),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        Column(
            modifier = modifier
                .noSessionReplayInReader()
                .width(width)
                // shortcut: the window less 48, not the room under the button less 24; fine while popovers are short.
                .heightIn(max = (windowHeight - 48.dp).coerceAtLeast(120.dp))
                .emberFloatingSurface(shape)
                .semantics { if (title != null) paneTitle = title }
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 16.dp),
        ) {
            if (title != null) {
                Text(
                    text = title,
                    style = Ember.type.screenTitle.copy(fontSize = 22.sp, lineHeight = 28.sp),
                    color = Ember.colors.ink,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            content()
        }
    }
}
