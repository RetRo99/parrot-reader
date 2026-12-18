package com.retro99.reader.ui.reader

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.platform.isWebPlatform

/** What the reader's controls let the window around them do (the web's mouse, keys and buttons). */
internal class ReaderControls(
    val visible: Boolean,
    /** Shows the controls; their idle time starts again. */
    val show: () -> Unit,
    val toggle: () -> Unit,
    /** What the Listen button does. */
    val listen: () -> Unit,
    /** Keeps the controls up while true: the keyboard is on them where Compose cannot see it (the web). */
    val hold: (Boolean) -> Unit,
    /** The web's panel docks beside the page from a 1200 window ([readerPageFrame]). */
    val panelPinned: Boolean = false,
    /** Where the web's floating panel starts: under the top bar (and a top progress strip), so it never covers them. */
    val panelTop: Dp = 0.dp,
    /** Where it ends: above the bottom band and, under 960, the phone's bottom controls. */
    val panelBottom: Dp = 0.dp,
    val onReadingBack: (() -> Unit)? = null,
    val onListenPanelBack: (() -> Unit)? = null,
    val bookPanelAtStart: Boolean = false,
    val listeningPanelDocked: Boolean = false,
)

/** How long the controls stay up after the last use, before the user's accessibility timeout applies. */
internal expect val controlsIdleMs: Long

/** Idle time per platform; web must not go back to 2 s, which lost three presses at 500 px (QA-BUG-2399). */
internal fun controlsIdleMsFor(web: Boolean): Long = if (web) 5_000L else 5_000L

/** Whether the platform still has listening paths that rely on an open reader. */
internal expect val listeningEndsWithReader: Boolean

/** The room the page leaves each side of it for the web's page-turn buttons (ReaderWindow.wasmJs.kt); 0 elsewhere. */
internal val LocalReaderPageInset = staticCompositionLocalOf { PaddingValues(0.dp) }

/**
 * The web reader's page frame (design/WEB_READER_PANELS_DESIGN.md §0). [frame] is the page's
 * width, [lane] the page-turn buttons' room each side of it, [panel] the panel's width.
 * [docked]: the panel sits beside the page, which then has the window less the panel.
 * [modal]: the panel is the phone drawer, with a scrim.
 */
internal data class ReaderPageFrame(val frame: Dp, val lane: Dp, val panel: Dp, val docked: Boolean, val modal: Boolean)

internal val READER_PANEL_WIDTH = 400.dp
/** A pinned panel docks from this window width; under it, it floats. */
internal val READER_PIN_FROM = 1200.dp
// From 880 so a 1280 window pinned keeps its lanes: frame 680 (design §0, Overseer 2026-10-18).
private val READER_LANES_FROM = 880.dp
private val READER_LANE = 100.dp
private val READER_MODAL_UNDER = 600.dp
private val READER_DRAWER_GAP = 56.dp

/** A floating panel never changes the frame; only a pinned one, from [READER_PIN_FROM], takes its width from the page. */
internal fun readerPageFrame(windowWidth: Dp, panelShown: Boolean, pinned: Boolean, earlyDock: Boolean = false): ReaderPageFrame {
    val docked = panelShown && pinned && windowWidth >= if (earlyDock) 960.dp else READER_PIN_FROM
    val area = if (docked) windowWidth - READER_PANEL_WIDTH else windowWidth
    val lane = if (area >= READER_LANES_FROM) READER_LANE else 0.dp
    val modal = windowWidth < READER_MODAL_UNDER
    val panel = if (modal) minOf(READER_PANEL_WIDTH, windowWidth - READER_DRAWER_GAP) else READER_PANEL_WIDTH
    return ReaderPageFrame(frame = area - lane * 2, lane = lane, panel = panel, docked = docked, modal = modal)
}

/** Whether Contents and Search open in a panel beside the page instead of a sheet over it. */
@Composable
internal expect fun docksReaderPanels(): Boolean

/**
 * Null where the reader has the phone's bars. On a wide web window, what the full-screen button
 * of the slim top bar does: that bar ([ReaderWideTopBar]) replaces the toolbar and the button card.
 */
@Composable
internal expect fun wideReaderBars(): (() -> Unit)?

/**
 * The reader area with what the platform adds around it. The web adds mouse and keyboard ways
 * to the controls, page-turn buttons and the docked [panel]; elsewhere it is [content] alone.
 */
