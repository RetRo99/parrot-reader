package com.retro99.base.ui.compose

import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.base.ui.replay.noSessionReplayInReader
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.heading
import androidx.compose.material3.Text
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.general_close
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

/** Top corner radius of every sheet (DESIGN_SYSTEM.md: 28dp, QA-BUG-2321). */
val SHEET_TOP_RADIUS = 28.dp

/** Side padding of sheet content: use [emberSheetPadding] so every sheet starts at the same edge (QA-BUG-2332). */
internal val SHEET_SIDE_PADDING = 24.dp
private const val SCRIM_ALPHA = 0.62f

/**
 * The dim behind a modal sheet. Night keeps the dark `nav` at 62%. In Day `nav` is a pale cream
 * that dims nothing, so a white sheet merged with the white page (QA-BUG-2321, 2426): Day gets a
 * warm brown at 50%.
 */
fun emberSheetScrim(colors: EmberColors): Color =
    if (colors.bg.luminance() < 0.5f) colors.nav.copy(alpha = SCRIM_ALPHA) else Color(0x80221A13)

/** The 24dp side padding every sheet's content uses. */
fun Modifier.emberSheetPadding(): Modifier = padding(horizontal = SHEET_SIDE_PADDING)

/** A sheet's title: Fraunces 22sp, a heading for screen readers. The caller's column holds the 24dp sides. */
@Composable
fun EmberSheetTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier.semantics { heading() },
        style = Ember.type.screenTitle.copy(fontSize = 22.sp, lineHeight = 28.sp),
        color = Ember.colors.ink,
    )
}

/**
 * Ember bottom sheet. In E-ink mode it is a plain popup pinned to the bottom of the window
 * with a 2dp outline, no scrim and no animation; otherwise it is a modal bottom sheet with
 * the themed scrim. On the wide web ([LocalWebPointerLayout]) it is an [EmberDialogFrame] of
 * [dialogSize]; [dismissOnClickOutside] false keeps a dialog with unsaved input open on a click
 * outside (bottom sheets are unchanged by both). [dismissInContent] leaves keyboard and screen-reader
 * dismissal to the sheet’s own Close or Cancel, while the handle still responds to touch.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmberBottomSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    showTopBorder: Boolean = false,
    footer: (@Composable () -> Unit)? = null,
    dialogSize: EmberDialogSize = EmberDialogSize.M,
    dismissOnClickOutside: Boolean = true,
    dismissInContent: Boolean = false,
    showDialogClose: Boolean = true,
    dismissOnBackPress: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (LocalWebPointerLayout.current) {
        EmberDialogFrame(onDismiss, modifier, dialogSize, dismissOnClickOutside, footer, showDialogClose, content = content)
        return
    }
    val colors = Ember.colors
    val style = Ember.style
    val shape = RoundedCornerShape(topStart = SHEET_TOP_RADIUS, topEnd = SHEET_TOP_RADIUS)

    if (style.isEink) {
        Popup(
            popupPositionProvider = WindowBottomPositionProvider,
            onDismissRequest = onDismiss,
            properties = PopupProperties(
                focusable = true, dismissOnBackPress = dismissOnBackPress, clippingEnabled = false,
            ),
        ) {
            Column(
                // At most 640 dp wide, like Material's sheet; centred by WindowBottomPositionProvider.
                modifier = Modifier.widthIn(max = 640.dp)
                    .then(modifier)
                    .noSessionReplayInReader()
                    .fillMaxWidth()
                    .clipFill(colors.surface, shape)
                    .border(2.dp, colors.line, shape)
                    .then(if (footer == null) Modifier.navigationBarsPadding() else Modifier),
            ) {
                // Material's sheet gives TalkBack a dismissable drag handle; the e-ink popup gets the same.
                EmberSheetHandle(
                    showTopBorder && !style.isEink,
                    // Day: a hairline along the top edge as well as the scrim (QA-BUG-2321).
                    Modifier.then(if (colors.bg.luminance() < 0.5f) Modifier else Modifier.sheetTopEdge(shape, colors.line)),
                    onDismiss = onDismiss,
                    dismissInContent = dismissInContent,
                )
                content()
                footer?.invoke()
                HideKeyboardOnBack()
            }
        }
    } else {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            properties = ModalBottomSheetProperties(shouldDismissOnBackPress = dismissOnBackPress),
            modifier = modifier.noSessionReplayInReader(),
            shape = shape,
            containerColor = colors.surface,
            contentColor = colors.ink,
            scrimColor = emberSheetScrim(colors),
            // Our own handle, in the content: Material's wraps ours in a click that does nothing here and its name
            // comes from Android resources, so VoiceOver read a bare "button". This one is named, and does what it says.
            dragHandle = null,
            content = {
                EmberSheetHandle(
                    showTopBorder && !style.isEink,
                    // Day: a hairline along the top edge as well as the scrim (QA-BUG-2321).
                    Modifier.then(if (colors.bg.luminance() < 0.5f) Modifier else Modifier.sheetTopEdge(shape, colors.line)),
                    onDismiss = onDismiss,
                    dismissInContent = dismissInContent,
                )
                content()
                footer?.invoke()
                HideKeyboardOnBack()
            },
        )
    }
}

/** A 1dp line along the sheet's rounded top edge, drawn inside the handle's own bounds. */
private fun Modifier.sheetTopEdge(shape: Shape, color: Color): Modifier = drawWithContent {
    drawContent()
    val outline = shape.createOutline(Size(size.width, size.height + 2 * SHEET_TOP_RADIUS.toPx()), layoutDirection, this)
    clipRect(0f, 0f, size.width, size.height) { drawOutline(outline, color, style = Stroke(1.dp.toPx())) }
}

