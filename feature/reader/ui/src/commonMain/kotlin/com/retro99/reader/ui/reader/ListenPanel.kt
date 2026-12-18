package com.retro99.reader.ui.reader

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import com.retro99.base.ui.replay.noSessionReplay
import resources.translations.general_back
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.dialog
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.SHEET_TOP_RADIUS
import com.retro99.base.ui.compose.emberSheetScrim
import com.retro99.base.ui.platform.isIosPlatform
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.reader_overlay_listening
import kotlin.math.roundToInt

/** Lets the app paint the iPhone safe area outside the reader's padded navigation content. */
val LocalReaderBottomSafeAreaColor = staticCompositionLocalOf<(Color?) -> Unit> { {} }

internal val LocalListenPanel = staticCompositionLocalOf { false }
internal val LocalListenPanelTitleFocus = staticCompositionLocalOf<FocusRequester?> { null }

/**
 * Each page shown in the panel registers what leaving it means (the last registered is the top
 * page): the panel's scrim, Escape and system Back leave that page. The Voices page's terms and
 * speech-server setup are pages of their own, so Back from them returns to Voices.
 */
internal class ListenPanelBackStack {
    private val handlers = mutableListOf<() -> Unit>()
    fun push(handler: () -> Unit) {
        handlers += handler
    }
    fun remove(handler: () -> Unit) {
        handlers -= handler
    }
    fun goBack(fallback: () -> Unit) = handlers.lastOrNull()?.invoke() ?: fallback()
}

internal val LocalListenPanelBackStack = staticCompositionLocalOf<ListenPanelBackStack?> { null }

/** Scrim kept above a short window's panel, under the status bar, so a tap there still dismisses it. */
internal val LISTEN_PANEL_TOP_GAP = 24.dp

/** Half the window; a short window (sideways phone, short web or split-screen window) the room under the status bar. */
internal fun listenPanelHeight(maxHeight: Dp, statusBar: Dp, fraction: Float = 0.5f): Dp =
    if (sheetIsShort(maxHeight.value)) maxHeight - statusBar - LISTEN_PANEL_TOP_GAP else maxHeight * fraction

/** One surface at the dock's bottom edge; changing page never opens a platform sheet. */
@Composable
internal fun ListenPanel(
    state: ListenPanelState,
    isEink: Boolean,
    onBack: () -> Unit,
    docked: Boolean = false,
    journey: Boolean = false,
    backStack: ListenPanelBackStack = remember { ListenPanelBackStack() },
    content: @Composable () -> Unit,
) {
    val colors = Ember.colors
    val title = stringResource(StringRes.reader_overlay_listening)
    val titleFocus = remember { FocusRequester() }
    val currentOnBack by rememberUpdatedState(onBack)
    val goBack = { backStack.goBack { currentOnBack() } }
    val pages: @Composable () -> Unit = {
        NavigationBackHandler(rememberNavigationEventState(NavigationEventInfo.None), onBackCompleted = goBack)
        CompositionLocalProvider(
            LocalListenPanel provides true,
            LocalListenPanelTitleFocus provides titleFocus,
            LocalListenPanelBackStack provides backStack,
            content = content,
        )
        LaunchedEffect(state) {
            withFrameNanos { }
            titleFocus.requestFocus()
        }
    }
    if (docked) {
        Column(
            Modifier.fillMaxSize().background(colors.surface).semantics { paneTitle = title }
                .onKeyEvent { event ->
                    (event.key == Key.Escape && event.type == KeyEventType.KeyDown).also { if (it) goBack() }
                },
        ) {
            pages()
        }
        return
    }
    val shape = RoundedCornerShape(topStart = SHEET_TOP_RADIUS, topEnd = SHEET_TOP_RADIUS)
    if (isIosPlatform() && state != ListenPanelState.Closed) {
        val setSafeArea = LocalReaderBottomSafeAreaColor.current
        DisposableEffect(setSafeArea, colors.surface) {
            setSafeArea(colors.surface)
            onDispose { setSafeArea(null) }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Sideways half the height cut the play button (QA-BUG-2448); a short window gets the room under the status bar.
        val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val fraction = if (journey && state == ListenPanelState.Listen) 0.65f else state.heightFraction
        val panelHeight = listenPanelHeight(maxHeight, statusBar, fraction)
        if (state != ListenPanelState.Closed) Box(
            Modifier.fillMaxSize()
                .then(if (isEink) Modifier else Modifier.background(emberSheetScrim(colors)))
                .pointerInput(state) { detectTapGestures { goBack() } },
        )
        val panel: @Composable () -> Unit = {
            // A separate rounded clip crashes Skia path hit testing on web (QA-BUG-0751).
            Column(
                Modifier.fillMaxWidth().height(panelHeight).background(colors.surface, shape)
                    .pointerInput(Unit) { detectTapGestures { } }
                    .then(if (isEink) Modifier.border(2.dp, colors.line, shape) else Modifier)
                    .semantics { dialog(); paneTitle = title }
                    .onKeyEvent { event ->
                        (event.key == Key.Escape && event.type == KeyEventType.KeyDown).also { if (it) goBack() }
                    },
            ) {
                pages()
            }
        }
        val placement = Modifier.align(Alignment.BottomCenter)
        if (isWebPlatform()) {
            if (state != ListenPanelState.Closed) {
                WebListenPanel(placement, animate = !isEink, content = panel)
            }
        } else {
            AnimatedVisibility(
                visible = state != ListenPanelState.Closed,
                modifier = placement,
                enter = if (isEink) EnterTransition.None else expandVertically(expandFrom = Alignment.Bottom),
                exit = ExitTransition.None,
            ) { panel() }
        }
    }
}

@Composable
private fun WebListenPanel(modifier: Modifier, animate: Boolean, content: @Composable () -> Unit) {
    if (!animate) {
        Box(modifier) { content() }
        return
    }
    // The expansion's retained Skia RenderNode can trap on a content/height change from Listen to
    // Voice. Reveal the same bottom-aligned layout with a canvas rectangle and no graphics layer.
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        reveal.animateTo(1f, spring(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = 0.001f))
    }
    Box(
        modifier
            .drawWithContent { clipRect { this@drawWithContent.drawContent() } }
            .layout { measurable, constraints ->
                val panel = measurable.measure(constraints)
                val visibleHeight = (panel.height * reveal.value.coerceIn(0f, 1f)).roundToInt()
                    .coerceIn(constraints.minHeight, constraints.maxHeight)
                layout(panel.width, visibleHeight) { panel.placeRelative(0, visibleHeight - panel.height) }
            },
    ) { content() }
}

/** The page heading is the initial keyboard/accessibility focus, rather than a transport action. */
@Composable
internal fun Modifier.listenPanelTitleFocus(): Modifier = LocalListenPanelTitleFocus.current?.let {
    focusRequester(it).focusable()
} ?: this

@Composable
internal fun ListenSubpageBack(onBack: () -> Unit) {
    IconButton(onClick = onBack) {
        Icon(
            Icons.AutoMirrored.Filled.ArrowBack,
            stringResource(StringRes.general_back),
            tint = Ember.colors.ink,
        )
    }
}

internal val ReaderViewState.canGoToListeningPlace: Boolean
    get() = hasTextLayer && isListening && when (listenSource) {
        ListenSource.NARRATION -> recordedListeningReturn != null
        ListenSource.DEVICE_VOICE -> showsBackToListening || listeningPreview.hasPausedPlaceAway
    }

internal fun Modifier.listenPanelBackground(panelOpen: Boolean): Modifier =
    if (panelOpen) noSessionReplay().clearAndSetSemantics {} else this
