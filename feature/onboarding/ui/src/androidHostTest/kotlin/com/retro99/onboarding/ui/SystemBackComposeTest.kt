package com.retro99.onboarding.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.onboarding.domain.OnboardingController
import com.retro99.onboarding.domain.StepId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** QA-BUG-2660: the system Back key on a setup step went out of the app instead of to the previous step. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-port-xxhdpi")
class SystemBackComposeTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show(step: StepId): OnboardingController {
        val c = testController().also { it.go(step) }
        compose.setContent {
            ParrotTheme(EmberMode.Night) { OnboardingContent(c, onMode = c::setMode, onOpenLibrary = {}, bookStep = { _, _ -> }) }
        }
        return c
    }

    private fun systemBack() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test
    fun backOnTheBookStepGoesToWelcome() {
        val c = show(StepId.Book)
        systemBack()
        assertEquals(StepId.Welcome, c.state.value.stepId)
    }

    @Test
    fun backWalksFromTheSummaryDownToWelcome() {
        val c = show(StepId.Done)
        val seen = mutableListOf<StepId>()
        repeat(4) { systemBack(); seen += c.state.value.stepId }
        assertEquals(listOf(StepId.Look, StepId.Voice, StepId.Book, StepId.Welcome), seen)
    }

    @Test
    fun backOnTheWelcomeStepIsLeftToTheSystem() {
        val c = show(StepId.Welcome)
        assertFalse(compose.activity.onBackPressedDispatcher.hasEnabledCallbacks())
        assertEquals(StepId.Welcome, c.state.value.stepId)
    }

    @Test
    fun backOnWelcomeReachedFromTextSizeReturnsToTextSize() {
        val c = testController().also { it.go(StepId.Welcome, StepId.Look) }
        compose.setContent {
            ParrotTheme(EmberMode.Night) { OnboardingContent(c, onMode = c::setMode, onOpenLibrary = {}, bookStep = { _, _ -> }) }
        }
        systemBack()
        assertEquals(StepId.Look, c.state.value.stepId)
    }

    @Test
    fun backWhileTheSkipDialogIsOpenDoesNotMoveTheStep() {
        val c = show(StepId.Book)
        compose.onNodeWithText("Skip setup").performClick()
        compose.onNodeWithText("Skip the rest?").assertExists()
        systemBack()
        assertEquals(StepId.Book, c.state.value.stepId)
    }
}
