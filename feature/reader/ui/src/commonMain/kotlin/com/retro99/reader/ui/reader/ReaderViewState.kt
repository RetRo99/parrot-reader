package com.retro99.reader.ui.reader

import com.retro99.reader.ui.navigator.ChapterPreparationOffer
import com.retro99.reader.ui.navigator.QueuedChapterStorageBlock
import com.retro99.reader.ui.navigator.TtsPlaybackFailureReason
import com.retro99.base.result.AppError
import com.retro99.books.domain.model.BookKind
import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.linked.LinkedResumeOffer
import com.retro99.reader.ui.model.ChapterInfo
import com.retro99.reader.ui.model.ChapterReadingTimeInfo
import com.retro99.reader.ui.model.PositionConflictUiModel
import com.retro99.reader.ui.model.PositionSettleUi
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.reader.ui.navigator.TtsVoiceFallback
import com.retro99.reader.ui.publication.PublicationState
import com.retro99.reader.ui.tts.NeuralVoicePackage
import com.retro99.reader.ui.tts.PreparationPause
import com.retro99.reader.ui.tts.TtsChapterPreparationState
import com.retro99.reader.ui.tts.TtsPreparationProgress
import com.retro99.reader.ui.tts.TtsPreparedChapterAudio
import com.retro99.reader.ui.tts.TtsVoice

