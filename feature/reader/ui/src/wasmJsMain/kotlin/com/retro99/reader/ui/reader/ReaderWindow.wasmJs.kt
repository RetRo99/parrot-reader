@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.reader.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberTooltip
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.emberFloatingSurface
import com.retro99.base.ui.compose.emberFocusRing
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.reader_next_page
import resources.translations.reader_panel_pin
import resources.translations.reader_panel_unpin
import resources.translations.reader_previous_page
import com.retro99.base.ui.compose.clipFill

// 5 s like the apps: 2 s lost three presses at 500 px (QA-BUG-2399). A mouse resting on the controls still holds them.
internal actual val controlsIdleMs: Long = controlsIdleMsFor(web = true)

internal actual val listeningEndsWithReader: Boolean = true

// The slim top bar takes over from this window width; its buttons open the panels.
private val WIDE_BARS_FROM = 960.dp
// Where bars lie over the text, a mouse brings them up from this close to the top or bottom edge.
private val BAR_EDGE = 24.dp

@Composable
private fun windowFromWideBarsWidth(): Boolean =
    with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } >= WIDE_BARS_FROM

// Every reader sheet is the one panel on the web, touch included (design/WEB_READER_PANELS_DESIGN.md §3);
// at phone width the panels are bottom sheets, not a 400 px drawer (QA-BUG-2421).
@Composable
internal actual fun docksReaderPanels(): Boolean =
    panelsDock(with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() })

@Composable
internal actual fun wideReaderBars(): (() -> Unit)? = if (windowFromWideBarsWidth()) ::jsToggleFullScreen else null

/** The page's keyboard focus (EpubReaderView), given back when the controls hide. */
internal val LocalReaderPageFocus = staticCompositionLocalOf<FocusRequester?> { null }

private fun jsWatchControls(callback: (String) -> Unit) { js("globalThis.parrotReaderFit && globalThis.parrotReaderFit.watchControls(callback)") }
private fun jsUnwatchControls() { js("globalThis.parrotReaderFit && globalThis.parrotReaderFit.watchControls(null)") }
private fun jsPageSelected(): Boolean = js(
    """Array.from(document.querySelectorAll(".parrot-reader-page iframe")).some((frame) => { try { return !frame.contentWindow.getSelection().isCollapsed; } catch (_) { return false; } })""",
)
private fun jsClearPageSelection() { js("globalThis.parrotReader && globalThis.parrotReader.clearSelection()") }
// The browser's focus, which Tab moves (screen-reader.mjs), into a panel that opened.
private fun jsPanelOpened() { js("globalThis.parrotScreenReader?.panelOpened?.()") }
// Where the panel is, in CSS px, and whether it is the phone drawer (screen-reader.mjs gives it its role); width 0: none.
private fun jsPanelPlace(modal: Boolean, left: Double, top: Double, width: Double, height: Double) {
    js("globalThis.parrotScreenReader?.panelPlace?.(modal, left, top, width, height)")
}
// The pin's name and state (screen-reader.mjs says it as aria-pressed); label "" when the panel has none.
private fun jsPanelPin(label: String, pressed: Boolean) { js("globalThis.parrotScreenReader?.panelPin?.(label, pressed)") }
// The page frame's width, for the first column count of a view made before it is on the page (reader-glue.mjs).
private fun jsPageFrame(width: Double) { js("globalThis.parrotReaderFrameWidth = width") }

private fun jsToggleFullScreen() {
    js("document.fullscreenElement ? document.exitFullscreen().catch(() => {}) : document.documentElement.requestFullscreen().catch(() => {})")
}
// Full screen the reader asked for ends with it; the browser's own (F11) is no fullscreenElement and stays.
private fun jsLeaveFullScreen() { js("document.fullscreenElement && document.exitFullscreen().catch(() => {})") }

