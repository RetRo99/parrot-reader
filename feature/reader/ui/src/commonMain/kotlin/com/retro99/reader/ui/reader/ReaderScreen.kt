package com.retro99.reader.ui.reader

import com.retro99.base.ui.replay.LocalReplayHidesWindows
import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.base.ui.compose.LocalCloudBookStorageEnabled
import com.retro99.books.domain.model.BookKind
import com.retro99.books.domain.model.ReaderCapabilities
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import com.retro99.base.ui.compose.EmberDropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDefaults
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import com.retro99.reader.ui.pen.LocalPenMode
import androidx.compose.runtime.saveable.rememberSaveable
import com.retro99.reader.ui.pen.PenMode
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import resources.translations.reader_progress_position
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import co.touchlab.kermit.Logger
import com.retro99.base.nowMillis
import com.retro99.base.result.AppError
import com.retro99.base.ui.platform.isWebPlatform
import resources.translations.book_detail_phone_missing
import resources.translations.book_detail_phone_missing_web
import com.retro99.base.ui.BaseScreen
import com.retro99.base.ui.analytics.ReportScreenOverlay
import com.retro99.analytics.api.AppScreen
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.base.ui.compose.contentMaxWidth
import com.retro99.base.ui.compose.EmberDayColors
import com.retro99.base.ui.compose.EmberEinkColors
import com.retro99.base.ui.compose.EmberNightColors
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.retro99.base.ui.compose.TooltipIconButton
import com.retro99.books.domain.model.BookType
import com.retro99.books.ui.components.LinkedResumeDialog
import com.retro99.books.ui.components.toUiModel
import com.retro99.reader.domain.model.ChapterProgressDisplayMode
import com.retro99.reader.domain.model.NavigationAction
import com.retro99.reader.domain.model.ProgressBarPosition
import com.retro99.reader.domain.model.ProgressIndicatorMode
import com.retro99.reader.ui.navigator.TtsVoiceFallback
import com.retro99.reader.ui.model.ChapterInfo
import com.retro99.reader.ui.model.ChapterReadingTimeInfo
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.reader.ui.model.renderedPageColor
import com.retro99.reader.ui.publication.PublicationState
import com.retro99.reader.ui.tts.NeuralVoicePackage
import com.retro99.reader.ui.tts.TtsVoice
import com.retro99.translations.StringRes
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import com.retro99.reader.ui.recap.ReaderRecapBannerHost
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import resources.translations.general_close
import resources.translations.home_empty_open_library
import resources.translations.general_retry
import resources.translations.mini_player_pause
import resources.translations.mini_player_play
import resources.translations.reader_action_bookmarks
import resources.translations.reader_action_readaloud
import resources.translations.reader_action_settings
import resources.translations.reader_action_toc
import resources.translations.reader_book_page
import resources.translations.reader_book_page_of
import resources.translations.reader_book_pages_range
import resources.translations.reader_book_pages_range_of
import resources.translations.reader_position_save_failed
import resources.translations.reader_position_save_retry
import resources.translations.reader_readaloud_no_audio
import resources.translations.reader_play_back_paused
import resources.translations.reader_play_back_chosen
import resources.translations.reader_play_back_failed
import resources.translations.reader_play_back_read_from_where
import resources.translations.reader_play_back_read_from_title
import resources.translations.reader_play_back_read_from_chapter
import resources.translations.reader_tts_voice_fell_back
import resources.translations.reader_tts_voice_load_failed
import resources.translations.reader_tts_voice_low_memory
import resources.translations.reader_tts_voice_too_slow
import org.jetbrains.compose.resources.StringResource
import resources.translations.reader_tts_chapter_unavailable
import resources.translations.reader_tts_endpoint_key_refused
import resources.translations.reader_tts_endpoint_unreachable
import resources.translations.reader_tts_endpoint_timeout
import resources.translations.reader_tts_endpoint_local_only
import resources.translations.reader_tts_endpoint_failed
import com.retro99.reader.ui.navigator.TtsPlaybackFailureReason
import resources.translations.reader_tts_playback_failed
import resources.translations.reader_tts_start_slow
import resources.translations.reader_tts_playback_retry
import resources.translations.reader_tts_voice_missing_pick_other
import resources.translations.reader_tts_prepared_chapter_voice_pack_download
import resources.translations.reader_tts_prepared_chapter_voice_pack_download_plain
import resources.translations.general_close
import resources.translations.reader_tts_voice_missing_prepared_sub
import resources.translations.reader_voices_missing_title
import resources.translations.reader_tts_pause
import resources.translations.reader_tts_read_aloud
import resources.translations.reader_tts_voice_settings
import resources.translations.settings_changed
import resources.translations.settings_tts_enabled
import resources.translations.settings_undo
import kotlin.math.abs

private val logger = Logger.withTag("ReaderScreen")

/** Duration in milliseconds before auto-hiding the media controls */
private const val CONTROLS_AUTO_HIDE_DELAY_MS = 5000L