data class ReaderViewState(
    val bookType: BookType,
    val bookUuid: String,
    /** The "Previously..." offer for this return; null when none is due or after it is closed. */
    val previouslyCard: com.retro99.reader.ui.previously.PreviouslyCard? = null,
    val previouslySpeaking: Boolean = false,
    /** "Ask this book": the sheet's state; null while it is closed. */
    val ask: com.retro99.reader.ui.ask.AskUiState? = null,
    /** "Previously..." is on offer or was shown on this open: the old recap sheet does not open by itself. */
    val previouslyOffered: Boolean = false,
    /** The ebook file's kind; ReaderScreen picks the reader by it. */
    val bookKind: BookKind = BookKind.EPUB,
    val bookTitle: String = "",
    val bookAuthor: String = "",
    val bookCoverUrl: String? = null,
    val localFilePath: String? = null,
    val publicationState: PublicationState? = null,
    /** The open comic; null for every other kind. */
    val comic: com.retro99.reader.ui.reader.comic.ComicUiState? = null,
    val positionConflict: PositionConflictUiModel? = null,
    val isResolvingConflict: Boolean = false,
    /** The conflict side being applied right now; shows the progress on its card. */
    val resolvingConflictSide: com.retro99.books.ui.components.ConflictSide? = null,
    val conflictResolutionError: AppError? = null,
    val conflictServerName: String = "",
    /**
     * A self-settled conflict announcing itself as the quiet bar (spec §2); it does not
     * block anything, and the next page turn clears it. Unlike [positionConflict], the
     * reader may keep saving the followed position while it shows.
     */
    val positionSettleBar: PositionSettleUi? = null,
    /** What this device calls itself: "This phone", "This iPhone", "This tablet". */
    val thisDeviceName: String = "",
    /** A newer reading in another linked copy, offered in place of [positionConflict]. */
    val linkedResumeOffer: LinkedResumeOffer? = null,
    val isSettingsVisible: Boolean = false,
    val error: AppError? = null,
    // Current time formatted according to user's locale (updated every minute)
    val currentTime: String = "",
    // Media playback state for ReadAloud books
    val isPlaying: Boolean = false,
    /** A session is running, also while a slow voice makes the next sentence and nothing is audible. */
    val isSessionRunning: Boolean = false,
    val isNarrationLoading: Boolean = false,
    val isNarrationStartPending: Boolean = false,
    val isPlaybackRestartPending: Boolean = false,
    val isEarlyPlayPending: Boolean = false,
    val currentAudioPositionMs: Long = 0L,
    val totalDurationMs: Long? = null,
    /** Every chapter's words in reading order, for the book's time left; null until counted. */
    val bookWords: List<ChapterWords>? = null,
    /** This copy's stored length, for the shown book percent (its back matter left out) and "finished". */
    val bookLength: com.retro99.books.domain.BookLength? = null,
    // Whether the media player is ready (for ReadAloud books)
    val isAudioPlayerReady: Boolean = false,
    // Table of contents
    val tableOfContents: List<TocItemUiModel> = emptyList(),
    /** toc-fallback: [tableOfContents] are chapters Parrot found in the text; the Contents say so once. */
    val contentsFoundByParrot: Boolean = false,
    // Contents sheet (Chapters / Saved share one visibility flag)
    val isContentsVisible: Boolean = false,
    // The Contents sheet's tab: the one it opens on, then the one the reader picks in it.
    val contentsTab: ContentsTab = ContentsTab.CHAPTERS,
    // Contents sits beside the page (wide web windows), so a jump from it leaves it open.
    val contentsDocked: Boolean = false,
    // The web's panels dock beside the page from a 1200 window (ReaderWindow.wasmJs.kt), remembered on this browser.
    val panelPinned: Boolean = false,
    // Flat indices of the expanded TOC groups; kept for the reading session.
    val contentsExpandedGroups: Set<Int> = emptySet(),
    // "Back to where I was" after a chapter or bookmark jump; ages out after a few page turns.
    val jumpOrigin: PositionUiModel? = null,
    val journeyChapterProgressions: List<Double> = emptyList(),
    /** Where the top-level contents entries (Parts, Books) start: the scrubber's ticks when chapters are too many to draw. */
    val journeyPartProgressions: List<Double> = emptyList(),
    val chapterStartProgressions: List<Double> = emptyList(),
    // Narration of the Contents chapter's other files around the one playing (QA-BUG-NEW-user-email-4).
    val narrationChapterBeforeMs: Long = 0L,
    val narrationChapterAfterMs: Long = 0L,
    val journeyReturn: ReaderReturnPlace? = null,
    val returnedReadingPlace: ReaderReturnPlace? = null,
    val showReadingControlsHint: Boolean = false,
    /** Page turns this session by tap zone, button or swipe; the first-time guide counts them (rd-highlight). */
    val pageTurns: Int = 0,
    // The return dot's back and forward history (R3): per session, never saved.
    val returnHistory: ReturnHistory = ReturnHistory(),
    // Current chapter info (page position and word count) based on actual viewport display
    val chapterInfo: ChapterInfo? = null,
    // The book pages on screen, shown in place of the chapter's when the setting asks (or [BookPageInfo.always])
    val bookPage: BookPageInfo? = null,
    // Estimated reading time for the current chapter
    val chapterReadingTimeInfo: ChapterReadingTimeInfo? = null,
    // Flag to show snackbar when ReadAloud book has no media overlays
    val showNoAudioMessage: Boolean = false,
    /** The chosen voice could not start or stalled; another reads instead (TtsController.voiceFallbacks). */
    val ttsVoiceFallback: TtsVoiceFallback? = null,
    val showTtsPlaybackFailed: Boolean = false,
    /** Play turned the page back to where the voice paused (QA-BUG-0724): the notice and its action; null once the page moves. */
    val playBackNotice: PlayBackNotice? = null,
    /** The notice's action could not go back to its page: a short message says so (QA-BUG-0724). */
    val showPlayBackFailed: Boolean = false,
    /** Why the last read-aloud start failed, when the screen names it (the speech server: key refused, unreachable, too slow); null for the plain message. */
    val ttsPlaybackFailureReason: TtsPlaybackFailureReason? = null,
    /** The speech server's failure shown on the Listening sheet: it stays until the next attempt (the snackbar's own timeout does not clear it). */
    val ttsSpeechServerFailure: TtsPlaybackFailureReason? = null,
    /** The failure was a start that took too long; the place was kept (B2). */
    val ttsPlaybackKeptPlace: Boolean = false,
    /** The failure was a chapter that could not be loaded (RA-48 b). */
    val ttsChapterUnavailable: Boolean = false,
    // The selected voice is not on this device and prepared audio ran out (plan 3.6): its name.
    val ttsVoiceMissingName: String? = null,
    val showPositionSaveFailed: Boolean = false,
    // Sleep timer state for ReadAloud playback. Null means no active timer.
    val sleepTimerRemainingMs: Long? = null,
    // The duration the running timer was started with, so the sheet marks its choice (round 3).
    val sleepTimerChosenMs: Long? = null,
    // "End of ch.": pauses after the chapter's last sentence, with no time of its own (RA-39).
    val sleepAtChapterEnd: Boolean = false,
    // What the custom sleep timer dialog opens with.
    val sleepCustomMinutes: Int = 5,
    // Shows a one-time prompt when the sleep timer is close to ending.
    val showSleepTimerWarningPrompt: Boolean = false,
    // Bookmarks, highlights and notes, and their UI in the reader.
    val saved: com.retro99.reader.ui.reader.saved.ReaderSavedState = com.retro99.reader.ui.reader.saved.ReaderSavedState(),
    val pronunciation: PronunciationUi = PronunciationUi(),
    // When true, shows the audiobook-style audio-only UI instead of the EPUB text view
    val isAudioOnlyMode: Boolean = false,
    /** Cast (a voice per character) for this book: the switch and what the analysis found. */
    val castStatus: com.retro99.reader.ui.tts.CastStatus = com.retro99.reader.ui.tts.CastStatus.Off,
    val castRoster: List<com.retro99.reader.domain.cast.CastRosterEntry> = emptyList(),
    /** Voices a character can be given; filled when the Characters' voices sheet opens. */
    val castVoiceChoices: List<TtsVoice> = emptyList(),
    val isCastVoicesVisible: Boolean = false,
    /** The "This is..." sheet, while it is up. */
    val castThisIs: CastThisIs? = null,
    val isTtsReadAloud: Boolean = false,
    val canExportChapterAudio: Boolean = false,
    val chapterAudioExport: ChapterAudioExportState? = null,
    /** The platform can prepare chapter audio; the prepare row shows only where it can. */
    val canPrepareChapters: Boolean = true,
    val ttsVoices: List<TtsVoice> = emptyList(),
    val selectedTtsVoiceId: String? = null,
    val defaultVoiceReadyForGuide: Boolean = false,
    /** Another voice's id only while its prepared audio is currently playing. */
    val playingPreparedVoiceId: String? = null,
    /** RA-15: how much of the chapter is read live because it changed since it was prepared. */
    val preparedReadLive: com.retro99.reader.ui.tts.PreparedReadLive? = null,
    val isTtsVoicePreparing: Boolean = false,
    val preparingTtsVoicePackage: NeuralVoicePackage? = null,
    val ttsVoicePreparationProgress: TtsPreparationProgress? = null,
    val failedTtsVoicePackage: NeuralVoicePackage? = null,
    /** iPhone: neural voice packages reading in the system voice for memory, and why; the Listening sheet says so for the chosen voice. */
    val neuralVoiceFallbacks: Map<NeuralVoicePackage, TtsVoiceFallback> = emptyMap(),
    /** Set while the failed download was refused for space: the free bytes it needs. */
    val ttsVoicePackNeededFreeBytes: Long? = null,
    /** A pack download waiting for the answer to "download on mobile data?" (QA-BUG-0195). */
    val pendingMobileDataPack: NeuralVoicePackage? = null,
    /** The one-time offer of the Slovenian voice artur for this book; null when none is due. */
    val arturOffer: ArturOffer? = null,
    /** A tapped prepared-chapter download waiting for the same answer (QA-BUG-0309). */
    val pendingMobileDataChapterDownload: ChapterDownloadAsk? = null,
    val deletingTtsVoicePackage: NeuralVoicePackage? = null,
    val failedTtsVoicePackageDeletion: NeuralVoicePackage? = null,
    val hasAcceptedSupertonicTerms: Boolean = false,
    /** RA-3: the Supertonic voice picked last on this device, for "Switch to Supertonic". */
    val lastSupertonicVoiceId: String? = null,
    val ttsPreviewingVoiceId: String? = null,
    val isTtsPreviewPlaying: Boolean = false,
    /** Voice to select once its pack finishes downloading. */
    val pendingTtsVoiceId: String? = null,
    /** Language of the open book as a BCP 47 tag, when the publication declares one. */
    val bookLanguage: String? = null,
    val isListening: Boolean = false,
    val listeningPreview: ListeningPreview = ListeningPreview(),
    val recordedListeningReturn: RecordedListeningReturn? = null,
    val recordedListeningChapterTitle: String? = null,
    val listeningStartPoint: ListeningStartPoint = ListeningStartPoint.CURRENT_PAGE,
    // Source the user chose while a book has both; null means the book's default source.
    val activeSource: ListenSource? = null,
    // The sentence the device voice is reading, counted from one; null when it is reading
    // none. Total of the chapter loaded for it, zero before any sentences are loaded.
    val ttsSentenceNumber: Int? = null,
    /** Read aloud goes on while the page was turned away from it by hand (RA-13). */
    val isAwayFromVoice: Boolean = false,
    val isAwayFromRecordedNarration: Boolean = false,
    /** Where the shown file's Contents anchors start, when it holds several entries (RA-50). */
    val tocAnchorStarts: FileAnchorStarts? = null,
    val ttsSentenceCount: Int = 0,
    /** Prepared audio of the chapter on screen, for the current voice, speed and pitch. */
    val preparedChapterAudio: TtsPreparedChapterAudio = TtsPreparedChapterAudio.NotPrepared,
    /** This device's own per-sentence averages for the selected voice, when it has any. */
    val preparedChapterMeasured: PreparedChapterMeasured = PreparedChapterMeasured(),
    /** Sentences and characters of the chapter on screen, once counted for the open sheet. */
    val preparedChapterText: PreparedChapterText? = null,
    /** What Parrot Cloud holds for that chapter and what it is doing about it. */
    val preparedChapterCloud: PreparedChapterCloudInputs = PreparedChapterCloudInputs(),
    /** Run 5: the Dropbox offer and card of the read-aloud sheet. */
    val dropboxSheet: DropboxSheetUi = DropboxSheetUi(),
    /** The one chapter preparation, whichever chapter it belongs to. */
    val chapterPreparation: TtsChapterPreparationState = TtsChapterPreparationState.Idle,
    /**
     * Whether the selected voice cannot keep up on this phone, so the row asks loudly
     * (design decision 3). From this device's own speed samples and from live playback
     * having waited for synthesis.
     */
    val isPreparedChapterVoiceSlow: Boolean = false,
    /** RA-3 (c): live reading is falling behind right now. */
    val isLiveFallingBehind: Boolean = false,
    val chapterPreparationOffer: ChapterPreparationOffer? = null,
    val chapterPreparationFeedback: ChapterPreparationFeedback? = null,
    val offeredPreparationRequest: ChapterPreparationOffer? = null,
    val queuedChapterBlockedByStorage: QueuedChapterStorageBlock? = null,
    /**
     * Whether this phone will show the preparation's notification. Preparing runs in a
     * foreground service, so a refusal stops it before it starts.
     */
    val areNotificationsAllowed: Boolean = true,
    /** D2: whether iOS has stopped the running chapter for now; NONE on Android. */
    val preparationPause: PreparationPause = PreparationPause.NONE,
    /** D2: "iPhone"/"iPad" picks the iPhone wording; null keeps Android's. */
    val preparationDeviceName: String? = null,
    /** Place in the contents of the chapter being prepared, when the contents can place it. */
    val preparingChapterNumber: Int? = null,
    /** Which chapters of this book have prepared audio, for the Contents list. */
    val preparedChapterStatuses: Map<String, PreparedChapterStatus> = emptyMap(),
    /** Where the chapter on screen stands with the chapter-audio queue. */
    val preparedChapterQueue: PreparedChapterQueue = PreparedChapterQueue(),
    /** The whole queue, for the "Chapter audio" sheet. */
    val chapterAudioQueue: List<ChapterAudioQueueEntry> = emptyList(),
    /**
     * What the Contents card's "Prepare next 3" would queue, in reading order. Empty hides
     * the card, which is how the design's "hidden when none are left or the book uses
     * recorded narration" is expressed. See [chooseNextChaptersToPrepare].
     */
    val prepareNextHrefs: List<String> = emptyList(),
    val isChapterAudioQueueVisible: Boolean = false,
    val listenPanel: ListenPanelState = ListenPanelState.Closed,
    val isBookSearchVisible: Boolean = false,
    val bookSearchQuery: String = "",
    val bookSearchSessionId: Long = 0,
    val bookSearchResults: List<ReaderSearchResult> = emptyList(),
    val isBookSearchLoading: Boolean = false,
    val bookSearchFailed: Boolean = false,
    val bookSearchComplete: Boolean = false,
    /** Number of kept matches; equals [bookSearchResults].size. */
    val bookSearchCount: Int = 0,
    /** True when matches were dropped at the result limit. */
    val bookSearchCapped: Boolean = false,
    val bookSearchAvailable: Boolean = true,
    val bookSearchNoTextLayer: Boolean = false,
    val bookSearchIgnoresCaseAndAccents: Boolean = false,
    val bookSearchRecents: List<RecentBookSearch> = emptyList(),
    val bookSearchReadingOrder: List<String> = emptyList(),
    val bookSearchBoundaries: List<SearchChapterBoundary> = emptyList(),
    val selectedSearchIndex: Int? = null,
    val isFindBarVisible: Boolean = false,
    val searchOrigin: PositionUiModel? = null,
    // Spoiler protection: everything beyond the boundary is hidden until explicitly revealed.
    /** The furthest point reached in this book; null means nothing is hidden. */
    val searchBoundary: SearchBoundaryMark? = null,
    /** Reveal applies to the current query only. */
    val searchAheadRevealed: Boolean = false,
    /** Book-search results index where the "After your page" section starts, once revealed. */
    val searchAheadSplitIndex: Int? = null,
    val isSearchAheadLoading: Boolean = false,
    val searchAheadComplete: Boolean = false,
    /** Find-bar prompt offering to search past the boundary. */
    val showSearchContinuePrompt: Boolean = false,
) {
    val isListenSheetVisible: Boolean get() = listenPanel != ListenPanelState.Closed
    val isVoiceSettingsVisible: Boolean get() = listenPanel == ListenPanelState.Voice

    /** Opening the Listen panel (either page) closes the Contents and Search sheets. */
    fun openingListenPanel(page: ListenPanelState): ReaderViewState =
        copy(listenPanel = page, isContentsVisible = false, isBookSearchVisible = false)

    internal fun openingCastVoices(choices: List<TtsVoice>): ReaderViewState =
        openingListenPanel(ListenPanelState.Closed).copy(isCastVoicesVisible = true, castVoiceChoices = choices)

    /**
     * Reading is on: audio sounds, the next sentence is being made, or a start is on its
     * way. Every play/pause control shows Pause while this is true (D1).
     */
    val isReadingOn: Boolean
        get() = isPlaying || isSessionRunning || isNarrationStartPending

    /** A recorded return needs live audio; Device Voice can also return to its held pause. */
    val showsBackToListening: Boolean
        get() = isListening && when (listenSource) {
            ListenSource.NARRATION -> isPlaying && isAwayFromRecordedNarration
            ListenSource.DEVICE_VOICE -> isAwayFromVoice
        }

    /** RA-3 (c): the Listen sheet's falling-behind line, only while reading is on (not paused). */
    val showsLiveFallingBehind: Boolean
        get() = isLiveFallingBehind && isReadingOn

    /** The listening controls offer Pause during playback or while setup or a page jump is starting it. */
    val isTransportOn: Boolean
        get() = isReadingOn || isPlaybackRestartPending || isEarlyPlayPending

    /** Reading is on but nothing is audible yet: the controls add a busy sign (D1). */
    val isAwaitingAudio: Boolean
        get() = isTransportOn && !isPlaying

    /**
     * Reading is on and the engine is still making or starting the first audio of the session (a start on
     * its way, or the first clip, also after a voice change). Not the gap between two sentences of a
     * running session, which is [isAwaitingAudio] but not "Starting…" (the Listen dock's LOADING).
     */
    val isWaitingForFirstAudio: Boolean
        get() = isAwaitingAudio && (isNarrationLoading || isNarrationStartPending || isPlaybackRestartPending || isEarlyPlayPending)

    /**
     * Whether this is a ReadAloud book with media overlay support.
     * Both conditions must be true: the book type must be READALOUD and
     * the publication must have media overlays.
     */
    val isReadAloud: Boolean
        get() = bookType == BookType.READALOUD && publicationState?.publication?.hasMediaOverlays == true

    /** Which audio system drives playback: recorded narration is the default when the book has it. */
    val listenSource: ListenSource
        get() = activeSource ?: if (isReadAloud) ListenSource.NARRATION else ListenSource.DEVICE_VOICE

    internal val playbackReadyForGuide: Boolean
        get() = when (listenSource) {
            ListenSource.NARRATION -> isReadAloud
            ListenSource.DEVICE_VOICE -> isTtsReadAloud && if (selectedTtsVoiceId == null) {
                defaultVoiceReadyForGuide || ttsVoices.any { !it.isNeural && it.isDownloaded }
            } else {
                ttsVoices.any { it.id == selectedTtsVoiceId && it.isDownloaded }
            }
        }

    /** True when the book has recorded narration and the device can also read it aloud. */
    val canSwitchListenSource: Boolean
        get() = isReadAloud && isTtsReadAloud

    /**
     * Convenience accessor for the current reader settings.
     * Returns null if no publication is loaded.
     */
    val currentSettings get() = publicationState?.settings

    /**
     * Where [href] sits in the book's contents, counted from one, or null when the contents
     * cannot place it — which a table of contents need not be able to do. Compared in the
     * href's comparison form, so an entry with a fragment still matches its file.
     */
    fun chapterNumberOf(href: String): Int? {
        val wanted = normaliseTocHref(href)
        val index = tableOfContents.indexOfFirst { item -> normaliseTocHref(item.href) == wanted }
        return index.takeIf { it >= 0 }?.plus(1)
    }

    /**
     * The queue's job for [href], when this chapter has one. The row's Remove belongs to
     * this chapter rather than to a job the row was handed, so the id is looked up here —
     * the sheet, which draws a row per job, names them directly instead.
     */
    fun chapterAudioQueueJobFor(href: String?): String? {
        if (href == null) return null
        // By file: the queue holds one job per file, and its title is now a range name.
        val wanted = normaliseTocHref(href)
        return chapterAudioQueue.firstOrNull { entry ->
            entry.bookId == bookUuid && normaliseTocHref(entry.chapterHref) == wanted
        }?.jobId
    }

    /**
     * Convenience accessor for the current reading position.
     * Returns null if no publication is loaded or position is not set.
     */
    val currentPosition get() = publicationState?.position

    /** PDF and comics have no text yet: no highlights, notes, dictionary, search, listening or text settings. */
    val hasTextLayer: Boolean get() = bookKind == BookKind.EPUB
}

/** Tabs of the reader Contents sheet. */
enum class ContentsTab { CHAPTERS, SAVED }

/** What the "This is..." sheet shows for a selected line. */
sealed interface CastThisIs {
    /** The selection lies in no quote the cast found. */
    data object NoQuote : CastThisIs

    /** Pick who says [hit]. */
    data class Pick(val hit: com.retro99.reader.domain.cast.CastQuoteHit) : CastThisIs
}

/** What the artur offer sheet shows: the pack's download size in MB, null while the manifest has none. */
data class ArturOffer(val sizeMb: Int?)
