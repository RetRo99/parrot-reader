package com.retro99.reader.ui.reader

import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.withFrameNanos


import com.retro99.base.ui.replay.noSessionReplay
import resources.translations.ask_tile
import resources.translations.ask_tile_description
import com.retro99.base.ui.compose.LocalCloudBookStorageEnabled
import com.retro99.base.ui.compose.LocalGuideEvents
import com.retro99.base.ui.compose.tipAnchor
import com.retro99.base.formatPlaybackRate
import com.retro99.base.formatClockTime
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import resources.translations.reader_book_details
import resources.translations.reader_contents_chapter_page_of
import resources.translations.reader_next_page
import resources.translations.reader_previous_page
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.combinedClickable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.Role
import com.retro99.reader.domain.model.ProgressBarPosition
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.WindowInsets
import co.touchlab.kermit.Logger
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import com.retro99.reader.ui.navigator.isSpeechServerFailure
import com.retro99.reader.ui.pen.LocalPenMode
import com.retro99.reader.ui.pen.PenToolbar
import resources.translations.reader_pen_open
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.KeyboardDoubleArrowLeft
import androidx.compose.material.icons.filled.KeyboardDoubleArrowRight
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.IntSize
import com.retro99.base.nowMillis
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.windowSize
import com.retro99.base.ui.compose.EmberColors
import com.retro99.base.ui.compose.EmberDayColors
import com.retro99.base.ui.compose.EmberEinkColors
import com.retro99.base.ui.compose.EmberNightColors
import com.retro99.base.ui.compose.LocalEmberColors
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberTopBar
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberTooltip
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.emberFocusRing
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.rememberScreenReaderOn
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.base.ui.compose.contentMaxWidth
import com.retro99.reader.domain.model.NavigationAction
import com.retro99.reader.ui.model.ChapterInfo
import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.reader.saved.PageRibbon
import resources.translations.saved_bookmark_this_page
import resources.translations.saved_remove_bookmark
import com.retro99.reader.ui.reader.saved.ReaderSavedHost
import com.retro99.reader.ui.reader.saved.SavedAction
import com.retro99.reader.ui.reader.saved.SavedBarHost
import com.retro99.reader.ui.reader.saved.SelectionToolbar
import com.retro99.saved.ui.selection.SelectionMenuEditor
import com.retro99.saved.ui.selection.SelectionOpening
import com.retro99.reader.ui.reader.saved.toSpeakUi
import androidx.compose.ui.graphics.luminance
import com.retro99.reader.ui.model.ChapterReadingTimeInfo
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.model.ReaderThemeUi
import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.reader.ui.model.isDarkPage
import com.retro99.reader.ui.model.renderedPageColor
import com.retro99.reader.ui.publication.PublicationState
import com.retro99.reader.ui.di.koinReaderScopeInject
import com.retro99.reader.ui.navigator.BookController
import com.retro99.reader.ui.navigator.SavedPageScript
import com.retro99.reader.ui.reader.ReaderViewState
import com.retro99.reader.ui.tts.ArturOfferAnswer
import com.retro99.reader.ui.tts.CastStatus
import com.retro99.reader.ui.tts.TtsChapterPreparationState
import com.retro99.reader.ui.tts.TtsPreparedChapterAudio
import com.retro99.reader.ui.tts.TtsVoice
import com.retro99.reader.ui.tts.neuralVoicePackage
import com.retro99.reader.ui.tts.isOwnVoice
import com.retro99.translations.StringRes
import resources.translations.reader_contents_book_percent
import resources.translations.reader_own_voice_title
import org.jetbrains.compose.resources.stringResource
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import resources.translations.action_delete
import resources.translations.action_edit
import resources.translations.general_back
import resources.translations.general_close
import resources.translations.reader_bookmark_rename
import resources.translations.reader_bookmark_rename_cancel
import resources.translations.reader_bookmark_rename_confirm
import resources.translations.reader_bookmark_rename_label
import resources.translations.reader_audio_sentence_of
import resources.translations.reader_audio_stop
import resources.translations.listen_dock_play
import resources.translations.listen_dock_open
import resources.translations.listen_line_cant_start
import resources.translations.listen_line_error_download
import resources.translations.listen_line_error_generic
import resources.translations.listen_line_error_voice_missing
import resources.translations.listen_line_paused
import resources.translations.listen_line_playing
import resources.translations.listen_line_starting
import resources.translations.reader_listening_closed_playing
import resources.translations.reader_listening_go_to_chapter
import resources.translations.reader_listening_go_to_voice
import resources.translations.reader_listening_go_to_voice_paused
import resources.translations.reader_page_number
import resources.translations.reader_listening_open_player
import resources.translations.reader_listening_recorded_narration
import resources.translations.reader_listening_built_in_voice
import resources.translations.listen_line_sentence
import resources.translations.listen_line_use_browser_voice
import resources.translations.listen_line_use_phone_voice
import resources.translations.reader_tts_endpoint_key_refused
import resources.translations.reader_tts_endpoint_unreachable
import resources.translations.reader_tts_endpoint_timeout
import resources.translations.reader_tts_endpoint_local_only
import resources.translations.reader_overlay_back_to_voice
import resources.translations.reader_overlay_back_to_voice_label
import resources.translations.reader_overlay_open_player
import resources.translations.reader_overlay_narration_progress
import resources.translations.reader_overlay_device_voice_progress
import resources.translations.reader_overlay_now_playing_narration
import resources.translations.reader_overlay_now_playing_device_voice
import resources.translations.reader_overlay_mini_narration
import resources.translations.reader_overlay_contents
import resources.translations.reader_overlay_device_voice
import resources.translations.reader_overlay_device_voice_description
import resources.translations.reader_overlay_display
import resources.translations.reader_overlay_listen
import resources.translations.reader_overlay_listening
import resources.translations.reader_overlay_narration
import resources.translations.reader_overlay_narration_description
import resources.translations.reader_overlay_narration_unavailable
import resources.translations.reader_overlay_search
import resources.translations.reader_overlay_start_listening
import resources.translations.reader_tts_another_voice
import resources.translations.reader_tts_system_voice
import resources.translations.reader_page_of_pages
import resources.translations.reader_search_empty
import resources.translations.reader_search_failed
import resources.translations.reader_search_hint
import resources.translations.reader_search_no_results
import resources.translations.reader_search_result_count
import resources.translations.reader_search_title
import resources.translations.reader_audio_back_10
import resources.translations.reader_audio_forward_10
import resources.translations.reader_audio_next_sentence
import resources.translations.reader_audio_previous_sentence
import resources.translations.reader_toc_next_chapter
import resources.translations.reader_tts_chapter_range
import resources.translations.reader_tts_chapter_range_more
import resources.translations.reader_toc_no_chapters
import resources.translations.reader_toc_no_results
import resources.translations.reader_toc_previous_chapter
import resources.translations.settings_changed
import resources.translations.settings_undo
import resources.translations.sleep_timer_cancel
import resources.translations.sleep_timer_custom
import resources.translations.sleep_timer_end_of_audio
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import kotlin.math.abs
import kotlin.math.roundToInt
import resources.translations.reader_audio_sleep_remaining
import resources.translations.reader_audio_speed
import com.retro99.base.ui.platform.isIosPlatform
import com.retro99.base.ui.platform.isWebPlatform
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.ui.graphics.toArgb
import com.retro99.base.ui.compose.clipFill

private const val SWIPE_HIDE_THRESHOLD_PX = 80f
private val MINI_PLAYER_HEIGHT = 60.dp
private val LISTENING_JOURNEY_MINI_PLAYER_HEIGHT = 84.dp
/** The web's bottom band (design/WEB_READER_PANELS_DESIGN.md §4): always kept, the footer or the Listen bar. */
internal val WEB_BOTTOM_BAND = 56.dp

/**
 * Whether the web's bottom band holds the footer (the progress bar) when Listen is off: Always,
 * and On tap, which shows it with the controls (a click or the window edge brings them up, ReaderWindow.wasmJs.kt).
 * The band is always reserved, so the footer coming and going moves nothing.
 */
internal fun webBandFooter(settings: ReaderSettingsUiModel): Boolean =
    settings.showProgressBar != false && settings.progressBarPosition == ProgressBarPosition.BOTTOM

/** What the web band tells its footer about the controls: Always keeps the controls' column whatever they do, as before On tap was in the band. */
internal fun webBandControlsVisible(settings: ReaderSettingsUiModel, controlsVisible: Boolean): Boolean =
    controlsVisible || settings.showProgressBar == true

internal enum class PageTap { PREVIOUS, NEXT, LEFT_ACTION, RIGHT_ACTION, TOGGLE_BARS, HIDE_BARS, NONE }

/**
 * What a tap at [xFraction] across the page does. While the bars are up any tap only hides them:
 * a reach for a bar button that lands on the page must not turn it. Wide web with a mouse
 * ([mouseTurns]): a click on a side does what the < > button there does, whatever the phone's tap
 * settings (they sync, and Controls is hidden there).
 */
internal fun pageTap(xFraction: Double, barsUp: Boolean, tapNavigationEnabled: Boolean, mouseTurns: Boolean): PageTap = when {
    barsUp -> PageTap.HIDE_BARS
    xFraction < 1.0 / 3.0 -> if (mouseTurns) PageTap.PREVIOUS else if (tapNavigationEnabled) PageTap.LEFT_ACTION else PageTap.NONE
    xFraction > 2.0 / 3.0 -> if (mouseTurns) PageTap.NEXT else if (tapNavigationEnabled) PageTap.RIGHT_ACTION else PageTap.NONE
    else -> PageTap.TOGGLE_BARS
}

/**
 * Height kept free under the reader for the read-aloud card, shown or collapsed under the bars.
 * It must not follow the bars: it would change a frame before a measured height does.
 */
internal fun miniPlayerReserve(hasCard: Boolean): Dp = if (hasCard) MINI_PLAYER_HEIGHT else 0.dp

