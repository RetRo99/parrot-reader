package com.retro99.reader.ui

import android.content.ComponentName
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.model.PositionDomainModel
import com.retro99.reader.domain.model.ReadingProgressResult
import com.retro99.reader.ui.audiobook.AudioPlayerCallbacks
import com.retro99.reader.ui.audiobook.AudioPlayerScreen
import com.retro99.reader.ui.audiobook.AudioPlayerState
import com.retro99.reader.ui.audiobook.AudiobookPlayerBody
import com.retro99.reader.ui.audiobook.AudiobookPlayerViewModel
import com.retro99.reader.ui.audiobook.AudiobookPlayerViewState
import com.retro99.reader.ui.audiobook.AudiobookPromptState
import com.retro99.reader.ui.model.PositionConflictUiModel
import com.retro99.reader.ui.model.PositionSettleUi
import com.retro99.reader.ui.model.toUiModel
import com.retro99.reader.ui.reader.PositionConflictDialog
import com.retro99.reader.ui.reader.PositionSettleBar
import com.retro99.reader.ui.reader.ReaderIntent
import com.retro99.reader.ui.reader.ReaderMessageHost
import com.retro99.reader.ui.reader.ReaderViewState
import com.retro99.reader.ui.reader.mirror
import com.retro99.analytics.api.Analytics
import com.retro99.server.api.audio.AudioChapter
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.koin.compose.KoinContext
import org.koin.core.Koin
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

