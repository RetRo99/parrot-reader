package com.retro99.onboarding.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.performClick
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** QA-BUG-2670: Settings > Help > Replay the tour shows setup again, read-only, and closes back to Settings. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-port-xxhdpi")
class ReplayTourComposeTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theTourWalksWelcomeLookAndDoneWithNoSkipAndClosesFromTheLastStep() {
        var closed = 0
        compose.setContent { ParrotTheme(EmberMode.Day) { ReplayTour(onClose = { closed++ }) } }
        compose.onNodeWithText("1 of 3").assertExists()
        compose.onNodeWithText("Skip setup").assertDoesNotExist()
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithText("2 of 3").assertExists()
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithText("Ready to read").assertExists()
        compose.onNodeWithText("Start reading").assertDoesNotExist()
        compose.onNodeWithText("Go to my library").assertDoesNotExist()
        compose.onNodeWithText("Close").performClick()
        assertEquals(1, closed)
    }

    // Review fixes: Back closes the replay, taps never reach the screen under it, and the Day/Night choice (which did nothing) is hidden.
    @Test
    fun systemBackOnWelcomeClosesTheReplay() {
        var closed = 0
        compose.setContent { ParrotTheme(EmberMode.Day) { ReplayTour(onClose = { closed++ }) } }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(1, closed)
    }

    @Test
    fun systemBackOnALaterStepClosesTheReplayToo() {
        var closed = 0
        compose.setContent { ParrotTheme(EmberMode.Day) { ReplayTour(onClose = { closed++ }) } }
        compose.onNodeWithText("Continue").performClick()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(1, closed)
    }

    @Test
    fun tapsOnTheReplayNeverReachTheScreenUnderIt() {
        var under = 0
        compose.setContent {
            ParrotTheme(EmberMode.Day) {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().testTag("under").clickable { under++ })
                    Box(Modifier.fillMaxSize().testTag("over")) { ReplayTour(onClose = {}) }
                }
            }
        }
        compose.onNodeWithTag("over").performTouchInput { click(topLeft + androidx.compose.ui.geometry.Offset(2f, 2f)) }
        compose.onNodeWithTag("over").performTouchInput { click(center) }
        assertEquals(0, under)
    }

    @Test
    fun theReplayWelcomeHasNoDayNightChoice() {
        compose.setContent { ParrotTheme(EmberMode.Day) { ReplayTour(onClose = {}) } }
        compose.onNodeWithText("Night").assertDoesNotExist()
    }

    @Test
    fun theReplayLookStepHasNoChangeModeButton() {
        compose.setContent { ParrotTheme(EmberMode.Day) { ReplayTour(onClose = {}) } }
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithText("2 of 3").assertExists()
        compose.onNodeWithText("Change mode").assertDoesNotExist()
    }

    @Test
    fun backClosesTheReplayAfterWalkingForwardAndBackAndForwardAgain() {
        var closed = 0
        compose.setContent { ParrotTheme(EmberMode.Day) { ReplayTour(onClose = { closed++ }) } }
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithText("Back").performClick()
        compose.onNodeWithText("1 of 3").assertExists()
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithText("Ready to read").assertExists()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(1, closed)
    }
}