@Composable
internal actual fun ReaderWindow(
    controls: ReaderControls,
    intentDispatcher: IntentDispatcher<ReaderIntent>,
    panel: (@Composable () -> Unit)?,
    content: @Composable () -> Unit,
) {
    val pageFocus = remember { FocusRequester() }
    val current by rememberUpdatedState(controls)
    val wide = LocalWebPointerLayout.current
    // The web's one panel: a docked sheet, or one ReaderSheet handed over (ReaderWindow.kt).
    val handed = ReaderPanel.shown
    val shown: (@Composable () -> Unit)? = if (handed == null) panel else { { key(handed.first) { handed.second() } } }
    // A control or panel that had the keyboard is gone: the page takes the keys again. On the wide
    // web, a panel that had the keyboard gives it back to where it was before (the bar's button).
    val panelShown = shown != null
    val readerFocus = remember { FocusRequester() }
    var panelHadFocus by remember { mutableStateOf(false) }
    LaunchedEffect(controls.visible, panelShown) {
        if (!controls.visible || (!panelShown && !wide)) runCatching { pageFocus.requestFocus() }
        if (!panelShown && panelHadFocus) {
            panelHadFocus = false
            runCatching { readerFocus.requestFocus() }
        }
    }
    LaunchedEffect(panelShown, handed?.first) { if (panelShown) jsPanelOpened() }
    val keysTaken = remember { mutableSetOf<Key>() } // keys whose press was ours: their release is too
    // The browser's Tab and focus (reader-fit.mjs): Tab on the page shows the controls, and they
    // stay while the focus is on them.
    DisposableEffect(Unit) {
        jsWatchControls { what ->
            when (what) {
                "tab" -> current.show()
                "in" -> { current.show(); current.hold(true) }
                else -> current.hold(false)
            }
        }
        onDispose {
            jsUnwatchControls()
            current.hold(false)
            jsLeaveFullScreen()
        }
    }
    // A hidden bar comes up only at the window's top or bottom edge, so a mouse on its way to the
    // text does not bring it, and a click on the text can toggle the bars (the move showed them,
    // and the click hid them again). Narrow windows (a small one, or 200% browser zoom) lay the bars
    // over the text, so the mouse can reach and select the lines they would cover; the wide bar
    // has its own band, all of it the edge. A click on the text or Tab still shows the bars.
    val wideBars = wideReaderBars() != null
    val topEdge by rememberUpdatedState(if (wideBars) WIDE_TOP_BAR_HEIGHT else BAR_EDGE)
    // Remembers the control that had the keyboard before the wide web's panel took it.
    val restoring = if (wide) Modifier.focusRequester(readerFocus).focusRestorer(pageFocus).focusGroup() else Modifier
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val bookAtStart = controls.bookPanelAtStart && panel != null && handed == null && wideBars
        val listeningAtEnd = controls.listeningPanelDocked && handed == null
        val frame = readerPageFrame(
            maxWidth, panelShown, controls.panelPinned || listeningAtEnd, earlyDock = bookAtStart || listeningAtEnd,
        )
        SideEffect { jsPageFrame(frame.frame.value.toDouble()) }
        // The reader with the page-turn buttons in its lanes. The same node at every width and
        // panel state: only a pinned panel narrows it, by the panel's width.
        Box(
            Modifier.fillMaxSize().padding(
                start = if (frame.docked && bookAtStart) frame.panel else 0.dp,
                end = if (frame.docked && !bookAtStart) frame.panel else 0.dp,
            ).then(restoring)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        var shownAt = 0L
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull() ?: continue
                            val edge = BAR_EDGE.toPx()
                            val top = topEdge.toPx()
                            val y = change.position.y
                            // Moves over the page arrive too, copied from its frame (reader-glue.mjs).
                            if ((event.type == PointerEventType.Move || event.type == PointerEventType.Enter) &&
                                change.type == PointerType.Mouse &&
                                change.uptimeMillis - shownAt > 250 &&
                                (current.visible || y < top || y > size.height - edge)
                            ) {
                                shownAt = change.uptimeMillis
                                current.show()
                            }
                        }
                    }
                }
                // Keys a control or the page did not use (page turns are the page's, EpubReaderView).
                .onKeyEvent { event ->
                    when (event.type) {
                        KeyEventType.KeyDown -> windowKey(event, current, panelShown, intentDispatcher)
                            ?.let { action -> action(); keysTaken += event.key; true } ?: false
                        KeyEventType.KeyUp -> keysTaken.remove(event.key)
                        else -> false
                    }
                },
        ) {
            CompositionLocalProvider(
                LocalReaderPageFocus provides pageFocus,
                LocalReaderPageInset provides PaddingValues(horizontal = frame.lane),
            ) { content() }
            if (frame.lane > 0.dp) PageTurnButtons(controls, intentDispatcher)
        }
        if (shown == null) {
            SideEffect { jsPanelPlace(false, 0.0, 0.0, 0.0, 0.0) }
        } else {
            ReaderPanelLayer(
                frame, controls.panelTop, controls.panelBottom, maxWidth >= READER_PIN_FROM && !listeningAtEnd, controls.panelPinned,
                intentDispatcher, { panelHadFocus = true }, shown, atStart = bookAtStart,
            )
        }
    }
}

