package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.width
import androidx.compose.ui.test.hasTestTag
import androidx.compose.foundation.focusable
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.cancel
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.centerY
import androidx.compose.ui.test.down
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.moveTo
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.up
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.reader.ui.model.TocItemUiModel
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The scrubber's drag label seen through the real slider: one return chip, TalkBack and keyboard, the E-ink card. */
@OptIn(ExperimentalTestApi::class, ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScrubberDragUiTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private val range = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)
    private val order = listOf("c1.xhtml", "c2.xhtml", "c3.xhtml")
    private val info = ScrubDragInfo(
        buildScrubIndex(
            listOf(TocItemUiModel("c1.xhtml", "Chapter I"), TocItemUiModel("c2.xhtml", "Chapter II"), TocItemUiModel("c3.xhtml", "Chapter III")),
            order, listOf(0.0, 0.3, 0.6),
        ),
    )

    private var withScrub by mutableStateOf<ScrubDragInfo?>(info)
    private var shown by mutableStateOf(true)
    private var progress by mutableStateOf(0.2f)

    private var mode by mutableStateOf(EmberMode.Day)

    private fun scrubber(mode: EmberMode = EmberMode.Day, seeks: MutableList<Float>) = rule.setContent {
        this.mode = mode
        ParrotTheme(this.mode) {
            androidx.compose.foundation.layout.Box(Modifier.testTag("elsewhere").focusable())
            if (shown) ReaderScrubber(progress, "Page 1", "10 min", "Reading position 20%", onSeek = { seeks += it }, scrub = withScrub)
        }
    }

    private fun stateDescription() = rule.onNode(range).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)

    private fun focusSlider() = rule.onNode(range).performSemanticsAction(SemanticsActions.RequestFocus)

    private fun setProgress(v: Float) = rule.onNode(range).performSemanticsAction(SemanticsActions.SetProgress) { it(v) }

    @Test fun oneJumpLeavesNoSecondReturnChip() {
        val seeks = mutableListOf<Float>()
        scrubber(seeks = seeks)
        rule.onNode(range).performTouchInput { down(Offset(width * 0.1f, centerY)); moveTo(Offset(width * 0.8f, centerY)); up() }
        rule.waitForIdle()
        assertEquals(1, seeks.size)
        rule.onNodeWithTag("scrub-back-chip").assertDoesNotExist()
    }

    @Test fun anAccessibilityAdjustReadsTheDestinationAndSeeksNothingYet() {
        val seeks = mutableListOf<Float>()
        scrubber(seeks = seeks)
        setProgress(0.4f)
        rule.waitForIdle()
        val said = stateDescription().orEmpty()
        assertTrue("Chapter II" in said && "40%" in said, "state description was: $said")
        assertEquals(emptyList(), seeks, "TalkBack adjust sought at once")
    }

    @Test fun arrowArrowEnterSeeksOnceToTheSteppedValue() {
        val seeks = mutableListOf<Float>()
        scrubber(seeks = seeks)
        focusSlider()
        rule.onNode(range).performKeyInput { pressKey(Key.DirectionRight) }
        rule.waitForIdle()
        rule.onNode(range).performKeyInput { pressKey(Key.DirectionRight) }
        rule.waitForIdle()
        assertEquals(emptyList(), seeks, "an arrow sought at once")
        assertTrue("22%" in stateDescription().orEmpty(), "state description was: ${stateDescription()}")
        rule.onNode(range).performKeyInput { pressKey(Key.Enter) }
        rule.waitForIdle()
        assertEquals(1, seeks.size, "seeks: $seeks")
        assertEquals(0.22f, seeks.single(), 0.0051f)
    }

    @Test fun escapeAfterArrowsSeeksNothingAndGoesBackToThePlainState() {
        val seeks = mutableListOf<Float>()
        scrubber(seeks = seeks)
        focusSlider()
        rule.onNode(range).performKeyInput { pressKey(Key.DirectionRight) }
        rule.waitForIdle()
        rule.onNode(range).performKeyInput { pressKey(Key.DirectionRight) }
        rule.waitForIdle()
        rule.onNode(range).performKeyInput { pressKey(Key.Escape) }
        rule.waitForIdle()
        assertEquals(emptyList(), seeks)
        assertEquals("Reading position 20%", stateDescription())
    }

    @Test fun anEinkTapWaitsForGoAndALeftScrubSourceForgetsIt() {
        val seeks = mutableListOf<Float>()
        scrubber(EmberMode.Eink, seeks)
        rule.onNode(range).performTouchInput { down(Offset(width * 0.8f, centerY)); up() }
        rule.waitForIdle()
        rule.onNodeWithTag("scrub-destination-card").assertExists()
        rule.runOnIdle { withScrub = null }
        rule.waitForIdle()
        rule.runOnIdle { withScrub = info }
        rule.waitForIdle()
        rule.onNodeWithTag("scrub-destination-card").assertDoesNotExist()
        assertEquals(emptyList(), seeks)
    }

    @Test fun leavingThePanelWithAWaitingDestinationSeeksNothing() {
        val seeks = mutableListOf<Float>()
        scrubber(EmberMode.Eink, seeks)
        rule.onNode(range).performTouchInput { down(Offset(width * 0.8f, centerY)); up() }
        rule.waitForIdle()
        rule.runOnIdle { shown = false }
        rule.waitForIdle()
        assertEquals(emptyList(), seeks)
    }

    private fun customAction(prefix: String): CustomAccessibilityAction? =
        rule.onNode(range).fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions)?.firstOrNull { it.label.startsWith(prefix) }

    @Test fun theGoActionCommitsThePendingDestinationOnce() {
        val seeks = mutableListOf<Float>()
        scrubber(seeks = seeks)
        setProgress(0.4f)
        rule.waitForIdle()
        val go = customAction("Go to")
        assertTrue(go != null, "no Go action; actions: ${rule.onNode(range).fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions)?.map { it.label }}")
        assertTrue("Chapter II" in go.label, "label was: ${go.label}")
        rule.runOnIdle { go.action() }
        rule.waitForIdle()
        assertEquals(1, seeks.size, "seeks: $seeks")
        assertEquals(0.4f, seeks.single(), 0.0051f)
        assertEquals("Reading position 20%", stateDescription())
    }

    @Test fun theCancelActionDropsThePendingDestinationWithoutSeeking() {
        val seeks = mutableListOf<Float>()
        scrubber(seeks = seeks)
        setProgress(0.4f)
        rule.waitForIdle()
        val cancel = customAction("Cancel")
        assertTrue(cancel != null, "no Cancel action")
        rule.runOnIdle { cancel.action() }
        rule.waitForIdle()
        assertEquals(emptyList(), seeks)
        assertEquals("Reading position 20%", stateDescription())
    }

    @Test fun aDoubleTapCommitsOnlyWhileADestinationIsPending() {
        val seeks = mutableListOf<Float>()
        scrubber(seeks = seeks)
        assertTrue(rule.onNode(range).fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick) == null, "click offered with nothing pending")
        setProgress(0.4f)
        rule.waitForIdle()
        rule.onNode(range).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(1, seeks.size, "seeks: $seeks")
        assertEquals(0.4f, seeks.single(), 0.0051f)
    }

    @Test fun aPendingDestinationIsDroppedNotSoughtWhenFocusLeavesTheSliderAndTheThumbFollowsPlayback() {
        val seeks = mutableListOf<Float>()
        scrubber(seeks = seeks)
        focusSlider()
        rule.onNode(range).performKeyInput { pressKey(Key.DirectionRight) }
        rule.waitForIdle()
        assertTrue("21%" in stateDescription().orEmpty(), "state description was: ${stateDescription()}")
        rule.onNodeWithTag("elsewhere").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        rule.runOnIdle { progress = 0.5f }
        rule.waitForIdle()
        assertEquals(emptyList(), seeks)
        assertEquals(0.5f, rule.onNode(range).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.current)
    }

    @Test fun focusLostToTheTalkBackMenuWindowKeepsThePendingDestination() {
        assertTrue(clearsPendingOnFocusLoss(hasFocus = false, windowFocused = true, isEink = false))
        assertTrue(!clearsPendingOnFocusLoss(hasFocus = false, windowFocused = false, isEink = false), "the actions menu window took focus")
        assertTrue(!clearsPendingOnFocusLoss(hasFocus = true, windowFocused = true, isEink = false))
        assertTrue(!clearsPendingOnFocusLoss(hasFocus = false, windowFocused = true, isEink = true), "E-ink keeps its card")
    }

    @Test fun aFingerDownRightAfterALiftStillSeeksOnRelease() {
        val seeks = mutableListOf<Float>()
        scrubber(seeks = seeks)
        rule.mainClock.autoAdvance = false
        rule.onNode(range).performTouchInput {
            down(Offset(width * 0.1f, centerY)); up()
            down(Offset(width * 0.1f, centerY)); moveTo(Offset(width * 0.8f, centerY))
            rule.mainClock.advanceTimeByFrame() // the frame the first lift was waiting for arrives while the second finger is down
            up()
        }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        // The first press is a tap (one seek); the second is a drag to 80% and must seek too (it sought nothing before QA-BUG-3495 was fixed).
        assertEquals(2, seeks.size, "seeks: $seeks")
        assertEquals(0.77f, seeks.last(), 0.03f)
    }

    // QA-BUG-3498: a lift whose clear (one frame later) is cancelled because the slider is swapped (Day <-> E-ink) must not leave touching set.
    @Test fun aLiftWhoseScopeIsCancelledBeforeTheClearStillLetsPlaybackMoveTheThumb() {
        val seeks = mutableListOf<Float>()
        scrubber(seeks = seeks)
        repeat(20) { i ->
            rule.mainClock.autoAdvance = false
            rule.onNode(range).performTouchInput { down(Offset(width * 0.2f, centerY)); cancel() } // a cancel never reaches the slider's onFinished, so only the clear resets touching
            rule.runOnIdle { mode = if (mode == EmberMode.Day) EmberMode.Eink else EmberMode.Day }
            rule.mainClock.advanceTimeByFrame()
            rule.mainClock.autoAdvance = true
            rule.waitForIdle()
            rule.runOnIdle { progress = 0.3f + i * 0.01f }
            rule.waitForIdle()
            assertEquals(0.3f + i * 0.01f, rule.onNode(range).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.current ?: -1f, 0.001f, "thumb stuck after lift $i")
        }
        // A stuck touching flag would make the next arrow key (no finger down) seek instead of waiting for Go.
        rule.runOnIdle { mode = EmberMode.Day }
        rule.waitForIdle()
        seeks.clear()
        focusSlider()
        rule.onNode(range).performKeyInput { pressKey(Key.DirectionRight) }
        rule.waitForIdle()
        assertEquals(emptyList(), seeks, "touching stayed set after the pointer scope was cancelled")
    }

    @Test fun aCancelledPressDoesNotMakeTheNextArrowKeySeek() {
        val seeks = mutableListOf<Float>()
        scrubber(seeks = seeks)
        rule.onNode(range).performTouchInput { down(Offset(width * 0.2f, centerY)); cancel() }
        rule.waitForIdle()
        focusSlider()
        rule.onNode(range).performKeyInput { pressKey(Key.DirectionRight) }
        rule.waitForIdle()
        assertEquals(emptyList(), seeks, "an arrow sought after a cancelled press")
        assertTrue("21%" in stateDescription().orEmpty(), "state description was: ${stateDescription()}")
    }

    @Test fun aPressReleasedWithoutMovingDoesNotMakeTheNextArrowKeySeek() {
        val seeks = mutableListOf<Float>()
        scrubber(seeks = seeks)
        rule.onNode(range).performTouchInput { down(Offset(width * 0.2f, centerY)); up() }
        rule.waitForIdle()
        seeks.clear()
        focusSlider()
        rule.onNode(range).performKeyInput { pressKey(Key.DirectionRight) }
        rule.waitForIdle()
        assertEquals(emptyList(), seeks, "an arrow sought after a plain press")
    }

    @Test fun aLongCaptionAtALargeFontKeepsTheChapterAndPercentWhole() {
        val text = ScrubBubbleText(ScrubDestination("Chapter XXIII", "Book Eleven: 1812 " + "and a very long caption ".repeat(20), 66), null)
        rule.setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(2f, fontScale = 1.5f),
            ) {
                ParrotTheme(EmberMode.Day) {
                    androidx.compose.foundation.layout.Box(Modifier.width(400.dp)) { ScrubBubble(text, 100f) }
                }
            }
        }
        rule.waitForIdle()
        val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        rule.onNode(hasTestTag("scrub-bubble-label")).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val layout = results.single()
        val shownText = layout.layoutInput.text.text
        assertTrue(shownText.startsWith("Chapter XXIII") && shownText.endsWith("66%"), "label: $shownText")
        assertTrue("…" in shownText, "the caption was not cut to the room left: $shownText")
        assertTrue((0 until layout.lineCount).none { layout.isLineEllipsized(it) }, "a line was ellipsized by the Text")
        assertTrue(!layout.didOverflowWidth, "label overflows its width")
    }
}