@Composable
internal fun ReaderOverlayContent(
    bookUuid: String,
    viewState: ReaderViewState,
    intentDispatcher: IntentDispatcher<ReaderIntent>,
    onNavigatorReady: (Boolean) -> Unit = {},
) {
    val publicationState = viewState.publicationState ?: return
    val bookController = koinReaderScopeInject<BookController>(bookUuid)
    val settings = publicationState.settings
    val currentPosition = publicationState.position
    val firstJourney = viewState.hasTextLayer
    val wideBars = wideReaderBars()
    val persistentControls = firstJourney && wideBars != null
    val screenReaderOn = rememberScreenReaderOn()
    val guideControlsPersistent = persistentControls || screenReaderOn
    val dockedListen = persistentControls && viewState.isListenSheetVisible
    val readingReturn = viewState.visibleReadingReturn
    val returned = viewState.returnedReadingPlace.takeUnless {
        viewState.showsSavedPlaceUndo || (firstJourney && viewState.isListening)
    }
    var controlsVisible by remember(bookUuid) { mutableStateOf(!firstJourney || persistentControls) }
    val guide = LocalGuideEvents.current
    // The first-time guide teaches the tap zones itself; the older footer hint then stays away for this open.
    val guideTeachesZones = remember(bookUuid) { firstJourney && guide.willTeach("rd-zones") }
    LaunchedEffect(bookUuid) { if (firstJourney) { guide.event("open:book"); guide.event("enter:reader") } }
    val playbackReadyForGuide = firstJourney && viewState.playbackReadyForGuide
    DisposableEffect(guide, bookUuid) { onDispose { guide.readerPlaybackReady(false) } }
    LaunchedEffect(guide, bookUuid, playbackReadyForGuide, guideControlsPersistent) {
        guide.readerPlaybackReady(playbackReadyForGuide, guideControlsPersistent)
    }
    var guideControlsSeen by remember(bookUuid) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(bookUuid, controlsVisible) {
        if (firstJourney) guideControlsEvents(guideControlsSeen, controlsVisible, guideControlsPersistent).forEach { guide.event(it) }
        guideControlsSeen = controlsVisible
    }
    LaunchedEffect(viewState.pageTurns) { if (firstJourney && viewState.pageTurns > 0) guide.event("page") }
    var showQuickDisplay by remember(bookUuid) { mutableStateOf(false) }
    var lastInteractionTime by remember(bookUuid) { mutableStateOf(0L) }
    var isZooming by remember { mutableStateOf(false) }
    var temporaryFontScale by remember(settings.fontSize) { mutableFloatStateOf(settings.fontSize.toFloat()) }
    var readerSize by remember { mutableStateOf(IntSize.Zero) }
    val scope = rememberCoroutineScope()
    val fontUndoState = remember(bookUuid) { androidx.compose.material3.SnackbarHostState() }
    val snackbarMessage = stringResource(StringRes.settings_changed)
    val undoLabel = stringResource(StringRes.settings_undo)
    // The follower turns pages itself (a chapter change, a timed turn): the pill waits out that gap.
    var pillSettled by remember { mutableStateOf(false) }
    LaunchedEffect(viewState.showsBackToListening) {
        pillSettled = settledAway(viewState.showsBackToListening, BACK_TO_LISTENING_SETTLE_MS)
    }
    // The "Back where the voice paused" notice owns its moment: the pill waits until it is gone.
    val pillDrawn = backToListeningDrawn(viewState.showsBackToListening, pillSettled, noticeShowing = viewState.playBackNotice != null)
    val openSheet = showQuickDisplay || viewState.isContentsVisible ||
        viewState.isListenSheetVisible || viewState.isBookSearchVisible ||
        viewState.showSleepTimerWarningPrompt

    // With TalkBack on, page taps never reach the tap zones, so hidden controls could not come
    // back: show them and never hide them. Otherwise keep the user's "Time to take action".
    LaunchedEffect(screenReaderOn) { if (screenReaderOn) controlsVisible = true }
    val accessibilityManager = LocalAccessibilityManager.current
    val hideAfterMs = if (screenReaderOn) Long.MAX_VALUE else accessibilityManager?.calculateRecommendedTimeoutMillis(
        controlsIdleMs, containsIcons = true, containsText = true, containsControls = true,
    ) ?: controlsIdleMs
    // A keyboard focus or a mouse resting on the controls keeps them up; hiding would drop either.
    val controlsHover = remember { MutableInteractionSource() }
    val controlsHovered by controlsHover.collectIsHoveredAsState()
    var toolbarFocused by remember { mutableStateOf(false) }
    var panelFocused by remember { mutableStateOf(false) }
    var windowHeld by remember { mutableStateOf(false) }
    // A finger on the scrubber: hiding would drop the jump.
    var scrubbing by remember { mutableStateOf(false) }
    val controlsHeld = controlsHeld(controlsHovered, toolbarFocused, panelFocused, windowHeld, scrubbing, guide.anchoredTipShowing())
    LaunchedEffect(controlsVisible, lastInteractionTime, openSheet, viewState.isNarrationStartPending, hideAfterMs, controlsHeld, persistentControls) {
        if (persistentControls || barsForcedUp(viewState.isNarrationStartPending, viewState.showSleepTimerWarningPrompt)) {
            controlsVisible = true
        } else if (controlsVisible && !openSheet && !controlsHeld && !barsHeldByStart(viewState.isNarrationStartPending) && hideAfterMs != Long.MAX_VALUE) {
            delay(hideAfterMs)
            if (!openSheet) controlsVisible = false
        }
    }

    // The device trace (debug builds) says when the bars change and whether a start was pending: how a late rise is told from a tap's.
    LaunchedEffect(controlsVisible) {
        com.retro99.reader.ui.tts.TtsTrace.log("ui.bars", "visible" to controlsVisible, "startPending" to viewState.isNarrationStartPending)
    }
    val onInteraction: () -> Unit = {
        controlsVisible = true
        lastInteractionTime = nowMillis()
    }
    val onDisplay: () -> Unit = {
        if (firstJourney) {
            if (viewState.isListenSheetVisible) intentDispatcher(ReaderIntent.ToggleListenSheet)
            if (viewState.isBookSearchVisible) intentDispatcher(ReaderIntent.CloseBookSearch)
            if (viewState.isContentsVisible) intentDispatcher(ReaderIntent.ToggleToc)
            onInteraction()
            showQuickDisplay = true
        } else intentDispatcher(ReaderIntent.OnSettingsClicked)
    }
    val dismissDisplay = {
        showQuickDisplay = false
        onInteraction()
    }
    val onOpenAppearance = LocalReaderOpenAppearance.current
    val quickDisplay: @Composable () -> Unit = {
        ReaderQuickDisplay(
            settings = settings,
            popover = persistentControls,
            onSettings = { intentDispatcher(ReaderIntent.UpdateSettings(it)) },
            onDismiss = dismissDisplay,
            onOpenAppearance = onOpenAppearance?.let { open -> { dismissDisplay(); open() } },
            onOpenAllSettings = { dismissDisplay(); intentDispatcher(ReaderIntent.OnSettingsClicked) },
        )
    }
    if (showQuickDisplay) {
        NavigationBackHandler(rememberNavigationEventState(NavigationEventInfo.None), onBackCompleted = dismissDisplay)
    }
    val saved = viewState.saved
    var openingBeforeSelectionMenuEdit by rememberSaveable(bookUuid) { mutableStateOf<SelectionOpening?>(null) }
    val editingSelectionMenu = openingBeforeSelectionMenuEdit != null
    val pageBookmark = saved.pageBookmark
    val onSaved: (SavedAction) -> Unit = { action ->
        if (action is SavedAction.Highlight || action == SavedAction.HighlightDictionaryWord) guide.event("highlight")
        intentDispatcher(ReaderIntent.Saved(action))
    }
    val isEink = Ember.style.isEink
    if (firstJourney) LaunchedEffect(returned, isEink) {
        val anchor = returned?.pageAnchor()
        if (anchor != null) bookController.runPageScript(SavedPageScript.tintReadingPlace(anchor, isEink))
        else bookController.runPageScript(SavedPageScript.clearReadingPlaceTint())
    }
    // Double taps are told apart while read aloud can start from a sentence; then a bars tap runs at once and may be taken back,
    // so the bars' fade starts a moment late and the take-back is not seen (QA-BUG-0891).
    val detectDoubleTaps = viewState.isReadAloud || (viewState.isTtsReadAloud && settings.ttsEnabled)
    val barsFadeDelay = barsFadeDelayMs(detectDoubleTaps, isEink, screenReaderOn)
    // The bars as they were before the tap that may be taken back: what a double tap puts back.
    val barsUndo = remember(bookUuid) { BarsTapUndo() }
    val searchActive = viewState.selectedSearchIndex != null
    val findBarOpen = searchActive && viewState.isFindBarVisible && !viewState.isBookSearchVisible
    val listeningReturnPillVisible = !firstJourney && pillDrawn && !findBarOpen
    // Pen mode (a PDF on a platform that can draw) swaps the bars for the pen tools.
    val penMode = LocalPenMode.current
    val penActive = penMode?.active == true
    LaunchedEffect(penActive) { if (!firstJourney) controlsVisible = !penActive }
    val onPen: (() -> Unit)? = penMode?.takeIf { it.available && !it.active }?.let { mode -> { mode.active = true } }

    // The reader's tap-zone actions. They feed Compose's gesture modifier on Android; on iOS
    // Compose only observes the first ~150 ms of interop touches, so taps arrive through the
    // [BookController.nativeReaderTaps] native pipeline and the zone logic lives here too.
    val onLeftTapAction: () -> Unit = {
        when (settings.leftTapAction) {
            NavigationAction.NEXT_PAGE -> intentDispatcher(ReaderIntent.GoToNextPage)
            NavigationAction.PREVIOUS_PAGE -> intentDispatcher(ReaderIntent.GoToPreviousPage)
        }
    }
    val onRightTapAction: () -> Unit = {
        when (settings.rightTapAction) {
            NavigationAction.NEXT_PAGE -> intentDispatcher(ReaderIntent.GoToNextPage)
            NavigationAction.PREVIOUS_PAGE -> intentDispatcher(ReaderIntent.GoToPreviousPage)
        }
    }
    val onMiddleTapAction: () -> Unit = {
        if (searchActive) intentDispatcher(ReaderIntent.ToggleFindBar)
        else {
            intentDispatcher(ReaderIntent.ReadingControlsLearned)
            controlsVisible = persistentControls || !controlsVisible
            if (controlsVisible) lastInteractionTime = nowMillis()
        }
    }
    /** Saved-highlight hits are resolved before zones, like the modifier's [onContentTap]. */
    val savedTapReader = remember { SavedPageScript.SavedTapReader() }
    val savedTapCheck: suspend () -> (() -> Unit)? = {
        val mark = savedTapReader.mark(bookController.runPageScript(SavedPageScript.takeSavedTap()))
        when {
            saved.selection != null -> ({ onSaved(SavedAction.DismissSelection) })
            mark != null -> ({ onSaved(SavedAction.OpenDetail(mark)) })
            else -> null
        }
    }
    /** What the page says about a long press that ended: on a link or image, and whether it started a selection. Null when there is no page to ask. */
    val pagePress: suspend () -> PagePress? = {
        SavedPageScript.parsePress(bookController.runPageScript(SavedPageScript.pressProbe()))
    }
    val pageTapAt: (Double, Boolean) -> PageTap = { xFraction, mouseTurns ->
        // In pen mode a resting finger is not a page turn. A screen reader keeps the bars up.
        if (penActive) PageTap.NONE
        else pageTap(xFraction, controlsVisible && !persistentControls && !searchActive && !screenReaderOn, settings.tapNavigationEnabled, mouseTurns)
    }
    val runsBarsTapAtOnce: (PageTap) -> Boolean = { action ->
        barsTapRunsAtOnce(
            onlyMovesBars = !searchActive && (action == PageTap.TOGGLE_BARS || action == PageTap.HIDE_BARS),
            isEink = isEink,
            screenReaderOn = screenReaderOn,
        )
    }
    val barsTapTip = remember(guide, scope) { BarsTapTip(guide, scope) }
    val onPageTap: (PageTap) -> Unit = { action ->
        com.retro99.reader.ui.tts.TtsTrace.log("tap.action", "action" to action.name, "controlsVisible" to controlsVisible, "persistent" to persistentControls, "search" to searchActive, "pen" to penActive)
        barsTapTip.tapped(
            movesBars = tapMovesBars(action, searchActive, persistentControls, controlsVisible),
            undoable = detectDoubleTaps && runsBarsTapAtOnce(action),
            windowMs = settings.doubleTapTimeoutMs.toLong(),
        )
        when (action) {
            PageTap.PREVIOUS -> intentDispatcher(ReaderIntent.GoToPreviousPage)
            PageTap.NEXT -> intentDispatcher(ReaderIntent.GoToNextPage)
            PageTap.LEFT_ACTION -> onLeftTapAction()
            PageTap.RIGHT_ACTION -> onRightTapAction()
            PageTap.HIDE_BARS -> controlsVisible = false
            PageTap.TOGGLE_BARS -> onMiddleTapAction()
            PageTap.NONE -> Unit
        }
    }
    val undoBarsTap: () -> Unit = {
        barsTapTip.undone()
        barsUndo.takeBack()?.let { controlsVisible = it.visible; lastInteractionTime = it.lastInteractionMs }
    }
    if (bookController.handlesNativeTaps) {
        val currentMouseTurns by rememberUpdatedState(LocalWebPointerLayout.current)
        val currentPageTapAt by rememberUpdatedState(pageTapAt)
        val currentOnPageTap by rememberUpdatedState(onPageTap)
        val currentRunsBarsTapAtOnce by rememberUpdatedState(runsBarsTapAtOnce)
        val currentSavedTapCheck by rememberUpdatedState(savedTapCheck)
        LaunchedEffect(bookController) {
            collectNativePageTaps(
                events = bookController.nativeReaderTaps,
                savedTapCheck = { currentSavedTapCheck() },
                actionAt = { tap -> currentPageTapAt(tap.xFraction, currentMouseTurns && tap.mouse) },
                runsBarsTapAtOnce = { currentRunsBarsTapAtOnce(it) },
                applyTap = { currentOnPageTap(it) },
                rememberBars = { barsUndo.ran(controlsVisible, lastInteractionTime) },
                finishBarsTap = { undo -> if (undo) undoBarsTap() else barsUndo.takeBack() },
                keepSentenceRepeatOnPage = bookController::keepSentenceRepeatOnPage,
            )
        }
    }
    // One resolver feeds the header, the sheet and the progress strip, so they always agree.
    val currentLocation = remember(
        viewState.tableOfContents,
        currentPosition?.href,
        currentPosition?.progression,
        viewState.bookSearchReadingOrder,
        viewState.tocAnchorStarts,
    ) {
        findTocLocation(
            viewState.tableOfContents,
            currentPosition?.href,
            currentPosition?.progression,
            viewState.bookSearchReadingOrder,
            viewState.tocAnchorStarts,
        )
    }
    val chapterTitle = currentLocation?.item?.title ?: currentPosition?.title.orEmpty()
    val listenChapter = listenChapterLabel(currentLocation?.item?.title, currentPosition?.title, viewState.bookTitle)
    val selectedVoice = viewState.ttsVoices.firstOrNull { it.id == viewState.selectedTtsVoiceId }
    val savedPreparedVoiceId = when (val audio = viewState.preparedChapterAudio) {
        is TtsPreparedChapterAudio.Ready -> audio.anotherVoiceId.takeIf { audio.anotherVoice }
        is TtsPreparedChapterAudio.PartialAnotherVoice -> audio.voiceId
        else -> null
    }
    val savedPreparedVoice = savedPreparedVoiceId?.let { id ->
        viewState.ttsVoices.firstOrNull { voice -> voice.id == id }
    }
    val ownVoiceLabel = stringResource(StringRes.reader_own_voice_title)
    val savedVoiceLabel = (if (savedPreparedVoiceId.isOwnVoice()) ownVoiceLabel else savedPreparedVoice?.name?.substringBefore('(')?.trim())
        ?: stringResource(
            if (savedPreparedVoiceId.neuralVoicePackage() != null) StringRes.reader_tts_another_voice
            else StringRes.reader_tts_system_voice,
        )
    val phoneVoiceChoices = if (!isIosPlatform() && !isWebPlatform()) viewState.ttsVoices else emptyList()
    val currentVoiceLabel = when {
        selectedVoice?.id.isOwnVoice() -> ownVoiceLabel
        selectedVoice != null && !selectedVoice.isNeural && phoneVoiceChoices.isNotEmpty() -> selectedVoice.inUseLabel(phoneVoiceChoices)
        else -> selectedVoice?.name?.substringBefore('(')?.trim() ?: stringResource(StringRes.reader_tts_system_voice)
    }
    LaunchedEffect(controlsVisible, searchActive, viewState.isReadAloud, viewState.isTtsReadAloud, viewState.isListenSheetVisible) {
        if (controlsVisible && !searchActive) {
            intentDispatcher(ReaderIntent.FeatureVisible(com.retro99.analytics.api.UsageFeature.Bookmarks))
            if (viewState.isReadAloud) {
                intentDispatcher(ReaderIntent.FeatureVisible(com.retro99.analytics.api.UsageFeature.ReadAloud))
            }
            if (!viewState.isReadAloud) {
                intentDispatcher(ReaderIntent.FeatureVisible(com.retro99.analytics.api.UsageFeature.Tts, viewState.isTtsReadAloud))
            }
        }
        if (viewState.isListenSheetVisible) {
            intentDispatcher(ReaderIntent.FeatureVisible(com.retro99.analytics.api.UsageFeature.SleepTimer))
            if (viewState.isTtsReadAloud) {
                intentDispatcher(ReaderIntent.FeatureVisible(com.retro99.analytics.api.UsageFeature.Tts))
            }
        }
    }
    val searchAccent = Ember.colors.accent.toArgb()
    val searchSoft = Ember.colors.navActive.toArgb()
    val searchOnAccent = Ember.colors.onAccent.toArgb()
    LaunchedEffect(searchActive, searchAccent, searchSoft, searchOnAccent, isEink) {
        if (searchActive) {
            controlsVisible = false
            intentDispatcher(ReaderIntent.UpdateSearchDecorations(searchAccent, searchSoft, searchOnAccent, isEink))
        }
    }
    val recordedReturn = viewState.recordedListeningReturn
    val chapterReturnLabel = recordedReturn?.takeUnless { it.hasPreciseSync }?.chapterTitle?.let {
        stringResource(StringRes.reader_listening_go_to_chapter, it)
    }
    val pausedReturnLabel = recordedReturn?.takeIf { it.hasPreciseSync && !viewState.isTransportOn }?.let {
        val page = it.pageNumber?.let { pageNumber -> stringResource(StringRes.reader_page_number, pageNumber) }
        listOfNotNull(it.chapterTitle, page).joinToString(", ").takeIf(String::isNotEmpty)?.let { destination ->
            stringResource(StringRes.reader_listening_go_to_voice_paused, destination)
        }
    }
    val recordedChapter = viewState.recordedListeningChapterTitle
    val nowPlaying = if (viewState.isListening) {
        val isNarration = viewState.listenSource == ListenSource.NARRATION
        val stateText = readAloudPlayPauseLabel(viewState.isTransportOn, viewState.isAwaitingAudio)
        val voiceLabel = readingVoice(selectedVoice, viewState.neuralVoiceFallbacks).inUseLabel(viewState.ttsVoices)
        val sentencePosition = ttsSentencePosition(
            sentenceNumber = viewState.ttsSentenceNumber,
            sentenceCount = viewState.ttsSentenceCount,
        )
        val speed = formatPlaybackRate((if (isNarration) settings.playbackSpeed else settings.ttsRate).toDouble())
        val positionText = formatClockTime(viewState.currentAudioPositionMs)
        val totalText = formatClockTime(viewState.totalDurationMs ?: 0L)
        val subtitle = when {
            isNarration ->
                stringResource(StringRes.reader_overlay_narration_progress, positionText, totalText, speed)
            // The voice alone until there is a position to name (TTS-F24).
            sentencePosition == null -> voiceLabel
            else -> stringResource(
                StringRes.reader_overlay_device_voice_progress,
                voiceLabel,
                sentencePosition.number,
                sentencePosition.count,
            )
        }
        val progress = if (isNarration) {
            val total = viewState.totalDurationMs ?: 0L
            if (total > 0L) viewState.currentAudioPositionMs.toFloat() / total else 0f
        } else if (sentencePosition != null) {
            sentencePosition.number.toFloat() / sentencePosition.count
        } else {
            0f
        }
        val miniSource = when {
            isNarration -> stringResource(StringRes.reader_listening_recorded_narration)
            selectedVoice?.isNeural == true -> voiceLabel
            else -> stringResource(StringRes.reader_listening_built_in_voice)
        }
        val journeyStatus = when {
            !isNarration && viewState.ttsSpeechServerFailure != null -> stringResource(StringRes.listen_line_cant_start, miniSource)
            viewState.isWaitingForFirstAudio -> stringResource(StringRes.listen_line_starting, miniSource)
            viewState.isTransportOn -> stringResource(StringRes.listen_line_playing) + " · " + miniSource
            isNarration && recordedReturn == null && viewState.isAwayFromRecordedNarration ->
                listOfNotNull(stringResource(StringRes.listen_line_paused), recordedChapter, positionText).joinToString(" · ")
            else -> stringResource(StringRes.listen_line_paused) + " · " + miniSource
        }
        NowPlayingUi(
            isNarration = isNarration,
            title = if (firstJourney && isNarration) recordedChapter ?: viewState.bookTitle else listenChapter,
            subtitle = subtitle,
            stripLabel = listenStripLabel(
                isNarration = isNarration,
                narrationText = "$positionText / $totalText",
                sentenceLabel = sentencePosition?.let {
                    stringResource(StringRes.reader_audio_sentence_of, it.number, it.count)
                },
            ),
            miniLabel = when {
                firstJourney -> journeyStatus
                isNarration -> stringResource(StringRes.reader_overlay_mini_narration, positionText, totalText)
                else -> voiceLabel
            },
            progress = progress,
            isPlaying = viewState.isTransportOn,
            isLoading = if (firstJourney) viewState.isWaitingForFirstAudio else viewState.isAwaitingAudio,
            isAwayFromVoice = if (firstJourney) viewState.canGoToListeningPlace
            else !isNarration && viewState.isAwayFromVoice,
            returnLabel = chapterReturnLabel,
            returnAccessibilityLabel = pausedReturnLabel,
            description = stringResource(
                if (isNarration) StringRes.reader_overlay_now_playing_narration
                else StringRes.reader_overlay_now_playing_device_voice,
                listenChapter,
                "$subtitle, $stateText",
            ),
            speed = speed,
            voice = voiceLabel.takeUnless { isNarration },
            sleepLabel = sleepPausesInMs(
                viewState.sleepTimerRemainingMs,
                viewState.sleepAtChapterEnd,
                chapterRemainingMs(isNarration, viewState.totalDurationMs, viewState.currentAudioPositionMs, sentencePosition, settings.ttsRate, selectedVoice),
            )?.let { remaining -> stringResource(StringRes.reader_audio_sleep_remaining, formatSleepTimerLabel(remaining)) },
        )
    } else {
        null
    }
    // The Listen dock: the state in words under an unchanging Play button (R1).
    val isNarrationSource = viewState.listenSource == ListenSource.NARRATION
    val dockPosition = ttsSentencePosition(viewState.ttsSentenceNumber, viewState.ttsSentenceCount)
    val dockFailure = when {
        isNarrationSource -> null
        viewState.ttsSpeechServerFailure != null -> stringResource(
            when (viewState.ttsSpeechServerFailure) {
                com.retro99.reader.ui.navigator.TtsPlaybackFailureReason.ENDPOINT_KEY_REFUSED -> StringRes.reader_tts_endpoint_key_refused
                com.retro99.reader.ui.navigator.TtsPlaybackFailureReason.ENDPOINT_UNREACHABLE -> StringRes.reader_tts_endpoint_unreachable
                com.retro99.reader.ui.navigator.TtsPlaybackFailureReason.ENDPOINT_TIMEOUT -> StringRes.reader_tts_endpoint_timeout
                com.retro99.reader.ui.navigator.TtsPlaybackFailureReason.ENDPOINT_LOCAL_ONLY -> StringRes.reader_tts_endpoint_local_only
                else -> StringRes.listen_line_error_generic
            },
        )
        viewState.ttsVoiceMissingName != null -> stringResource(StringRes.listen_line_error_voice_missing, viewState.ttsVoiceMissingName)
        viewState.failedTtsVoicePackage != null -> stringResource(StringRes.listen_line_error_download)
        else -> null
    }
    val dockHasTransport = nowPlaying != null || viewState.isEarlyPlayPending
    val dockState = listenState(
        isListening = dockHasTransport,
        isReadingOn = viewState.isTransportOn,
        isAwaitingAudio = viewState.isWaitingForFirstAudio,
        hasFailed = dockFailure != null,
        isOffline = rememberDeviceOffline(active = nowPlaying != null && viewState.isReadingOn),
    )
    val dockRemaining = chapterRemainingMs(
        isNarrationSource, viewState.totalDurationMs, viewState.currentAudioPositionMs, dockPosition, settings.ttsRate, selectedVoice,
    ).takeIf { it > 0L }?.let { ms -> ReaderProgress(chapterMinutesLeft = ((ms + 59_999L) / 60_000L).toInt()).chapterTimeLabel() }
    val dockLine = listenStateLine(
        state = dockState,
        words = rememberListenWords(),
        voice = ListenVoice(
            name = if (isNarrationSource) null else readingVoice(selectedVoice, viewState.neuralVoiceFallbacks).inUseLabel(viewState.ttsVoices),
            natural = !isNarrationSource && selectedVoice?.isNeural == true,
            readyOffline = isNarrationSource || when {
                selectedVoice == null -> true
                selectedVoice.isNeural -> !selectedVoice.needsDownload
                else -> !selectedVoice.requiresNetwork
            },
        ),
        chapter = listenChapter,
        speed = formatPlaybackRate((if (isNarrationSource) settings.playbackSpeed else settings.ttsRate).toDouble()),
        remaining = dockRemaining,
        position = if (isNarrationSource) {
            "${formatClockTime(viewState.currentAudioPositionMs)} / ${formatClockTime(viewState.totalDurationMs ?: 0L)}"
        } else dockPosition?.let { stringResource(StringRes.listen_line_sentence, it.number, it.count) },
        reason = dockFailure,
    )
    val phoneVoice = phoneVoiceFor(viewState.ttsVoices, viewState.bookLanguage)
        ?.takeIf { dockState == ListenState.ERROR && !isNarrationSource && it.id != selectedVoice?.id }
    val dockUi = ListenDockUi(
        line = dockLine,
        isPlaying = dockHasTransport && viewState.isTransportOn,
        isLoading = viewState.isWaitingForFirstAudio,
        progress = nowPlaying?.progress,
        playLabel = if (!dockHasTransport) stringResource(StringRes.listen_dock_play)
        else readAloudPlayPauseLabel(viewState.isTransportOn, viewState.isWaitingForFirstAudio),
        fixLabel = phoneVoice?.let {
            stringResource(if (isWebPlatform()) StringRes.listen_line_use_browser_voice else StringRes.listen_line_use_phone_voice)
        },
    )
    val progressWords = viewState.progress
    val verifiedChapter = viewState.journeyChapterInfo != null
    val journeyPositionLine = progressWords.chapterPageLabel().takeIf { verifiedChapter }
        ?: chapterTitle.takeIf { it.isNotBlank() }
    val scrubIndex = remember(viewState.tableOfContents, viewState.bookSearchReadingOrder, viewState.chapterStartProgressions) {
        buildScrubIndex(viewState.tableOfContents, viewState.bookSearchReadingOrder, viewState.chapterStartProgressions)
    }
    // The audio line shows only with read-aloud on: a narration's own length, else the book's words at the voice speed.
    val scrubAudioMs = if (!viewState.isListening) null
    else if (isNarrationSource) viewState.totalDurationMs
    else audioTotalMs(viewState.bookLength?.words, settings.ttsRate)
    val scrubberUi = currentPosition?.totalProgression?.takeIf { firstJourney && it.isFinite() }?.let { value ->
        ScrubberUi(
            progress = value.toFloat(),
            start = chapterTitle.takeIf { verifiedChapter && !persistentControls }.orEmpty(),
            end = if (verifiedChapter) progressWords.chapterTimeLabel().orEmpty() else "",
            state = stringResource(StringRes.reader_contents_book_percent, (value.coerceIn(0.0, 1.0) * 100).toInt()),
            returnDot = readingReturn?.position?.totalProgression?.toFloat(),
            chapterTicks = viewState.journeyChapterProgressions,
            partTicks = viewState.journeyPartProgressions,
            drag = ScrubDragInfo(scrubIndex, scrubAudioMs),
        )
    }
    val hidePhoneToolsAfterJump: () -> Unit = {
        if (firstJourney && !persistentControls && !screenReaderOn) controlsVisible = false
    }
    val onSeekBook: (Float) -> Unit = {
        hidePhoneToolsAfterJump()
        intentDispatcher(ReaderIntent.SeekToBookProgress(it.toDouble()))
    }
    // QA-BUG-3046: every ask for the Listening sheet says who asked, in the trace.
    fun openAudioSheetBy(by: String) {
        com.retro99.reader.ui.tts.TtsTrace.log("ui.sheet.ask", "by" to by, "visible" to viewState.isListenSheetVisible)
        intentDispatcher(ReaderIntent.ToggleListenSheet)
    }
    // RA-49: a card the reader opened with (a paused voice on reopen) is not dismissed by the first tap.
    var sheetSeenWithCard by remember { mutableStateOf(false) }
    LaunchedEffect(nowPlaying != null, viewState.isListenSheetVisible) {
        if (nowPlaying == null) sheetSeenWithCard = false else if (viewState.isListenSheetVisible) sheetSeenWithCard = true
    }
    val onListen: () -> Unit = {
        val source = viewState.listenSource
        val canStartListening = when (source) {
            ListenSource.NARRATION -> viewState.isReadAloud
            ListenSource.DEVICE_VOICE -> viewState.isTtsReadAloud
        }
        when (listenTap(nowPlaying != null, viewState.isTransportOn, canStartListening, sheetSeenWithCard)) {
            ListenTap.DISMISS_CARD -> intentDispatcher(ReaderIntent.StopListening)
            ListenTap.OPEN_SHEET -> openAudioSheetBy("listenTap")
            ListenTap.START_IN_SHEET -> {
                intentDispatcher(ReaderIntent.StartListening(source, autoPlay = false))
                if (!viewState.isListenSheetVisible) openAudioSheetBy("listenTapStart")
            }
        }
    }
    val docked = docksReaderPanels()
    val band = !isWebPlatform() && bandChrome(windowSize().height)
    val onJourneyListen = {
        guide.event("listen")
        if (!viewState.isListenSheetVisible) {
            showQuickDisplay = false
            if (viewState.isBookSearchVisible) intentDispatcher(ReaderIntent.CloseBookSearch)
            if (viewState.isContentsVisible) intentDispatcher(ReaderIntent.ToggleToc)
            if (!persistentControls && !screenReaderOn) controlsVisible = false
        }
        openAudioSheetBy("journeyListen")
    }
    val readingPanelVisible = controlsVisible && !searchActive && !penActive && wideBars == null // the wide top bar has the buttons
    val dockFocus = remember { FocusRequester() }
    val miniPlayerFocus = remember { FocusRequester() }
    var panelWasOpen by remember(bookUuid) { mutableStateOf(false) }
    var announceContinuedPlayback by remember(bookUuid) { mutableStateOf(false) }
    val closeAnnouncement = stringResource(StringRes.reader_listening_closed_playing)
    LaunchedEffect(viewState.isListenSheetVisible) {
        val closed = panelWasOpen && !viewState.isListenSheetVisible
        panelWasOpen = viewState.isListenSheetVisible
        announceContinuedPlayback = closed && firstJourney && viewState.isReadingOn
        if (closed && wideBars == null) {
            if (firstJourney && nowPlaying != null) {
                withFrameNanos { }
                runCatching { miniPlayerFocus.requestFocus() }
            } else {
                onInteraction()
                withFrameNanos { }
                runCatching { dockFocus.requestFocus() }
            }
        }
    }
    val player = listenPlayer(
        isListening = nowPlaying != null,
        sheetOpen = viewState.isListenSheetVisible,
        web = isWebPlatform() && !firstJourney,
        panelShown = !firstJourney && controlsVisible && !searchActive && wideBars == null,
    )
    LaunchedEffect(docked) { if (docked != viewState.contentsDocked) intentDispatcher(ReaderIntent.SetContentsDocked(docked)) }
    val sheetMiniPlayer: (@Composable () -> Unit)? = nowPlaying?.let { playing ->
        {
            ReaderMiniPlayer(
                nowPlaying = playing,
                onOpen = {
                    // Swap the open sheet for the audio sheet; playback is untouched either way.
                    if (viewState.isContentsVisible) intentDispatcher(ReaderIntent.ToggleToc)
                    if (viewState.isBookSearchVisible) intentDispatcher(ReaderIntent.ToggleBookSearch)
                    openAudioSheetBy("sheetMiniPlayer")
                },
                onPlayPause = { intentDispatcher(ReaderIntent.TogglePlayback) },
                onBackToVoice = { intentDispatcher(ReaderIntent.BackToVoice) },
                journey = firstJourney,
            )
        }
    }

    val showStrip = settings.showProgressBar == true
    val journeyPositionOnTop = firstJourney && showStrip && settings.progressBarPosition == ProgressBarPosition.TOP
    val journeyFooter = firstJourney && (showStrip && !journeyPositionOnTop ||
        viewState.showReadingControlsHint && !persistentControls && !guideTeachesZones || readingReturn != null || returned != null)
    val hasTopStrip = showStrip && settings.progressBarPosition == ProgressBarPosition.TOP
    val hasBottomStrip = !firstJourney && showStrip && settings.progressBarPosition == ProgressBarPosition.BOTTOM
    val hasBottomBar = viewState.isListening || hasBottomStrip || journeyFooter || persistentControls
    val scrubberOwnsPosition = LocalWindowWidthClass.current == WindowWidthClass.Compact &&
        readingPanelVisible && scrubberUi != null
    val stripVisibility = if (scrubberOwnsPosition) Modifier.alpha(0f).noSessionReplay().clearAndSetSemantics {} else Modifier
    var topBarPx by remember { mutableIntStateOf(0) }
    var toolbarPx by remember { mutableIntStateOf(0) } // the phone toolbar's last height while shown
    var readingPanelPx by remember { mutableIntStateOf(-1) } // the phone bottom controls' height as their animation shows it; 0 once gone
    var bottomStripPx by remember { mutableIntStateOf(0) }
    var journeyFooterPx by remember { mutableIntStateOf(0) }
    // Window y of the journey mini player card's top: the scrubber's drag label sits above it (QA-BUG-3493).
    var miniPlayerTopPx by remember { mutableStateOf<Float?>(null) }
    var bottomControlsTopPx by remember { mutableStateOf<Float?>(null) }
    var readerBottomPx by remember { mutableStateOf<Float?>(null) }
    val density = LocalDensity.current
    val topInset = if (hasTopStrip) with(density) { topBarPx.toDp() } else 0.dp
    // Only the strip is measured; the card's height is reserved as a constant, so the reader
    // does not reflow when the card collapses under the controls.
    val bottomStrip = if (hasBottomStrip) with(density) { bottomStripPx.toDp() } else 0.dp
    // The web keeps one constant band, so Listen and the footer never change the page's height.
    val navigationBottomPx = WindowInsets.navigationBars.getBottom(density)
    val journeyInset = if (journeyFooter || persistentControls) with(density) { journeyFooterPx.toDp() } else 0.dp
    val showJourneyMini = firstJourney && nowPlaying != null && player == ListenPlayer.MINI && !findBarOpen
    // The compact Book sheet owns the mini-player in its footer. Keep the page inset while it is up.
    val bookSheetOwnsMini = viewState.bookTab != null && !docked
    val playerInset = when {
        showJourneyMini -> LISTENING_JOURNEY_MINI_PLAYER_HEIGHT
        firstJourney -> 0.dp
        isWebPlatform() -> WEB_BOTTOM_BAND
        else -> miniPlayerReserve(hasCard = nowPlaying != null)
    }
    var listenedBefore by remember(bookUuid) { mutableStateOf(false) }
    var listenBandPeak by remember(bookUuid) { mutableStateOf(0.dp) }
    val journeyBand = journeyBottomBand(
        firstJourney, findBarOpen, nowPlaying != null, listenedBefore, player, journeyInset, LISTENING_JOURNEY_MINI_PLAYER_HEIGHT, listenBandPeak,
    )
    LaunchedEffect(nowPlaying != null, journeyBand, findBarOpen) {
        if (nowPlaying != null) listenedBefore = true
        if (firstJourney && !findBarOpen && (nowPlaying != null || listenedBefore)) listenBandPeak = maxOf(listenBandPeak, journeyBand)
    }
    val bottomInset = (if (firstJourney) journeyBand else journeyInset + playerInset) + if (isWebPlatform()) {
        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    } else bottomStrip
    val progressBarTime = viewState.currentTime

    val bookPanel: @Composable (Boolean) -> Unit = { inPanel ->
        ReaderBookPanel(
            state = viewState,
            dispatch = {
                if (it is ReaderIntent.GoToSearchResult) hidePhoneToolsAfterJump()
                intentDispatcher(it)
            },
            onSaved = {
                if (it is SavedAction.GoTo) hidePhoneToolsAfterJump()
                onSaved(it)
            },
            onChapterClick = { href ->
                hidePhoneToolsAfterJump()
                intentDispatcher(ReaderIntent.GoToChapter(href, currentPosition))
            },
            footer = sheetMiniPlayer.takeUnless { inPanel },
            docked = inPanel,
        )
    }
    // The wide web's one panel: Contents and Search replace each other (the audio sheets do it in ReaderSheet).
    val onePanel = isWebPlatform()
    LaunchedEffect(viewState.isBookSearchVisible) {
        if (onePanel && viewState.isBookSearchVisible && viewState.isContentsVisible) intentDispatcher(ReaderIntent.ToggleToc)
    }
    LaunchedEffect(viewState.isContentsVisible) {
        if (onePanel && viewState.isContentsVisible && viewState.isBookSearchVisible) intentDispatcher(ReaderIntent.ToggleBookSearch)
    }
    val listenPage: @Composable () -> Unit = {
        val isNarration = viewState.listenSource == ListenSource.NARRATION
        val preparationOffer = viewState.visibleChapterPreparationOffer
        val preparationFeedback = viewState.visibleChapterPreparationFeedback
        // The range words with markers in place of the two names, filled in by preparedChapterLabel.
        val rangeWords = stringResource(StringRes.reader_tts_chapter_range, LABEL_FIRST, LABEL_SECOND)
        val moreWords = stringResource(StringRes.reader_tts_chapter_range_more, LABEL_FIRST, LABEL_SECOND)
        val chapterFileLabel = preparedChapterLabel(
            viewState.tableOfContents.map { item -> item.href to item.title },
            currentPosition?.href.orEmpty(),
            range = { first, last -> rangeWords.fill(first, last) },
            more = { first, count -> moreWords.fill(first, count.toString()) },
        )
        ReaderAudioSheet(
            ui = AudioSheetUi(
                isNarration = isNarration,
                bookLanguage = viewState.bookLanguage,
                chapterLabel = if (firstJourney && isNarration) recordedChapter ?: listenChapter else listenChapter,
                backToVoiceLabel = chapterReturnLabel,
                listeningPreview = viewState.listeningPreview.takeIf { firstJourney },
                listeningPlace = journeyPositionLine,
                hasStarted = viewState.isListening,
                isAwayFromVoice = if (firstJourney) viewState.canGoToListeningPlace else !isNarration && viewState.isAwayFromVoice,
                hasNextChapter = nextChapterHref(
                    viewState.tableOfContents,
                    currentPosition?.href,
                    currentPosition?.progression,
                    viewState.bookSearchReadingOrder,
                    viewState.tocAnchorStarts,
                ) != null,
                isPlaying = viewState.isTransportOn,
                isLoading = viewState.isAwaitingAudio,
                positionMs = viewState.currentAudioPositionMs,
                totalMs = viewState.totalDurationMs,
                chapterBeforeMs = if (isNarration) viewState.narrationChapterBeforeMs else 0L,
                chapterAfterMs = if (isNarration) viewState.narrationChapterAfterMs else 0L,
                sentencePosition = ttsSentencePosition(
                    sentenceNumber = viewState.ttsSentenceNumber,
                    sentenceCount = viewState.ttsSentenceCount,
                ),
                speed = settings.playbackSpeed,
                rate = settings.ttsRate,
                pitch = settings.ttsPitch,
                voice = selectedVoice,
                availableVoices = phoneVoiceChoices,
                isVoicePreparing = viewState.isTtsVoicePreparing,
                preparationProgress = viewState.ttsVoicePreparationProgress,
                voiceDownloadFailed = viewState.failedTtsVoicePackage != null,
                voiceNotice = voiceNoticeFor(selectedVoice, viewState.neuralVoiceFallbacks),
                speechServerFailure = viewState.ttsSpeechServerFailure,
                sleepRemainingMs = viewState.sleepTimerRemainingMs,
                sleepChosenMs = viewState.sleepTimerChosenMs,
                sleepAtChapterEnd = viewState.sleepAtChapterEnd,
                sleepCustomMinutes = viewState.sleepCustomMinutes,
                isAudioOnly = viewState.isAudioOnlyMode,
                isEink = isEink,
                showChapterPreparationOffer = preparationOffer != null,
                chapterPreparationFeedback = preparationFeedback?.reason,
                canRetryChapterPreparation = preparationFeedback?.canRetry(viewState.chapterAudioQueue.size) == true,
                pronunciationCount = viewState.pronunciation.rules.size.takeIf { !isNarration },
                languageModeOn = saved.languageMode != com.retro99.base.ui.translate.LanguageMode.Off,
                languageTarget = saved.languageTarget,
                languageBilingual = saved.languageMode == com.retro99.base.ui.translate.LanguageMode.Bilingual,
                languageListen = saved.languageMode == com.retro99.base.ui.translate.LanguageMode.Listen,
                readsTranslations = saved.readsTranslations && saved.listenOffered,
                readsBilingual = saved.readsBilingual,
                bilingualHint = saved.bilingualHint,
                languageModeAvailable = saved.languageModeAvailable && !isNarration,
                isLiveFallingBehind = !isNarration && viewState.showsLiveFallingBehind,
                cast = castRow(viewState.castStatus, isWebPlatform()),
                supertonicSwitch = supertonicSwitch(
                    selectedVoiceId = viewState.selectedTtsVoiceId,
                    voices = viewState.ttsVoices,
                    lastSupertonicVoiceId = viewState.lastSupertonicVoiceId,
                    hasAcceptedTerms = viewState.hasAcceptedSupertonicTerms,
                    preparingPackage = viewState.preparingTtsVoicePackage,
                ),
                preparedChapter = derivePreparedChapterRow(
                    isReadAloudAvailable = viewState.isTtsReadAloud,
                    isNarrationSelected = isNarration,
                    chapterHref = currentPosition?.href,
                    audio = viewState.preparedChapterAudio,
                    preparation = viewState.chapterPreparation,
                    voice = preparedChapterVoice(selectedVoice, viewState.hasAcceptedSupertonicTerms),
                    isSlow = viewState.isPreparedChapterVoiceSlow,
                    areNotificationsAllowed = viewState.areNotificationsAllowed,
                    runningChapterNumber = viewState.preparingChapterNumber,
                    savedVoiceLabel = savedVoiceLabel,
                    thisDeviceName = viewState.thisDeviceName.lowercase().ifBlank { "this device" },
                    queue = viewState.preparedChapterQueue,
                    canPrepare = viewState.canPrepareChapters,
                    pause = viewState.preparationPause,
                    deviceName = viewState.preparationDeviceName,
                    selectedVoiceId = viewState.selectedTtsVoiceId,
                    bookId = viewState.bookUuid,
                ),
                preparedChapterInputs = PreparedChapterRowInputs(
                    estimate = preparedChapterRowEstimate(
                        chapterHref = currentPosition?.href,
                        text = viewState.preparedChapterText,
                        voiceKind = preparedVoiceKind(selectedVoice),
                        measured = viewState.preparedChapterMeasured,
                        rate = settings.ttsRate,
                    ),
                    chapterLabel = chapterFileLabel,
                    voiceLabel = currentVoiceLabel,
                    voicePackBytes = selectedVoice?.downloadSizeBytes,
                ),
                preparedChapterCloud = viewState.preparedChapterCloud,
                dropboxSheet = viewState.dropboxSheet,
                preparedReadLive = viewState.preparedReadLive,
                readingByNaturalVoice = selectedVoice?.let { voice -> voice.isNeural && !voice.needsDownload } == true,
                playingPreparedVoiceLabel = viewState.playingPreparedVoiceId?.let { id ->
                    when (id) {
                        "__system_voice__" -> stringResource(StringRes.reader_tts_system_voice)
                        else -> viewState.ttsVoices.firstOrNull { voice -> voice.id == id }?.name?.substringBefore('(')?.trim()
                            ?: stringResource(StringRes.reader_tts_another_voice)
                    }
                },
                preparedChapterRanges = preparedRanges(
                    chapterHref = currentPosition?.href,
                    audio = viewState.preparedChapterAudio,
                    preparation = viewState.chapterPreparation,
                    bookId = viewState.bookUuid,
                ),
            ),
            hasNarration = viewState.isReadAloud,
            canSwitchSource = viewState.canSwitchListenSource,
            actions = AudioSheetActions(
                onPlayFrom = if (firstJourney) { point -> intentDispatcher(ReaderIntent.PlayListeningFrom(point)) } else null,
                onPreviewStart = { point -> intentDispatcher(ReaderIntent.PreviewListeningStart(point)) },
                onDismiss = { intentDispatcher(ReaderIntent.ToggleListenSheet) },
                onBackToVoice = {
                    intentDispatcher(ReaderIntent.BackToVoice)
                    intentDispatcher(ReaderIntent.ToggleListenSheet)
                },
                onStop = {
                    intentDispatcher(ReaderIntent.StopListening)
                    intentDispatcher(ReaderIntent.ToggleListenSheet)
                },
                onPlayPause = {
                    if (viewState.isListening || viewState.isEarlyPlayPending) {
                        intentDispatcher(ReaderIntent.TogglePlayback)
                    } else {
                        intentDispatcher(ReaderIntent.StartListening(viewState.listenSource))
                    }
                },
                onSeek = { position -> intentDispatcher(ReaderIntent.SeekTo(position)) },
                onSeekInChapter = { chapterMs -> intentDispatcher(ReaderIntent.SeekInNarrationChapter(chapterMs)) },
                onSkipBack = { intentDispatcher(ReaderIntent.SkipBackward()) },
                onSkipForward = { intentDispatcher(ReaderIntent.SkipForward()) },
                onPreviousChapter = { intentDispatcher(ReaderIntent.GoToPreviousChapter) },
                onNextChapter = { intentDispatcher(ReaderIntent.GoToNextChapter) },
                onSpeed = { speed -> intentDispatcher(ReaderIntent.SetPlaybackSpeed(speed)) },
                onRate = { rate -> intentDispatcher(ReaderIntent.SetTtsRate(rate)) },
                onPitch = { pitch -> intentDispatcher(ReaderIntent.SetTtsPitch(pitch)) },
                onRetryPlayback = { intentDispatcher(ReaderIntent.RetryTtsPlayback) },
                onChangeVoice = { intentDispatcher(ReaderIntent.OpenVoiceSettings) },
                onSwitchToSupertonic = { switch -> intentDispatcher(switch.intent) },
                onAnswerChapterPreparationOffer = { prepare ->
                    preparationOffer?.let { intentDispatcher(ReaderIntent.AnswerChapterPreparationOffer(it, prepare)) }
                },
                onRetryChapterPreparation = {
                    preparationFeedback?.let { intentDispatcher(ReaderIntent.RetryOfferedChapterPreparation(it.offer)) }
                },
                onStartSleepTimer = { durationMs -> intentDispatcher(ReaderIntent.StartSleepTimer(durationMs)) },
                onCancelSleepTimer = { intentDispatcher(ReaderIntent.CancelSleepTimer) },
                onSleepAtChapterEnd = { intentDispatcher(ReaderIntent.SleepAtChapterEnd) },
                onCustomSleepTimer = { minutes -> intentDispatcher(ReaderIntent.StartCustomSleepTimer(minutes)) },
                onExtendSleepTimer = { intentDispatcher(ReaderIntent.ExtendSleepTimer) },
                onAudioOnly = { intentDispatcher(ReaderIntent.ToggleAudioOnlyMode) },
                onCast = { intentDispatcher(ReaderIntent.ToggleCast) },
                onCastVoices = { intentDispatcher(ReaderIntent.ShowCastVoices) },
                onRetryCast = { intentDispatcher(ReaderIntent.RetryCast) },
                onBookmark = { onSaved(SavedAction.BookmarkSentence) },
                onLanguageMode = { on -> onSaved(SavedAction.SetLanguageMode(on)) },
                onLanguageTarget = { tag -> onSaved(SavedAction.SetLanguageTarget(tag)) },
                onBilingual = { on -> onSaved(SavedAction.SetBilingual(on)) },
                onListenTranslated = { on -> onSaved(SavedAction.SetListenTranslated(on)) },
                onDownloadTranslation = {
                    intentDispatcher(ReaderIntent.ToggleListenSheet)
                    onSaved(SavedAction.OfferTranslationDownload)
                },
                onPronunciation = {
                    intentDispatcher(ReaderIntent.ToggleListenSheet)
                    intentDispatcher(ReaderIntent.Pronunciation(PronunciationAction.OpenList))
                },
                onPrepareChapter = { intentDispatcher(ReaderIntent.PrepareChapter) },
                onContinueChapterPreparation = { intentDispatcher(ReaderIntent.ContinueChapterPreparation) },
                onReadLivePreparedAudio = { intentDispatcher(ReaderIntent.ReadPreparedChapterLive) },
                onUsePreparedAudio = { intentDispatcher(ReaderIntent.UsePreparedChapterAudio) },
                onPrepareRestWithSavedVoice = { intentDispatcher(ReaderIntent.PrepareRestWithSavedVoice) },
                onPrepareInChosenVoice = { intentDispatcher(ReaderIntent.PrepareInChosenVoice) },
                onCancelChapterPreparation = { intentDispatcher(ReaderIntent.CancelChapterPreparation) },
                onDeletePreparedChapter = { intentDispatcher(ReaderIntent.DeletePreparedChapter) },
                onDeletePreparedChapterFromThisPhone = {
                    intentDispatcher(ReaderIntent.DeletePreparedChapterFromThisPhone)
                },
                onDownloadPreparedChapter = { intentDispatcher(ReaderIntent.DownloadPreparedChapter) },
                onManageCloudStorage = {
                    intentDispatcher(ReaderIntent.ToggleListenSheet)
                    intentDispatcher(ReaderIntent.ManageCloudStorage)
                },
                onTurnOnDropbox = {
                    intentDispatcher(ReaderIntent.ToggleListenSheet)
                    intentDispatcher(ReaderIntent.TurnOnDropboxSharing)
                },
                onDismissDropboxOffer = { intentDispatcher(ReaderIntent.DismissDropboxOffer) },
                onDownloadDropboxAudio = { intentDispatcher(ReaderIntent.DownloadDropboxAudio) },
                onTurnOnCloudUploads = {
                    intentDispatcher(ReaderIntent.ToggleListenSheet)
                    intentDispatcher(ReaderIntent.TurnOnCloudUploads)
                },
                onAddChapterToQueue = { intentDispatcher(ReaderIntent.PrepareChapter) },
                onExportChapterAudio = currentPosition?.href?.takeIf {
                    viewState.canExportChapterAudio && com.retro99.reader.ui.tts.canExportChapterAudio(viewState.isTtsReadAloud, viewState.bookKind)
                }?.let { href ->
                    { intentDispatcher(ReaderIntent.ExportChapterAudio(href, chapterFileLabel ?: listenChapter)) }
                },
                onRemoveChapterFromQueue = {
                    // The row's Remove belongs to this chapter's own job, which the queue
                    // holds; the sheet's × and Stop name a job directly.
                    viewState.chapterAudioQueueJobFor(currentPosition?.href)?.let { jobId ->
                        intentDispatcher(ReaderIntent.RemoveFromChapterAudioQueue(jobId))
                    }
                },
                onSeeChapterAudioQueue = {
                    intentDispatcher(ReaderIntent.ToggleListenSheet)
                    intentDispatcher(ReaderIntent.ToggleChapterAudioQueue)
                },
                onSelectSource = { narration ->
                    intentDispatcher(
                        ReaderIntent.SwitchListenSource(
                            if (narration) ListenSource.NARRATION else ListenSource.DEVICE_VOICE,
                        ),
                    )
                },
            ),
        )
    }
    val voicePage: @Composable () -> Unit = {
        VoicesSheet(
            voices = viewState.ttsVoices,
            selectedVoiceId = viewState.selectedTtsVoiceId,
            pendingVoiceId = viewState.pendingTtsVoiceId,
            bookLanguage = viewState.bookLanguage,
            preparingVoicePackage = viewState.preparingTtsVoicePackage,
            preparationProgress = viewState.ttsVoicePreparationProgress,
            failedVoicePackage = viewState.failedTtsVoicePackage,
            packNeededFreeBytes = viewState.ttsVoicePackNeededFreeBytes,
            deletingVoicePackage = viewState.deletingTtsVoicePackage,
            pendingMobileDataPack = viewState.pendingMobileDataPack,
            onConfirmMobileData = { intentDispatcher(ReaderIntent.ConfirmMobileDataDownload) },
            onDeclineMobileData = { intentDispatcher(ReaderIntent.DeclineMobileDataDownload) },
            hasAcceptedSupertonicTerms = viewState.hasAcceptedSupertonicTerms,
            previewingVoiceKey = viewState.ttsPreviewingVoiceId,
            isPreviewPlaying = viewState.isTtsPreviewPlaying,
            isEink = isEink,
            listeningChooser = firstJourney,
            recordedNarration = viewState.isReadAloud,
            usingRecordedNarration = viewState.listenSource == ListenSource.NARRATION,
            onSelectRecordedNarration = { intentDispatcher(ReaderIntent.SwitchListenSource(ListenSource.NARRATION)) },
            onVoiceSelected = { voiceId ->
                intentDispatcher(if (firstJourney) ReaderIntent.ChooseListeningVoice(voiceId) else ReaderIntent.SelectTtsVoice(voiceId))
            },
            onDownloadPackage = { pack -> intentDispatcher(ReaderIntent.DownloadNeuralVoicePackage(pack)) },
            onUpdatePackage = { pack -> intentDispatcher(ReaderIntent.UpdateNeuralVoicePackage(pack)) },
            onDeletePackage = { pack -> intentDispatcher(ReaderIntent.DeleteNeuralVoicePackage(pack)) },
            onRetryPackage = { pack -> intentDispatcher(ReaderIntent.RetryTtsVoicePreparation(pack)) },
            onCancelPreparation = { intentDispatcher(ReaderIntent.CancelTtsVoicePreparation) },
            onAcceptTermsAndDownload = {
                intentDispatcher(ReaderIntent.AcceptSupertonicTermsAndDownload)
            },
            onAcceptTermsAndSelect = { voiceId ->
                intentDispatcher(ReaderIntent.AcceptSupertonicTermsAndSelect(voiceId))
            },
            onPreviewVoice = { voiceId, text -> intentDispatcher(ReaderIntent.PreviewTtsVoice(voiceId, text)) },
            onStopPreview = { intentDispatcher(ReaderIntent.StopTtsPreview) },
            onSpeechServerChanged = { intentDispatcher(ReaderIntent.RefreshTtsVoices) },
            onClose = {
                intentDispatcher(ReaderIntent.ToggleListenSheet)
            },
            onBackToReadAloud = {
                intentDispatcher(ReaderIntent.CloseVoiceSettings)
            },
        )
    }
    val listenBackStack = remember(bookUuid) { ListenPanelBackStack() }
    val backFromListenPage = {
        if (viewState.isVoiceSettingsVisible) intentDispatcher(ReaderIntent.CloseVoiceSettings)
        else intentDispatcher(ReaderIntent.ToggleListenSheet)
    }
    val backFromListen = { listenBackStack.goBack(backFromListenPage) }
    val listeningPanel: @Composable (Boolean) -> Unit = { inPane ->
        ListenPanel(
            state = viewState.listenPanel,
            isEink = isEink,
            onBack = backFromListenPage,
            docked = inPane,
            journey = firstJourney,
            backStack = listenBackStack,
        ) {
            if (viewState.isVoiceSettingsVisible) voicePage() else listenPage()
        }
    }
    val panel: (@Composable () -> Unit)? = when {
        dockedListen -> { { listeningPanel(true) } }
        docked && viewState.bookTab != null -> { { bookPanel(true) } }
        else -> null
    }
    if (showQuickDisplay && !persistentControls) quickDisplay()
    ReaderWindow(
        controls = ReaderControls(
            visible = controlsVisible && !searchActive,
            show = onInteraction,
            toggle = onMiddleTapAction,
            listen = if (firstJourney) onJourneyListen else onListen,
            onReadingBack = when {
                showQuickDisplay -> dismissDisplay
                firstJourney && viewState.isBookSearchVisible -> { { intentDispatcher(ReaderIntent.CloseBookSearch) } }
                firstJourney && viewState.isContentsVisible -> { { intentDispatcher(ReaderIntent.ToggleToc) } }
                viewState.isListenSheetVisible -> backFromListen
                viewState.canGoToListeningPlace -> { { intentDispatcher(ReaderIntent.BackToVoice) } }
                readingReturn != null -> { { intentDispatcher(ReaderIntent.ReturnToReadingPlace) } }
                else -> null
            },
            onListenPanelBack = backFromListen.takeIf { viewState.isListenSheetVisible },
            hold = { windowHeld = it },
            panelPinned = viewState.panelPinned,
            bookPanelAtStart = firstJourney && !dockedListen,
            listeningPanelDocked = dockedListen,
            // Before the toolbar was first shown, the 65 it takes (topObstructionDp below).
            panelTop = topInset + when {
                wideBars != null -> WIDE_TOP_BAR_HEIGHT
                toolbarPx > 0 -> with(density) { toolbarPx.toDp() }
                else -> 65.dp
            },
            // The bottom controls as they show, through their enter and exit; before they were first measured, the 88 they take (768 and 900).
            panelBottom = bottomInset + when {
                wideBars != null -> 0.dp
                readingPanelPx >= 0 -> with(density) { readingPanelPx.toDp() }
                else -> 88.dp
            },
        ),
        intentDispatcher = intentDispatcher,
        panel = panel,
    ) {
    Box(Modifier.fillMaxSize()) {
    Box(
        // The page's own colour, so the top and bottom margins around the page view match it.
        Modifier.fillMaxSize().background(settings.theme.renderedPageColor(appDark = Ember.colors.bg.luminance() < 0.5f, eink = isEink)).statusBarsPadding()
            .listenPanelBackground(viewState.isListenSheetVisible && !dockedListen),
    ) {
        Box(
            // The wide top bar keeps its own band: it never covers the text (design 02-full-window-reader).
            Modifier.fillMaxSize().padding(top = topInset + if (wideBars != null) WIDE_TOP_BAR_HEIGHT else 0.dp, bottom = bottomInset)
                .onSizeChanged {
                    // QA-BUG-2733: one line per viewport change with the inputs that set it, so a re-cut page can be traced.
                    runCatching {
                        Logger.d(tag = "ReaderViewport") {
                            "size ${it.width}x${it.height} listening=${nowPlaying != null} sheet=${viewState.isListenSheetVisible} " +
                                "player=$player mini=$showJourneyMini footer=$journeyInset playerInset=$playerInset strip=$bottomStrip top=$topInset"
                        }
                    }
                    if (readerSize.height != 0 && readerSize.height != it.height && nowPlaying != null) intentDispatcher(ReaderIntent.ViewportResized)
                    if (readerSize != androidx.compose.ui.unit.IntSize.Zero && readerSize != it) intentDispatcher(ReaderIntent.SavedPageViewportChanged)
                    readerSize = it
                }
                .onGloballyPositioned { readerBottomPx = it.boundsInRoot().bottom },
        ) {
            EpubReaderView(
                bookUuid = bookUuid,
                publicationState = publicationState,
                intentDispatcher = intentDispatcher,
                onNavigatorReady = onNavigatorReady,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(vertical = settings.marginVertical.dp)
                    .readerGestures(
                        containerSize = readerSize,
                        detectDoubleTaps = detectDoubleTaps,
                        doubleTapTimeoutMs = settings.doubleTapTimeoutMs,
                        tapNavigationEnabled = settings.tapNavigationEnabled,
                        tapZonesEnabled = !bookController.handlesNativeTaps,
                        onContentTap = savedTapCheck,
                        pressProbe = pagePress,
                        pageStamp = { viewState.currentPosition },
                        onZoomChange = { scale ->
                            // A PDF zooms its pages itself; pinching must not change the text size.
                            if (!viewState.hasTextLayer) return@readerGestures
                            isZooming = true
                            temporaryFontScale = (settings.fontSize * scale).toFloat().coerceIn(0.5f, 3f)
                            onInteraction()
                        },
                        onZoomEnd = { finalScale ->
                            if (!viewState.hasTextLayer) return@readerGestures
                            val newFontSize = (settings.fontSize * finalScale).coerceIn(0.5, 3.0)
                            if (abs(newFontSize - settings.fontSize) > 0.001) {
                                val oldSettings = settings
                                intentDispatcher(ReaderIntent.UpdateSettings(settings.copy(fontSize = newFontSize)))
                                scope.launch {
                                    fontUndoState.currentSnackbarData?.dismiss()
                                    val result = fontUndoState.showSnackbar(
                                        message = snackbarMessage,
                                        actionLabel = undoLabel,
                                        duration = androidx.compose.material3.SnackbarDuration.Short,
                                    )
                                    if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) {
                                        intentDispatcher(ReaderIntent.UpdateSettings(oldSettings))
                                    }
                                }
                            }
                            isZooming = false
                        },
                        onLeftTap = { barsUndo.ran(controlsVisible, lastInteractionTime); onPageTap(pageTapAt(0.0, false)) },
                        onRightTap = { barsUndo.ran(controlsVisible, lastInteractionTime); onPageTap(pageTapAt(1.0, false)) },
                        onMiddleTap = { barsUndo.ran(controlsVisible, lastInteractionTime); onPageTap(pageTapAt(0.5, false)) },
                        tapOnlyMovesBars = { x -> runsBarsTapAtOnce(pageTapAt(x, false)) },
                        onUndoBarsTap = undoBarsTap,
                    )
                    .screenReaderPageTurns(screenReaderOn, viewState) { intentDispatcher(it) },
            )

            if (isZooming) {
                Surface(
                    modifier = Modifier.align(Alignment.Center),
                    color = Ember.colors.surface.copy(alpha = 0.9f),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(
                        text = "${(temporaryFontScale * 100).roundToInt()}%",
                        style = Ember.type.meta.copy(fontSize = 32.sp, lineHeight = 40.sp),
                        color = Ember.colors.ink,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }

            // Both may show: "Back to listening" sits above "Back to where I was", which keeps its place at the bottom.
            // Above the Listen dock while it is up: the pills never sit under it.
            Column(
                modifier = Modifier.align(Alignment.BottomCenter)
                    .padding(bottom = with(density) { controlsLiftPx(readerBottomPx, bottomControlsTopPx).toDp() }),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (listeningReturnPillVisible) {
                    BackToListeningPill(onClick = { intentDispatcher(ReaderIntent.BackToVoice) })
                }
                BackToOriginPill(
                    origin = viewState.jumpOrigin.takeIf {
                        !firstJourney && !findBarOpen && backToOriginShown(it, viewState.returnHistory, chipsVisible = readingPanelVisible && viewState.hasTextLayer)
                    },
                    onClick = { intentDispatcher(ReaderIntent.ReturnToJumpOrigin) },
                    onDismiss = { intentDispatcher(ReaderIntent.DismissOrigin(search = false)) },
                    length = viewState.bookLength,
                )
            }
            if (pageBookmark != null && !controlsVisible && !searchActive) {
                PageRibbon(
                    onClick = { onSaved(SavedAction.OpenDetail(pageBookmark.id)) },
                    modifier = Modifier.align(Alignment.TopEnd).padding(
                        end = 24.dp,
                        top = settings.marginVertical.dp,
                    ),
                )
            }
            saved.selection?.takeIf {
                !editingSelectionMenu && saved.dictionaryEntry == null && saved.lookUp == null && saved.sentence == null &&
                    !saved.selectionTranslationExpanded && saved.selectionNoteDraft == null &&
                    !saved.selectionWordUnavailable && (saved.automaticOpening == null || saved.automaticOpening == SelectionOpening.LookUp) &&
                    viewState.hasTextLayer
            }?.let { selection ->
                SelectionToolbar(
                    selection = selection,
                    definition = saved.definition,
                    xray = saved.xray.takeIf { saved.menuConfig.xray }, // hiding it in Customize menu takes effect at once
                    speakWord = saved.speakWord.toSpeakUi(),
                    pageTopDp = settings.marginVertical.toFloat(),
                    bottomObstructionDp = with(density) { controlsLiftPx(readerBottomPx, bottomControlsTopPx).toDp().value },
                    topObstructionDp = if (controlsVisible && !searchActive && wideBars == null) 65f else 0f, // the wide bar has its own band
                    isDarkPage = settings.theme.isDarkPage(Ember.colors.bg.luminance() < 0.5f),
                    onSaved = onSaved,
                    modifier = Modifier.matchParentSize(),
                    readFromHere = saved.canReadFromHere,
                    translate = saved.translateOffered,
                    sentence = saved.sentenceOffered,
                    thisIs = viewState.castStatus is CastStatus.Ready,
                    fixPronunciation = viewState.bookType == BookType.EBOOK && pronunciationWordOf(selection.text.quote) != null,
                    askBook = true,
                    config = saved.menuConfig.copy(preview = saved.menuConfig.previewWithInlineTranslation(saved.languageModeAvailable)),
                    automaticOpening = saved.automaticOpening,
                    previewTranslation = saved.previewTranslation,
                    onCustomize = { openingBeforeSelectionMenuEdit = saved.menuConfig.opening },
                )
            }
        }


        // Persistent progress strip / mini player. Always composed (under the overlay) so the
        // reader keeps a constant size when the controls toggle.
        if (hasTopStrip) {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(Ember.colors.surface)
                    .onSizeChanged { topBarPx = it.height }
                    .then(stripVisibility),
            ) {
                if (journeyPositionOnTop) ReaderJourneyFooter(
                    chapterPage = journeyPositionLine,
                    bookPercent = progressWords.bookPercentLabel(),
                    showHint = false, returnPlace = null, returned = null, onReturn = {}, onStay = {},
                ) else AnimatedProgressBar(
                    settings = settings,
                    areControlsVisible = controlsVisible,
                    position = ProgressBarPosition.TOP,
                    lastKnownPosition = currentPosition,
                    chapterTitle = chapterTitle,
                    chapterReadingTimeInfo = viewState.chapterReadingTimeInfo,
                    chapterInfo = viewState.chapterInfo,
                    bookPage = viewState.bookPage,
                    currentTime = progressBarTime,
                    audioStatus = stripAudioLabel(nowPlaying?.stripLabel, nowPlaying?.miniLabel),
                    panelShown = readingPanelVisible && !scrubberOwnsPosition,
                    bookmarkTicks = saved.bookmarkTicks,
                    bookLength = viewState.bookLength,
                )
            }
        }
        AnimatedVisibility(
            visible = (persistentControls || controlsVisible && !searchActive) && !penActive,
            enter = if (isEink) EnterTransition.None else topBarEnter(barsFadeDelay),
            exit = if (isEink) ExitTransition.None else topBarExit(barsFadeDelay),
            modifier = Modifier.align(Alignment.TopCenter).padding(top = topInset)
                .then(if (isWebPlatform()) Modifier.onSizeChanged { if (it.height > 0) toolbarPx = it.height } else Modifier) // panelTop: the web's only
                .hoverable(controlsHover).onFocusChanged { toolbarFocused = it.hasFocus },
        ) {
            if (wideBars != null) {
                ReaderWideTopBar(
                    bookTitle = viewState.bookTitle,
                    chapterTitle = chapterTitle,
                    isBookmarked = pageBookmark != null,
                    onBack = { intentDispatcher(ReaderIntent.Close) },
                    onBookmark = {
                        onInteraction()
                        onSaved(SavedAction.ToggleBookmark)
                    },
                    onContents = { intentDispatcher(ReaderIntent.ToggleToc) },
                    onSearch = { intentDispatcher(ReaderIntent.ToggleBookSearch) },
                    onListen = if (firstJourney) onJourneyListen else onListen,
                    onDisplay = onDisplay,
                    onFullScreen = wideBars,
                    hasTextLayer = viewState.hasTextLayer,
                    firstJourney = firstJourney,
                    displayPopover = quickDisplay.takeIf { showQuickDisplay },
                    onPen = onPen,
                    recap = { com.retro99.reader.ui.recap.ReaderRecapPill(bookUuid, compact = true) },
                    onOpenDetails = LocalReaderOpenDetails.current,
                )
            } else ReaderOverlayToolbar(
                recap = { compact -> com.retro99.reader.ui.recap.ReaderRecapPill(bookUuid, compact = compact) },
                bookTitle = viewState.bookTitle,
                bookAuthor = if (band) "" else viewState.bookAuthor, // sideways the top bar is one line
                isBookmarked = pageBookmark != null,
                onBack = { intentDispatcher(ReaderIntent.Close) },
                onBookmark = {
                    onInteraction()
                    onSaved(SavedAction.ToggleBookmark)
                },
                onPen = onPen,
                band = band,
                surface = readerChromeSurface(settings.theme),
                onOpenDetails = LocalReaderOpenDetails.current,
            )
        }

        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().imePadding()) {
            ReaderMessageHost(viewState, intentDispatcher, fontUndoState)
            Column(Modifier.fillMaxWidth().onGloballyPositioned { bottomControlsTopPx = it.boundsInRoot().top }) {
            if (findBarOpen) {
                ReaderFindBar(viewState, { intentDispatcher(it) },
                    Modifier.then(if (!hasBottomBar) Modifier.navigationBarsPadding() else Modifier))
            }
            val panelUi: @Composable () -> Unit = {
            AnimatedVisibility(
                visible = readingPanelVisible,
                enter = if (isEink) EnterTransition.None else bottomPanelEnter(barsFadeDelay),
                exit = if (isEink) ExitTransition.None else bottomPanelExit(barsFadeDelay),
                modifier = Modifier
                    .then(
                        if (hasBottomBar) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier,
                    )
                    .hoverable(controlsHover)
                    .onFocusChanged { panelFocused = it.hasFocus }
                    .pointerInput(Unit) {
                        var total = 0f
                        detectVerticalDragGestures(
                            onDragStart = { total = 0f },
                            onVerticalDrag = { _, delta -> total += delta },
                            onDragEnd = { if (total > SWIPE_HIDE_THRESHOLD_PX) controlsVisible = false },
                        )
                    }
                    // panelBottom: the web's only. Outside the shrink, so it sees each frame of the animation.
                    .then(if (isWebPlatform()) Modifier.onSizeChanged { readingPanelPx = it.height } else Modifier),
            ) {
                // The animation's layout leaves with its content, so it never measures 0 itself.
                if (isWebPlatform()) DisposableEffect(Unit) { onDispose { readingPanelPx = 0 } }
                ReaderReadingPanel(
                    // One Play at a time: the Listen sheet, when open, is the player (P1 #1).
                    dock = dockUi.takeUnless { firstJourney || viewState.isListenSheetVisible },
                    dockFocus = dockFocus,
                    scrubber = scrubberUi.takeUnless { firstJourney && isEink },
                    firstJourney = firstJourney,
                    isEink = isEink,
                    onContents = { intentDispatcher(ReaderIntent.ToggleToc) },
                    onSearch = { intentDispatcher(ReaderIntent.ToggleBookSearch) },
                    onPlay = {
                        if (dockHasTransport) intentDispatcher(ReaderIntent.TogglePlayback)
                        else if (isNarrationSource && viewState.isReadAloud || !isNarrationSource && viewState.isTtsReadAloud) {
                            intentDispatcher(ReaderIntent.StartListening(viewState.listenSource))
                        } else {
                            val askToRead = dockPlayAlsoAsksToRead(nowPlaying != null, false, !isNarrationSource)
                            onListen()
                            guide.event("play")
                            if (askToRead) intentDispatcher(ReaderIntent.StartListening(viewState.listenSource))
                        }
                    },
                    onOpenListen = if (firstJourney) onJourneyListen else {
                        { if (nowPlaying != null) openAudioSheetBy("onOpenListen") else onListen() }
                    },
                    onFix = { phoneVoice?.let { intentDispatcher(ReaderIntent.SelectTtsVoice(it.id)) } },
                    onDisplay = onDisplay,
                    onSeek = onSeekBook,
                    returnHistory = viewState.returnHistory,
                    bookLength = viewState.bookLength,
                    onReturnBack = { intentDispatcher(ReaderIntent.ReturnBack) },
                    onReturnForward = { intentDispatcher(ReaderIntent.ReturnForward) },
                    hasTextLayer = viewState.hasTextLayer,
                    onInteraction = onInteraction,
                    onScrubbing = { scrubbing = it },
                    miniPlayerTop = { miniPlayerTopPx.takeIf { nowPlaying != null && showJourneyMini && !bookSheetOwnsMini } },
                    band = band,
                )
            }
            }

            val bottomUi: @Composable () -> Unit = {
            if (nowPlaying != null && showJourneyMini && !bookSheetOwnsMini) {
                Box(
                    Modifier.fillMaxWidth().height(LISTENING_JOURNEY_MINI_PLAYER_HEIGHT),
                    contentAlignment = Alignment.Center,
                ) {
                    ReaderMiniPlayer(
                        nowPlaying = nowPlaying,
                        onOpen = { openAudioSheetBy("miniPlayerBar") },
                        onPlayPause = { intentDispatcher(ReaderIntent.TogglePlayback) },
                        onBackToVoice = { intentDispatcher(ReaderIntent.BackToVoice) },
                        journey = true,
                        openFocus = miniPlayerFocus,
                        modifier = Modifier.onGloballyPositioned { miniPlayerTopPx = it.positionInWindow().y },
                    )
                }
            } else if (isWebPlatform() && !firstJourney) {
                Box(Modifier.fillMaxWidth().then(if (firstJourney) Modifier else Modifier.navigationBarsPadding()).height(WEB_BOTTOM_BAND), contentAlignment = Alignment.Center) {
                    if (nowPlaying != null && player == ListenPlayer.BAR) {
                        WebListenBar(
                            nowPlaying = nowPlaying,
                            colors = listenBarColors(settings.theme, appDark = Ember.colors.bg.luminance() < 0.5f, isEink = isEink),
                            onPrevious = { intentDispatcher(ReaderIntent.SkipBackward()) },
                            onPlayPause = { intentDispatcher(ReaderIntent.TogglePlayback) },
                            onNext = { intentDispatcher(ReaderIntent.SkipForward()) },
                            onOpen = { openAudioSheetBy("listenBar") },
                            onVoices = { intentDispatcher(ReaderIntent.OpenVoiceSettings) },
                            onStop = { intentDispatcher(ReaderIntent.StopListening) },
                            onBackToVoice = { intentDispatcher(ReaderIntent.BackToVoice) },
                            offersBackToVoice = miniPlayerOffersBackToVoice(
                                nowPlaying.isAwayFromVoice, wideBars != null && listeningReturnPillVisible,
                            ),
                        )
                    } else if (!firstJourney && webBandFooter(settings) && !scrubberOwnsPosition) {
                        AnimatedProgressBar(
                            settings = settings,
                            areControlsVisible = webBandControlsVisible(settings, controlsVisible),
                            position = ProgressBarPosition.BOTTOM,
                            lastKnownPosition = currentPosition,
                            chapterTitle = chapterTitle,
                            chapterReadingTimeInfo = viewState.chapterReadingTimeInfo,
                            chapterInfo = viewState.chapterInfo,
                            bookPage = viewState.bookPage,
                            currentTime = progressBarTime,
                            audioStatus = null,
                            bookmarkTicks = saved.bookmarkTicks,
                            bookLength = viewState.bookLength,
                            wide = wideBars != null,
                        )
                    }
                }
            } else if (!firstJourney && !isWebPlatform() && hasBottomBar && (nowPlaying != null || hasBottomStrip)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .background(Ember.colors.surface)
                        .then(if (firstJourney) Modifier else Modifier.navigationBarsPadding()),
                ) {
                    Column {
                        // The now-playing card replaces the mini player while the controls are shown, and the
                        // sheet replaces both: out of the tree, so a screen reader finds one Play (P1 #1).
                        if (nowPlaying != null && player == ListenPlayer.MINI && !findBarOpen) {
                            ReaderMiniPlayer(
                                nowPlaying = nowPlaying,
                                onOpen = { openAudioSheetBy("miniPlayerSheetless") },
                                onPlayPause = { intentDispatcher(ReaderIntent.TogglePlayback) },
                                onStop = { intentDispatcher(ReaderIntent.StopListening) },
                                onBackToVoice = { intentDispatcher(ReaderIntent.BackToVoice) },
                                offersBackToVoice = miniPlayerOffersBackToVoice(nowPlaying.isAwayFromVoice, pillDrawn),
                            )
                        }
                        if (hasBottomStrip) {
                            Box(Modifier.onSizeChanged { bottomStripPx = it.height }.then(stripVisibility)) {
                                AnimatedProgressBar(
                                    settings = settings,
                                    areControlsVisible = controlsVisible,
                                    position = ProgressBarPosition.BOTTOM,
                                    lastKnownPosition = currentPosition,
                                    chapterTitle = chapterTitle,
                                    chapterReadingTimeInfo = viewState.chapterReadingTimeInfo,
                                    chapterInfo = viewState.chapterInfo,
                                    bookPage = viewState.bookPage,
                                    currentTime = progressBarTime,
                                    audioStatus = stripAudioLabel(nowPlaying?.stripLabel, nowPlaying?.miniLabel),
                                    panelShown = readingPanelVisible && !scrubberOwnsPosition,
                                    bookmarkTicks = saved.bookmarkTicks,
                                    bookLength = viewState.bookLength,
                                    wide = false,
                                )
                            }
                        }
                    }
                }
            }
            }
            // Sideways the band lies over the footer strip, which it replaces while the controls are up: one band, not two.
            if (band && !firstJourney) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) { bottomUi(); panelUi() }
            else {
                if (firstJourney) bottomUi()
                panelUi()
                if (journeyFooter || persistentControls || firstJourney && nowPlaying != null) {
                    Column(
                        Modifier.fillMaxWidth().background(Ember.colors.surface)
                            .navigationBarsPadding()
                            .onSizeChanged { journeyFooterPx = (it.height - if (isWebPlatform()) navigationBottomPx else 0).coerceAtLeast(0) },
                    ) {
                        guide.HintSlot("rd-zones")
                        if (saved.selection == null) guide.HintSlot("rd-highlight")
                        if (persistentControls && !isEink && scrubberUi != null) {
                            ReaderScrubber(
                                scrubberUi.progress, scrubberUi.start, scrubberUi.end, scrubberUi.state, onSeekBook,
                                modifier = Modifier.centredMaxWidth(contentMaxWidth).align(Alignment.CenterHorizontally),
                                onInteraction = onInteraction, onScrubbing = { scrubbing = it },
                                returnDot = scrubberUi.returnDot, chapterTicks = scrubberUi.chapterTicks, partTicks = scrubberUi.partTicks,
                                scrub = scrubberUi.drag,
                            )
                        }
                        ReaderJourneyFooter(
                            chapterPage = journeyPositionLine.takeIf {
                                showStrip && !journeyPositionOnTop && (persistentControls || readingReturn == null)
                            },
                            bookPercent = progressWords.bookPercentLabel().takeIf {
                                showStrip && !journeyPositionOnTop && (persistentControls || readingReturn == null)
                            },
                            showHint = viewState.showReadingControlsHint && !persistentControls && !guideTeachesZones,
                            returnPlace = readingReturn,
                            returned = returned,
                            onReturn = { intentDispatcher(ReaderIntent.ReturnToReadingPlace) },
                            onStay = { intentDispatcher(ReaderIntent.StayAtReadingPlace) },
                        )
                    }
                }
                if (!firstJourney) bottomUi()
            }
            }
        }

        // Last, so it sits over the progress strip.
        if (penActive && penMode != null) PenToolbar(penMode, Modifier.align(Alignment.BottomCenter))
    }
        if (!dockedListen) listeningPanel(false)
    }
    }

    if (announceContinuedPlayback) {
        Box(Modifier.size(1.dp).semantics {
            contentDescription = closeAnnouncement
            liveRegion = LiveRegionMode.Polite
        })
    }

    if (viewState.bookTab != null && !docked) bookPanel(false)

    viewState.chapterAudioExport?.let { export ->
        ChapterAudioExportDialog(
            state = export,
            onCancel = { intentDispatcher(ReaderIntent.CloseChapterAudioExport) },
            onSave = { intentDispatcher(ReaderIntent.SaveChapterAudioExport) },
        )
    }

    if (editingSelectionMenu) {
        // Arm the current reader before the dialog takes native focus, including after process restoration.
        // A recreated composition keeps the editor open. Only an explicit dismissal releases the selection.
        DisposableEffect(bookUuid) {
            onSaved(SavedAction.SetSelectionMenuEditing(true))
            onDispose { }
        }
        SelectionMenuEditor(onDismiss = {
            val openingBeforeEdit = openingBeforeSelectionMenuEdit
            openingBeforeSelectionMenuEdit = null
            onSaved(SavedAction.SetSelectionMenuEditing(false, openingBeforeEdit))
        })
    }

    ReaderSavedHost(
        saved = saved,
        onSaved = onSaved,
        isDarkPage = settings.theme.isDarkPage(Ember.colors.bg.luminance() < 0.5f),
        marginHorizontalDp = settings.marginHorizontal,
        scroll = settings.scrollMode == true,
        bookTitle = viewState.bookTitle,
        bookAuthor = viewState.bookAuthor,
        bookCoverUrl = viewState.bookCoverUrl,
        bookLanguage = viewState.bookLanguage,
        bookLength = viewState.bookLength,
        positionEntries = com.retro99.saved.ui.savedPositionEntries(viewState.bookSearchReadingOrder, viewState.chapterStartProgressions, viewState.bookLength?.positions),
        clipRequest = com.retro99.saved.ui.QuoteClipRequest(
            text = "",
            voiceId = viewState.selectedTtsVoiceId,
            rate = settings.ttsRate,
            pitch = settings.ttsPitch,
            language = viewState.bookLanguage,
        ),
    )

    if (viewState.pronunciation.visible) {
        PronunciationSheet(viewState.pronunciation) { action -> intentDispatcher(ReaderIntent.Pronunciation(action)) }
    }

    if (viewState.isChapterAudioQueueVisible) {
        ChapterAudioQueueSheet(
            ui = chapterAudioQueueUi(
                bookStorageEnabled = LocalCloudBookStorageEnabled.current,
                entries = viewState.chapterAudioQueue,
                running = (viewState.chapterPreparation as? TtsChapterPreparationState.Running)
                    ?.let { running ->
                        ChapterAudioQueueProgress(
                            done = running.done,
                            total = running.total,
                            remainingMs = running.remainingMs,
                        )
                    },
                runningChapterHref = (viewState.chapterPreparation as? TtsChapterPreparationState.Running)
                    ?.chapterHref,
                runningBookId = (viewState.chapterPreparation as? TtsChapterPreparationState.Running)?.bookId,
                pause = viewState.preparationPause,
                deviceName = viewState.preparationDeviceName,
            ),
            isEink = isEink,
            actions = ChapterAudioQueueActions(
                onDismiss = { intentDispatcher(ReaderIntent.ToggleChapterAudioQueue) },
                onStop = { jobId -> intentDispatcher(ReaderIntent.StopInChapterAudioQueue(jobId)) },
                onRemove = { jobId -> intentDispatcher(ReaderIntent.RemoveFromChapterAudioQueue(jobId)) },
                onClear = { intentDispatcher(ReaderIntent.ClearChapterAudioQueue) },
            ),
        )
    }
    if (viewState.pendingMobileDataChapterDownload != null) {
        ChapterMobileDataDialog(
            onConfirm = { intentDispatcher(ReaderIntent.ConfirmMobileDataDownload) },
            onDecline = { intentDispatcher(ReaderIntent.DeclineMobileDataDownload) },
        )
    }
    if (viewState.isCastVoicesVisible) {
        CastVoicesSheet(
            status = viewState.castStatus,
            roster = viewState.castRoster,
            voices = viewState.castVoiceChoices,
            allVoices = viewState.ttsVoices,
            previewingVoiceKey = viewState.ttsPreviewingVoiceId,
            isPreviewPlaying = viewState.isTtsPreviewPlaying,
            isEink = isEink,
            onPick = { characterId, voiceId -> intentDispatcher(ReaderIntent.PickCastVoice(characterId, voiceId)) },
            onPreview = { voiceId, text -> intentDispatcher(ReaderIntent.PreviewTtsVoice(voiceId, text)) },
            onStopPreview = { intentDispatcher(ReaderIntent.StopTtsPreview) },
            onClose = { intentDispatcher(ReaderIntent.HideCastVoices) },
        )
    }
    viewState.castThisIs?.let { thisIs ->
        CastThisIsSheet(
            state = thisIs,
            roster = viewState.castRoster,
            isEink = isEink,
            onChoose = { characterId, newName -> intentDispatcher(ReaderIntent.ChooseCastSpeaker(characterId, newName)) },
            onClose = { intentDispatcher(ReaderIntent.DismissCastThisIs) },
        )
    }
    viewState.arturOffer?.let { offer ->
        ArturOfferSheet(
            offer = offer,
            onDownload = { intentDispatcher(ReaderIntent.AnswerArturOffer(ArturOfferAnswer.Download)) },
            onDecline = { intentDispatcher(ReaderIntent.AnswerArturOffer(ArturOfferAnswer.Decline)) },
            onDismiss = { intentDispatcher(ReaderIntent.AnswerArturOffer(ArturOfferAnswer.Dismiss)) },
        )
    }

}

