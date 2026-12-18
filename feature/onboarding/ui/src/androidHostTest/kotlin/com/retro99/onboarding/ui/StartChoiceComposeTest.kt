package com.retro99.onboarding.ui

import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.StateRestorationTester
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.onboarding.domain.OnboardingController
import com.retro99.onboarding.domain.StepId
import org.junit.Assert.assertEquals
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

/** The first screen of a fresh install: Get started goes on to setup, Sign in to Parrot Cloud asks for the cloud sign-in. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xxhdpi")
class StartChoiceComposeTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var signIns = 0

    private fun show(controller: OnboardingController, mode: EmberMode = EmberMode.Night, fontScale: Float = 1f) = compose.setContent {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale)) {
            ParrotTheme(mode) {
                OnboardingContent(
                    controller, onMode = controller::setMode, onOpenLibrary = {}, bookStep = { _, _ -> },
                    askStart = true, onSignIn = { signIns++ },
                )
            }
        }
    }

    private fun assertFitsWithBothButtons() {
        compose.onNodeWithText("Welcome to Parrot").assertIsDisplayed()
        compose.onNodeWithTag("start-setup").assertIsDisplayed()
        compose.onNodeWithTag("start-signin").assertIsDisplayed()
        compose.onNodeWithText("Get started").assertIsDisplayed()
        compose.onNodeWithText("Sign in to Parrot Cloud").assertIsDisplayed()
        // Wholly on screen, not just partly: at large text the sign-in button once ran off the bottom.
        val screen = compose.onRoot().getUnclippedBoundsInRoot()
        val signIn = compose.onNodeWithTag("start-signin").getUnclippedBoundsInRoot()
        assertTrue("sign-in bottom ${signIn.bottom} below screen ${screen.bottom}", signIn.bottom <= screen.bottom)
        // ...and not squeezed: at large text it once got 24dp of its 52dp.
        assertTrue("sign-in is ${signIn.bottom - signIn.top} tall", signIn.bottom - signIn.top >= 52.dp)
    }

    @Test
    fun fitsA360x740PhoneWithNoScrollInNight() {
        show(testController(), EmberMode.Night)
        assertFitsWithBothButtons()
    }

    @Test
    fun fitsA360x740PhoneWithNoScrollInDay() {
        show(testController(), EmberMode.Day)
        assertFitsWithBothButtons()
    }

    @Test
    fun fitsA360x740PhoneWithNoScrollOnEink() {
        show(testController(), EmberMode.Eink)
        assertFitsWithBothButtons()
    }

    @Test
    fun largeTextStillShowsBothButtonsWithoutScrolling() {
        show(testController(), fontScale = 1.3f)
        assertFitsWithBothButtons()
    }

    @Test
    fun theLineSaysWhatSigningInBringsBack() {
        show(testController())
        compose.onNodeWithText("Used Parrot before? Sign in to bring back your reading places, bookmarks and settings.").assertIsDisplayed()
    }

    @Test
    fun comingBackFromSignInPutsFocusOnTheSignInButton() {
        // Keyboard focus (the Ember ring) is for keyboard users: a touch screen moves no focus, as on a phone.
        val restore = StateRestorationTester(compose)
        val c = testController()
        lateinit var inputMode: InputModeManager
        restore.setContent {
            inputMode = LocalInputModeManager.current
            ParrotTheme(EmberMode.Night) {
                OnboardingContent(c, onMode = c::setMode, onOpenLibrary = {}, bookStep = { _, _ -> }, askStart = true, onSignIn = { signIns++ })
            }
        }
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithTag("start-signin").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, signIns)
        // Coming back from the sign-in page recreates the screen from its saved state.
        restore.emulateSavedInstanceStateRestore()
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithTag("start-signin").assertIsFocused()
    }

    @Test
    fun aFreshInstallAsksFirstAndShowsNoStep() {
        show(testController())
        compose.onNodeWithText("Welcome to Parrot").assertExists()
        compose.onNodeWithTag("start-setup").assertExists()
        compose.onNodeWithTag("start-signin").assertExists()
        compose.onNodeWithText("1 of 5").assertDoesNotExist()
    }

    @Test
    fun getStartedGoesOnToTheFirstStep() {
        show(testController())
        compose.onNodeWithTag("start-setup").performClick()
        compose.onNodeWithText("1 of 5").assertExists()
        compose.onNodeWithText("Welcome to Parrot").assertDoesNotExist()
        assertEquals(0, signIns)
    }

    @Test
    fun signInAsksForTheCloudSignIn() {
        show(testController())
        compose.onNodeWithTag("start-signin").performClick()
        assertEquals(1, signIns)
    }

    @Test
    fun aResumedSetupSkipsTheQuestion() {
        val c = testController().also { it.go(StepId.Book); it.go(StepId.Welcome) }
        show(c)
        compose.onNodeWithText("Welcome to Parrot").assertDoesNotExist()
        compose.onNodeWithText("1 of 5").assertExists()
    }

    @Test
    fun phonesStackAndWideWindowsGoSideBySide() {
        assertFalse(startWide(360.dp, 740.dp, largeText = false))
        assertFalse(startWide(600.dp, 960.dp, largeText = false))
        assertTrue(startWide(1024.dp, 768.dp, largeText = false))
        assertTrue(startWide(780.dp, 360.dp, largeText = false))
    }

    @Test
    fun thePictureTakesWhatTheTextLeavesAndGoesWhenTooSmall() {
        assertEquals(400.dp, startPanelHeight(740.dp, 340.dp, 0.dp))
        assertEquals(700.dp, startPanelHeight(1000.dp, 300.dp, 24.dp)) // no cap since own-book-r1 (QA-BUG-2887): the panel takes the space
        assertEquals(null, startPanelHeight(400.dp, 300.dp, 0.dp))
        assertEquals(184.dp, startPanelHeight(484.dp, 300.dp, 24.dp))
    }

    @Test
    fun theGateHoldsOnlyForAFreshUnfinishedSetupOutsideAReplay() {
        val fresh = testController().state.value
        assertTrue(showStartChoice(fresh, replay = false))
        assertFalse(showStartChoice(fresh, replay = true))
        assertFalse(showStartChoice(fresh.copy(finished = true), replay = false))
        assertFalse(showStartChoice(fresh.copy(seen = listOf(StepId.Welcome)), replay = false))
        assertFalse(showStartChoice(fresh.copy(returnTo = StepId.Look), replay = false))
        assertFalse(showStartChoice(fresh.copy(stepId = StepId.Book), replay = false))
    }
}