/** The panel over or beside the page ([frame]), and the phone drawer's scrim. */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.ReaderPanelLayer(
    frame: ReaderPageFrame,
    top: Dp,
    bottom: Dp,
    canPin: Boolean,
    pinned: Boolean,
    intentDispatcher: IntentDispatcher<ReaderIntent>,
    onFocused: () -> Unit,
    shown: @Composable () -> Unit,
    atStart: Boolean,
) {
    val colors = Ember.colors
    if (frame.modal) {
        // The phone drawer covers most of the page: a scrim, and a tap on it closes the drawer.
        val scrim = when {
            Ember.style.isEink -> Color.Transparent
            colors.bg.luminance() < 0.5f -> Color(0x9E0A0705) // rgba(10,7,5,.62)
            else -> Color(0x59221A13) // rgba(34,26,19,.35)
        }
        Box(Modifier.fillMaxSize().background(scrim).pointerInput(Unit) { detectTapGestures { ReaderPanel.dismiss() } })
    }
    val line = colors.line
    val placement = when {
        frame.modal -> Modifier.width(frame.panel).fillMaxHeight().background(colors.surface)
        frame.docked -> Modifier.width(frame.panel).fillMaxHeight().background(colors.surface)
            .drawBehind {
                val edge = if (atStart) size.width else 0f
                drawLine(line, Offset(edge, 0f), Offset(edge, size.height), 1.dp.toPx())
            }
        // Floating: over the page's right edge, between the top bar and the bottom controls at every width, with the drawer's edge and shadow.
        else -> Modifier.padding(top = top, bottom = bottom)
            .width(frame.panel).fillMaxHeight().emberFloatingSurface(RectangleShape)
    }
    val density = LocalDensity.current.density.toDouble()
    val pinLabel = if (canPin) stringResource(if (pinned) StringRes.reader_panel_unpin else StringRes.reader_panel_pin) else ""
    SideEffect { jsPanelPin(pinLabel, pinned) }
    val pin: (@Composable () -> Unit)? = if (canPin) {
        { PinButton(pinned, pinLabel) { intentDispatcher(ReaderIntent.SetPanelPinned(!pinned)) } }
    } else null
    Box(
        Modifier.align(if (atStart) Alignment.TopStart else Alignment.TopEnd).then(placement)
            // Presses on the panel are its own, not the page's under it (reader-glue.mjs).
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            .onFocusChanged { if (it.hasFocus) onFocused() }
            // Its own node in the web tree, which screen-reader.mjs names complementary or dialog.
            .semantics { isTraversalGroup = true }
            .onGloballyPositioned {
                val box = it.boundsInWindow()
                jsPanelPlace(frame.modal, box.left / density, box.top / density, box.width / density, box.height / density)
            }
            .padding(top = 12.dp),
    ) { CompositionLocalProvider(LocalReaderPanelPin provides pin) { shown() } }
}

/** The panel header's pin (design/WEB_READER_PANELS_DESIGN.md §0): docks the panels beside the page from a 1200 window. */
@Composable
private fun PinButton(pinned: Boolean, label: String, onToggle: () -> Unit) {
    val colors = Ember.colors
    EmberTooltip(label) {
        IconButton(
            onClick = onToggle,
            modifier = Modifier.size(44.dp).emberFocusRing(CircleShape).semantics { toggleableState = ToggleableState(pinned) },
        ) {
            Icon(if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin, contentDescription = label, tint = if (pinned) colors.accentText else colors.ink2)
        }
    }
}