@Composable
internal fun ReaderOverlayToolbar(
    bookTitle: String,
    bookAuthor: String,
    isBookmarked: Boolean,
    onBack: () -> Unit,
    onBookmark: () -> Unit,
    modifier: Modifier = Modifier,
    /** Starts pen mode; null where the page cannot be drawn on. */
    onPen: (() -> Unit)? = null,
    recap: @Composable (compact: Boolean) -> Unit = {},
    /** The bar's colour: the page's own, so there is no seam under the status bar (QA-BUG-2452). */
    surface: Color = Ember.colors.surface,
    /** A short window: the bar is 48dp high, one line (QA-BUG-2292). */
    band: Boolean = false,
    /** Opens the book's details page from the title; null leaves the title plain text. */
    onOpenDetails: (() -> Unit)? = null,
) {
    val ink = chromeInk(surface, Ember.style.isEink)
    CompositionLocalProvider(LocalEmberColors provides ink.colors) {
        val colors = Ember.colors
        Column(modifier.fillMaxWidth().background(surface)) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // Below 360dp the pill drops its label so the title keeps its column.
                val compact = maxWidth < 360.dp
                EmberTopBar(
                    title = bookTitle,
                    subtitle = bookAuthor.ifBlank { null },
                    titleStyle = Ember.type.bookTitle,
                    containerColor = surface,
                    applyStatusBarInset = false,
                    horizontalPadding = if (Ember.dense) 8.dp else 4.dp, // glyph boxes on 16 at both ends, dense (40) or not (48)
                    titleStartPadding = 4.dp,
                    minHeight = if (band) 48.dp else null,
                    titleMaxLines = if (compact && !band) 2 else 1, // QA-BUG-2383: a narrow title wraps instead of ending in dots
                    onBack = onBack,
                    onTitleClick = onOpenDetails,
                    titleClickLabel = onOpenDetails?.let { stringResource(StringRes.reader_book_details) },
                    actions = {
                        recap(compact)
                        Spacer(Modifier.width(4.dp))
                        if (onPen != null) {
                            IconButton(onClick = onPen, modifier = Modifier.size(if (Ember.dense) 40.dp else 48.dp)) {
                                Icon(
                                    imageVector = Icons.Filled.Edit,
                                    contentDescription = stringResource(StringRes.reader_pen_open),
                                    tint = colors.ink,
                                )
                            }
                        }
                        IconButton(
                            onClick = onBookmark,
                            modifier = Modifier.size(if (Ember.dense) 40.dp else 48.dp),
                        ) {
                            Icon(
                                imageVector = if (isBookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                                contentDescription = stringResource(
                                    if (isBookmarked) StringRes.saved_remove_bookmark else StringRes.saved_bookmark_this_page,
                                ),
                                tint = if (isBookmarked) colors.accentText else colors.ink,
                            )
                        }
                    },
                )
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
        }
    }
}

