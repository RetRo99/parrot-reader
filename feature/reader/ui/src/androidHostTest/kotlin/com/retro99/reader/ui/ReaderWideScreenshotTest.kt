package com.retro99.reader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.reader.ui.reader.LocalBusySignDelayMs
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.base.ui.compose.contentMaxWidth
import com.retro99.base.ui.testing.Frame
import com.retro99.base.ui.testing.Shot
import com.retro99.base.ui.testing.captureGallery
import com.retro99.reader.domain.queue.QueuedAudiobook
import com.retro99.reader.ui.audiobook.AudioExtrasSheet
import com.retro99.reader.ui.audiobook.AudiobookClearQueueDialog
import com.retro99.reader.ui.audiobook.QueueRowModel
import com.retro99.reader.ui.audiobook.SleepTimerSheet
import com.retro99.reader.ui.audiobook.UpNextSheet
import com.retro99.reader.ui.audiobook.AudioPlayerCallbacks
import com.retro99.reader.ui.audiobook.AudioPlayerScreen
import com.retro99.reader.ui.audiobook.AudioPlayerState
import com.retro99.reader.ui.audiobook.TrackListBottomSheet
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.reader.AnimatedProgressBar
import com.retro99.reader.domain.model.ProgressBarPosition
import com.retro99.reader.ui.reader.ReaderOverlayToolbar
import com.retro99.reader.ui.reader.readerChromeSurface
import com.retro99.reader.ui.reader.ListenDock
import com.retro99.reader.ui.reader.ListenDockUi
import com.retro99.reader.ui.reader.ListenLine
import com.retro99.reader.ui.reader.ListenState
import com.retro99.reader.ui.reader.ReaderReadingPanel
import com.retro99.reader.ui.reader.ScrubberUi
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import org.robolectric.RobolectricTestRunner
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.compose.KoinContext
import org.koin.core.Koin
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// CoilImage asks Koin for Analytics: an isolated Koin, only handed to the composition.
private val koin = Koin().apply { declare<Analytics>(RecordingAnalytics()) }

private val player = AudioPlayerState(
    bookUuid = "pocahontas", bookTitle = "The Story of Pocahontas", currentPositionMs = 1_260_000L,
    totalDurationMs = 6_415_000L, currentTrackIndex = 1, trackCount = 4,
    trackTitles = listOf("Introduction", "Chapter 1", "Chapter 2", "Chapter 3"),
    bookAuthor = "Charles Dudley Warner",
    bookProgressPercent = 34, bookTimeLeftMs = 4_200_000L,
)
private val noCallbacks = AudioPlayerCallbacks({}, {}, {}, {}, {}, {}, {}, {}, {})

/**
 * The reader's control bar and the audiobook player at the five wide-layout shots
 * (docs/wide-reader-prompt.txt, decision 2), recorded on the code before Run 6a.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ReaderWideScreenshotTest(private val shot: Shot) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots() = Shot.entries.map { arrayOf<Any>(it) }
    }

    /** Top bar, the reading panel (control bar) and the bottom progress strip, as the overlay stacks them. */
    @Test
    fun readerControls() = shot.capture("ReaderControls") { ReaderControlsShot(isEink = false) }

    /** E-ink: the scrubber is an outlined track with a solid thumb, not a solid bar. */
    @Test
    fun readerControlsEink() {
        if (shot == Shot.PhoneNight) shot.capture("ReaderControlsEink", mode = EmberMode.Eink) { ReaderControlsShot(isEink = true) }
    }
}

@Composable
private fun ReaderControlsShot(isEink: Boolean) {
        Box(Modifier.fillMaxSize()) {
            ReaderOverlayToolbar(
                bookTitle = "Pride and Prejudice", bookAuthor = "Jane Austen", isBookmarked = false,
                onBack = {}, onBookmark = {}, modifier = Modifier.align(Alignment.TopCenter),
                surface = readerChromeSurface(ReaderSettingsUiModel().theme),
            )
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                ReaderReadingPanel(
                    dock = ListenDockUi(
                        ListenLine(ListenState.IDLE, "Listen from here", "Ava · natural voice · ready offline"),
                        isPlaying = false, isLoading = false, progress = null, playLabel = "Play from here",
                    ),
                    scrubber = ScrubberUi(0.4f, "Page 5 of 12 in chapter", "12 min left in chapter", "40% of chapter"),
                    isEink = isEink, onContents = {}, onSearch = {}, onPlay = {}, onOpenListen = {}, onFix = {},
                    onDisplay = {}, onSeek = {}, onAsk = {},
                )
                Box(Modifier.fillMaxWidth().background(Ember.colors.surface)) {
                    AnimatedProgressBar(
                        settings = ReaderSettingsUiModel(), areControlsVisible = true,
                        position = ProgressBarPosition.BOTTOM,
                        lastKnownPosition = PositionUiModel(
                            createdAt = null, href = "chapter-3.xhtml", type = "application/xhtml+xml",
                            title = "Chapter 3", progression = 0.4, position = 12, totalProgression = 0.07,
                            chapterIndex = 2, totalChapters = 61,
                        ),
                        chapterTitle = "Chapter 3", chapterReadingTimeInfo = null, chapterInfo = null,
                        currentTime = "10:30", panelShown = true, // the scrubber above has the page and time
                    )
                }
            }
        }
}

