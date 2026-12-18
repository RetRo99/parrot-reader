package com.retro99.onboarding.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.onboarding.domain.InMemoryOnboardingFlags
import com.retro99.onboarding.domain.ModeChoice
import com.retro99.onboarding.domain.ModeReason
import com.retro99.onboarding.domain.OnboardingController
import com.retro99.onboarding.domain.OnboardingDefaults
import com.retro99.onboarding.domain.OnboardingStore
import com.retro99.onboarding.domain.OnboardingTheme
import com.retro99.onboarding.domain.StepId
import com.retro99.onboarding.domain.Variant
import com.retro99.preferences.testing.InMemoryPreferences
import org.junit.Assert.assertFalse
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

internal fun testController(): OnboardingController = OnboardingController(
    store = OnboardingStore(InMemoryPreferences()),
    defaults = OnboardingDefaults(ModeChoice(OnboardingTheme.Night, ModeReason.System), { "install" }, { Variant.Fr }),
    flags = InMemoryOnboardingFlags(),
    voiceSizeMb = { 0 },
    emit = {},
).also { it.start() }

/** Setup on a 360x640 phone: the picker above the fold, Back and Skip by step, the skip dialog and its focus. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-port-xxhdpi")
class OnboardingShellComposeTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun modeTile(name: String) = compose.onNode(hasText(name) and hasAnyAncestor(hasTestTag("theme-tiles")), useUnmergedTree = true)

    private fun show(controller: OnboardingController) = compose.setContent {
        ParrotTheme(EmberMode.Night) {
            OnboardingContent(controller, onMode = controller::setMode, onOpenLibrary = {}, bookStep = { _, _ -> })
        }
    }

    @Test
    fun theModePickerAndContinueAreVisibleWithoutScrollingAt360x640() {
        show(testController())
        listOf("Night", "Day", "E-ink").forEach { modeTile(it).assertIsDisplayed() }
        listOf("Continue", "Skip setup").forEach { compose.onNodeWithText(it).assertIsDisplayed() }
    }

    @Test
    fun welcomeHasSkipButNoBack() {
        show(testController())
        compose.onNodeWithText("Skip setup").assertExists()
        compose.onNodeWithText("Back").assertDoesNotExist()
        compose.onNodeWithText("1 of 5").assertExists()
    }

    @Test
    fun doneHasBackNoSkipAndStartReading() {
        val c = testController().also { it.go(StepId.Done) }
        show(c)
        compose.onNodeWithText("Ready to read").assertExists()
        compose.onNodeWithText("Back").assertExists()
        compose.onNodeWithText("Skip setup").assertDoesNotExist()
        compose.onNodeWithText("Start reading").assertExists()
    }

    @Test
    fun aStepOpenedFromTheSummaryHasBackButNoSkip() {
        val c = testController().also { it.go(StepId.Look, StepId.Done) }
        show(c)
        compose.onNodeWithText("Back").assertExists()
        compose.onNodeWithText("Skip setup").assertDoesNotExist()
    }

    @Test
    fun theSkipDialogNamesTheChoicesAndKeepGoingClosesIt() {
        show(testController())
        compose.onNodeWithText("Skip setup").performClick()
        compose.onNodeWithText("Skip the rest?").assertExists()
        compose.onNode(hasText("Parrot will start with", substring = true)).assertExists()
        compose.onNode(hasText("text size 18", substring = true)).assertExists()
        compose.onNodeWithText("Keep going").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Skip the rest?").assertDoesNotExist()
                // Focus return to "Skip setup" is still not asserted: tried again in round 3 with a per-frame retry, and under Robolectric the title keeps focus (QA-BUG-2631).
        compose.onNodeWithText("Skip setup").assertIsDisplayed()
    }

    @Test
    fun confirmingSkipLeavesSetupWithoutASummary() {
        val c = testController()
        show(c)
        compose.onNodeWithText("Skip setup").performClick()
        compose.onNodeWithText("Skip").performClick()
        compose.waitForIdle()
        assertTrue(c.state.value.finished)
        assertTrue(c.state.value.skipped)
    }
}

/** The same screen at 200% text: nothing is cut off; the content scrolls. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-port-xxhdpi", fontScale = 2f)
class OnboardingFontScaleComposeTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val modes = listOf("Night", "Day", "E-ink")

    private fun modeTile(name: String) = compose.onNode(hasText(name) and hasAnyAncestor(hasTestTag("theme-tiles")), useUnmergedTree = true)

    private fun overflowed(text: String): Boolean {
        val node = (if (text in modes) modeTile(text) else compose.onNodeWithText(text)).fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
        val r = results.single()
        val last = r.lineCount - 1
        return r.size.width > r.layoutInput.constraints.maxWidth || r.isLineEllipsized(last) || r.didOverflowHeight && r.layoutInput.constraints.hasBoundedHeight
    }

    @Test
    fun welcomeAt200PercentClipsNothingAndKeepsEveryControlReachable() {
        val c = testController()
        compose.setContent { ParrotTheme(EmberMode.Night) { OnboardingContent(c, onMode = c::setMode, onOpenLibrary = {}, bookStep = { _, _ -> }) } }
        listOf("Let’s set Parrot up", "First, pick how Parrot should look on this screen.", "Night", "Day", "E-ink", "Continue", "Skip setup").forEach {
            val node = if (it in modes) modeTile(it) else compose.onNodeWithText(it)
            if (it != "Skip setup" && it != "Continue") node.performScrollTo()
            node.assertIsDisplayed()
            assertFalse("$it is clipped", overflowed(it))
        }
    }
}