/** Everything the now-playing card and mini-player need, resolved to display strings. */
internal data class NowPlayingUi(
    val isNarration: Boolean,
    val title: String,
    val subtitle: String,
    val miniLabel: String,
    val stripLabel: String,
    val progress: Float,
    /** Reading is on: the button shows Pause ([ReaderViewState.isTransportOn]). */
    val isPlaying: Boolean,
    /** On but nothing audible yet: the button adds a busy ring ([ReaderViewState.isAwaitingAudio]). */
    val isLoading: Boolean,
    val description: String,
    /** The web Listen bar's pills: "1.25", and the device voice's name (null for narration). */
    val speed: String = "",
    val voice: String? = null,
    /** The page was turned away from the voice: offer "Back to the voice" (RA-13). */
    val isAwayFromVoice: Boolean = false,
    /** "Pauses in 14:32" while a sleep timer runs, for the web bar (report P2). */
    val sleepLabel: String? = null,
    val returnLabel: String? = null,
    val returnAccessibilityLabel: String? = null,
)

/** The scrubber's words and place; null leaves it out (a PDF, a comic, no position yet). */
internal data class ScrubberUi(
    val progress: Float,
    val start: String,
    val end: String,
    val state: String,
    val returnDot: Float? = null,
    val chapterTicks: List<Double> = emptyList(),
    val partTicks: List<Double> = emptyList(),
    val drag: ScrubDragInfo? = null,
)

