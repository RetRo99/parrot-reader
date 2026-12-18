package com.retro99.reader.ui.audiobook

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.queue.QueuedAudiobook
import com.retro99.reader.ui.reader.ReadAloudAudioOnlyView
import com.retro99.reader.ui.reader.ReaderIntent
import com.retro99.reader.ui.reader.ReaderViewState
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import org.koin.compose.KoinContext
import org.koin.core.Koin

/** QA-BUG-2308 2309 2310 2311 2312 2313 2314 2324: the player's labelled rows and the sheets behind them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AudioPlayerRowsTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val koin = Koin().apply { declare<Analytics>(RowsNoAnalytics) }

    private val state = AudioPlayerState(
        bookUuid = "b", bookTitle = "The Story of Pocahontas", currentPositionMs = 56_000L,
        totalDurationMs = 996_000L, trackCount = 3, currentTrackIndex = 1, byChapter = true,
        trackTitles = listOf("01 - Part 1", "02 - Part 2", "03 - Part 3"),
        trackLengthsMs = listOf(1_102_000L, 1_025_000L, 996_000L),
        chapterTimeLeftMs = 940_000L, bookTimeLeftMs = 4_140_000L, playbackSpeed = 1.0f,
    )

    private fun player(s: AudioPlayerState = state, callbacks: AudioPlayerCallbacks = AudioPlayerCallbacks({}, {}, {}, {}, {}, {}, {}, {}, {})) =
        rule.setContent { KoinContext(koin) { ParrotTheme(EmberMode.Day) { AudioPlayerScreen(s, callbacks) } } }

    private fun row(label: String) = hasText(label) and hasClickAction()

    @Test fun placeButtonOmitsRepeatedNumberAndShowsTheChapterInWords() {
        player()
        rule.onNode(row("Part 2") and hasText("Chapter 2 of 3")).assertHeightIsAtLeast(60.dp)
        rule.onAllNodes(hasText("02 - Part 2")).assertCountEquals(0)
        rule.onAllNodes(hasText("Part 1")).assertCountEquals(0)
    }

    @Test fun onlyRelevantSettingsRowsAreShown() {
        player()
        listOf("Sleep timer", "Speed and sound").forEach { label ->
            rule.onNode(row(label)).assertHeightIsAtLeast(60.dp)
        }
        rule.onNode(row("Up next")).assertDoesNotExist()
        rule.onNode(row("Chapters")).assertDoesNotExist()
    }

    @Test fun playbackErrorKeepsTitleAndRetryIsActionable() {
        var retries = 0
        player(state.copy(error = "Playback stopped"), AudioPlayerCallbacks({}, {}, {}, {}, {}, {}, {}, {}, {}, onRetry = { retries++ }))
        rule.onNode(hasText("Playback stopped")).assertExists()
        rule.onNode(row("Try again")).performScrollTo().performClick()
        assertEquals(1, retries)
    }

    @Test fun chaptersSheetRowsAreSixtyDpHighAndShowLengthsAndPlaying() {
        player()
        rule.onNode(row("Part 2")).performScrollTo().performClick()
        rule.onNode(hasText("Chapters (3)")).assertExists()
        rule.onNode(row("Part 1")).assertHeightIsAtLeast(60.dp)
        rule.onNode(hasText("18:22")).assertExists()
        rule.onNode(hasText("17:05")).assertExists()
        rule.onNode(row("Part 2") and SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Paused")).assertExists()
    }

    @Test fun theCurrentRowSaysPlayingOnlyWhileItPlays() {
        player(state.copy(isPlaying = true))
        rule.onNode(row("Part 2")).performScrollTo().performClick()
        rule.onNode(row("Part 2") and SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Playing")).assertExists()
    }

    @Test fun theCurrentRowSaysPreparingWhileBufferingLikeTheTransport() {
        player(state.copy(isPlaying = false, isBuffering = true))
        rule.onNode(row("Part 2")).performScrollTo().performClick()
        rule.onNode(hasText("Preparing…")).assertExists()
        rule.onNode(hasText("Paused")).assertDoesNotExist()
    }

    @Test fun speedSheetHasATitleAndSaysTheChosenSpeedInWords() {
        player()
        rule.onNode(row("Speed and sound")).performScrollTo().performClick()
        rule.onNode(hasText("Speed and sound") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).assertExists()
        rule.onNode(hasText("Applies to every audiobook.")).assertExists()
    }

    @Test fun epubAudioOnlyOffersTheFiveMinuteExtension() {
        val intents = mutableListOf<ReaderIntent>()
        rule.setContent {
            KoinContext(koin) {
                ParrotTheme(EmberMode.Day) {
                    ReadAloudAudioOnlyView(
                        viewState = ReaderViewState(
                            bookUuid = "epub",
                            bookTitle = "EPUB Listening",
                            bookType = BookType.EBOOK,
                            isAudioPlayerReady = true,
                            sleepTimerRemainingMs = 600_000L,
                        ),
                        intentDispatcher = IntentDispatcher { intents.add(it) },
                        onExit = {},
                    )
                }
            }
        }
        rule.onNode(row("Sleep timer")).performScrollTo().performClick()
        rule.onNode(row("Add 5 min")).assertExists().performClick()
        rule.onNode(row("Add 10 min")).assertDoesNotExist()
        assertEquals(listOf<ReaderIntent>(ReaderIntent.ExtendSleepTimer), intents)
    }

    @Test fun audiobookOffersTheTenMinuteExtension() {
        var extensions = 0
        player(
            state.copy(sleepRemainingMs = 600_000L),
            AudioPlayerCallbacks({}, {}, {}, {}, {}, {}, {}, {}, {}, onExtendSleepTimer = { extensions++ }),
        )
        rule.onNode(row("Sleep timer")).performScrollTo().performClick()
        rule.onNode(row("Add 10 min")).assertExists().performClick()
        rule.onNode(row("Add 5 min")).assertDoesNotExist()
        assertEquals(1, extensions)
    }

    @Test fun removingTheLastQueuedBookClosesUpNextAndReturnsFocusToSleepTimer() {
        emptyQueueFromTheSheet(afterConfirmation = false)
    }

    @Test fun confirmingClearClosesUpNextAndReturnsFocusToSleepTimer() {
        emptyQueueFromTheSheet(afterConfirmation = true)
    }

    private fun emptyQueueFromTheSheet(afterConfirmation: Boolean) {
        val first = QueueRowModel(QueuedAudiobook("s", "next"), "Next book")
        val second = QueueRowModel(QueuedAudiobook("s", "later"), "Later book")
        val queue = mutableStateOf(if (afterConfirmation) listOf(first, second) else listOf(first))
        var removals = 0
        var clears = 0
        val callbacks = AudioPlayerCallbacks(
            {}, {}, {}, {}, {}, {}, {}, {}, {},
            onQueueRemove = { book ->
                assertEquals(first.entry, book)
                removals++
            },
            onQueueClear = { clears++ },
        )
        rule.setContent {
            KoinContext(koin) { ParrotTheme(EmberMode.Day) { AudioPlayerScreen(state.copy(queue = queue.value), callbacks) } }
        }
        rule.onNode(row("Up next")).performScrollTo().performClick()
        if (afterConfirmation) {
            rule.onNode(row("Clear queue…")).performClick()
            rule.onNode(hasText("Clear the queue?")).assertExists()
            rule.onNode(row("Clear queue")).performClick()
        } else {
            rule.onNode(hasContentDescription("Remove Next book from the queue")).performClick()
        }
        // The player receives the queue from its observer on a later frame.
        rule.runOnIdle {
            assertEquals(if (afterConfirmation) 0 else 1, removals)
            assertEquals(if (afterConfirmation) 1 else 0, clears)
            queue.value = emptyList()
        }
        rule.onNode(row("Done")).assertDoesNotExist()
        rule.onAllNodes(hasText("Up next cleared.") and
            SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)).assertCountEquals(1)
        rule.onNode(row("Sleep timer")).assertIsFocused()
    }

    @Test fun sleepTimerSheetHasATitle() {
        player()
        rule.onNode(row("Sleep timer")).performScrollTo().performClick()
        rule.onNode(hasText("Sleep timer") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).assertExists()
    }

    @Test fun singleFileOnlyHasTheMiddleThreeTransportButtons() {
        player(state.copy(byChapter = false, trackCount = 1, currentTrackIndex = 0, trackTitles = listOf("01")))
        rule.onNode(hasContentDescription("Play")).assertExists()
        rule.onNode(hasContentDescription("Next track")).assertDoesNotExist()
        rule.onNode(hasContentDescription("Back to start of track")).assertDoesNotExist()
    }

    @Test fun previousInFirstChapterRestartsAfterThreeSeconds() {
        player(state.copy(currentTrackIndex = 0, currentPositionMs = 3_001L))
        rule.onNode(hasContentDescription("Back to start of chapter")).assertIsEnabled()
    }

}

private object RowsNoAnalytics : Analytics {
    @Deprecated("Free text is dropped", level = DeprecationLevel.ERROR)
    override fun logException(throwable: Throwable, message: String?) = Unit
    override fun logEvent(event: AnalyticsEvent) = Unit
    override fun setUserId(userId: String?) = Unit
}