@Composable
fun ReaderScreen(
    serverId: String,
    bookUuid: String,
    bookType: BookType,
    isLastBookOnLaunch: Boolean = false,
    readerOpenEntryPoint: String? = null,
    readerOpenCorrelationId: String? = null,
    linkedResumeResolved: Boolean = false,
    listenMode: Boolean = false,
    /** Home's Listen of an ebook: the device voice reads it, not narration (a visible reader opened by Listen, or the hidden one). */
    listenWithDeviceVoice: Boolean = false,
    /**
     * Home's Listen loads this reader out of sight: it is no reader to the user (no Back handler, focus, system bars,
     * TalkBack or reading-time recap), leaves once the voice is on ([onClose]) and says when it cannot go on ([onListenTrouble]).
     */
    hiddenListen: Boolean = false,
    /** The Home Listen request this hidden reader belongs to (its id): the owner of the voice it starts. */
    listenOwner: Long? = null,
    onListenTrouble: (ListenTrouble) -> Unit = {},
    onComparePositions: () -> Unit = {},
    onClose: (ReaderCloseSource) -> Unit,
    onSettingsClick: () -> Unit,
    /** "Manage storage" on the prepared-chapter row: the cloud account screen. */
    onManageCloudStorage: () -> Unit = {},
    /** "Turn on" on the prepared-chapter row's backup line: the upload consent. */
    onOpenCloudUploadConsent: () -> Unit = {},
    /** Dropbox needs the user (sign in, or allow saving): its connect screen, for this server when it is a re-consent. */
    onOpenDropbox: (reconnectServerId: String?) -> Unit = {},
    modifier: Modifier = Modifier,
    showListeningControls: Boolean = false,
    viewModel: ReaderViewModel = koinViewModel {
        parametersOf(
            serverId,
            bookUuid,
            bookType,
            isLastBookOnLaunch,
            onClose,
            onSettingsClick,
            onManageCloudStorage,
            ReaderOpenTrace(readerOpenEntryPoint, readerOpenCorrelationId),
            linkedResumeResolved,
            onComparePositions,
            onOpenCloudUploadConsent,
            onOpenDropbox,
        )
    },
) {
    val measuredWindow = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    androidx.compose.runtime.SideEffect {
        if (!hiddenListen) com.retro99.saved.ui.savedPagePercentages.window(measuredWindow.width, measuredWindow.height)
    }
    val host = readerHostBehaviour(hiddenListen)
    // A hidden reader is no reading session: its view model records no statistics, no recap and no "book closed" (round 4, item 4).
    // Marked while composing, before the book finishes opening.
    remember(viewModel, hiddenListen) {
        if (hiddenListen) viewModel.markHiddenListen(listenOwner)
        else com.retro99.saved.ui.savedPagePercentages.readerOpened()
    }
    // A visible reader counts its own reading time: Home's Listen counts only while none is open for the book (QA-BUG-1021).
    DisposableEffect(bookUuid, hiddenListen) {
        if (!hiddenListen) VisibleReaders.opened(bookUuid)
        onDispose { if (!hiddenListen) VisibleReaders.closed(bookUuid) }
    }

    // Recaps count only foreground reading time and pages; a hidden reader is never foreground.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, viewModel, host.countsReadingTime) {
        if (!host.countsReadingTime) return@DisposableEffect onDispose { }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START ->
                    viewModel.onIntent(ReaderIntent.ReaderVisibilityChanged(visible = true))
                Lifecycle.Event.ON_STOP ->
                    viewModel.onIntent(ReaderIntent.ReaderVisibilityChanged(visible = false))
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    // Sheets and dialogs are windows of their own: those opened from the reader mask themselves too (LocalReplayHidesWindows).
    CompositionLocalProvider(LocalReplayHidesWindows provides true) {
        BaseScreen(
            // The reading page is never in a session recording (owner, 2026-11-18): the whole reader is one mask.
            modifier = modifier.noSessionReplay(),
            viewModel = viewModel,
        ) { viewState, intentDispatcher ->
            var openedListeningControls by rememberSaveable(bookUuid) { mutableStateOf(false) }
            LaunchedEffect(showListeningControls, viewState.hasTextLayer) {
                if (showListeningControls && viewState.hasTextLayer && !openedListeningControls) {
                    openedListeningControls = true
                    if (!viewState.isListenSheetVisible) intentDispatcher(ReaderIntent.ToggleListenSheet)
                }
            }
            // Saved, so a rotation of the hidden reader does not start the voice a second time.
            var listenStarted by rememberSaveable(bookUuid, listenMode) { mutableStateOf(false) }
            // Resume after leaving the reader (web) plays the voice that stopped; book details' Listen plays narration.
            // Home's Listen icon: the hidden reader leaves once the voice is reading, so only the mini-player shows.
            // An ebook with no narration is read by the device voice.
            val listenSource = remember(bookUuid) {
                ListeningStopped.take(bookUuid)?.source
                    ?: if (listenWithDeviceVoice && bookType == BookType.EBOOK) ListenSource.DEVICE_VOICE else ListenSource.NARRATION
            }
            val canStartListening = canStartListeningOnOpen(listenSource, viewState)
            LaunchedEffect(listenMode, canStartListening) {
                if (listenMode && !listenStarted && canStartListening) {
                    listenStarted = true
                    intentDispatcher(ReaderIntent.StartListening(listenSource))
                }
            }
            LaunchedEffect(viewState.isReadingOn, listenStarted) {
                if (leavesReaderAfterListenStart(hiddenListen, listenStarted, viewState.isReadingOn, listeningEndsWithReader)) {
                    viewModel.close()
                }
            }
            // A hidden Listen that cannot go on without the user, or failed (before or after the voice was signalled on): the host shows the visible reader at once.
            // QA-BUG-0911: a start asked for before a rotation (the saved flag) that is not reading once the reload had its grace is stalled.
            val startedBeforeThisComposition = remember(bookUuid, listenMode) { listenStarted }
            var reloadGraceOver by remember { mutableStateOf(false) }
            LaunchedEffect(startedBeforeThisComposition) {
                if (startedBeforeThisComposition) {
                    com.retro99.reader.ui.tts.TtsTrace.log("ui.reloadGrace", "phase" to "begins")
                    delay(RELOAD_START_GRACE_MS)
                    reloadGraceOver = true
                    com.retro99.reader.ui.tts.TtsTrace.log("ui.reloadGrace", "phase" to "over", "isReadingOn" to viewState.isReadingOn)
                }
            }
            val trouble = hiddenListenTrouble(
                hiddenListen,
                viewState,
                startStalledAfterReload = startStalledAfterReload(startedBeforeThisComposition, reloadGraceOver, viewState.isReadingOn),
            )
            val stalled = startStalledAfterReload(startedBeforeThisComposition, reloadGraceOver, viewState.isReadingOn)
            LaunchedEffect(trouble) {
                trouble?.let {
                    // Which rule fired, for the device log (round 5, item 7): a state's own trouble, or the reload grace.
                    com.retro99.reader.ui.tts.TtsTrace.log(
                        "ui.hiddenListenTrouble", "trouble" to it, "startStalledAfterReload" to stalled,
                        "startedBeforeThisComposition" to startedBeforeThisComposition, "reloadGraceOver" to reloadGraceOver,
                        "ownTrouble" to (listenStartTrouble(viewState) != null),
                        "flags" to "error=${viewState.error != null} playbackFailed=${viewState.showTtsPlaybackFailed} chapterUnavailable=${viewState.ttsChapterUnavailable} voiceMissing=${viewState.ttsVoiceMissingName != null} noAudio=${viewState.showNoAudioMessage} linked=${viewState.linkedResumeOffer != null} conflict=${viewState.positionConflict != null}",
                    )
                    onListenTrouble(it)
                }
            }
            // The reader's own panels that screen_view lists; the reader page itself is reported by home.
            ReportScreenOverlay(
                when {
                    viewState.isVoiceSettingsVisible -> AppScreen.TtsVoiceSettings
                    viewState.isSettingsVisible -> AppScreen.ReaderSettings
                    viewState.isContentsVisible && viewState.contentsTab == ContentsTab.SAVED -> AppScreen.Bookmarks
                    else -> null
                },
            )
            // Nothing in a hidden reader is read out or reachable for TalkBack, and its Back is not the reader's (ReaderHostFrame).
            ReaderHostFrame(host, onSystemBack = viewModel::onSystemBack) {
                ReaderScreenContent(
                    bookUuid = bookUuid,
                    viewState = viewState,
                    intentDispatcher = intentDispatcher,
                    host = host,
                )
            }
        }
    }
}