/**
 * The reader's bottom chrome. EPUB shows Contents, Search, Display and Listen with a book scrubber.
 * The labels and colors stay the same while listening.
 */
@Composable
internal fun ReaderReadingPanel(
    dock: ListenDockUi?,
    isEink: Boolean,
    onContents: () -> Unit,
    onSearch: () -> Unit,
    onPlay: () -> Unit,
    onOpenListen: () -> Unit,
    onFix: () -> Unit,
    onDisplay: () -> Unit,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
    scrubber: ScrubberUi? = null,
    /** False for PDF and comics: no search, listening or text settings (BookKind). */
    hasTextLayer: Boolean = true,
    /** "Ask this book"; null leaves the tile out. */
    onAsk: (() -> Unit)? = null,
    /** Any use of the dock or the scrubber: the reader's idle clock starts over. */
    onInteraction: () -> Unit = {},
    /** True while a finger is on the scrubber: the controls stay up. */
    onScrubbing: (Boolean) -> Unit = {},
    dockFocus: FocusRequester? = null,
    /** Window y of a mini player card above the scrubber (the journey one), when showing; the dock's own top is measured here. */
    miniPlayerTop: () -> Float? = { null },
    /** The return dot's history (R3): "Back to page N" under the scrubber after a jump. */
    returnHistory: ReturnHistory = ReturnHistory(),
    bookLength: com.retro99.books.domain.BookLength? = null,
    onReturnBack: () -> Unit = {},
    onReturnForward: () -> Unit = {},
    /** A short window (a phone sideways): one band of play, the four tools as icons and a read-only progress line (QA-BUG-2292, 2379). */
    band: Boolean = false,
    firstJourney: Boolean = false,
) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    var dockTop by remember { mutableStateOf<Float?>(null) }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(if (isEink) Modifier.border(2.dp, colors.line, shape) else Modifier.shadow(2.dp, shape)),
        shape = shape,
        color = colors.surface,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // Wide windows: the dock and the tiles in a centred reading-column row; the panel stays full width.
                .then(
                    if (LocalWindowWidthClass.current == WindowWidthClass.Compact) Modifier
                    else Modifier.centredMaxWidth(contentMaxWidth),
                )
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = if (band) 4.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(if (band) 0.dp else 10.dp),
        ) {
            if (band && !firstJourney) {
                ReaderBandContent(dock, scrubber, hasTextLayer, isEink, onContents, onSearch, onAsk, onDisplay, onPlay, onOpenListen, onInteraction, dockFocus, returnHistory, bookLength, onReturnBack, onReturnForward)
                return@Column
            }
            if (dock != null && hasTextLayer) {
                ListenDock(dock, isEink = isEink, onPlay = onPlay, onOpen = onOpenListen, onFix = onFix, onInteraction = onInteraction, openFocus = dockFocus, modifier = Modifier.onGloballyPositioned { dockTop = it.positionInWindow().y })
            }
            if (scrubber != null && hasTextLayer) {
                ReaderScrubber(scrubber.progress, scrubber.start, scrubber.end, scrubber.state, onSeek, onInteraction = onInteraction, onScrubbing = onScrubbing, returnDot = scrubber.returnDot, chapterTicks = scrubber.chapterTicks, partTicks = scrubber.partTicks, scrub = scrubber.drag, playerTop = { dockTop.takeIf { dock != null } ?: miniPlayerTop() })
            }
            if (hasTextLayer && !firstJourney) {
                ReturnChips(returnHistory, bookLength, onBack = onReturnBack, onForward = onReturnForward, onInteraction = onInteraction)
            }
            val guideEvents = LocalGuideEvents.current
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                ReaderToolTile(
                    label = stringResource(StringRes.reader_overlay_contents),
                    icon = { Icon(Icons.AutoMirrored.Filled.List, null) },
                    onClick = { guideEvents.event("toc"); onContents() },
                    isEink = isEink,
                    modifier = Modifier.weight(1f).tipAnchor("toc"),
                )
                if (hasTextLayer) {
                    ReaderToolTile(
                        label = stringResource(StringRes.reader_overlay_search),
                        icon = { Icon(Icons.Default.Search, null) },
                        onClick = onSearch,
                        isEink = isEink,
                        modifier = Modifier.weight(1f),
                    )
                    onAsk?.let {
                        ReaderToolTile(
                            label = stringResource(StringRes.ask_tile),
                            description = stringResource(StringRes.ask_tile_description),
                            icon = { Icon(Icons.Default.AutoAwesome, null) },
                            onClick = it,
                            isEink = isEink,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    ReaderToolTile(
                        label = stringResource(StringRes.reader_overlay_display),
                        icon = { Text("Aa", style = Ember.type.cardTitle, color = colors.ink, modifier = Modifier.noSessionReplay().clearAndSetSemantics {}) },
                        onClick = { guideEvents.event("look"); onDisplay() },
                        isEink = isEink,
                        modifier = Modifier.weight(1f).tipAnchor("look"),
                    )
                    if (firstJourney) ReaderToolTile(
                        label = stringResource(StringRes.reader_overlay_listen),
                        icon = { Icon(Icons.Default.Headphones, null) },
                        onClick = onOpenListen,
                        isEink = isEink,
                        modifier = Modifier.weight(1f).tipAnchor("listen").then(dockFocus?.let { Modifier.focusRequester(it) } ?: Modifier),
                    )
                }
            }
        }
    }
}