@Composable
internal expect fun ReaderWindow(
    controls: ReaderControls,
    intentDispatcher: IntentDispatcher<ReaderIntent>,
    panel: (@Composable () -> Unit)?,
    content: @Composable () -> Unit,
)

/**
 * The web panel's pin button (ReaderWindow.wasmJs.kt), which each panel's header shows left of its
 * Close; null where there is none (phones, a window under 1200).
 */
internal val LocalReaderPanelPin = staticCompositionLocalOf<(@Composable () -> Unit)?> { null }

/** Reader sheets are the web panel (ReaderWindow.wasmJs.kt); the comic, which has no ReaderWindow, turns it off. */
internal val LocalReaderSheetsArePanels = staticCompositionLocalOf { isWebPlatform() }

/**
 * A reader sheet's content: docked, it fills the side panel; otherwise it is a bottom sheet. On the
 * web from 600dp it uses the right-hand panel: a docked one is drawn where it is called, and
 * others are handed to [ReaderPanel]. Narrow web windows use the same bottom sheet as phones.
 */
@Composable
internal fun ReaderSheet(
    docked: Boolean,
    onDismiss: () -> Unit,
    footer: (@Composable () -> Unit)?,
    dismissInContent: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (LocalListenPanel.current) {
        PanelColumn(onDismiss, content)
        return
    }
    val webPanels = LocalReaderSheetsArePanels.current
    val narrowWebSheet = webPanels && !panelsDock(
        with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() },
    )
    if (webPanels && !narrowWebSheet) {
        val dismiss by rememberUpdatedState(onDismiss)
        val token = remember { Any() }
        DisposableEffect(token) {
            ReaderPanel.open(token) { dismiss() }
            onDispose { ReaderPanel.close(token) }
        }
        val panel: @Composable () -> Unit = { PanelColumn(onDismiss, content) }
        if (docked) panel() else SideEffect { ReaderPanel.show(token, panel) }
        // The panel is not modal: the sheet's footer (the mini player) stays on the page instead.
        return
    }
    if (docked) {
        PanelColumn(onDismiss, content)
    } else {
        // The pointer layout normally promotes Ember sheets to centred dialogs.
        CompositionLocalProvider(LocalWebPointerLayout provides (LocalWebPointerLayout.current && !narrowWebSheet)) {
            EmberBottomSheet(onDismiss = onDismiss, footer = footer, dismissInContent = dismissInContent, content = content)
        }
    }
}

@Composable
private fun PanelColumn(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    // Back (Escape on the web) closes the panel, as it closes the sheet, before the reader.
    NavigationBackHandler(state = rememberNavigationEventState(NavigationEventInfo.None), onBackCompleted = onDismiss)
    // Inside the Listen panel the page is also what the panel's scrim and Escape leave.
    val backStack = LocalListenPanelBackStack.current
    if (backStack != null) {
        val currentDismiss by rememberUpdatedState(onDismiss)
        DisposableEffect(backStack) {
            val handler = { currentDismiss() }
            backStack.push(handler)
            onDispose { backStack.remove(handler) }
        }
    }
    // A text field in the panel (Search) keeps Escape from reaching the back handler: take it
    // first. The page gets the keyboard back when the panel goes (ReaderWindow.wasmJs.kt).
    Column(
        Modifier.fillMaxSize().onPreviewKeyEvent { event ->
            (event.key == Key.Escape && event.type == KeyEventType.KeyDown).also { if (it) onDismiss() }
        },
        content = content,
    )
}

/**
 * The wide web's one reader panel. A sheet that opens closes the one that held it, so opening
 * another replaces it; [shown] is the content of a sheet that is not drawn where it is called.
 */
internal object ReaderPanel {
    private var owner: Any? = null
    private var dismissOwner: (() -> Unit)? = null
    var shown by mutableStateOf<Pair<Any, @Composable () -> Unit>?>(null)
        private set

    fun open(token: Any, dismiss: () -> Unit) {
        val before = dismissOwner.takeIf { owner != null && owner !== token }
        owner = token
        dismissOwner = dismiss
        before?.invoke()
    }

    fun show(token: Any, content: @Composable () -> Unit) {
        if (owner === token) shown = token to content
    }

    /** Closes the panel shown, as its own Close does (the phone drawer's scrim). */
    fun dismiss() {
        dismissOwner?.invoke()
    }

    fun close(token: Any) {
        if (owner === token) {
            owner = null
            dismissOwner = null
        }
        if (shown?.first === token) shown = null
    }
}