/** The Listen dock in its six states, one under the other: the Play button is the same, the words change. */
@Composable
private fun ListenDockStates() {
    val words = listOf(
        ListenLine(ListenState.IDLE, "Listen from here", "Ava · natural voice · ready offline") to false,
        ListenLine(ListenState.LOADING, "Chapter XVII", "Starting Ava…") to true,
        ListenLine(ListenState.PLAYING, "Chapter XVII", "Playing · 1.25× · 12 min left in chapter") to true,
        ListenLine(ListenState.PAUSED, "Chapter XVII", "Paused · sentence 18 of 49") to false,
        ListenLine(ListenState.ERROR, "Can’t start Ava", "No internet, this chapter isn’t on the phone yet") to false,
        ListenLine(ListenState.OFFLINE, "Chapter XVII", "Playing offline · 1.25× · 12 min left in chapter") to true,
    )
    // The ring shows after a short wait; a still picture of the wait shows it at once.
    androidx.compose.runtime.CompositionLocalProvider(LocalBusySignDelayMs provides 0L) {
    Column(Modifier.fillMaxSize().background(Ember.colors.surface).centredMaxWidth(contentMaxWidth).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        words.forEach { (line, playing) ->
            ListenDock(
                ListenDockUi(
                    line, isPlaying = playing, isLoading = line.state == ListenState.LOADING,
                    progress = if (line.state == ListenState.IDLE) null else 0.36f, playLabel = "Play from here",
                    fixLabel = "Use phone voice".takeIf { line.state == ListenState.ERROR },
                ),
                isEink = Ember.style.isEink, onPlay = {}, onOpen = {}, onFix = {},
            )
        }
    }
    }
}

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ListenDockScreenshotTest(private val shot: Shot) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots() = Shot.entries.map { arrayOf<Any>(it) }
    }

    @Test fun states() = shot.capture("ListenDockStates") { ListenDockStates() }

    @Test fun statesEink() {
        if (shot == Shot.PhoneNight) shot.capture("ListenDockStatesEink", mode = EmberMode.Eink) { ListenDockStates() }
    }
}

/** The progress strip alone (Progress bar "Always", controls hidden) on a tablet: it spans the window, not the controls' column. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ProgressStripAloneScreenshotTest {
    @Test
    fun stripWithControlsHidden() = Shot.TabletNight.capture("ProgressStripAlone") {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Ember.colors.surface)) {
                AnimatedProgressBar(
                    settings = ReaderSettingsUiModel(), areControlsVisible = false,
                    position = ProgressBarPosition.BOTTOM,
                    lastKnownPosition = PositionUiModel(
                        createdAt = null, href = "chapter-3.xhtml", type = "application/xhtml+xml",
                        title = "Chapter 3", progression = 0.4, position = 12, totalProgression = 0.07,
                        chapterIndex = 2, totalChapters = 61,
                    ),
                    chapterTitle = "Chapter 3", chapterReadingTimeInfo = null, chapterInfo = null,
                    currentTime = "10:30",
                )
            }
        }
    }
}

/** The audiobook player at the five shots. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class AudioPlayerWideScreenshotTest(private val shot: Shot) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots() = Shot.entries.map { arrayOf<Any>(it) }
    }

    init { shot.prepare() } // before the rule starts its activity

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun audioPlayer() = shot.capture(rule, "AudioPlayer") {
        KoinContext(koin) { AudioPlayerScreen(player, noCallbacks, titleFallback = "Audiobook") }
    }

    @Test fun audioPlayerEink() {
        if (shot == Shot.PhoneNight) shot.capture("AudioPlayerEink", mode = EmberMode.Eink) {
            KoinContext(koin) { AudioPlayerScreen(player.copy(isPlaying = true), noCallbacks) }
        }
    }

}

/** A phone held sideways: the transport and the track list fit on screen without scrolling. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class AudioPlayerSidewaysTest {
    init { Shot.PhoneLandNight.prepare() }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun transportAndTracksAreOnScreen() {
        rule.setContent { Frame(Shot.PhoneLandNight.mode) { KoinContext(koin) { AudioPlayerScreen(player, noCallbacks) } } }

        rule.onNodeWithContentDescription("Play").assertIsDisplayed()
        rule.onNodeWithContentDescription("Next track").assertIsDisplayed()
        rule.onNodeWithText("Track 2 of 4").assertIsDisplayed()
    }
}

/** The player's track list sheet alone on the theme background (phone and desktop, Night). */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class AudioTrackListSheetScreenshotTest(private val shot: Shot) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots() = listOf(Shot.PhoneNight, Shot.DesktopNight).map { arrayOf<Any>(it) }
    }

    @Test
    fun trackListSheet() = shot.capture("AudioTrackListSheet") {
        TrackListBottomSheet(state = player, onTrackSelected = {}, onDismiss = {})
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class AudiobookSheetsScreenshotTest {
    init { Shot.PhoneNight.prepare() }

    @Test fun speedAndSound() = Shot.PhoneNight.capture("AudiobookSpeedSound") {
        AudioExtrasSheet(player.copy(canSkipSilence = true, canBoostVolume = true), noCallbacks, onDismiss = {})
    }

    @Test fun sleepTimerRunning() = Shot.PhoneNight.capture("AudiobookSleepTimer") {
        SleepTimerSheet(player.copy(sleepRemainingMs = 872_000L), noCallbacks, onDismiss = {})
    }

    @Test fun clearQueueConfirmation() = captureGallery("audiobook-clear-queue") {
        AudiobookClearQueueDialog(onDismiss = {}, onConfirm = {})
    }

    @Test fun upNext() = Shot.PhoneNight.capture("AudiobookUpNext") {
        UpNextSheet(
            queue = listOf(
                QueueRowModel(QueuedAudiobook("local", "wind"), "The Wind in the Willows", "Kenneth Grahame"),
                QueueRowModel(QueuedAudiobook("local", "alice"), "Alice’s Adventures in Wonderland", "Lewis Carroll"),
            ),
            onMove = { _, _ -> }, onRemove = {}, onClear = {}, onDismiss = {},
        )
    }
}