// What a key pressed on the page does, if it is one of the window's. The keyboard can always
// bring the controls back: Escape drops a selection or shows them (once they are up, or a panel is open, it is Back as
// before, which closes the panel first), Enter shows or hides them, and Tab, which Compose never
// sees here, is watched in reader-fit.mjs. T opens Contents, L does what Listen does, F is full screen.
private fun windowKey(
    event: KeyEvent,
    controls: ReaderControls,
    panelShown: Boolean,
    intentDispatcher: IntentDispatcher<ReaderIntent>,
): (() -> Unit)? {
    // Ctrl/Cmd+F opens the reader's search (reader-fit.mjs passes it on from the page).
    if ((event.isCtrlPressed || event.isMetaPressed) && !event.isAltPressed && event.key == Key.F) {
        return { intentDispatcher(ReaderIntent.ToggleBookSearch) }
    }
    if (event.isAltPressed && !event.isCtrlPressed && !event.isMetaPressed && event.key == Key.DirectionLeft) {
        return controls.onReadingBack
    }
    if (event.isCtrlPressed || event.isMetaPressed || event.isAltPressed) return null
    return when (event.key) {
        // Escape with words selected drops the selection, as in a browser, instead of leaving the book.
        Key.Escape -> when {
            controls.onListenPanelBack != null -> controls.onListenPanelBack
            jsPageSelected() -> ::jsClearPageSelection
            else -> controls.show.takeUnless { controls.visible || panelShown }
        }
        Key.Enter, Key.NumPadEnter -> controls.toggle
        Key.T -> { { intentDispatcher(ReaderIntent.ToggleToc) } }
        Key.L -> controls.listen
        Key.F -> ::jsToggleFullScreen
        // Arrows and Page Up/Down still turn pages while the bar's button has the keyboard back from
        // a closed panel (web-live-fixes bug 4), and with a panel open, which stays while reading (keys
        // in the panel never reach here: it is not inside the reader area); Space stays the button's own.
        Key.Spacebar -> null
        else -> pageTurn(event)?.let { turn -> { intentDispatcher(turn) } }
    }
}

@Composable
private fun PageTurnButtons(controls: ReaderControls, intentDispatcher: IntentDispatcher<ReaderIntent>) {
    // The buttons sit on the screen's left and right; the book's direction says which page each
    // one turns to, as the arrow keys do (EpubReaderView).
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        val leftIsNext = jsRightToLeft()
        val previous = ReaderIntent.GoToPreviousPage
        val next = ReaderIntent.GoToNextPage
        Box(Modifier.fillMaxSize()) {
            PageTurnButton(controls, AbsoluteAlignment.CenterLeft, Icons.AutoMirrored.Filled.KeyboardArrowLeft, leftIsNext) {
                controls.show()
                intentDispatcher(if (leftIsNext) next else previous)
            }
            PageTurnButton(controls, AbsoluteAlignment.CenterRight, Icons.AutoMirrored.Filled.KeyboardArrowRight, !leftIsNext) {
                controls.show()
                intentDispatcher(if (leftIsNext) previous else next)
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.PageTurnButton(
    controls: ReaderControls,
    alignment: androidx.compose.ui.Alignment,
    icon: ImageVector,
    isNext: Boolean,
    onClick: () -> Unit,
) {
    val colors = Ember.colors
    AnimatedVisibility(
        visible = controls.visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.align(alignment).padding(horizontal = 24.dp),
    ) {
        IconButton(
            onClick = onClick,
            modifier = Modifier.size(52.dp).emberFocusRing(CircleShape).clipFill(colors.surface.copy(alpha = 0.85f), CircleShape).border(1.dp, colors.line, CircleShape),
        ) {
            Icon(
                icon,
                contentDescription = stringResource(if (isNext) StringRes.reader_next_page else StringRes.reader_previous_page),
                tint = colors.ink2,
            )
        }
    }
}