@Composable
private fun ReaderScreenContent(
    bookUuid: String,
    viewState: ReaderViewState,
    intentDispatcher: IntentDispatcher<ReaderIntent>,
    host: ReaderHostBehaviour,
) {
    KeepScreenOn(
        enabled = viewState.currentSettings?.fullscreenMode == true ||
            (
                    (viewState.isReadAloud || viewState.isTtsReadAloud) &&
                    viewState.isReadingOn &&
                    viewState.currentSettings?.keepScreenOnDuringAudio == true
                ),
    )

    // Hide system bars (status bar, navigation bar) for immersive reading when enabled
    if (viewState.currentSettings?.fullscreenMode == true && host.hidesSystemBars) {
        HideSystemBars()
    }


    // One reader per kind, each in its own file; EPUB is the rest of this function.
    when (viewState.bookKind) {
        BookKind.EPUB -> Unit
        // Where PDF is readable (Android) it opens through the publication like EPUB.
        BookKind.PDF -> if (BookKind.PDF !in ReaderCapabilities.readableKinds) {
            return PdfReader(onBack = { intentDispatcher(ReaderIntent.Close) })
        }
        // Every platform reads comics, in the comic reader below.
        BookKind.COMIC -> Unit
    }

    // Audio-only mode: show audiobook-style UI for ReadAloud books
    if (viewState.isReadAloud && viewState.isAudioPlayerReady && viewState.isAudioOnlyMode) {
        ReadAloudAudioOnlyView(
            viewState = viewState,
            intentDispatcher = intentDispatcher,
            onExit = { intentDispatcher(ReaderIntent.ToggleAudioOnlyMode) },
        )
        return
    }

    if (host.registersBackHandler) {
        NavigationBackHandler(
            state = rememberNavigationEventState(NavigationEventInfo.None),
            isBackEnabled = viewState.bookTab != null && viewState.hasTextLayer ||
                viewState.visibleReadingReturn != null ||
                viewState.canGoToListeningPlace,
            onBackCompleted = {
                when {
                    viewState.isBookSearchVisible -> intentDispatcher(ReaderIntent.CloseBookSearch)
                    viewState.isContentsVisible -> intentDispatcher(ReaderIntent.ToggleToc)
                    viewState.canGoToListeningPlace -> intentDispatcher(ReaderIntent.BackToVoice)
                    else -> intentDispatcher(ReaderIntent.ReturnToReadingPlace)
                }
            },
        )
    }

    ReaderKeyBox(
        host = host,
        onKeyEvent = { event ->
            handlePageNavigationKeyEvent(
                event = event,
                settings = viewState.currentSettings,
                isReadAloud = viewState.isReadAloud,
                intentDispatcher = intentDispatcher,
            )
        },
    ) {

        var navigatorReady by remember(bookUuid, viewState.publicationState?.publication) { mutableStateOf(false) }
        val opening = viewState.comic == null && when {
            viewState.publicationState == null -> viewState.error == null
            else -> !navigatorReady || (viewState.isReadAloud && !viewState.isAudioPlayerReady)
        }
        when {
            viewState.comic != null -> ComicReader(viewState, intentDispatcher)
            viewState.publicationState != null -> {
                // The PDF view of a platform that can draw marks this available; the bars read it.
                val penMode = rememberSaveable(bookUuid, saver = PenMode.Saver) { PenMode() }
                // The status bar sits over the page-coloured top bar or the page itself: its icons follow that colour, not the app's (QA-BUG-2455).
                viewState.currentSettings?.let { StatusBarIcons(dark = chromeInk(readerChromeSurface(it.theme), Ember.style.isEink).darkStatusIcons) }
                CompositionLocalProvider(LocalPenMode provides penMode) {
                    Box(if (opening) Modifier.noSessionReplay().clearAndSetSemantics {} else Modifier) {
                        ReaderOverlayContent(
                            bookUuid = bookUuid,
                            viewState = viewState,
                            intentDispatcher = intentDispatcher,
                            onNavigatorReady = { navigatorReady = it },
                        )
                    }
                }
            }
            viewState.error != null -> {
                val missingBookInBrowser = isWebPlatform() && viewState.error is AppError.NotFoundError
                ReaderErrorView(
                    // A missing book file says so, never with its path (QA-BUG-0103).
                    message = if (viewState.error is AppError.NotFoundError) {
                        stringResource(if (isWebPlatform()) StringRes.book_detail_phone_missing_web else StringRes.book_detail_phone_missing)
                    } else {
                        viewState.error.message ?: "An error occurred"
                    },
                    actionLabel = stringResource(if (missingBookInBrowser) StringRes.home_empty_open_library else StringRes.general_retry),
                    onAction = {
                        intentDispatcher(if (missingBookInBrowser) ReaderIntent.CloseToLibrary else ReaderIntent.Retry)
                    },
                )
            }
        }

        // The same screen stays mounted from metadata lookup through navigator attachment.
        if (opening) {
            ReaderOpening(viewState.bookTitle, viewState.bookAuthor, onBack = { intentDispatcher(ReaderIntent.Close) })
        } else if (viewState.publicationState == null) {
            TooltipIconButton(
                tooltip = stringResource(StringRes.general_close),
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                onClick = { intentDispatcher(ReaderIntent.Close) },
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(start = 8.dp, top = 4.dp),
            )
        }

        // Offered on reopen; stays out of the way of the startup prompts.
        if (
            viewState.publicationState != null &&
            viewState.comic == null &&
            viewState.linkedResumeOffer == null &&
            viewState.positionConflict == null
        ) {
            ReaderRecapBannerHost(
                bookUuid = bookUuid,
                // "Previously..." is the offer for this return and carries the AI recap itself.
                audioActive = com.retro99.reader.ui.previously.recapAutoOpenBlocked(
                    viewState.isPlaying || viewState.isNarrationLoading || viewState.isNarrationStartPending,
                    viewState.previouslyOffered,
                ),
            )
            com.retro99.reader.ui.ask.AskBookHost(viewState.ask) { intentDispatcher(ReaderIntent.Ask(it)) }
            com.retro99.reader.ui.previously.ReaderPreviouslyHost(
                card = viewState.previouslyCard,
                speaking = viewState.previouslySpeaking,
                dispatch = intentDispatcher,
            )
        }

        viewState.linkedResumeOffer?.let { offer ->
            LaunchedEffect(offer.dismissalEntry) {
                intentDispatcher(ReaderIntent.PromptVisible(com.retro99.analytics.api.UsageOperation.LinkedResume))
            }
            LinkedResumeDialog(
                model = offer.toUiModel(viewState.bookLength),
                isResolving = viewState.isResolvingConflict,
                error = viewState.conflictResolutionError?.toString(),
                onContinue = { intentDispatcher(ReaderIntent.ContinueLinkedResume) },
                onStay = { intentDispatcher(ReaderIntent.StayLinkedResume) },
                onCompareAll = { intentDispatcher(ReaderIntent.CompareLinkedPositions) },
            )
        }

        viewState.positionConflict?.let { conflict ->
            LaunchedEffect(Unit) {
                intentDispatcher(ReaderIntent.PromptVisible(com.retro99.analytics.api.UsageOperation.Conflict))
            }
            PositionConflictDialog(
                conflict = conflict,
                onUseLocal = { intentDispatcher(ReaderIntent.UseLocalPosition) },
                onUseRemote = { intentDispatcher(ReaderIntent.UseRemotePosition) },
                serverName = viewState.conflictServerName,
                thisDeviceName = viewState.thisDeviceName,
                isResolving = viewState.isResolvingConflict,
                resolvingSide = viewState.resolvingConflictSide,
                error = viewState.conflictResolutionError?.toString(),
                length = viewState.bookLength,
            )
        }





        if (viewState.showSleepTimerWarningPrompt && viewState.sleepTimerRemainingMs != null) {
            SleepTimerEndingPrompt(
                remainingMs = viewState.sleepTimerRemainingMs,
                onKeepListening = { minutes -> intentDispatcher(ReaderIntent.StartSleepTimer(minutes * 60_000L)) },
                onLetEnd = { intentDispatcher(ReaderIntent.DismissSleepTimerWarning) },
            )
        }
    }
}

