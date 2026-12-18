package com.retro99.onboarding.ui

import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.onboarding.domain.ModeChoice
import com.retro99.onboarding.domain.ModeReason
import com.retro99.onboarding.domain.OnboardingTheme
import com.retro99.onboarding.domain.StepId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The one-handed rule of the onboarding design (docs/design/onboarding-thumb-zone-2026-11-30): the group of choices of a step
 * starts in the bottom third of the screen, directly above the main button, and every choice is at least 48dp tall.
 */
abstract class ThumbZoneBase() : ListenComposeBase() {
    private val density = 3f // xxhdpi

    private fun showAt(step: StepId, mode: EmberMode = EmberMode.Day, detected: ModeChoice? = null) {
        val c = testController().also { it.go(step) }
        compose.setContent {
            ParrotTheme(mode) {
                OnboardingContent(
                    c, onMode = c::setMode, onOpenLibrary = {}, listenPlayer = { fake }, detected = detected,
                    bookStep = { s, k -> BookStepContent(s, k, file = FileStatus.Idle, onAddFile = {}, onChoose = c::chooseBook) },
                )
            }
        }
        compose.waitForIdle()
    }

    private fun top(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top / density
    private fun bottom(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.bottom / density
    private fun height(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.height / density

    private fun assertInBottomThird(group: String) {
        // The bottom third of the screen above the system navigation bar (Robolectric's window has bars the design frames lack).
        val area = bottom("onboarding-main") + 12f
        assertTrue("$group starts at ${top(group)}dp and is ${height(group)}dp tall, above two thirds of $area; main button at ${top("onboarding-main")}dp, ${height("onboarding-main")}dp tall", top(group) >= area * 2f / 3f)
        // Directly above the main button: nothing but the button's own padding between them.
        assertTrue("$group ends at ${bottom(group)}dp, the main button starts at ${top("onboarding-main")}dp", top("onboarding-main") - bottom(group) <= 24f)
    }

    @Test fun theThemeTilesSitInTheBottomThirdAndAreTallEnough() {
        showAt(StepId.Welcome)
        assertInBottomThird("theme-tiles")
        OnboardingTheme.entries.forEach { assertTrue("${it.id} tile is ${height("theme-${it.id}")}dp tall", height("theme-${it.id}") >= 48f) }
    }

    @Test fun theBookStepAddRowsSitInTheBottomThird() {
        showAt(StepId.Book)
        assertInBottomThird("book-add-rows")
    }

    // The speed control moved into the sample's toolbar (voice-step-r2): the voice cards are the controls of the bottom third now.
    @Test fun theVoiceCardsSitInTheBottomThirdAndTheSpeedButtonIsTouchSized() {
        showAt(StepId.Voice)
        assertInBottomThird("voice-recommended")
        assertTrue(height("voice-speed") >= 48f)
    }

    @Test fun theTextSizeStepperSitsInTheBottomThird() {
        showAt(StepId.Look)
        // The stepper and the mode row under it are the controls; together they end right above the main button.
        assertInBottomThird("look-controls")
        assertTrue(height("look-stepper") >= 48f)
    }

    @Test fun theTextSizeIsShownOnceWithNoDeveloperUnit() { // QA-BUG-2801
        showAt(StepId.Look)
        val texts = compose.onAllNodes(androidx.compose.ui.test.hasText("", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
            .flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { t -> t.text } }
        assertTrue("size shown with a unit: $texts", texts.none { t -> Regex("""\d+ ?(sp|px)\b""").containsMatchIn(t) })
        assertEquals("size shown more than once: $texts", 1, texts.count { t -> t == "18" })
    }

    @Test fun tappingATileChoosesItAndTheTagStaysOnThePickedForYouOne() {
        showAt(StepId.Welcome, EmberMode.Night, detected = ModeChoice(OnboardingTheme.Night, ModeReason.System))
        compose.onNodeWithText("Matches your phone").assertExists()
        compose.onNodeWithTag("theme-day").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Matches your phone").assertExists()
        assertEquals(1, compose.onAllNodesWithTextCount("Matches your phone"))
    }

    @Test fun anEinkScreenSaysBestForThisScreen() {
        showAt(StepId.Welcome, EmberMode.Eink, detected = ModeChoice(OnboardingTheme.Eink, ModeReason.Device))
        compose.onNodeWithText("Best for this screen").assertExists()
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesWithTextCount(text: String) =
        onAllNodes(androidx.compose.ui.test.hasText(text)).fetchSemanticsNodes().size
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-port-xxhdpi")
class ThumbZonePhoneComposeTest : ThumbZoneBase()

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xxhdpi")
class ThumbZoneSmallPhoneComposeTest : ThumbZoneBase()
