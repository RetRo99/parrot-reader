package com.retro99.reader.ui


import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.testing.Shot
import com.retro99.base.ui.testing.captureGallery
import com.retro99.books.domain.model.BookHome
import com.retro99.books.domain.model.BookType
import com.retro99.books.ui.components.LinkedCopyFormat
import com.retro99.books.ui.components.LinkedResumeDialog
import com.retro99.books.ui.components.LinkedResumeUiModel
import com.retro99.reader.ui.ask.RemoveAskServiceDialog
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.reader.ui.reader.AudioSheetActions
import com.retro99.reader.ui.reader.AudioSheetUi
import com.retro99.reader.ui.reader.ListenPanel
import com.retro99.reader.ui.reader.ListenPanelState
import com.retro99.reader.ui.reader.TtsSentencePosition
import com.retro99.reader.ui.reader.ListeningPreview
import com.retro99.reader.ui.reader.MiniPlayerListeningPanel
import com.retro99.reader.ui.playback.NowPlayingInfo
import com.retro99.reader.ui.reader.NowPlayingUi
import com.retro99.reader.ui.reader.ReaderAudioSheet
import com.retro99.reader.ui.reader.ReaderBookPanel
import com.retro99.reader.ui.reader.ReaderMiniPlayer
import com.retro99.reader.ui.reader.ReaderViewState
import com.retro99.reader.ui.reader.ReaderJourneyFooter
import com.retro99.reader.ui.reader.ReaderQuickDisplay
import com.retro99.reader.ui.reader.ReaderReadingPanel
import com.retro99.reader.ui.reader.ReaderReturnPlace
import com.retro99.reader.ui.reader.ScrubberUi
import com.retro99.reader.ui.reader.SleepTimerDurationDialog
import com.retro99.reader.ui.reader.SleepTimerEndingPrompt
import com.retro99.reader.ui.pen.PenMode
import com.retro99.reader.ui.pen.PenToolbar
import com.retro99.reader.ui.previously.PreviouslyCard
import com.retro99.reader.ui.previously.ReaderPreviouslyHost
import com.retro99.reader.ui.reader.ArturOffer
import com.retro99.reader.ui.reader.ArturOfferSheet
import com.retro99.reader.ui.reader.BetterVoicesPage
import com.retro99.reader.ui.reader.ChapterMobileDataDialog
import com.retro99.reader.ui.reader.OwnVoiceDeleteDialog
import com.retro99.reader.ui.reader.ReaderErrorView
import com.retro99.reader.ui.reader.ReaderSheet
import com.retro99.reader.ui.reader.RemoveSpeechServerDialog
import com.retro99.reader.ui.reader.saved.SentencePhase
import com.retro99.reader.ui.reader.saved.SentenceSheet
import com.retro99.reader.ui.navigator.PageRect
import com.retro99.reader.ui.navigator.PageText
import com.retro99.reader.ui.reader.saved.ReaderTextSelection
import com.retro99.reader.ui.reader.saved.SelectionToolbar
import com.retro99.saved.ui.selection.SelectionMenuConfig
import com.retro99.saved.ui.selection.SelectionMenuPreview
import com.retro99.dictionary.DefinitionState
import com.retro99.dictionary.DictionaryEntry
import com.retro99.dictionary.DictionaryGroup
import com.retro99.dictionary.DictionarySense
import com.retro99.reader.ui.reader.saved.SentenceSheetState
import com.retro99.reader.ui.recap.RecapConsentSheet
import com.retro99.reader.ui.reader.VoicesSheet
import com.retro99.reader.ui.tts.TtsVoice
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.koin.core.logger.Level
import org.koin.mp.KoinPlatform
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import resources.translations.book_detail_phone_missing
import resources.translations.general_retry
import resources.translations.general_cancel
import resources.translations.reader_audio_sleep_timer
import resources.translations.sleep_timer_custom_message
import resources.translations.sleep_timer_start

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class UiGalleryTest {

    @Test
    fun selectionMenuWithDefinition() = captureGallery("92") {
        Box(Modifier.fillMaxSize()) {
            readerPage("Chapter 2") {}
            SelectionToolbar(
                selection = ReaderTextSelection("c2.xhtml", "application/xhtml+xml", PageText(
                    quote = "bank", rect = PageRect(122.0, 100.0, 162.0, 122.0),
                )),
                definition = DefinitionState.Found(DictionaryEntry("bank", groups = listOf(
                    DictionaryGroup("noun", listOf(DictionarySense("The land alongside a river."))),
                ))),
                config = SelectionMenuConfig(preview = SelectionMenuPreview.Definition),
                pageTopDp = 0f, bottomObstructionDp = 0f, topObstructionDp = 0f,
                isDarkPage = false, onSaved = {}, readFromHere = true, modifier = Modifier.fillMaxSize(),
            )
        }
    }

    @Test
    fun readerQuietPage() = captureGallery("88") {
        readerPage("Chapter 2") {
            ReaderJourneyFooter("Page 3 of 9 in chapter", "19% of book", false, null, null, {}, {})
        }
    }

    @Test
    fun readerMiniPlayer() = captureGallery("91") {
        readerPage("Chapter 2") {
            Column {
                ReaderMiniPlayer(
                    NowPlayingUi(
                        isNarration = false,
                        title = "The Pool of Tears",
                        subtitle = "Built-in voice · Sentence 12 of 34",
                        miniLabel = "Playing · Built-in voice",
                        stripLabel = "Sentence 12 of 34",
                        progress = 0.35f,
                        isPlaying = true,
                        isLoading = false,
                        description = "The Pool of Tears, built-in voice playing",
                    ),
                    onOpen = {}, onPlayPause = {}, journey = true,
                )
                ReaderJourneyFooter("Page 3 of 9 in chapter", "19% of book", false, null, null, {}, {})
            }
        }
    }

    @Test
    fun readerFirstPage() = captureGallery("reader-first-page") {
        readerPage("Chapter 1") {
            ReaderJourneyFooter("Page 1 of 8 in chapter", "3% of book", true, null, null, {}, {})
        }
    }

    @Test
    fun readerBookControls() = captureGallery("reader-book-controls") {
        readerPage("Chapter 1") {
            Column {
                ReaderReadingPanel(
                    dock = null, isEink = false, onContents = {}, onSearch = {}, onPlay = {}, onOpenListen = {},
                    onFix = {}, onDisplay = {}, onSeek = {}, firstJourney = true,
                    scrubber = ScrubberUi(0.23f, "", "", "23% of book", chapterTicks = listOf(0.08, 0.15, 0.32, 0.58, 0.82)),
                )
                ReaderJourneyFooter("Page 4 of 8 in chapter", "23% of book", false, null, null, {}, {})
            }
        }
    }

    @Test
    fun readerBookControlsLongBook() = captureGallery("reader-book-controls-150-chapters") {
        readerPage("Chapter 75") {
            Column {
                ReaderReadingPanel(
                    dock = null, isEink = false, onContents = {}, onSearch = {}, onPlay = {}, onOpenListen = {},
                    onFix = {}, onDisplay = {}, onSeek = {}, firstJourney = true,
                    scrubber = ScrubberUi(
                        0.5f, "", "", "50% of book",
                        chapterTicks = List(150) { (it + 1) / 151.0 }, partTicks = listOf(0.2, 0.4, 0.6, 0.8),
                    ),
                )
                ReaderJourneyFooter("Page 4 of 8 in chapter", "50% of book", false, null, null, {}, {})
            }
        }
    }

    @Test
    fun readerBookPanel() = captureGallery("95") {
        ReaderBookPanel(
            state = ReaderViewState(
                bookType = BookType.EBOOK,
                bookUuid = "gallery",
                isContentsVisible = true,
                bookTitle = "Alice’s Adventures in Wonderland",
                tableOfContents = listOf(
                    TocItemUiModel("chapter1.xhtml", "Down the Rabbit-Hole"),
                    TocItemUiModel("chapter2.xhtml", "The Pool of Tears"),
                    TocItemUiModel("chapter3.xhtml", "A Caucus-Race and a Long Tale"),
                ),
            ),
            dispatch = {}, onSaved = {}, onChapterClick = {}, footer = null, docked = false,
        )
    }

    @Test
    fun readerListening() = captureGallery("107") {
        readerPage("Chapter 2") {}
        ReaderAudioSheet(listeningUi, hasNarration = true, canSwitchSource = true, actions = listeningActions)
    }

    @Test
    fun readerListeningTimer() = captureGallery("109") {
        readerPage("Chapter 2") {}
        ReaderAudioSheet(
            listeningUi.copy(sleepRemainingMs = 856_000L, sleepChosenMs = 900_000L),
            hasNarration = true, canSwitchSource = true, actions = listeningActions,
        )
    }

    @Test
    fun readerSleepTimerEnding() = captureGallery("110") {
        ReaderAudioSheet(listeningUi, hasNarration = true, canSwitchSource = true, actions = listeningActions)
        SleepTimerEndingPrompt(55_000L, onKeepListening = {}, onLetEnd = {})
    }

    @Test
    fun miniPlayerListening() {
        captureGallery("mini-player-listening") { miniPlayerListeningFixture() }
        captureGallery("mini-player-listening", Shot.PhoneNight) { miniPlayerListeningFixture() }
    }

    @Composable
    private fun miniPlayerListeningFixture() {
        Box(Modifier.fillMaxSize()) {
            Text("Library", Modifier.padding(24.dp), style = Ember.type.screenTitle)
            MiniPlayerListeningPanel(
                info = NowPlayingInfo("local", "book", BookType.READALOUD, "Pride and Prejudice", null),
                ended = false, playing = true, wide = false,
                speed = 1.25f, speedError = false, remainingMs = null, chosenMs = null,
                chapterEnd = false, canEndAtChapter = true, customMinutes = 25, timerExpired = false,
                place = "Chapter 7 · 12:48",
                onClose = {}, onOpenBook = {}, onPlayPause = {}, onSpeed = {}, onStartTimer = {},
                onCustomTimer = {}, onChapterTimer = {}, onExtendTimer = {}, onStopTimer = {},
            )
        }
    }

    @Test
    fun readerCustomSleepTimer() = captureGallery("reader-listening-custom-timer") {
        ReaderAudioSheet(listeningUi, hasNarration = true, canSwitchSource = true, actions = listeningActions)
        SleepTimerDurationDialog(
            title = stringResource(StringRes.reader_audio_sleep_timer),
            message = stringResource(StringRes.sleep_timer_custom_message),
            confirmLabel = stringResource(StringRes.sleep_timer_start),
            dismissLabel = stringResource(StringRes.general_cancel),
            initialMinutes = 25, onConfirm = {}, onDismiss = {},
        )
    }

    @Test
    fun readerMoreListeningOptions() = captureGallery("reader-listening-more") {
        readerPage("Chapter 2") {}
        ReaderAudioSheet(
            listeningUi.copy(pronunciationCount = 2),
            hasNarration = true, canSwitchSource = true, actions = listeningActions, initialMoreOpen = true,
        )
    }

    @Test
    fun readerChapterPreparationOffer() {
        for (shot in listOf(Shot.PhoneDay, Shot.PhoneNight)) {
            captureGallery("reader-chapter-preparation-offer", shot) {
                readerPage("Chapter 2") {}
                ListenPanel(ListenPanelState.Listen, isEink = false, onBack = {}, journey = true) {
                    ReaderAudioSheet(
                        listeningUi.copy(
                            hasStarted = true, isPlaying = true, showChapterPreparationOffer = true,
                            listeningPreview = ListeningPreview(voiceExcerpt = "Alice took up the fan and gloves."),
                            sentencePosition = TtsSentencePosition(number = 3, count = 9),
                        ),
                        hasNarration = false, canSwitchSource = false, actions = listeningActions,
                    )
                }
            }
        }
    }

    @Test
    fun readerWhoReads() {
        // The voice chooser resolves the optional Own Voice feature through Koin.
        KoinPlatform.startKoin(emptyList(), Level.NONE)
        try {
            captureGallery("reader-who-reads") {
                readerPage("Chapter 2") {}
                VoicesSheet(
                    voices = listOf(
                        TtsVoice("kokoro:af_heart", "Heart", "en-US", isNeural = true, isDownloaded = false, downloadSizeBytes = 162_000_000L),
                        TtsVoice("system-english", "English (United States)", "en-US", regionLabel = "United States"),
                    ),
                    selectedVoiceId = null, pendingVoiceId = null, bookLanguage = "en",
                    preparingVoicePackage = null, preparationProgress = null, failedVoicePackage = null,
                    packNeededFreeBytes = null, deletingVoicePackage = null, pendingMobileDataPack = null,
                    onConfirmMobileData = {}, onDeclineMobileData = {}, hasAcceptedSupertonicTerms = false,
                    previewingVoiceKey = null, isPreviewPlaying = false, isEink = false,
                    onVoiceSelected = {}, onDownloadPackage = {}, onUpdatePackage = {}, onDeletePackage = {},
                    onRetryPackage = {}, onCancelPreparation = {}, onAcceptTermsAndDownload = {},
                    onAcceptTermsAndSelect = {}, onPreviewVoice = { _, _ -> }, onStopPreview = {}, onClose = {},
                    onBackToReadAloud = {}, listeningChooser = true, recordedNarration = true,
                )
            }
        } finally {
            stopKoin()
        }
    }

    private val listeningUi = AudioSheetUi(
        isNarration = false, chapterLabel = "The Pool of Tears", isPlaying = false, isLoading = false,
        positionMs = 0, totalMs = null, sentencePosition = null, speed = 1f, rate = 1f, pitch = 1f, voice = null,
        isVoicePreparing = false, preparationProgress = null, voiceDownloadFailed = false, sleepRemainingMs = null,
        isAudioOnly = false, isEink = false, listeningPlace = "Page 3 of 9 in chapter",
        listeningPreview = ListeningPreview(pageExcerpt = "Alice took up the fan and gloves."),
    )

    private val listeningActions = AudioSheetActions(
        onDismiss = {}, onStop = {}, onPlayPause = {}, onSeek = {}, onSkipBack = {}, onSkipForward = {},
        onPreviousChapter = {}, onNextChapter = {}, onSpeed = {}, onRate = {}, onPitch = {},
        onChangeVoice = {}, onSelectSource = {}, onAudioOnly = {}, onStartSleepTimer = {},
        onCancelSleepTimer = {}, onPlayFrom = {},
    )

    @Test
    fun readerDisplaySheet() = captureGallery("reader-display-sheet") {
        readerPage("Chapter 1") {}
        ReaderQuickDisplay(ReaderSettingsUiModel(), false, {}, {}, {}, {})
    }

    @Test
    fun readerDisplayPopover() = captureGallery("reader-display-popover") {
        readerPage("Chapter 1") {}
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopEnd) {
            Box(Modifier.padding(12.dp)) {
                EmberButton("Display", {}, style = EmberButtonStyle.Outline)
                ReaderQuickDisplay(ReaderSettingsUiModel(fontSize = 1.15), true, {}, {}, {}, {})
            }
        }
    }

    @Test
    fun readerReturnPlace() = captureGallery("reader-return-place") {
        val position = PositionUiModel(null, "chapter1.xhtml", "application/xhtml+xml", null, 0.2, null, 0.23, null, null)
        val origin = ReaderReturnPlace(position, "Chapter 1", 4, "The morning was bright and the air was fresh.")
        readerPage("Chapter 3") {
            ReaderJourneyFooter(null, null, false, origin, null, {}, {})
        }
    }

    @Composable
    private fun readerPage(chapter: String, footer: @Composable () -> Unit) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.padding(horizontal = 24.dp, vertical = 36.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(chapter, style = Ember.type.bookTitle, color = Ember.colors.ink)
                Text(
                    "Alice was beginning to get very tired of sitting by her sister on the bank, and of having nothing to do.",
                    style = Ember.type.author, color = Ember.colors.ink,
                )
            }
            footer()
        }
    }

    @Test
    fun penToolbar() = captureGallery("94") {
        PenToolbar(PenMode().apply { available = true; active = true; stylusSeen = true })
    }

    @Test
    fun sentenceTranslation() = captureGallery("100") {
        SentenceSheet(
            SentenceSheetState("What do you think of this?", "en", "sl", SentencePhase.Ready("Kaj misliš o tem?", true, true)),
        ) {}
    }

    @Test
    fun resumeInReader() = captureGallery("104") {
        LinkedResumeDialog(
            LinkedResumeUiModel("Chapter 5", 36, false, BookHome.Storyteller, LinkedCopyFormat.Ebook, false, null),
            {}, {},
        )
    }

    @Test
    fun deleteOwnVoice() = captureGallery("119") {
        OwnVoiceDeleteDialog({}, {})
    }

    @Test
    fun offerArturVoice() = captureGallery("120") {
        ArturOfferSheet(ArturOffer(80), {}, {}, {})
    }

    @Test
    fun downloadChapterOnMobileData() = captureGallery("128") {
        ChapterMobileDataDialog({}, {})
    }

    @Test
    fun previously() = captureGallery("131") {
        ReaderPreviouslyHost(
            PreviouslyCard("Chapter 5", "Elizabeth looked around the room.", listOf("Elizabeth", "Jane"), 36, 50, 3),
            speaking = false, dispatch = IntentDispatcher {},
        )
    }

    @Test
    fun recapConsent() = captureGallery("173") {
        RecapConsentSheet(turningOn = true, saving = false, {}, {})
    }

    @Test
    fun recapWithdrawal() = captureGallery("recap-withdraw") {
        RecapConsentSheet(turningOn = false, saving = false, {}, {})
    }

    @Test
    fun betterVoices() = captureGallery("ios-better-voices") {
        ReaderSheet(docked = false, onDismiss = {}, footer = null) {
            BetterVoicesPage("English", isEink = false, maxHeight = 600.dp, onBack = {})
        }
    }

    @Test
    fun readerError() = captureGallery("reader-error") {
        ReaderErrorView(
            message = stringResource(StringRes.book_detail_phone_missing),
            actionLabel = stringResource(StringRes.general_retry),
            onAction = {},
        )
    }

    @Test
    fun removeAskService() = captureGallery("ask-remove-service") {
        RemoveAskServiceDialog({}, {})
    }

    @Test
    fun removeSpeechServer() = captureGallery("speech-remove-server") {
        RemoveSpeechServerDialog({}, {})
    }
}