@Composable
private fun NoAudioSnackbar(
    showMessage: Boolean,
    onDismiss: () -> Unit,
    snackbarHostState: SnackbarHostState,
    message: StringResource = StringRes.reader_readaloud_no_audio,
    duration: SnackbarDuration = SnackbarDuration.Short,
) {
    val noAudioMessage = stringResource(message)

    LaunchedEffect(showMessage) {
        if (showMessage) {
            snackbarHostState.showSnackbar(
                message = noAudioMessage,
                duration = duration,
            )
            onDismiss()
        }
    }

}

/** "Back where the voice paused", with one action back to where the reader was (QA-BUG-0724). The snackbar goes by itself. */
@Composable
private fun PlayBackSnackbar(notice: PlayBackNotice?, onReadFromThere: () -> Unit, onDismiss: () -> Unit, snackbarHostState: SnackbarHostState) {
    // Each string is asked for on its own line: on web one asked for only as it is used is still "" then.
    val paused = stringResource(StringRes.reader_play_back_paused)
    val chosen = stringResource(StringRes.reader_play_back_chosen)
    val whereYouWere = stringResource(StringRes.reader_play_back_read_from_where)
    val titled = (notice?.label as? PlayBackLabel.Titled)?.title?.let { stringResource(StringRes.reader_play_back_read_from_title, it) }
    val numbered = (notice?.label as? PlayBackLabel.Numbered)?.number?.let { stringResource(StringRes.reader_play_back_read_from_chapter, it) }
    LaunchedEffect(notice) {
        if (notice == null) return@LaunchedEffect
        runCatching { Logger.d(tag = "PlayBack") { "Notice snackbar shown" } }
        val result = try {
            snackbarHostState.showSnackbar(
                message = if (notice.toJump) chosen else paused,
                actionLabel = titled ?: numbered ?: whereYouWere,
                duration = SnackbarDuration.Long,
            )
        } finally {
            runCatching { Logger.d(tag = "PlayBack") { "Notice snackbar left the screen" } }
        }
        runCatching { Logger.d(tag = "PlayBack") { "Notice snackbar result: $result" } }
        if (result == SnackbarResult.ActionPerformed) onReadFromThere() else onDismiss() // timed out: the notice is old
    }
}

@Composable
private fun TtsPlaybackFailedSnackbar(
    showMessage: Boolean,
    keptPlace: Boolean,
    chapterUnavailable: Boolean,
    reason: TtsPlaybackFailureReason?,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    snackbarHostState: SnackbarHostState,
) {
    val message = stringResource(
        when {
            keptPlace -> StringRes.reader_tts_start_slow
            chapterUnavailable -> StringRes.reader_tts_chapter_unavailable
            reason == TtsPlaybackFailureReason.ENDPOINT_KEY_REFUSED -> StringRes.reader_tts_endpoint_key_refused
            reason == TtsPlaybackFailureReason.ENDPOINT_UNREACHABLE -> StringRes.reader_tts_endpoint_unreachable
            reason == TtsPlaybackFailureReason.ENDPOINT_TIMEOUT -> StringRes.reader_tts_endpoint_timeout
            reason == TtsPlaybackFailureReason.ENDPOINT_LOCAL_ONLY -> StringRes.reader_tts_endpoint_local_only
            reason == TtsPlaybackFailureReason.ENDPOINT_FAILED -> StringRes.reader_tts_endpoint_failed
            else -> StringRes.reader_tts_playback_failed
        },
    )
    val retryLabel = stringResource(StringRes.reader_tts_playback_retry)

    LaunchedEffect(showMessage, message) {
        if (showMessage) {
            when (snackbarHostState.showSnackbar(
                message = message,
                actionLabel = retryLabel,
                duration = SnackbarDuration.Long,
            )) {
                SnackbarResult.ActionPerformed -> onRetry()
                SnackbarResult.Dismissed -> onDismiss()
            }
        }
    }

}


