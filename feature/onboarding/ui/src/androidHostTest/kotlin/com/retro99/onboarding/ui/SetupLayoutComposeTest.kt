package com.retro99.onboarding.ui

import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.onboarding.domain.StepId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Two layout bugs of the first setup screens (own-book-r1): the start screen's gap (QA-BUG-2887) and the empty step 1 preview (QA-BUG-2885). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-port-xxhdpi")
class SetupLayoutComposeTest : ListenComposeBase() {
    private fun showStart() {
        val c = testController()
        compose.setContent {
            ParrotTheme(EmberMode.Day) {
                OnboardingContent(c, onMode = c::setMode, onOpenLibrary = {}, bookStep = { _, _ -> }, askStart = true, listenPlayer = { fake })
            }
        }
        settle()
    }

    private fun assertNoGapOverThirtyTwoBetweenPanelAndTitle() {
        showStart()
        val d = compose.density.density
        val panel = compose.onNodeWithTag("start-panel", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val title = compose.onNodeWithText("Welcome to Parrot").fetchSemanticsNode().boundsInRoot
        val gap = (title.top - panel.bottom) / d
        assertTrue("the panel ends at ${panel.bottom / d} dp and the title starts at ${title.top / d} dp: a gap of $gap dp", gap <= 32f)
    }

    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi")
    @Test
    fun theStartScreenHasNoGapOverThirtyTwoDpUnderThePictureOnA360x640Phone() = assertNoGapOverThirtyTwoBetweenPanelAndTitle()

    @Config(qualifiers = "w390dp-h844dp-port-xxhdpi")
    @Test
    fun theStartScreenHasNoGapOverThirtyTwoDpUnderThePictureOnA390x844Phone() = assertNoGapOverThirtyTwoBetweenPanelAndTitle()

    @Test
    fun theWelcomePreviewShowsAtLeastFiveWholeLinesOfTheBookAt390x844() {
        val c = testController().also { it.go(StepId.Welcome) }
        compose.setContent {
            ParrotTheme(EmberMode.Day) { OnboardingContent(c, onMode = c::setMode, onOpenLibrary = {}, bookStep = { _, _ -> }, listenPlayer = { fake }) }
        }
        settle()
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag("sample-passage").fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)!!.action!!.invoke(results)
        val r = results.single()
        assertTrue("lines=${r.lineCount}", r.lineCount >= 5)
        val viewport = compose.onNodeWithTag("sample-viewport").fetchSemanticsNode().size.height
        val passage = compose.onNodeWithTag("sample-passage").fetchSemanticsNode().size.height
        assertTrue("the viewport is $viewport px of the passage's $passage px: five of ${r.lineCount} lines are not whole", viewport >= passage * 5 / r.lineCount)
    }
}
