package com.retro99.onboarding.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.onboarding.domain.OnboardingController
import com.retro99.onboarding.domain.StarterBooks
import com.retro99.onboarding.domain.StepId
import com.retro99.onboarding.domain.Variant
import com.retro99.onboarding.domain.VoiceId
import com.retro99.onboarding.domain.parseTimings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import androidx.compose.ui.test.assertTextContains
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** R7 on a 360x640 phone: the selected book tile's two signals, and the read-along on Voice and speed. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-port-xxhdpi")
class R7ComposeTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val fake = FakeListenPlayer(durationSec = 40.0)

    private fun settle() { compose.waitForIdle(); compose.mainClock.advanceTimeBy(400); compose.waitForIdle() }

    private fun atVoice(book: Variant?): OnboardingController = testController().also {
        it.go(StepId.Book)
        it.chooseBook(book)
        it.go(StepId.Voice)
    }

    private fun show(c: OnboardingController) = compose.setContent {
        ParrotTheme(EmberMode.Night) {
            OnboardingContent(c, onMode = c::setMode, onOpenLibrary = {}, bookStep = { _, _ -> }, listenPlayer = { fake })
        }
    }

    @Test
    fun voiceAndSpeedReadsTheBookPickedOnTheBookStep() {
        show(atVoice(Variant.Fr)); settle()
        compose.onNodeWithText("You will rejoice to hear", substring = true).assertExists()
        compose.onNodeWithTag("listen-play").performScrollTo().performClick(); settle()
        assertTrue(fake.isPlaying)
        compose.onNodeWithContentDescription("Pause, Heart").assertExists()
    }

    @Test
    fun withNoBookPickedTheReadAlongReadsTheStarterBook() {
        show(atVoice(null)); settle()
        compose.onNodeWithText("You will rejoice to hear", substring = true).assertExists()
    }

    @Test
    fun changingTheVoiceKeepsTheSentenceAndCarriesOnPlaying() {
        val c = atVoice(Variant.Fr)
        show(c); settle()
        compose.onNodeWithTag("listen-play").performScrollTo().performClick(); settle()
        fake.positionSec = clipTimings("kokoro:3")[1].start + 0.5; settle()
        compose.onNodeWithTag("listen-sentence-current").assertTextContains("I arrived here yesterday", substring = true)
        c.chooseVoice(VoiceId.Theo); settle()
        assertEquals(VoiceId.Theo, c.state.value.voice)
        assertEquals(clipTimings("kokoro:16")[1].start, fake.positionSec, 1e-9)
        assertTrue(fake.isPlaying)
        compose.onNodeWithTag("listen-sentence-current").assertTextContains("I arrived here yesterday", substring = true)
    }

    @Test
    fun theClipLoadsOnceOnOpenAndOnceForEachVoiceChange() {
        val c = atVoice(Variant.Fr)
        show(c); settle()
        assertEquals(1, fake.loads)
        compose.onNodeWithTag("listen-play").performScrollTo().performClick(); settle()
        fake.positionSec = clipTimings("kokoro:3")[1].start + 0.5; settle()
        c.chooseVoice(VoiceId.Mira); settle()
        assertEquals(2, fake.loads)
        assertEquals(clipTimings("kokoro:7")[1].start, fake.positionSec, 1e-9)
    }

    @Test
    fun changingTheSpeedKeepsThePlaceAndCarriesOnAtTheNewRate() {
        show(atVoice(Variant.Fr)); settle()
        compose.onNodeWithTag("listen-play").performScrollTo().performClick(); settle()
        fake.positionSec = clipTimings("kokoro:3")[1].start + 0.5; settle()
        compose.onNodeWithTag("voice-speed").performScrollTo().performClick(); settle()
        compose.onNodeWithContentDescription("Faster").performClick(); settle()
        assertEquals(1.25f, fake.appliedRate, 0f)
        assertEquals(clipTimings("kokoro:3")[1].start + 0.5, fake.positionSec, 1e-9)
        assertTrue(fake.isPlaying)
    }

    @Test
    fun leavingVoiceAndSpeedStopsTheReadAlong() {
        val c = atVoice(Variant.Fr)
        show(c); settle()
        compose.onNodeWithTag("listen-play").performScrollTo().performClick(); settle()
        compose.onNodeWithTag("onboarding-main").performClick(); settle()
        assertEquals(StepId.Look, c.state.value.stepId)
        assertTrue(!fake.isPlaying)
    }
}