/**
 * Plan 3.6, D1 "ListeningMissing": prepared audio ran out and the selected voice is not on this
 * device. Drawn in place, because it offers two ways on: download the voice's pack (when it has
 * one) and pick another voice.
 */
@Composable
internal fun TtsVoiceMissingBar(
    voiceName: String,
    voice: TtsVoice?,
    onDownload: (NeuralVoicePackage) -> Unit,
    onPickOther: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pack = voice?.neuralVoicePackage
    val packName = pack?.shortName()
    val message = stringResource(StringRes.reader_voices_missing_title, voiceName) + "\n" +
        stringResource(preparedVoiceMissingSub(LocalCloudBookStorageEnabled.current), packName ?: voiceName)
    Snackbar(
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        actionOnNewLine = true,
        action = {
            // The snackbar's fill is the page's ink, so the labels keep its action colour (inversePrimary).
            val actionColor = SnackbarDefaults.actionColor
            // The three actions sit in one block under the message (Close too, not beside the message where a
            // large font squeezed it): side by side when their natural widths fit the bar, stacked when not.
            val buttons: @Composable () -> Unit = {
                if (pack != null && packName != null) {
                    val bytes = voice.downloadSizeBytes
                    val label = if (bytes == null) {
                        stringResource(StringRes.reader_tts_prepared_chapter_voice_pack_download_plain, packName)
                    } else {
                        stringResource(StringRes.reader_tts_prepared_chapter_voice_pack_download, packName, preparedChapterEstimateSizeLabel(bytes))
                    }
                    EmberButton(label, { onDismiss(); onDownload(pack) }, style = EmberButtonStyle.Text, contentColor = actionColor)
                }
                EmberButton(
                    stringResource(StringRes.reader_tts_voice_missing_pick_other),
                    { onDismiss(); onPickOther() },
                    style = EmberButtonStyle.Text,
                    contentColor = actionColor,
                )
                EmberButton(stringResource(StringRes.general_close), onDismiss, style = EmberButtonStyle.Text, contentColor = actionColor)
            }
            RowOrStackEnd(buttons)
        },
    ) { Text(message) }
}


/**
 * Lays the buttons in one row when their natural widths add up to the available width, else stacks them;
 * either way against the right edge, so they do not change sides when the layout changes.
 */
@Composable
private fun RowOrStackEnd(content: @Composable () -> Unit) {
    Layout(content) { measurables, constraints ->
        val max = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val oneRow = measurables.sumOf { it.maxIntrinsicWidth(Constraints.Infinity) } <= max
        val placeables = measurables.map { it.measure(loose) }
        val height = if (oneRow) placeables.maxOf { it.height } else placeables.sumOf { it.height }
        layout(max, height) {
            var x = max - if (oneRow) placeables.sumOf { it.width } else 0
            var y = 0
            for (p in placeables) {
                if (oneRow) {
                    p.placeRelative(x, (height - p.height) / 2)
                    x += p.width
                } else {
                    p.placeRelative(max - p.width, y)
                    y += p.height
                }
            }
        }
    }
}

@Composable
internal fun PositionSaveFailedSnackbar(
    showMessage: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!showMessage) return
    val message = stringResource(StringRes.reader_position_save_failed)
    val retryLabel = stringResource(StringRes.reader_position_save_retry)

    Snackbar(
        // Drawn in place, not by a SnackbarHost, so it has to announce itself.
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        action = { EmberButton(retryLabel, onRetry, style = EmberButtonStyle.Text, contentColor = SnackbarDefaults.actionColor) },
    ) { Text(message) }
}