/** The sideways band's one row: the Listen dock's play and words, then the tools as 48dp icons, over a read-only progress line. */
@Composable
private fun ReaderBandContent(
    dock: ListenDockUi?,
    scrubber: ScrubberUi?,
    hasTextLayer: Boolean,
    isEink: Boolean,
    onContents: () -> Unit,
    onSearch: () -> Unit,
    onAsk: (() -> Unit)?,
    onDisplay: () -> Unit,
    onPlay: () -> Unit,
    onOpenListen: () -> Unit,
    onInteraction: () -> Unit,
    dockFocus: FocusRequester?,
    returnHistory: ReturnHistory,
    bookLength: com.retro99.books.domain.BookLength?,
    onReturnBack: () -> Unit,
    onReturnForward: () -> Unit,
) {
    val colors = Ember.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (dock != null && hasTextLayer) {
            ListenPlayerRow(
                kind = com.retro99.books.domain.model.BookType.EBOOK,
                title = dock.line.title,
                state = dock.line.text,
                isPlaying = dock.isPlaying,
                isLoading = dock.isLoading,
                isEink = isEink,
                playLabel = dock.playLabel,
                announceState = dock.line.state != ListenState.PLAYING && dock.line.state != ListenState.OFFLINE,
                failed = dock.line.state == ListenState.ERROR,
                verticalPadding = 4.dp,
                onPlay = { onInteraction(); onPlay() },
                onOpen = { onInteraction(); onOpenListen() },
                openFocus = dockFocus,
                modifier = Modifier.weight(1f),
            )
        } else Spacer(Modifier.weight(1f))
        ReaderToolTile(
            label = stringResource(StringRes.reader_overlay_contents),
            icon = { Icon(Icons.AutoMirrored.Filled.List, null) },
            onClick = onContents, isEink = isEink, iconOnly = true,
        )
        if (hasTextLayer) {
            ReaderToolTile(
                label = stringResource(StringRes.reader_overlay_search),
                icon = { Icon(Icons.Default.Search, null) },
                onClick = onSearch, isEink = isEink, iconOnly = true,
            )
            onAsk?.let {
                ReaderToolTile(
                    label = stringResource(StringRes.ask_tile),
                    description = stringResource(StringRes.ask_tile_description),
                    icon = { Icon(Icons.Default.AutoAwesome, null) },
                    onClick = it, isEink = isEink, iconOnly = true,
                )
            }
            ReaderToolTile(
                label = stringResource(StringRes.reader_overlay_display),
                icon = { Text("Aa", style = Ember.type.cardTitle, color = colors.ink, modifier = Modifier.noSessionReplay().clearAndSetSemantics {}) },
                onClick = onDisplay, isEink = isEink, iconOnly = true,
            )
        }
    }
    // After a jump the "Back to page N" chip shows above the line; it adds height only then.
    if (hasTextLayer) ReturnChips(returnHistory, bookLength, onBack = onReturnBack, onForward = onReturnForward, onInteraction = onInteraction)
    // Read-only: a touch near it cannot move the book (QA-BUG-2379).
    if (scrubber != null && hasTextLayer) ProgressLine(scrubber.progress, isEink, Modifier.padding(horizontal = 4.dp, vertical = 6.dp))
}

