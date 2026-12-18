package com.retro99.onboarding.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.retro99.onboarding.domain.StarterBooks
import com.retro99.onboarding.domain.VoiceId
import kotlinx.coroutines.CompletableDeferred
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.onboarding.domain.OnboardingController
import com.retro99.onboarding.domain.StepId
import com.retro99.onboarding.domain.parseTimings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import java.io.File

private class ThrowingPlayer : ListenPlayer by FakeListenPlayer() {
    override fun load(uri: String, bytes: ByteArray) = error("no decoder")
}

/** The timed sentences of a voice's bundled clip (Heart by default, the voice setup starts on). */
internal fun clipTimings(readerId: String = "kokoro:3") =
    parseTimings(File("../../../translations/src/commonMain/composeResources/files/audio/voices/${readerId.replace(':', '_')}-timings.json").readText())!!

private fun ppAva() = clipTimings()

/** Like the web player: load returns at once and the element reports a missing or undecodable clip a moment later. */
private class LateFailingPlayer : ListenPlayer by FakeListenPlayer() {
    var failed = false
    override val hasFailed get() = failed
    override fun load(uri: String, bytes: ByteArray) { failed = true }
}

/** Loads fine and starts; the failure is reported only later, after the screen showed Play (the order a real player gives). */
private class FailsAfterStartPlayer(private val fake: FakeListenPlayer = FakeListenPlayer()) : ListenPlayer by fake {
    var failed = false
    override val hasFailed get() = failed
}

abstract class ListenComposeBase {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    val fake = FakeListenPlayer(durationSec = 20.0)

    fun controllerAtListen(): OnboardingController = testController().also { it.go(StepId.Voice) }

    fun show(controller: OnboardingController, mode: EmberMode = EmberMode.Night, player: ListenPlayer = fake, isDebug: Boolean = false, inside: @Composable () -> Unit = {}) =
        compose.setContent {
            ParrotTheme(mode) {
                OnboardingContent(controller, onMode = controller::setMode, onOpenLibrary = {}, bookStep = { _, _ -> }, isDebug = isDebug, listenPlayer = { player })
                inside()
            }
        }

    fun settle() { compose.waitForIdle(); compose.mainClock.advanceTimeBy(400); compose.waitForIdle() }
}