/** All reader messages share the overlay's panel-aware slot; no independent bottom anchors. */
@Composable
internal fun ReaderMessageHost(
    viewState: ReaderViewState,
    dispatch: IntentDispatcher<ReaderIntent>,
    hostState: SnackbarHostState,
) {
    NoAudioSnackbar(viewState.showNoAudioMessage, { dispatch(ReaderIntent.DismissNoAudioMessage) }, hostState)
    // One snackbar per line, each with its own string: on web a string asked for only as the line shows is
    // still "" then, and the snackbar would show empty.
    NoAudioSnackbar(viewState.ttsVoiceFallback == TtsVoiceFallback.COULD_NOT_START, { dispatch(ReaderIntent.DismissTtsVoiceFellBack) }, hostState, StringRes.reader_tts_voice_fell_back)
    NoAudioSnackbar(viewState.ttsVoiceFallback == TtsVoiceFallback.TOO_SLOW, { dispatch(ReaderIntent.DismissTtsVoiceFellBack) }, hostState, StringRes.reader_tts_voice_too_slow)
    NoAudioSnackbar(viewState.ttsVoiceFallback == TtsVoiceFallback.LOW_MEMORY, { dispatch(ReaderIntent.DismissTtsVoiceFellBack) }, hostState, StringRes.reader_tts_voice_low_memory, SnackbarDuration.Long)
    NoAudioSnackbar(viewState.ttsVoiceFallback == TtsVoiceFallback.LOAD_FAILED, { dispatch(ReaderIntent.DismissTtsVoiceFellBack) }, hostState, StringRes.reader_tts_voice_load_failed, SnackbarDuration.Long)
    NoAudioSnackbar(viewState.showPlayBackFailed, { dispatch(ReaderIntent.DismissPlayBackFailed) }, hostState, StringRes.reader_play_back_failed)
    PlayBackSnackbar(viewState.playBackNotice, { dispatch(ReaderIntent.ReadFromWhereYouWere) }, { dispatch(ReaderIntent.DismissPlayBackNotice) }, hostState)
    TtsPlaybackFailedSnackbar(viewState.showTtsPlaybackFailed, viewState.ttsPlaybackKeptPlace, viewState.ttsChapterUnavailable, viewState.ttsPlaybackFailureReason, { dispatch(ReaderIntent.RetryTtsPlayback) },
        { dispatch(ReaderIntent.DismissTtsPlaybackFailed) }, hostState)
    val surface = Ember.colors.surface
    // Keep the 8dp joining gap clear of page text, including during panel expansion.
    Box(Modifier.drawBehind {
        val gap = minOf(8.dp.toPx(), size.height)
        drawRect(surface, topLeft = Offset(0f, size.height - gap), size = Size(size.width, gap))
    }) {
        when {
            !viewState.isContentsVisible && viewState.positionSettleBar != null -> {
                val settle = viewState.positionSettleBar
                PositionSettleBar(
                    model = settle,
                    onSettle = { dispatch(ReaderIntent.ChooseSettlePosition(settle)) },
                    onTimeout = { dispatch(ReaderIntent.DismissSettleBar(settle)) },
                    length = viewState.bookLength,
                    resolving = viewState.isResolvingConflict,
                )
            }
            !viewState.isContentsVisible && viewState.saved.bar != null ->
                com.retro99.reader.ui.reader.saved.SavedBarHost(viewState.saved.bar, { dispatch(ReaderIntent.Saved(it)) })
            viewState.showPositionSaveFailed -> PositionSaveFailedSnackbar(true, { dispatch(ReaderIntent.RetryPositionSave) },
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            viewState.ttsVoiceMissingName != null -> TtsVoiceMissingBar(
                voiceName = viewState.ttsVoiceMissingName,
                voice = viewState.ttsVoices.firstOrNull { voice -> voice.id == viewState.selectedTtsVoiceId },
                onDownload = { pack -> dispatch(ReaderIntent.DownloadNeuralVoicePackage(pack)) },
                onPickOther = { dispatch(ReaderIntent.OpenVoiceSettings) },
                onDismiss = { dispatch(ReaderIntent.DismissTtsVoiceMissing) },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            Ember.style.isEink -> hostState.currentSnackbarData?.let {
                Snackbar(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
            }
            else -> if (hostState.currentSnackbarData != null) {
                FontSizeUndoSnackbarHost(hostState, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            }
        }
    }
}




/**
 * Whether the strip keeps the controls' centred column (wide windows; ReadingProgressBar). On tap
 * shows only with the controls, so it keeps their column also while it slides out after them.
 */
internal fun stripCapped(settings: ReaderSettingsUiModel, areControlsVisible: Boolean): Boolean =
    areControlsVisible || settings.showProgressBar == null

@Composable
internal fun AnimatedProgressBar(
    settings: ReaderSettingsUiModel,
    areControlsVisible: Boolean,
    position: ProgressBarPosition,
    lastKnownPosition: PositionUiModel?,
    chapterTitle: String? = null,
    chapterReadingTimeInfo: ChapterReadingTimeInfo?,
    chapterInfo: ChapterInfo?,
    currentTime: String,
    audioStatus: String? = null,
    bookPage: BookPageInfo? = null,
    /** Whole-book fractions of this book's bookmarks. */
    bookmarkTicks: List<Double> = emptyList(),
    /** The copy's stored length: the book percent and ticks are the story's share (back matter left out). */
    bookLength: com.retro99.books.domain.BookLength? = null,
    /** The wide web window's footer line (wideReaderBars): page, a thin bar, time left and percent. */
    wide: Boolean = false,
    /** The reading panel (dock and scrubber) is up: the strip then repeats nothing it shows (QA-BUG-2381, 2291). */
    panelShown: Boolean = false,
) {
    val isVisible = when (settings.showProgressBar) {
        true -> settings.progressBarPosition == position
        null -> areControlsVisible
        false -> false
    }
    AnimatedVisibility(
        visible = isVisible,
        enter = fadeIn() + slideInVertically { it },
        exit = fadeOut() + slideOutVertically { it },
    ) {
        val renderedPage = settings.theme.renderedPageColor(appDark = Ember.colors.bg.luminance() < 0.5f, eink = Ember.style.isEink)
        val pageIsDark = renderedPage.luminance() < 0.5f
        ReadingProgressBar(
            // The same numbers Contents shows (ReaderViewState.progress).
            progress = readerProgress(lastKnownPosition, chapterInfo, chapterReadingTimeInfo, bookLength),
            bookPage = bookPage?.takeIf { page -> settings.showBookPages || page.always },
            chapterTitle = stripChapterTitle(chapterTitle ?: lastKnownPosition?.title.orEmpty(), panelShown),
            chapterProgressDisplayMode = settings.chapterProgressDisplayMode,
            fixedPosition = lastKnownPosition?.position,
            showTotalProgress = settings.showTotalProgress,
            progressIndicatorMode = settings.progressIndicatorMode,
            currentTime = if (wide) currentTime else stripClock(currentTime, fullscreen = settings.fullscreenMode, web = isWebPlatform()),
            showReadingTime = settings.showReadingTime,
            audioStatus = audioStatus,
            bookmarkTicks = bookmarkTicks.map { tick -> com.retro99.books.domain.BookFinish.storyProgression(tick, bookLength) ?: tick },
            wide = wide,
            controlsVisible = stripCapped(settings, areControlsVisible),
            // The wide footer has no surface of its own: its track sits on the page, so it takes
            // the track of the theme that matches the page (a Night app over a Sepia page was black).
            pageTrack = when {
                Ember.colors == EmberEinkColors -> Ember.colors.track
                pageIsDark -> EmberNightColors.track
                else -> EmberDayColors.track
            },
            pageInk = if (Ember.colors == EmberEinkColors) Ember.colors.ink2 else footerInk(renderedPage),
            // The strip is the page's colour, so there is no seam between them (QA-BUG-2293, 2389).
            surface = chromeSurface(renderedPage, Ember.colors.surface, Ember.style.isEink),
            panelShown = panelShown,
        )
    }
}

@Composable
private fun ReaderToolbar(
    bookTitle: String,
    onCloseClick: () -> Unit,
    onTocClick: () -> Unit,
    onBookmarksClick: () -> Unit,
    onSettingsClick: () -> Unit,
    showTtsAction: Boolean,
    ttsEnabled: Boolean,
    isTtsPlaying: Boolean,
    onTtsEnabledChange: (Boolean) -> Unit,
    onTtsPlayPause: () -> Unit,
    onVoiceSettings: () -> Unit,
    onInteraction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val closeLabel = stringResource(StringRes.general_close)
    val tocLabel = stringResource(StringRes.reader_action_toc)
    val bookmarksLabel = stringResource(StringRes.reader_action_bookmarks)
    val readAloudLabel = stringResource(StringRes.reader_action_readaloud)
    val settingsLabel = stringResource(StringRes.reader_action_settings)

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = Ember.colors.surface,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TooltipIconButton(
                tooltip = closeLabel,
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                onClick = {
                    onInteraction()
                    onCloseClick()
                },
            )

            Text(
                text = bookTitle,
                style = Ember.type.meta.copy(fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
                color = Ember.colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )

            TooltipIconButton(
                tooltip = tocLabel,
                icon = Icons.AutoMirrored.Filled.List,
                onClick = {
                    onInteraction()
                    onTocClick()
                },
            )

            TooltipIconButton(
                tooltip = bookmarksLabel,
                icon = Icons.Default.Bookmark,
                onClick = {
                    onInteraction()
                    onBookmarksClick()
                },
            )

            if (showTtsAction) {
                Box {
                    var ttsExpanded by remember { mutableStateOf(false) }
                    TooltipIconButton(
                        tooltip = readAloudLabel,
                        icon = Icons.AutoMirrored.Filled.VolumeUp,
                        onClick = {
                            onInteraction()
                            ttsExpanded = true
                        },
                    )
                    EmberDropdownMenu(
                        expanded = ttsExpanded,
                        onDismissRequest = { ttsExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(StringRes.settings_tts_enabled)) },
                            trailingIcon = {
                                Switch(
                                    checked = ttsEnabled,
                                    onCheckedChange = null,
                                )
                            },
                            onClick = {
                                onInteraction()
                                onTtsEnabledChange(!ttsEnabled)
                            },
                        )
                        if (ttsEnabled) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (isTtsPlaying) {
                                            stringResource(StringRes.reader_tts_pause)
                                        } else {
                                            stringResource(StringRes.reader_tts_read_aloud)
                                        },
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (isTtsPlaying) {
                                            Icons.Default.Pause
                                        } else {
                                            Icons.Default.PlayArrow
                                        },
                                        contentDescription = if (isTtsPlaying) {
                                            stringResource(StringRes.mini_player_pause)
                                        } else {
                                            stringResource(StringRes.mini_player_play)
                                        },
                                        modifier = Modifier.size(20.dp),
                                    )
                                },
                                onClick = {
                                    ttsExpanded = false
                                    onInteraction()
                                    onTtsPlayPause()
                                },
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(stringResource(StringRes.reader_tts_voice_settings))
                                },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.Settings,
                                        contentDescription = stringResource(StringRes.reader_tts_voice_settings),
                                        modifier = Modifier.size(20.dp),
                                    )
                                },
                                onClick = {
                                    ttsExpanded = false
                                    onInteraction()
                                    onVoiceSettings()
                                },
                            )
                        }
                    }
                }
            }

            TooltipIconButton(
                tooltip = settingsLabel,
                icon = Icons.Default.Settings,
                onClick = {
                    onInteraction()
                    onSettingsClick()
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FontSizeUndoSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    SnackbarHost(
        hostState = hostState,
        modifier = modifier,
    ) { snackbarData ->
        val dismissState = rememberSwipeToDismissBoxState()
        LaunchedEffect(dismissState.currentValue) {
            if (dismissState.currentValue != SwipeToDismissBoxValue.Settled) {
                snackbarData.dismiss()
            }
        }
        SwipeToDismissBox(
            state = dismissState,
            backgroundContent = {},
        ) {
            Snackbar(snackbarData = snackbarData)
        }
    }
}

/** The "Pages" counter: the book's pages when [bookPage] is given, else the chapter's. */
@Composable
private fun relativePageText(bookPage: BookPageInfo?, progress: ReaderProgress): String = when {
    bookPage == null -> progress.chapterPageLabel().orEmpty()
    bookPage.first == bookPage.last && bookPage.total != null ->
        stringResource(StringRes.reader_book_page_of, bookPage.first, bookPage.total)
    bookPage.first == bookPage.last -> stringResource(StringRes.reader_book_page, bookPage.first)
    bookPage.total != null ->
        stringResource(StringRes.reader_book_pages_range_of, bookPage.first, bookPage.last, bookPage.total)
    else -> stringResource(StringRes.reader_book_pages_range, bookPage.first, bookPage.last)
}

@Composable
private fun ReadingProgressBar(
    progress: ReaderProgress,
    bookPage: BookPageInfo?,
    chapterTitle: String?,
    chapterProgressDisplayMode: ChapterProgressDisplayMode,
    fixedPosition: Int?,
    showTotalProgress: Boolean,
    progressIndicatorMode: ProgressIndicatorMode,
    currentTime: String,
    showReadingTime: Boolean,
    modifier: Modifier = Modifier,
    audioStatus: String? = null,
    bookmarkTicks: List<Double> = emptyList(),
    wide: Boolean = false,
    pageTrack: Color = Ember.colors.track,
    /** The wide footer's text: it sits on the page, so it takes the page's own secondary ink. */
    pageInk: Color = Ember.colors.ink2,
    controlsVisible: Boolean = true,
    surface: Color = Ember.colors.surface,
    /** The reading panel is up: its scrubber has the page and time, so the strip does not repeat them (QA-BUG-2451). */
    panelShown: Boolean = false,
) {
    // Every number says what it counts (chapter or book), as Contents does.
    val pageInfoText = when (chapterProgressDisplayMode) {
        ChapterProgressDisplayMode.NONE -> ""
        ChapterProgressDisplayMode.PERCENTAGE -> (progress.chapterPercentLabel() ?: progress.bookPercentLabel()).orEmpty()
        ChapterProgressDisplayMode.RELATIVE -> relativePageText(bookPage, progress)
        ChapterProgressDisplayMode.FIXED -> fixedPosition?.let { stringResource(StringRes.reader_progress_position, it) }.orEmpty()
    }
    // While listening, the audio position replaces the reading-time estimate.
    val timeText = audioStatus ?: progress.chapterTimeLabel()?.takeIf { showReadingTime }
    val bookPercentText = progress.bookPercentLabel()?.takeIf { showTotalProgress && it != pageInfoText }
    val (pageLine, timeLine) = if (wide) StripNumbers(pageInfoText, timeText) else stripNumbers(pageInfoText, timeText, panelShown)
    // The bar shows one scope and says which.
    val bar = when (progressIndicatorMode) {
        ProgressIndicatorMode.NONE -> null
        ProgressIndicatorMode.CHAPTER ->
            if (progress.chapterPercent != null) progress.chapterPercent to progress.chapterPercentLabel()
            else (progress.bookPercent ?: 0) to progress.bookPercentLabel()
        ProgressIndicatorMode.BOOK -> (progress.bookPercent ?: 0) to progress.bookPercentLabel()
    }
    val ticks = if (progressIndicatorMode == ProgressIndicatorMode.BOOK) bookmarkTicks else emptyList()
    if (wide) {
        WideFooter(
            start = listOf(currentTime, pageInfoText).filter { it.isNotEmpty() }.joinToString(" · "),
            bar = bar,
            bookmarkTicks = ticks,
            end = listOfNotNull(timeText, bookPercentText).joinToString(" · "),
            track = pageTrack,
            ink = pageInk,
            modifier = modifier,
        )
        return
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = surface,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // Wide windows with the controls up: the strip's text sits in the reading panel's centred column, under its tiles.
                .then(
                    if (!controlsVisible || LocalWindowWidthClass.current == WindowWidthClass.Compact) Modifier
                    else Modifier.centredMaxWidth(contentMaxWidth),
                )
                .padding(horizontal = STRIP_SIDE_PADDING, vertical = 8.dp),
        ) {
            if (bar != null) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    LinearProgressIndicator(
                        progress = { bar.first / 100f },
                        modifier = Modifier.fillMaxWidth().semantics { bar.second?.let { contentDescription = it } },
                        color = Ember.colors.accent,
                        trackColor = pageTrack,
                    )
                    // Ticks mark bookmarks (not highlights) along the book.
                    com.retro99.reader.ui.reader.saved.BookmarkTicks(ticks)
                }
                Spacer(modifier = Modifier.height(4.dp))
            }

            // Clock, chapter title and book progress; with every number labelled the chapter's
            // numbers no longer fit beside them on a phone, so they take a line of their own.
            val chapterTitleText = chapterTitle ?: ""
            if (currentTime.isNotEmpty() || chapterTitleText.isNotEmpty() || bookPercentText != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Current time on the left (formatted according to user's locale)
                    // Only shown when showCurrentTime setting is enabled (currentTime is non-empty)
                    if (currentTime.isNotEmpty()) {
                        Text(
                            text = currentTime,
                            style = Ember.type.meta,
                            color = pageInk,
                            maxLines = 1,
                        )
                    }
                    Text(
                        text = chapterTitleText,
                        style = Ember.type.meta,
                        color = pageInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 8.dp),
                    )
                    bookPercentText?.let { Text(text = it, style = Ember.type.meta, color = pageInk, maxLines = 1) }
                }
            }

            // The chapter's numbers: page and time left, each with its scope.
            if (pageLine.isNotEmpty() || timeLine != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = pageLine,
                        style = Ember.type.meta,
                        color = pageInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    timeLine?.let { Text(text = it, style = Ember.type.meta, color = pageInk, maxLines = 1) }
                }
            }
        }
    }
}