/** Thin read-only progress line (3dp; outlined on e-ink). */
@Composable
internal fun ProgressLine(progress: Float, isEink: Boolean, modifier: Modifier = Modifier) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(2.dp)
    Box(
        modifier
            .fillMaxWidth()
            .height(3.dp)
            .clipFill(colors.track, shape)
            .then(if (isEink) Modifier.border(1.dp, colors.line, shape) else Modifier),
    ) {
        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(3.dp).background(colors.accent))
    }
}

@Composable
internal fun ReaderToolTile(
    label: String,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
    isEink: Boolean,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    isActive: Boolean = false,
    /** What a screen reader says in place of [label]. */
    description: String? = null,
    /** The sideways band: the icon alone in a 48dp square, named for a screen reader by [label]. */
    iconOnly: Boolean = false,
) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(16.dp)
    val tint = if (isActive && isEink) colors.surface else if (isActive) colors.accentText else colors.ink
    Column(
        modifier = modifier
            .then(if (iconOnly) Modifier.size(48.dp) else Modifier.heightIn(min = 60.dp))
            .clipFill(
                when {
                    isActive && isEink -> colors.ink
                    isActive -> colors.navActive
                    isEink -> colors.surface
                    else -> colors.bg
                },
                shape,
            )
            .then(if (isEink) Modifier.border(1.5.dp, colors.line, shape) else Modifier)
            .combinedClickable(role = Role.Button, onLongClickLabel = onLongClickLabel, onLongClick = onLongClick, onClick = onClick)
            .then(
                if (description != null || iconOnly) Modifier.semantics(mergeDescendants = true) { contentDescription = description ?: label }
                else Modifier,
            )
            .padding(vertical = if (iconOnly) 0.dp else 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(25.dp), contentAlignment = Alignment.Center) {
            CompositionLocalProvider(LocalContentColor provides tint) { icon() }
        }
        // Four tiles share a row: at large font scales shrink to fit instead of clipping.
        if (!iconOnly) Text(label, color = tint, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
            autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 13.sp))
    }
}

