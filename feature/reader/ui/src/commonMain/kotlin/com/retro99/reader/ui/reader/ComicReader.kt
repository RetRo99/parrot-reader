package com.retro99.reader.ui.reader

import com.retro99.base.ui.replay.noSessionReplay
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.reader.ui.model.comicSpreadOf
import com.retro99.reader.ui.model.comicSpreads
import com.retro99.reader.ui.reader.comic.ComicAction
import com.retro99.reader.ui.reader.comic.ComicControlsPanel
import com.retro99.reader.ui.reader.comic.ComicDisplaySheet
import com.retro99.reader.ui.reader.comic.ComicPages
import com.retro99.reader.ui.reader.comic.ComicPagesGrid
import com.retro99.reader.ui.reader.comic.ComicTapZonesOverlay
import com.retro99.reader.ui.reader.comic.ComicUiState
import com.retro99.reader.ui.reader.comic.comicShowsTwoPages
import com.retro99.reader.ui.reader.saved.SavedAction
import com.retro99.reader.ui.reader.saved.SavedBarHost

/**
 * The comic reader (design/PDF_COMICS_DESIGN.md, section 1): pages under the top bar and the
 * bottom panel, which a tap in the middle shows or hides; Contents with Pages and Bookmarks,
 * Display, and the tap-zone guide.
 */
@Composable
internal fun ComicReader(viewState: ReaderViewState, dispatch: IntentDispatcher<ReaderIntent>) {
    val send: (ReaderIntent) -> Unit = { intent -> dispatch(intent) }
    val comic = viewState.comic ?: return
    val comicAction = { action: ComicAction -> dispatch(ReaderIntent.Comic(action)) }
    var controlsVisible by rememberSaveable { mutableStateOf(true) }
    val focus = remember { FocusRequester() }
    // Keys go to the pages again once the tap guide or a sheet closes (its button had focus).
    val overlayOpen = comic.showTapZones || comic.isDisplayVisible || viewState.isContentsVisible
    LaunchedEffect(overlayOpen) { if (!overlayOpen) focus.requestFocus() }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            // The comic's pages are the book: blank in a session recording.
            .noSessionReplay()
            .focusRequester(focus)
            .focusable()
            .onKeyEvent { event ->
                // This nested focus target would turn an unhandled Back into "leave focus": close here.
                if (event.key == Key.Back) {
                    if (event.type == KeyEventType.KeyDown) send(ReaderIntent.Close)
                    return@onKeyEvent true
                }
                comicKey(event.type, event.key, comic, comicAction) { controlsVisible = false } ||
                    handlePageNavigationKeyEvent(event, viewState.currentSettings, isReadAloud = false, intentDispatcher = dispatch)
            },
    ) {
        val twoPages = comicShowsTwoPages(comic.settings.twoPages, maxWidth, maxHeight)
        val spreads = comicSpreads(comic.pages.size, twoPages, comic.widePages)
        val lastShown = spreads.getOrNull(comicSpreadOf(comic.page, spreads))?.last() ?: comic.page
        ComicReaderLayout(
            viewState = viewState,
            comic = comic,
            controlsVisible = controlsVisible,
            lastShown = lastShown,
            compactHeight = maxHeight < 480.dp,
            onToggleControls = { controlsVisible = !controlsVisible },
            dispatch = send,
        )
        if (comic.isDisplayVisible) {
            ComicDisplaySheet(comic, onAction = comicAction, onDismiss = { comicAction(ComicAction.ToggleDisplay) })
        }
        if (viewState.isContentsVisible) {
            // The comic has no ReaderWindow to dock a wide web panel in: a bottom sheet everywhere.
            CompositionLocalProvider(LocalWebPointerLayout provides false, LocalReaderSheetsArePanels provides false) {
                ReaderContentsSheet(
                    state = viewState,
                    onChapterClick = {},
                    onSaved = { action -> dispatch(ReaderIntent.Saved(action)) },
                    onToggleGroup = {},
                    onDismiss = { dispatch(ReaderIntent.ToggleToc) },
                    onTabSelected = { tab -> dispatch(ReaderIntent.SelectContentsTab(tab)) },
                    belowTabs = {
                        ReturnChips(
                            history = viewState.returnHistory,
                            length = viewState.bookLength,
                            onBack = { dispatch(ReaderIntent.ReturnBack) },
                            onForward = { dispatch(ReaderIntent.ReturnForward) },
                            horizontalInset = 24.dp,
                        )
                    },
                    pagesTab = { modifier ->
                        ComicPagesGrid(
                            state = comic,
                            lastShown = lastShown,
                            onGoTo = { page ->
                                comicAction(ComicAction.GoTo(page))
                                dispatch(ReaderIntent.ToggleToc)
                            },
                            modifier = modifier,
                        )
                    },
                )
            }
        }
    }
}