/**
 * The position dialog and the "Another saved place" bar as the reader and the audiobook player
 * show them: phone upright, Day theme (docs/position-ask-backward-part2d-report.txt).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class PositionScreenshotTest {
    // CoilImage asks Koin for Analytics. An isolated Koin, only handed to the composition: nothing
    // is started, so the Koin compiler plugin has no graph to check here.
    private val koin = Koin().apply { declare<Analytics>(RecordingAnalytics()) }

    private fun place(percent: Double, block: Int, minutesAgo: Int, deviceName: String? = null) = PositionDomainModel(
        bookUuid = "war-and-peace", serverId = "server", timestamp = null, createdAt = null, updatedAt = null,
        locatorHref = "c39.xhtml", locatorType = null, locatorTitle = "The Crossing", locatorTarget = null,
        audioTimestampMs = null, chapterIndex = 38, progression = percent, totalChapters = null,
        totalDurationMs = null, totalProgression = percent, position = block,
        observedAt = (Clock.System.now() - minutesAgo.minutes).toString(), deviceName = deviceName,
    )

    /** 65.9% on this phone, 66.3% on a Pixel 8, newer. */
    private val dialogConflict = ReadingProgressResult.Conflict(
        localPosition = place(0.659, 1198, minutesAgo = 12),
        remotePosition = place(0.663, 1205, minutesAgo = 1, deviceName = "Pixel 8"),
    )

    private val barCandidates = ReadingProgressResult.Conflict(
        localPosition = place(0.66, 1198, minutesAgo = 20),
        remotePosition = place(0.0, 7, minutesAgo = 0, deviceName = "Pixel 8")
            .copy(locatorTitle = "The Lantern Room", chapterIndex = 0),
    )

    private val bar = PositionSettleUi(
        candidates = barCandidates, remoteName = "Parrot Cloud", thisDeviceName = "This phone", movedToOther = false,
    )

    // The player's infinite animations never let a plain activity go idle; the rule's clock does.
    init {
        // Before the rule starts its activity.
        RuntimeEnvironment.setQualifiers("w411dp-h891dp-port-xxhdpi")
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun show(mode: EmberMode, content: @Composable () -> Unit) {
        rule.activity.actionBar?.hide() // the app's own theme has no action bar
        rule.setContent {
            KoinContext(koin) {
                ParrotTheme(mode) { Box(Modifier.fillMaxSize().background(Ember.colors.bg)) { content() } }
            }
        }
        rule.waitForIdle()
    }

    private fun capture(name: String, mode: EmberMode = EmberMode.Day, content: @Composable () -> Unit) {
        show(mode, content)
        captureScreenRoboImage("src/androidHostTest/screenshots/${name}_phone_${mode.name.lowercase()}.png")
    }

    @Composable
    private fun conflictDialog() {
        PositionConflictDialog(
            conflict = PositionConflictUiModel(
                dialogConflict.localPosition.toUiModel(), dialogConflict.remotePosition.toUiModel(), dialogConflict,
            ),
            onUseLocal = {}, onUseRemote = {},
            serverName = "Parrot Cloud", thisDeviceName = "This phone",
        )
    }

    private val player = AudioPlayerState(
        bookUuid = "war-and-peace", bookTitle = "War and Peace", currentPositionMs = 1_800_000L,
        totalDurationMs = 90_000_000L, trackCount = 1, trackTitles = listOf("Book Seven"),
    )
    private val noCallbacks = AudioPlayerCallbacks({}, {}, {}, {}, {}, {}, {}, {}, {})

    @Composable
    private fun playerWith(overlay: @Composable () -> Unit) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) { AudioPlayerScreen(player, noCallbacks, titleFallback = "Audiobook") }
            overlay()
        }
    }

    @Test fun readerDialog() = capture("PositionReaderDialog") { conflictDialog() }

    @Composable
    private fun readerBarFixture() {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            ReaderMessageHost(
                viewState = ReaderViewState(bookType = BookType.EBOOK, bookUuid = "war-and-peace", positionSettleBar = bar),
                dispatch = IntentDispatcher { }, hostState = SnackbarHostState(),
            )
        }
    }

    @Composable
    private fun playerBarFixture() {
        val audioBar = bar.copy(candidates = barCandidates.copy(
            remotePosition = barCandidates.remotePosition.copy(bookTimeMs = 5_025_000),
        ))
        playerWith { PositionSettleBar(model = audioBar, onSettle = {}, onTimeout = {}, audiobookTrackCount = 1) }
    }

    @Test fun readerBar() {
        capture("PositionReaderBar") { readerBarFixture() }
        rule.onNodeWithText("The Lantern Room", substring = true).assertIsDisplayed()
    }

    @Test fun playerDialog() = capture("PositionPlayerDialog") { playerWith {}; conflictDialog() }

    @Test fun playerBar() {
        capture("PositionPlayerBar") { playerBarFixture() }
        rule.onNodeWithText("1:23:45", substring = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("1 hour 23 minutes 45 seconds into the book").assertIsDisplayed()
    }

    @Test fun readerBarNight() = capture("PositionReaderBar", EmberMode.Night) { readerBarFixture() }

    @Test fun playerBarNight() = capture("PositionPlayerBar", EmberMode.Night) { playerBarFixture() }

    @Test fun sameChapterNamesBothProgressValuesAndOffersUndo() {
        val sameChapter = dialogConflict.copy(remotePosition = place(0.653, 1205, minutesAgo = 1, deviceName = "Pixel 8"))
        val state = mutableStateOf(bar.copy(candidates = sameChapter))
        show(EmberMode.Day) {
            PositionSettleBar(model = state.value, onSettle = { state.value = state.value.mirror() }, onTimeout = {})
        }
        rule.onNodeWithText("Chapter 39 · 65.3%").assertIsDisplayed()
        rule.onNodeWithContentDescription("Switch to Chapter 39 · 65.3 percent").assertHasClickAction().performClick()
        rule.onNodeWithText("Back to Chapter 39 · 65.9%").assertIsDisplayed()
        rule.onNodeWithContentDescription("Undo, go back to Chapter 39 · 65.9 percent").performClick()
        rule.onNodeWithText("Another saved place").assertIsDisplayed()
    }

    @Test fun playerUsesTrackOffsetOnlyWithAKnownTrack() {
        val remote = barCandidates.remotePosition.copy(audioTimestampMs = 0, chapterIndex = 0, observedAt = null)
        val state = mutableStateOf(bar.copy(candidates = barCandidates.copy(remotePosition = remote)))
        show(EmberMode.Day) {
            PositionSettleBar(model = state.value, onSettle = {}, onTimeout = {}, audiobookTrackCount = 1)
        }
        rule.onNodeWithText("Track 1 · 0:00").assertIsDisplayed()
        rule.onNodeWithText("Pixel 8").assertIsDisplayed()
        rule.runOnIdle {
            state.value = state.value.copy(candidates = barCandidates.copy(remotePosition = remote.copy(chapterIndex = null)))
        }
        rule.onNodeWithText("0% of the book").assertIsDisplayed()
    }

    @Test fun noticeUsesFileCountEvenWhenThePlayerShowsChapters() {
        val remote = barCandidates.remotePosition.copy(audioTimestampMs = 62_000, chapterIndex = 5)
        val state = AudiobookPlayerViewState(
            bookTitle = "War and Peace", isLoading = false, totalDurationMs = 120_000L,
            trackCount = 8, trackDurationsMs = List(8) { 120_000L },
            chapters = List(4) { AudioChapter("Chapter ${it + 1}", it * 240_000L, (it + 1) * 240_000L) },
            prompt = AudiobookPromptState(settleBar = bar.copy(candidates = barCandidates.copy(remotePosition = remote))),
        )
        val player: AudiobookPlayerViewModel = mockk()
        every { player.viewState } returns MutableStateFlow(state)
        show(EmberMode.Day) { AudiobookPlayerBody(player) }
        rule.onNodeWithText("Track 6 · 1:02").assertIsDisplayed()
    }

    @Test fun readerOffersTheSavedPlaceWithoutLabelingChapterProgressAsBookProgress() {
        val remote = barCandidates.remotePosition.copy(locatorTitle = null, chapterIndex = null, totalProgression = null, progression = 0.5)
        show(EmberMode.Day) { PositionSettleBar(bar.copy(candidates = barCandidates.copy(remotePosition = remote)), {}, {}) }
        rule.onNodeWithText("Saved place").assertIsDisplayed()
        rule.onNodeWithText("50% of the book").assertDoesNotExist()
    }

    @Test fun readerKeepsTheNoticeDuringAWriteAndRestartsItsTimerForUndo() {
        rule.mainClock.autoAdvance = false
        val state = mutableStateOf(ReaderViewState(bookType = BookType.EBOOK, bookUuid = "war-and-peace", positionSettleBar = bar))
        var dismissals = 0
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                CompositionLocalProvider(LocalAccessibilityManager provides null) {
                    ReaderMessageHost(state.value, IntentDispatcher { intent ->
                        if (intent is ReaderIntent.DismissSettleBar) dismissals++
                    }, SnackbarHostState())
                }
            }
        }
        rule.mainClock.advanceTimeBy(5_400)
        rule.mainClock.autoAdvance = true
        rule.runOnIdle { state.value = state.value.copy(isResolvingConflict = true) }
        rule.onNodeWithContentDescription("Switch to Chapter 1, The Lantern Room").assertIsNotEnabled()
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(1_000)
        rule.runOnIdle { assertEquals(0, dismissals) }

        rule.mainClock.autoAdvance = true
        rule.runOnIdle { state.value = state.value.copy(isResolvingConflict = false, positionSettleBar = bar.mirror()) }
        rule.onNodeWithContentDescription("Undo, go back to Chapter 39, The Crossing").assertIsDisplayed()
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(5_000)
        rule.runOnIdle { assertEquals(0, dismissals) }
        rule.mainClock.advanceTimeBy(1_200)
        rule.runOnIdle { assertEquals(1, dismissals) }
    }

    @Test fun immediatelyFailedChoiceStillRestartsTheNoticeTimer() {
        rule.mainClock.autoAdvance = false
        var choices = 0
        var dismissals = 0
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                CompositionLocalProvider(LocalAccessibilityManager provides null) {
                    PositionSettleBar(bar, { choices++ }, { dismissals++ })
                }
            }
        }
        rule.mainClock.advanceTimeBy(5_400)
        rule.mainClock.autoAdvance = true
        rule.onNodeWithContentDescription("Switch to Chapter 1, The Lantern Room").performClick()
        rule.runOnIdle { assertEquals(1, choices) }
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(1_000)
        rule.runOnIdle { assertEquals(0, dismissals) }
        rule.mainClock.advanceTimeBy(5_200)
        rule.runOnIdle { assertEquals(1, dismissals) }
    }

    @Test fun noticeDoesNotExpireWhileTheScreenReaderIsOn() {
        rule.mainClock.autoAdvance = false
        val manager = shadowOf(rule.activity.getSystemService(AccessibilityManager::class.java))
        rule.runOnIdle { manager.setTouchExplorationEnabled(true) }
        var dismissals = 0
        show(EmberMode.Day) {
            CompositionLocalProvider(LocalAccessibilityManager provides null) { PositionSettleBar(bar, {}, { dismissals++ }) }
        }
        rule.mainClock.advanceTimeBy(7_000)
        rule.runOnIdle { assertEquals(0, dismissals) }
    }

    @Test fun smallScreenAtDoubleTextSizeKeepsTheActionBelowTheDestination() {
        val title = "The Longest Night Before the Expedition Returned"
        val source = "The tablet on the far side of the writing desk"
        val longPosition = barCandidates.remotePosition.copy(locatorTitle = title, deviceName = source, observedAt = null)
        show(EmberMode.Night) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                Box(Modifier.width(320.dp)) {
                    PositionSettleBar(
                        model = bar.copy(candidates = barCandidates.copy(remotePosition = longPosition)),
                        onSettle = {}, onTimeout = {},
                    )
                }
            }
        }
        val destination = rule.onNodeWithText(title, substring = true).assertIsDisplayed()
        val origin = rule.onNodeWithText(source).assertIsDisplayed()
        val action = rule.onNodeWithContentDescription("Switch to Chapter 1, $title").assertHasClickAction().assertIsDisplayed()
        assertTrue(origin.getUnclippedBoundsInRoot().top >= destination.getUnclippedBoundsInRoot().bottom)
        assertTrue(action.getUnclippedBoundsInRoot().top >= origin.getUnclippedBoundsInRoot().bottom)
    }
}