/**
 * Shared mini-player: sits under the persistent reader and as the footer of the Contents, Search
 * and Display sheets so playback stays controllable while a sheet is open.
 */
@Composable
internal fun ReaderMiniPlayer(
    nowPlaying: NowPlayingUi,
    onOpen: () -> Unit,
    onPlayPause: () -> Unit,
    modifier: Modifier = Modifier,
    onStop: (() -> Unit)? = null,
    onBackToVoice: () -> Unit = {},
    /** False while the "Back to listening" pill is up: two buttons for one return (QA-BUG-0709). */
    offersBackToVoice: Boolean = nowPlaying.isAwayFromVoice,
    journey: Boolean = false,
    openFocus: FocusRequester? = null,
) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(20.dp)
    val shell = if (journey) {
        modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 12.dp)
            .border(if (Ember.style.isEink) 2.dp else 1.dp, colors.line, shape)
    } else modifier.fillMaxWidth()
    Surface(
        modifier = shell,
        color = colors.surface,
        shape = if (journey) shape else RectangleShape,
        shadowElevation = if (journey && !Ember.style.isEink) 8.dp else 0.dp,
    ) {
        Column(if (journey) Modifier else Modifier.navigationBarsPadding()) {
            ProgressLine(nowPlaying.progress, Ember.style.isEink)
            ListenPlayerRow(
                kind = if (nowPlaying.isNarration) BookType.READALOUD else BookType.EBOOK,
                title = nowPlaying.title,
                state = nowPlaying.miniLabel,
                isPlaying = nowPlaying.isPlaying,
                isLoading = nowPlaying.isLoading,
                announceState = journey || !nowPlaying.isPlaying,
                onPlay = onPlayPause,
                onOpen = onOpen,
                openFocus = openFocus,
                openLabel = stringResource(if (journey) StringRes.reader_listening_open_player else StringRes.listen_dock_open),
                trailing = if (journey && offersBackToVoice) {
                    {
                        EmberButton(
                            text = nowPlaying.returnLabel ?: stringResource(StringRes.reader_listening_go_to_voice),
                            onClick = onBackToVoice,
                            style = EmberButtonStyle.Text,
                            maxLines = 1,
                            modifier = nowPlaying.returnAccessibilityLabel?.let { label ->
                                Modifier.semantics { contentDescription = label }
                            } ?: Modifier,
                        )
                    }
                } else null,
            )
            if (!journey && offersBackToVoice) {
                val backLabel = stringResource(StringRes.reader_overlay_back_to_voice_label)
                EmberButton(
                    text = stringResource(StringRes.reader_overlay_back_to_voice),
                    onClick = onBackToVoice,
                    style = EmberButtonStyle.Text,
                    maxLines = 1,
                    modifier = Modifier.align(Alignment.End).semantics { contentDescription = backLabel },
                )
            }
        }
    }
}

/**
 * The web's Listen bar (design/WEB_READER_PANELS_DESIGN.md §4), in the bottom band at the page's
 * width: previous, play or pause, next, a status button that opens the player, and from a 560
 * column the speed and voice pills.
 */
@Composable
internal fun WebListenBar(
    nowPlaying: NowPlayingUi,
    colors: EmberColors,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onOpen: () -> Unit,
    onVoices: () -> Unit,
    onStop: () -> Unit,
    onBackToVoice: () -> Unit,
    offersBackToVoice: Boolean = nowPlaying.isAwayFromVoice,
) = CompositionLocalProvider(LocalEmberColors provides colors) {
    val playLabel = readAloudPlayPauseLabel(nowPlaying.isPlaying, nowPlaying.isLoading)
    val playState = stringResource(if (nowPlaying.isPlaying) StringRes.listen_line_playing else StringRes.listen_line_paused)
    val status = nowPlaying.sleepLabel?.let { sleep -> "$playState · $sleep" } ?: playState
    val openLabel = stringResource(StringRes.reader_overlay_open_player)
    val previous = stringResource(if (nowPlaying.isNarration) StringRes.reader_audio_back_10 else StringRes.reader_audio_previous_sentence)
    val next = stringResource(if (nowPlaying.isNarration) StringRes.reader_audio_forward_10 else StringRes.reader_audio_next_sentence)
    // Its own surface, so the bar reads on any page colour (report P1 #3).
    BoxWithConstraints(Modifier.fillMaxSize().padding(LocalReaderPageInset.current).background(colors.surface)) {
        // With "Back to the voice" shown the pills need 800, so play/pause and the status keep their room.
        val pills = maxWidth >= if (offersBackToVoice) 800.dp else 560.dp
        // Under 560 with it shown, previous and next give way too (the player has them), so the status keeps a readable width.
        val skips = !offersBackToVoice || maxWidth >= 560.dp
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().height(2.dp).background(colors.track)) {
                Box(Modifier.fillMaxWidth(nowPlaying.progress.coerceIn(0f, 1f)).height(2.dp).background(colors.accent))
            }
            Row(
                Modifier.fillMaxWidth().weight(1f).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (skips) EmberTooltip(previous) {
                    IconButton(onClick = onPrevious, modifier = Modifier.size(48.dp).emberFocusRing(CircleShape)) {
                        Icon(if (nowPlaying.isNarration) Icons.Default.Replay10 else Icons.Default.KeyboardDoubleArrowLeft, previous, tint = colors.ink)
                    }
                }
                EmberTooltip(playLabel) {
                    IconButton(
                        onClick = onPlayPause,
                        modifier = Modifier.size(48.dp).emberFocusRing(CircleShape),
                    ) {
                        // The drawn disc stays 44dp inside the 48dp touch target.
                        Box(Modifier.size(44.dp).clipFill(colors.accent, CircleShape), contentAlignment = Alignment.Center) {
                            ReadAloudPlayPauseContent(
                                isOn = nowPlaying.isPlaying,
                                isBusy = nowPlaying.isLoading,
                                label = playLabel,
                                tint = colors.onAccent,
                                ringSize = 36.dp,
                            )
                        }
                    }
                }
                if (skips) EmberTooltip(next) {
                    IconButton(onClick = onNext, modifier = Modifier.size(48.dp).emberFocusRing(CircleShape)) {
                        Icon(if (nowPlaying.isNarration) Icons.Default.Forward10 else Icons.Default.KeyboardDoubleArrowRight, next, tint = colors.ink)
                    }
                }
                // The status is the way to the player: its name is "Open player" (§4).
                Column(
                    Modifier.weight(1f).fillMaxHeight().clickable(onClick = onOpen)
                        .semantics(mergeDescendants = true) { contentDescription = openLabel }
                        .padding(horizontal = 8.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(status, color = colors.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(nowPlaying.subtitle, color = colors.ink2, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (offersBackToVoice) {
                    val backLabel = stringResource(StringRes.reader_overlay_back_to_voice_label)
                    EmberButton(
                        text = stringResource(StringRes.reader_overlay_back_to_voice),
                        onClick = onBackToVoice,
                        style = EmberButtonStyle.Text,
                        maxLines = 1,
                        modifier = Modifier.semantics { contentDescription = backLabel },
                    )
                }
                if (pills) {
                    val speedName = stringResource(StringRes.reader_audio_speed)
                    EmberButton(
                        text = "${nowPlaying.speed}\u00D7",
                        onClick = onOpen,
                        style = EmberButtonStyle.Outline,
                        compact = true,
                        modifier = Modifier.semantics { contentDescription = "$speedName ${nowPlaying.speed}\u00D7" },
                    )
                    nowPlaying.voice?.let { voice ->
                        EmberButton(
                            text = voice,
                            onClick = onVoices,
                            style = EmberButtonStyle.Outline,
                            compact = true,
                            icon = Icons.Default.ArrowDropDown,
                            modifier = Modifier.widthIn(max = 180.dp),
                        )
                    }
                }
                val stop = stringResource(StringRes.reader_audio_stop)
                EmberTooltip(stop) {
                    IconButton(onClick = onStop, modifier = Modifier.size(48.dp).emberFocusRing(CircleShape)) {
                        Icon(Icons.Default.Close, contentDescription = stop, tint = colors.ink2)
                    }
                }
            }
        }
    }
}

private const val LABEL_FIRST = "\u0001"
private const val LABEL_SECOND = "\u0002"

private fun String.fill(first: String, second: String): String =
    replace(LABEL_FIRST, first).replace(LABEL_SECOND, second)

/**
 * TalkBack's taps go to the book's own text, never to the tap zones: while a screen reader is
 * [on], page turns are actions on the book, and the new page is announced (but not over audio
 * that is playing).
 */
@Composable
internal fun Modifier.screenReaderPageTurns(on: Boolean, state: ReaderViewState, dispatch: (ReaderIntent) -> Unit): Modifier {
    if (!on) return this
    val nextPage = stringResource(StringRes.reader_next_page)
    val previousPage = stringResource(StringRes.reader_previous_page)
    val pageLabel = state.chapterInfo?.let {
        stringResource(StringRes.reader_contents_chapter_page_of, it.currentPage, it.totalPages)
    } ?: state.bookTitle
    return semantics {
        contentDescription = pageLabel
        if (!state.isReadingOn) liveRegion = LiveRegionMode.Polite
        customActions = listOf(
            CustomAccessibilityAction(nextPage) { dispatch(ReaderIntent.GoToNextPage); true },
            CustomAccessibilityAction(previousPage) { dispatch(ReaderIntent.GoToPreviousPage); true },
        )
    }
}

/**
 * Back while the selection panel shows drops the selection, as in a browser, Play Books or Kindle.
 * Composed only with the panel, so it is added after the reader's close handler and wins; the next
 * Back closes the reader.
 */
@Composable
internal fun SelectionBackHandler(onDismiss: () -> Unit) {
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        onBackCompleted = onDismiss,
    )
}

internal enum class ListenTap { DISMISS_CARD, OPEN_SHEET, START_IN_SHEET }

/** What a tap on Listen does. */
internal fun listenTap(
    cardShowing: Boolean,
    isReadingOn: Boolean,
    canStartListening: Boolean,
    sheetSeenWithCard: Boolean = true,
): ListenTap = when {
    // Card showing but nothing playing, after its sheet was seen: dismiss it, as if never tapped.
    cardShowing && !isReadingOn && sheetSeenWithCard -> ListenTap.DISMISS_CARD
    cardShowing -> ListenTap.OPEN_SHEET
    // RA-49: the first tap opens the sheet without starting audio; the page stays where it is.
    canStartListening -> ListenTap.START_IN_SHEET
    else -> ListenTap.OPEN_SHEET
}

/**
 * The dock's Play before read aloud is set up opens the Listen sheet (listenTap) and must also ask to read, so the press
 * starts the voice once it is ready instead of leaving the sheet idle (QA-BUG-0882).
 */
internal fun dockPlayAlsoAsksToRead(cardShowing: Boolean, canStartListening: Boolean, deviceVoice: Boolean): Boolean =
    !cardShowing && !canStartListening && deviceVoice

/**
 * The band under the page: the journey footer and the mini player's. Once a book has listened (QA-BUG-2733, QA-BUG-2730) the band
 * never shrinks below its largest size so far, and while listening it holds the mini player's 84 dp even with the Listen sheet
 * open: Play, Pause, Stop, the sheet opening and closing and the mini player appearing or hiding then never change the page's
 * height, so the page is not cut again and the sentence read stays on it. A reader who never listens pays nothing for it, and
 * a silent sheet peek changes nothing. Only the mini player's band is reserved: the card and the bar keep their own space.
 * [peak] is the largest band returned while in the session; the caller keeps it.
 */
internal fun journeyBottomBand(
    firstJourney: Boolean,
    findBarOpen: Boolean,
    listening: Boolean,
    listenedBefore: Boolean,
    player: ListenPlayer,
    footer: Dp,
    mini: Dp,
    peak: Dp,
): Dp {
    val miniPlayersTurn = firstJourney && !findBarOpen && (player == ListenPlayer.MINI || player == ListenPlayer.NONE)
    if (!miniPlayersTurn || !(listening || listenedBefore)) return footer
    return maxOf(footer + if (listening) mini else 0.dp, peak)
}

/** The overlay's players; at most one draws transport at a time (Read aloud report P1 #1). */
internal enum class ListenPlayer { NONE, BAR, CARD, MINI }

/**
 * The Listen sheet is the player while it is open. Closed, the reading panel's card is while the
 * panel is up (bars shown, no wide top bar); otherwise the web's bar, or the app's mini player.
 */
internal fun listenPlayer(isListening: Boolean, sheetOpen: Boolean, web: Boolean, panelShown: Boolean): ListenPlayer = when {
    !isListening || sheetOpen -> ListenPlayer.NONE
    panelShown -> ListenPlayer.CARD
    web -> ListenPlayer.BAR
    else -> ListenPlayer.MINI
}

/**
 * The web Listen bar's own surface and inks, from the page's theme (report P1 #3): the app's ink
 * on a Light or Sepia page measured 1.03:1. "Match app" follows the app, as the web page does.
 */
internal fun listenBarColors(theme: ReaderThemeUi, appDark: Boolean, isEink: Boolean): EmberColors = when {
    isEink -> EmberEinkColors
    theme.renderedPageColor(appDark, web = true).luminance() < 0.5f -> EmberNightColors
    else -> EmberDayColors
}

/** The Listen sheet's and card's chapter name: the first of these that is not a file name ("ch1.xhtml"). */
internal fun listenChapterLabel(contentsTitle: String?, positionTitle: String?, bookTitle: String): String =
    listOf(contentsTitle, positionTitle).firstOrNull { title -> !title.isNullOrBlank() && !title.isFileName() } ?: bookTitle

private val FILE_NAME = Regex("""(?i)^\S+\.(x?html?|xml)$""")

private fun String?.isFileName(): Boolean = this != null && FILE_NAME.matches(trim())

/** The bars' transitions: the usual ones, started [delayMs] late when a show or hide may be taken back by a double tap. */
private fun topBarEnter(delayMs: Int): EnterTransition =
    if (delayMs == 0) fadeIn() + slideInVertically { -it }
    else fadeIn(tween(BARS_FADE_MS, delayMs)) + slideInVertically(tween(BARS_FADE_MS, delayMs)) { -it }

private fun topBarExit(delayMs: Int): ExitTransition =
    if (delayMs == 0) fadeOut() + slideOutVertically { -it }
    else fadeOut(tween(BARS_FADE_MS, delayMs)) + slideOutVertically(tween(BARS_FADE_MS, delayMs)) { -it }

private fun bottomPanelEnter(delayMs: Int): EnterTransition =
    if (delayMs == 0) expandVertically(expandFrom = Alignment.Bottom) + fadeIn()
    else expandVertically(tween(BARS_FADE_MS, delayMs), Alignment.Bottom) + fadeIn(tween(BARS_FADE_MS, delayMs))

private fun bottomPanelExit(delayMs: Int): ExitTransition =
    if (delayMs == 0) shrinkVertically(shrinkTowards = Alignment.Bottom) + fadeOut()
    else shrinkVertically(tween(BARS_FADE_MS, delayMs), Alignment.Bottom) + fadeOut(tween(BARS_FADE_MS, delayMs))