/** The page area and its chrome; stateless, so screenshot tests draw it. */
@Composable
internal fun ComicReaderLayout(
    viewState: ReaderViewState,
    comic: ComicUiState,
    controlsVisible: Boolean,
    lastShown: Int,
    compactHeight: Boolean,
    onToggleControls: () -> Unit,
    dispatch: (ReaderIntent) -> Unit,
) {
    val comicAction = { action: ComicAction -> dispatch(ReaderIntent.Comic(action)) }
    val isEink = Ember.style.isEink
    // The bars' heights, so the tap-zone guide's lines stay in the page area between them.
    var topBar by remember { mutableIntStateOf(0) }
    var bottomBar by remember { mutableIntStateOf(0) }
    Box(Modifier.fillMaxSize()) {
        ComicPages(
            state = comic,
            onShown = { page, twoPages -> comicAction(ComicAction.Shown(page, twoPages)) },
            onTapMiddle = onToggleControls,
        )
        AnimatedVisibility(
            visible = controlsVisible,
            enter = if (isEink) androidx.compose.animation.EnterTransition.None else fadeIn(),
            exit = if (isEink) androidx.compose.animation.ExitTransition.None else fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter).onSizeChanged { topBar = it.height },
        ) {
            Box(Modifier.fillMaxWidth().statusBarsPadding()) {
                ReaderOverlayToolbar(
                    bookTitle = viewState.bookTitle,
                    bookAuthor = viewState.bookAuthor,
                    isBookmarked = viewState.saved.pageBookmark != null,
                    onBack = { dispatch(ReaderIntent.Close) },
                    onBookmark = { dispatch(ReaderIntent.Saved(SavedAction.ToggleBookmark)) },
                    onOpenDetails = LocalReaderOpenDetails.current,
                )
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { bottomBar = it.height }) {
            SavedBarHost(
                bar = viewState.saved.bar,
                onSaved = { action -> dispatch(ReaderIntent.Saved(action)) },
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            AnimatedVisibility(
                visible = controlsVisible,
                enter = if (isEink) androidx.compose.animation.EnterTransition.None else fadeIn(),
                exit = if (isEink) androidx.compose.animation.ExitTransition.None else fadeOut(),
            ) {
                ComicControlsPanel(
                    state = comic,
                    lastShown = lastShown,
                    isEink = isEink,
                    compactHeight = compactHeight,
                    onGoTo = { page -> comicAction(ComicAction.GoTo(page)) },
                    onContents = { dispatch(ReaderIntent.ToggleToc) },
                    onDisplay = { comicAction(ComicAction.ToggleDisplay) },
                    tile = { label, icon, onClick, modifier ->
                        ReaderToolTile(label = label, icon = icon, onClick = onClick, isEink = isEink, modifier = modifier)
                    },
                )
            }
        }
        if (comic.showTapZones) {
            ComicTapZonesOverlay(
                rightToLeft = comic.rightToLeft,
                isEink = isEink,
                onDismiss = { comicAction(ComicAction.HideTapZones) },
                pageArea = with(LocalDensity.current) { PaddingValues(top = topBar.toDp(), bottom = bottomBar.toDp()) },
            )
        }
    }
}

/** Arrows follow the reading direction; Page Up/Down, space, Home, End and Esc (design, ComicWide). */
internal fun comicKey(
    type: KeyEventType,
    key: Key,
    comic: ComicUiState,
    action: (ComicAction) -> Unit,
    hideControls: () -> Unit,
): Boolean {
    if (type != KeyEventType.KeyDown) return false
    val forward = if (comic.rightToLeft) ComicAction.Previous else ComicAction.Next
    val back = if (comic.rightToLeft) ComicAction.Next else ComicAction.Previous
    when (key) {
        Key.DirectionRight -> action(forward)
        Key.DirectionLeft -> action(back)
        Key.PageDown, Key.Spacebar -> action(ComicAction.Next)
        Key.PageUp -> action(ComicAction.Previous)
        Key.MoveHome -> action(ComicAction.GoTo(0))
        Key.MoveEnd -> action(ComicAction.GoTo(comic.pages.size - 1))
        Key.Escape -> hideControls()
        else -> return false
    }
    return true
}
