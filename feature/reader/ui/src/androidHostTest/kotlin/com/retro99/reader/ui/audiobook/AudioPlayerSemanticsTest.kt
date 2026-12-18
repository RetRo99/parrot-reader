package com.retro99.reader.ui.audiobook

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.koin.compose.KoinContext
import org.koin.core.Koin
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What TalkBack hears from the audio player's seek bar and track lists. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AudioPlayerSemanticsTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val koin = Koin().apply { declare<Analytics>(NoAnalytics) }

    private val state = AudioPlayerState(
        bookUuid = "b", bookTitle = "War and Peace", currentPositionMs = 1_800_000L,
        totalDurationMs = 7_200_000L, trackCount = 3, currentTrackIndex = 1,
        trackTitles = listOf("One", "Two", "Three"),
    )
    private val noCallbacks = AudioPlayerCallbacks({}, {}, {}, {}, {}, {}, {}, {}, {})

    private fun player(playback: AudioPlayerState = state) = rule.setContent {
        KoinContext(koin) { ParrotTheme(EmberMode.Day) { AudioPlayerScreen(playback, noCallbacks) } }
    }

    @Test fun seekBarSaysPositionAndDurationInWords() {
        player()
        rule.onAllNodes(
            SemanticsMatcher("seek bar reads the times") { node ->
                node.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) != null &&
                    node.config.getOrNull(SemanticsProperties.StateDescription)?.let { it.contains("30:00") && it.contains("of") } == true
            },
        ).assertCountEquals(1)
    }

    @Test fun currentTrackIsMarked() {
        player(state.copy(isPlaying = true))
        // The list moved into the Tracks sheet (QA-BUG-2308); the row there is a button that says "Now playing".
        rule.onNode(hasText("Track 2 of 3") and hasClickAction()).performScrollTo().performClick()
        // QA-BUG-0428: "selected" is heard as "checked" on a plain row; the row is a button that says "Now playing".
        rule.onNode(hasText("Two") and hasClickAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Playing"))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
        rule.onNode(hasText("One") and hasClickAction())
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
    }

    @Test fun currentTrackAnnouncesPausedWhenPlaybackIsPaused() {
        player()
        rule.onNode(hasText("Track 2 of 3") and hasClickAction()).performScrollTo().performClick()
        rule.onNode(hasText("Two") and hasClickAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Paused"))
    }

    @Test fun currentChapterAnnouncesPreparingWhileBuffering() {
        player(state.copy(byChapter = true, isBuffering = true))
        rule.onNode(hasText("Chapter 2 of 3") and hasClickAction()).performScrollTo().performClick()
        rule.onNode(hasText("Two") and hasClickAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Preparing…"))
    }

    // QA-BUG-0426: at font scale 1.3 "Chapter N of M · title" was cut to one line with an ellipsis.
    @Test fun chapterRowShowsItsTitleAtLargeFontScale() {
        val chapters = state.copy(
            byChapter = true, trackCount = 4, currentTrackIndex = 2,
            trackTitles = listOf("One", "Two", "Pocahontas Chapters Part Three", "Four"),
        )
        rule.setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, 1.3f),
            ) { KoinContext(koin) { ParrotTheme(EmberMode.Day) { AudioPlayerScreen(chapters, noCallbacks) } } }
        }
        val node = rule.onNode(
            hasText("Pocahontas Chapters Part Three") and SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult),
            useUnmergedTree = true,
        ).fetchSemanticsNode()
        val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        node.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        val layout = results.first()
        // Robolectric measures text with stand-in glyphs, so overflow cannot be read; the row must be allowed a second line.
        assertEquals(true, layout.layoutInput.maxLines >= 2, "the chapter row is limited to ${layout.layoutInput.maxLines} line(s): ${layout.layoutInput.text.text}")
    }

    @Test fun seekBarStepsByThirtySeconds() {
        player()
        // 2 h in 30 s steps: TalkBack's swipe moves (range / (steps + 1)) = 30 s.
        rule.onAllNodes(
            SemanticsMatcher("seek bar in 30 s steps") { node ->
                node.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.steps == 239
            },
        ).assertCountEquals(1)
    }

    @Test fun playPauseIsOneNamedButton() {
        player()
        rule.onNode(hasContentDescription("Play") and hasClickAction())
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        rule.onAllNodes(hasContentDescription("Pause")).assertCountEquals(0)
    }

    @Test fun bufferingButtonIsNamed() {
        rule.setContent {
            KoinContext(koin) { ParrotTheme(EmberMode.Day) { AudioPlayerScreen(state.copy(isBuffering = true), noCallbacks) } }
        }
        rule.onNode(hasContentDescription("Preparing…") and hasClickAction())
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
    }

    @Test fun einkBufferingNamesTheButtonWithoutAnIndeterminateSpinner() {
        rule.setContent {
            KoinContext(koin) { ParrotTheme(EmberMode.Eink) { AudioPlayerScreen(state.copy(isBuffering = true), noCallbacks) } }
        }
        rule.onNode(hasContentDescription("Preparing…") and hasClickAction()).assertExists()
        rule.onAllNodes(
            SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate),
            useUnmergedTree = true,
        ).assertCountEquals(0)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun einkPlaybackKeepsTheCoverStill() {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            KoinContext(koin) { ParrotTheme(EmberMode.Eink) { AudioPlayerScreen(state.copy(isPlaying = true), noCallbacks) } }
        }
        fun pixels(): IntArray {
            val image = rule.onRoot().captureToImage()
            return IntArray(image.width * image.height).also { image.toPixelMap(buffer = it) }
        }
        rule.mainClock.advanceTimeBy(160)
        val opening = pixels()
        rule.mainClock.advanceTimeBy(1500)
        assertTrue(opening.contentEquals(pixels()), "The E-ink player changed pixels without player state changes")
    }

    @Test fun allTracksRowReadsOnce() {
        player()
        rule.onNode(hasText("Two") and hasText("Track 2 of 3") and hasClickAction())
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        rule.onAllNodes(hasContentDescription("List")).assertCountEquals(0)
        rule.onAllNodes(hasContentDescription("View all tracks")).assertCountEquals(0)
    }

    @Test fun coverDoesNotRepeatTheTitle() {
        player()
        rule.onAllNodes(hasContentDescription("War and Peace")).assertCountEquals(0)
    }

    @Test fun trackSheetTitleIsHeading() {
        rule.setContent {
            KoinContext(koin) { ParrotTheme(EmberMode.Day) { TrackListBottomSheet(state, {}, {}) } }
        }
        rule.onNodeWithText("Tracks (3)").assert(isHeading())
    }
}

private object NoAnalytics : Analytics {
    @Deprecated("Free text is dropped", level = DeprecationLevel.ERROR)
    override fun logException(throwable: Throwable, message: String?) = Unit
    override fun logEvent(event: AnalyticsEvent) = Unit
    override fun setUserId(userId: String?) = Unit
}