/** The handle closes by tap and by TalkBack action; it is not a Tab stop, so no focus ring shows on it. */
private fun Modifier.noFocusRing(): Modifier = focusProperties { canFocus = false }

@Composable
private fun EmberSheetHandle(showTopBorder: Boolean, modifier: Modifier, onDismiss: () -> Unit, dismissInContent: Boolean) {
    val close = stringResource(StringRes.general_close)
    val accessibility = if (dismissInContent) {
        Modifier
            .focusProperties { canFocus = false }
            .noSessionReplay()
            .clearAndSetSemantics { hideFromAccessibility() }
    } else {
        Modifier.semantics(mergeDescendants = true) {
            contentDescription = close
            dismiss(close) { onDismiss(); true }
        }
    }
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (showTopBorder) {
            Box(Modifier.fillMaxWidth().height(2.dp).background(Ember.colors.line))
        }
        Box(
            modifier = Modifier
                .width(48.dp)
                .then(accessibility)
                .noFocusRing()
                .clickable(interactionSource = null, indication = null, onClickLabel = close, role = Role.Button, onClick = onDismiss)
                .padding(top = 12.dp, bottom = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(width = 40.dp, height = 4.dp).background(Ember.colors.ink2, CircleShape),
            )
        }
    }
}

private object WindowBottomPositionProvider : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset = IntOffset(
        x = (windowSize.width - popupContentSize.width) / 2,
        y = windowSize.height - popupContentSize.height,
    )
}

/**
 * A form in a sheet (a dialog only confirms): Fraunces title, an optional [body] line, the [content],
 * one 52dp filled [actionLabel] and [cancelLabel] as a text button under it. 24dp sides. The content
 * scrolls, so the buttons stay in reach with the keyboard up (QA-BUG-2280, 2265).
 */
@Composable
fun EmberFormSheet(
    title: String,
    onDismiss: () -> Unit,
    actionLabel: String,
    onAction: () -> Unit,
    cancelLabel: String,
    modifier: Modifier = Modifier,
    actionEnabled: Boolean = true,
    body: String? = null,
    dismissOnClickOutside: Boolean = false,
    scrollState: ScrollState = rememberScrollState(),
    scrollActions: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val actions: @Composable (Modifier) -> Unit = { bounds ->
        Column(bounds.padding(top = 12.dp, bottom = 16.dp)) {
            EmberButton(actionLabel, onAction, Modifier.fillMaxWidth(), enabled = actionEnabled)
            EmberButton(cancelLabel, onDismiss, Modifier.fillMaxWidth().padding(top = 4.dp), style = EmberButtonStyle.Text, contentColor = Ember.colors.ink2)
        }
    }
    EmberBottomSheet(
        onDismiss = onDismiss,
        modifier = modifier,
        dismissOnClickOutside = dismissOnClickOutside,
        dismissInContent = true,
        showDialogClose = false, // Cancel is in the footer: one close control (Ember handoff §6)
        footer = if (scrollActions) null else ({ actions(Modifier.fillMaxWidth().emberSheetPadding()) }),
    ) {
        val scroll = if (scrollActions) Modifier.imePadding().verticalScroll(scrollState)
        else Modifier.verticalScroll(scrollState).imePadding()
        Column(
            Modifier.weight(1f, fill = false).then(scroll).emberSheetPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            EmberSheetTitle(title)
            if (body != null) Text(body, style = Ember.type.meta.copy(fontSize = 14.sp, lineHeight = 21.sp), color = Ember.colors.ink2)
            content()
            if (scrollActions) actions(Modifier.fillMaxWidth())
        }
    }
}