/**
 * Handles key events for page navigation in the reader.
 *
 * Page Up/Down and Direction keys always control page navigation, respecting user's
 * configured actions for "up" and "down" buttons.
 *
 * Volume buttons only control page navigation when:
 * 1. Volume button navigation is enabled in settings
 * 2. Not in read-aloud mode (users need volume buttons for audio control)
 *
 * @return true if the key event was consumed, false otherwise
 */
internal fun handlePageNavigationKeyEvent(
    event: KeyEvent,
    settings: ReaderSettingsUiModel?,
    isReadAloud: Boolean,
    intentDispatcher: IntentDispatcher<ReaderIntent>,
): Boolean {
    // Only handle key down events to avoid double-triggering
    if (event.type != KeyEventType.KeyDown) return false

    // Get configured actions, with sensible defaults
    val upAction = settings?.volumeUpAction ?: NavigationAction.NEXT_PAGE
    val downAction = settings?.volumeDownAction ?: NavigationAction.PREVIOUS_PAGE

    return when (event.key) {
        // Page Up/Down and Direction keys always control page navigation
        // They respect the same action configuration as volume buttons
        Key.PageUp, Key.DirectionUp -> {
            dispatchNavigationAction(upAction, intentDispatcher)
            true
        }
        Key.PageDown, Key.DirectionDown -> {
            dispatchNavigationAction(downAction, intentDispatcher)
            true
        }
        // Volume buttons only work when enabled and not in read-aloud mode
        Key.VolumeUp -> {
            if (settings?.volumeButtonsEnabled == true && !isReadAloud) {
                dispatchNavigationAction(upAction, intentDispatcher)
                true
            } else {
                false
            }
        }
        Key.VolumeDown -> {
            if (settings?.volumeButtonsEnabled == true && !isReadAloud) {
                dispatchNavigationAction(downAction, intentDispatcher)
                true
            } else {
                false
            }
        }
        else -> false
    }
}