/** The read-along on Voice and speed (R7, was Try listening) on a 360x640 phone: the highlight follows the (fake) player, a tap seeks, E-ink keeps the audio. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h900dp-port-xxhdpi")
class ListenStepComposeTest : ListenComposeBase() {
    @Test
    fun nothingIsHighlightedUntilTheSampleIsPlayedAndNothingAfterItEnds() {
        show(controllerAtListen()); settle()
        compose.onNodeWithText("Choose who reads to you").assertExists()
        compose.onNodeWithContentDescription("Play sample, Heart").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("You will rejoice to hear", substring = true).assertExists()
        compose.onAllNodesWithTag("listen-sentence-current").assertCountEquals(0)
        compose.onNodeWithTag("listen-play").performScrollTo().performClick(); settle()
        compose.onNodeWithTag("listen-sentence-current").assertIsSelected()
        fake.finish(); settle()
        compose.onAllNodesWithTag("listen-sentence-current").assertCountEquals(0)
    }

    @Test
    fun aTapOnTheSelectedCardWhileTheClipLoadsPlaysOnceItIsReady() {
        val gate = CompletableDeferred<Unit>()
        var taps by mutableIntStateOf(0)
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                ReadAlong(
                    StarterBooks.all.first(), VoiceId("kokoro:3"), 1f, false, onSpeed = {}, player = fake, playTaps = taps,
                    clipLoader = { gate.await(); Clip("clip", ByteArray(0), clipTimings()) },
                )
            }
        }
        settle()
        compose.runOnIdle { taps = 1 }
        settle()
        assertFalse("nothing to play yet", fake.isPlaying)
        gate.complete(Unit)
        compose.waitUntil(5_000) { fake.isPlaying }
    }

    @Test
    fun theSampleControlDescriptionHoldsItsVisibleLabelForEveryState() {
        show(controllerAtListen()); settle()
        compose.onNodeWithContentDescription("Play sample, Heart").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("listen-play").performClick(); settle()
        compose.onNodeWithContentDescription("Pause, Heart").assertExists()
        fake.finish(); settle()
        compose.onNodeWithContentDescription("Play again, Heart").assertExists()
    }

    @Test
    fun theSampleControlIsOnePillWithTheVoiceAndTheAction() {
        show(controllerAtListen()); settle()
        val pill = compose.onNodeWithTag("listen-play").performScrollTo()
        pill.assertHeightIsAtLeast(48.dp)
        fun inPill(text: String) = compose.onNode(hasText(text) and hasAnyAncestor(hasTestTag("listen-play")), useUnmergedTree = true)
        inPill("Heart").assertExists()
        inPill("Play sample").assertExists()
        pill.performClick(); settle()
        compose.onNodeWithContentDescription("Pause, Heart").assertExists()
        inPill("Heart").assertExists()
        inPill("Pause").assertExists()
        compose.onNodeWithContentDescription("Speed 1×").assertExists()
    }

    @Test
    fun playingFollowsThePlayerSentenceBySentence() {
        show(controllerAtListen()); settle()
        compose.onNodeWithTag("listen-play").performScrollTo().performClick(); settle()
        compose.onNodeWithContentDescription("Pause, Heart").assertExists()
        compose.onNodeWithTag("listen-sentence-current").assertTextContains("You will rejoice", substring = true)
        fake.positionSec = ppAva()[1].start + 0.1; settle()
        compose.onNodeWithTag("listen-sentence-current").assertTextContains("I arrived here yesterday", substring = true)
        fake.finish(); settle()
        compose.onNodeWithContentDescription("Play again, Heart").assertExists()
    }

    @Test
    fun tappingASentenceSeeksToItsStart() {
        show(controllerAtListen()); settle()
        // A tap on the first sentence (not the current one now) seeks to its start and plays.
        fake.positionSec = ppAva()[1].start + 0.1; settle()
        compose.onAllNodesWithTag("listen-sentence")[0].performScrollTo().performClick(); settle()
        assertEquals(ppAva()[0].start, fake.positionSec, 1e-9)
        assertTrue(fake.isPlaying)
        compose.onNodeWithTag("listen-sentence-current").assertTextContains("You will rejoice", substring = true)
    }

    @Test
    fun theSavedSpeedIsThePlayersRate() {
        val c = controllerAtListen().also { it.setSpeed(1.75f) }
        show(c); settle()
        assertEquals(1.75f, fake.appliedRate, 0f)
    }

    @Test
    fun leavingTheStepStopsThePlayer() {
        val c = controllerAtListen()
        show(c); settle()
        compose.onNodeWithTag("listen-play").performScrollTo().performClick(); settle()
        assertTrue(fake.isPlaying)
        compose.onNodeWithTag("onboarding-main").performClick(); settle()
        assertFalse(fake.isPlaying)
        assertEquals(StepId.Look, c.state.value.stepId)
    }

    @Test
    fun goingToTheBackgroundPausesThePlayer() {
        show(controllerAtListen()); settle()
        compose.onNodeWithTag("listen-play").performScrollTo().performClick(); settle()
        assertTrue(fake.isPlaying)
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED); settle()
        assertFalse(fake.isPlaying)
    }

    @Test
    fun aClipThatCannotPlayShowsACalmMessageAndContinueStillWorks() {
        val c = controllerAtListen()
        show(c, player = ThrowingPlayer(), isDebug = false); settle()
        compose.onNodeWithTag("listen-missing").assertExists()
        compose.onNodeWithText("Audio isn’t available right now. You can keep going.").assertExists()
        assertEquals(0, compose.onAllNodesWithTag("listen-play").fetchSemanticsNodes().size)
        compose.onNodeWithTag("onboarding-main").performClick(); settle()
        assertEquals(StepId.Look, c.state.value.stepId)
    }

    @Test
    fun aClipThatFailsAfterLoadingShowsTheCalmMessageInRelease() {
        val c = controllerAtListen()
        show(c, player = LateFailingPlayer(), isDebug = false); settle()
        compose.onNodeWithTag("listen-missing").assertExists()
        assertEquals(0, compose.onAllNodesWithTag("listen-play").fetchSemanticsNodes().size)
        compose.onNodeWithTag("onboarding-main").performClick(); settle()
        assertEquals(StepId.Look, c.state.value.stepId)
    }

    @Test
    fun aClipThatFailsAfterLoadingHighlightsOnATimerInADevBuild() {
        show(controllerAtListen(), player = LateFailingPlayer(), isDebug = true); settle()
        compose.onNodeWithTag("listen-missing").assertDoesNotExist()
        compose.onNodeWithTag("listen-play").performScrollTo().performClick(); settle()
        compose.onNodeWithContentDescription("Pause, Heart").assertExists()
    }

    @Test
    fun aPlaybackErrorAfterPlayStartedShowsTheCalmMessageInRelease() {
        val player = FailsAfterStartPlayer()
        val c = controllerAtListen()
        show(c, player = player, isDebug = false); settle()
        compose.onNodeWithTag("listen-play").performScrollTo().performClick(); settle()
        compose.onNodeWithTag("listen-missing").assertDoesNotExist()
        player.failed = true; settle()
        compose.onNodeWithTag("listen-missing").assertExists()
        assertEquals(0, compose.onAllNodesWithTag("listen-play").fetchSemanticsNodes().size)
        compose.onNodeWithTag("onboarding-main").performClick(); settle()
        assertEquals(StepId.Look, c.state.value.stepId)
    }

    @Test
    fun aPlaybackErrorAfterPlayStartedSwitchesToTheTimerInADevBuild() {
        val player = FailsAfterStartPlayer()
        show(controllerAtListen(), player = player, isDebug = true); settle()
        compose.onNodeWithTag("listen-play").performScrollTo().performClick(); settle()
        player.failed = true; settle()
        compose.onNodeWithTag("listen-missing").assertDoesNotExist()
        compose.onNodeWithTag("listen-play").performScrollTo().performClick(); settle()
        compose.onNodeWithContentDescription("Pause, Heart").assertExists()
    }

    @Test
    fun inADevBuildAMissingClipHighlightsOnATimer() {
        show(controllerAtListen(), player = ThrowingPlayer(), isDebug = true); settle()
        compose.onNodeWithTag("listen-missing").assertDoesNotExist()
        compose.onNodeWithTag("listen-play").performScrollTo().performClick(); settle()
        compose.onNodeWithContentDescription("Pause, Heart").assertExists()
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-port-xxhdpi")
class ListenEinkComposeTest : ListenComposeBase() {
    @Test
    fun einkHasNoIndicationAndStillPlaysWithTheUnderlineMoving() {
        var indication: Any? = "unset"
        show(controllerAtListen(), mode = EmberMode.Eink, inside = { indication = emberIndication() }); settle()
        assertNull(indication)
        compose.onNodeWithTag("listen-play").performScrollTo().performClick(); settle()
        assertTrue(fake.isPlaying)
        compose.onNodeWithTag("listen-sentence-current").assertIsSelected()
        fake.positionSec = ppAva()[1].start + 0.1; settle()
        compose.onNodeWithTag("listen-sentence-current").assertTextContains("I arrived here yesterday", substring = true)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-port-xxhdpi", fontScale = 2f)
class ListenFontScaleComposeTest : ListenComposeBase() {
    @Test
    fun at200PercentTextEverythingCanBeReached() {
        show(controllerAtListen()); settle()
        // The sample stays (it is the hero), and the voice cards and the speed button stay reachable.
        compose.onNodeWithTag("voice-recommended").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("voice-speed").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("listen-play").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("onboarding-main").assertIsDisplayed()
    }
}

/** The sample is the hero on a 390x844 phone: five or more lines of the passage show, and the sentence being read is always inside them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-port-xxhdpi")
class VoiceSampleHeroComposeTest : ListenComposeBase() {
    private fun passage() = compose.onNodeWithTag("listen-passage")

    private fun lineCount(text: String): Int {
        val results = mutableListOf<TextLayoutResult>()
        val node = compose.onNodeWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNode()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return results.single().lineCount
    }

    @Test
    fun atLeastFiveLinesOfThePassageAreInsideTheVisibleArea() {
        show(controllerAtListen()); settle()
        val box = passage().fetchSemanticsNode().boundsInRoot
        val density = RuntimeEnvironment.getApplication().resources.displayMetrics.density
        val lineHeightPx = 25 * density
        val first = compose.onNodeWithText("You will rejoice", substring = true, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val lines = lineCount("You will rejoice") + lineCount("I arrived here yesterday")
        assertTrue("the passage has only $lines lines", lines >= 5)
        assertTrue("the visible area is ${box.height / lineHeightPx} lines high", box.height >= 5 * lineHeightPx)
        assertTrue("the first sentence starts outside the visible area", first.top >= box.top && first.bottom <= box.bottom)
    }

    @Test
    fun theCurrentSentenceStaysInsideTheVisibleAreaAfterAdvancing() {
        show(controllerAtListen()); settle()
        compose.onNodeWithTag("listen-play").performClick(); settle()
        fake.positionSec = clipTimings()[1].start + 0.1; settle()
        val box = passage().fetchSemanticsNode().boundsInRoot
        val current = compose.onNodeWithTag("listen-sentence-current").fetchSemanticsNode().boundsInRoot
        assertTrue("current $current outside $box", current.top >= box.top - 1 && current.bottom <= box.bottom + 1)
    }
}

/** A short phone cannot show the whole passage: the passage scrolls, and the sentence being read is scrolled into view. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-port-xxhdpi")
class VoiceSampleScrollComposeTest : ListenComposeBase() {
    @Test
    fun theSecondSentenceIsScrolledIntoViewWhenItIsRead() {
        show(controllerAtListen()); settle()
        compose.onNodeWithTag("listen-play").performScrollTo().performClick(); settle()
        fake.positionSec = clipTimings()[1].start + 0.1; settle(); settle()
        val box = compose.onNodeWithTag("listen-passage").fetchSemanticsNode().boundsInRoot
        val current = compose.onNodeWithTag("listen-sentence-current").fetchSemanticsNode().boundsInRoot
        assertTrue("current $current outside $box", current.bottom <= box.bottom + 1 && current.top >= box.top - 1)
        compose.onNodeWithTag("listen-sentence-current").assertTextContains("I arrived here yesterday", substring = true)
    }
    @Test
    fun largeTextOnAShortPhoneKeepsThreeLinesOfThePassageAndEveryVoiceNameWhole() {
        val c = controllerAtListen()
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.3f)) {
                ParrotTheme(EmberMode.Day) { OnboardingContent(c, onMode = c::setMode, onOpenLibrary = {}, bookStep = { _, _ -> }, listenPlayer = { fake }) }
            }
        }
        settle()
        val passage = compose.onNodeWithTag("listen-passage").fetchSemanticsNode().boundsInRoot
        assertTrue("passage only ${passage.height}px tall", passage.height >= 3 * 25 * RuntimeEnvironment.getApplication().resources.displayMetrics.density * 1.3f)
        listOf("Elliot", "Heart", "Michael").forEach { name ->
            val layout = mutableListOf<TextLayoutResult>()
            val node = compose.onNode(hasText(name) and hasAnyAncestor(hasTestTag("voice-shortlist-0") or hasTestTag("voice-shortlist-1") or hasTestTag("voice-recommended")), useUnmergedTree = true).fetchSemanticsNode()
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layout)
            assertTrue("$name is cut off", layout.isNotEmpty() && !layout.first().hasVisualOverflow)
        }
    }
}