/**
 * Dispatches the appropriate navigation intent based on the action.
 */
private fun dispatchNavigationAction(
    action: NavigationAction,
    intentDispatcher: IntentDispatcher<ReaderIntent>,
) {
    when (action) {
        NavigationAction.NEXT_PAGE -> intentDispatcher(ReaderIntent.GoToNextPage)
        NavigationAction.PREVIOUS_PAGE -> intentDispatcher(ReaderIntent.GoToPreviousPage)
    }
}

/**
 * design/screens/web-ideas-2026-10-15/02-full-window-reader's footer: one thin line on the page's
 * colour, within the frame's width (inside the page-turn buttons' lanes).
 */
@Composable
private fun WideFooter(start: String, bar: Pair<Int, String?>?, bookmarkTicks: List<Double>, end: String, track: Color, ink: Color, modifier: Modifier) {
    Row(
        modifier.fillMaxWidth().padding(LocalReaderPageInset.current).padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(start, style = Ember.type.meta, color = ink, maxLines = 1)
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            if (bar != null) {
                Box(
                    Modifier.fillMaxWidth().height(3.dp).background(track).semantics {
                        bar.second?.let { contentDescription = it }
                        progressBarRangeInfo = ProgressBarRangeInfo(bar.first / 100f, 0f..1f)
                    },
                ) {
                    Box(Modifier.fillMaxWidth((bar.first / 100f).coerceIn(0f, 1f)).height(3.dp).background(Ember.colors.accent))
                }
                com.retro99.reader.ui.reader.saved.BookmarkTicks(bookmarkTicks)
            }
        }
        Text(end, style = Ember.type.meta, color = ink, maxLines = 1)
    }
}

/** The footer's text on a page of colour [page]: the matching Ember theme's secondary ink (4.5:1 or more). */
internal fun footerInk(page: Color): Color = if (page.luminance() < 0.5f) EmberNightColors.ink2 else EmberDayColors.ink2
