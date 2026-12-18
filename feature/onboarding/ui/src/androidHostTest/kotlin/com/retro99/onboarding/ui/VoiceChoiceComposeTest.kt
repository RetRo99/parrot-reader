package com.retro99.onboarding.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.onboarding.domain.InMemoryOnboardingFlags
import com.retro99.onboarding.domain.LibraryCard
import com.retro99.onboarding.domain.ModeChoice
import com.retro99.onboarding.domain.ModeReason
import com.retro99.onboarding.domain.OnboardingController
import com.retro99.onboarding.domain.OnboardingDefaults
import com.retro99.onboarding.domain.OnboardingEvent
import com.retro99.onboarding.domain.OnboardingStore
import com.retro99.onboarding.domain.OnboardingTheme
import com.retro99.onboarding.domain.SetupVoiceCatalog
import com.retro99.onboarding.domain.StepId
import com.retro99.onboarding.domain.Variant
import com.retro99.onboarding.domain.VoiceId
import com.retro99.onboarding.domain.VoiceSource
import com.retro99.preferences.testing.InMemoryPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val m5 = VoiceId("supertonic:9")

/** The voice step's recommended voice, shortlist and All voices sheet, and the terms sheet for a voice that needs them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xxhdpi")
class VoiceChoiceComposeTest : ListenComposeBase() {
    private val events = mutableListOf<OnboardingEvent>()
    private var termsAccepted = false

    private fun controller(): OnboardingController = OnboardingController(
        store = OnboardingStore(InMemoryPreferences()),
        defaults = OnboardingDefaults(ModeChoice(OnboardingTheme.Night, ModeReason.System), { "install" }, { Variant.Fr }, voice = m5),
        flags = InMemoryOnboardingFlags(),
        voiceSizeMb = { 0 },
        emit = { events += it },
        termsAccepted = { engine -> !engine.needsTerms || termsAccepted },
    ).also { it.start(); it.go(StepId.Voice) }

    private var installed = false
    private var metered = false
    private var downloadNow = 0

    private fun showStep(c: OnboardingController, mode: EmberMode = EmberMode.Night) {
        val hooks = VoiceHooks.of(
            c, termsAccepted = { termsAccepted }, accept = { termsAccepted = true }, sizeMb = { engine -> if (engine.needsTerms) 145 else 162 },
            installed = { installed }, asksMobileData = { metered && !installed },
        )
        compose.setContent {
            ParrotTheme(mode) {
                OnboardingContent(c, onMode = c::setMode, onOpenLibrary = {}, bookStep = { _, _ -> }, listenPlayer = { fake }, voiceHooks = hooks, onDownloadNow = { downloadNow++ })
            }
        }
    }

    private fun downloadsStarted() = events.filterIsInstance<OnboardingEvent.VoiceDownloadStarted>()

    @Test
    fun `every card says accent and gender and the size it would download and nothing is marked Recommended`() {
        showStep(controller())
        compose.onNodeWithTag("voice-recommended").assertIsDisplayed()
        compose.onNodeWithTag("voice-recommended").assertTextContainsAll("Elliot", "US", "Male", "145 MB")
        compose.onNodeWithTag("voice-shortlist-0").assertTextContainsAll("Heart", "US", "Female", "162 MB")
        compose.onNodeWithTag("voice-shortlist-1").assertTextContainsAll("Michael", "US", "Male", "162 MB")
        compose.onNodeWithText("Recommended").assertDoesNotExistSafe()
    }

    @Test
    fun `a voice that is on the phone says so instead of its size`() {
        installed = true
        showStep(controller())
        compose.onNodeWithTag("voice-recommended").assertTextContainsAll("Elliot", "US", "Male", "On this phone")
        compose.onNode(hasText("MB", substring = true) and hasAnyAncestor(hasTestTag("voice-recommended")), useUnmergedTree = true).assertDoesNotExistSafe()
        compose.onNodeWithTag("voice-note").assertTextEquals("On this phone")
    }

    @Test
    fun `the line under the main button says what Use downloads`() {
        showStep(controller())
        compose.onNodeWithTag("voice-note").assertTextEquals("Downloads 145 MB on Wi-Fi, keeps working offline.")
        compose.onNodeWithTag("voice-shortlist-0").performScrollTo().performClick()
        compose.onNodeWithTag("voice-note").assertTextEquals("Downloads 162 MB on Wi-Fi, keeps working offline.")
    }

    @Test
    fun `no engine name shows on the voice step or in All voices`() {
        showStep(controller())
        listOf("Kokoro", "Supertonic").forEach { compose.onNodeWithText(it, substring = true, ignoreCase = true).assertDoesNotExistSafe() }
        compose.onNodeWithTag("voice-all").performScrollTo().performClick()
        listOf("Kokoro", "Supertonic").forEach { compose.onNodeWithText(it, substring = true, ignoreCase = true).assertDoesNotExistSafe() }
    }

    @Test
    fun `All voices lists every voice of both engines with name detail and size`() {
        showStep(controller())
        compose.onNodeWithTag("voice-all").performScrollTo().performClick()
        assertEquals(SetupVoiceCatalog.all.size, compose.onAllNodesWithTag("all-voice-row", useUnmergedTree = false).fetchSemanticsNodes().size)
        compose.onNodeWithTag("all-voice-supertonic:3", useUnmergedTree = false).assertTextContainsAll("Ruby", "Female", "145 MB")
        compose.onNodeWithTag("all-voice-kokoro:11", useUnmergedTree = false).assertTextContainsAll("Adam", "US", "Male", "162 MB")
        compose.onNodeWithText("Tap a voice to hear the same passage.").assertExists()
    }

    @Test
    fun `picking from All voices makes it the setup voice and reports where it came from`() {
        val c = controller()
        showStep(c)
        compose.onNodeWithTag("voice-all").performScrollTo().performClick()
        compose.onNodeWithTag("all-voice-kokoro:11").performScrollTo().performClick()
        assertEquals(VoiceId("kokoro:11"), c.state.value.voice)
        assertTrue(OnboardingEvent.VoiceChosen(VoiceId("kokoro:11"), VoiceSource.All) in events)
        assertTrue(downloadsStarted().isEmpty())
        compose.onNodeWithTag("all-voices-rows").assertDoesNotExistSafe()
    }

    @Test
    fun `every pick has the read-along with the same passage`() {
        val c = controller()
        showStep(c)
        compose.onNodeWithTag("listen-play").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("voice-shortlist-1").performScrollTo().performClick()
        compose.onNode(hasTestTag("listen-play") and hasContentDescription("Michael", substring = true)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("You will rejoice", substring = true).assertExists()
        compose.onNodeWithTag("voice-all").performScrollTo().performClick()
        compose.onNodeWithTag("all-voice-kokoro:11").performScrollTo().performClick()
        compose.onNode(hasTestTag("listen-play") and hasContentDescription("Adam", substring = true)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("You will rejoice", substring = true).assertExists()
        compose.onNodeWithText("I arrived here yesterday", substring = true).assertExists()
    }

    @Test
    fun `tapping any card chooses the voice and starts no download and shows no terms`() {
        val c = controller()
        showStep(c)
        compose.onNodeWithTag("voice-shortlist-1").performScrollTo().performClick()
        assertEquals(VoiceId.Theo, c.state.value.voice)
        assertTrue(OnboardingEvent.VoiceChosen(VoiceId.Theo, VoiceSource.Shortlist) in events)
        compose.onNodeWithTag("voice-recommended").performScrollTo().performClick()
        assertEquals(m5, c.state.value.voice)
        compose.onNodeWithTag("voice-terms").assertDoesNotExistSafe()
        assertTrue(downloadsStarted().isEmpty())
    }

    @Test
    fun `Use on a voice that needs the terms shows them and declining keeps the step with nothing downloaded`() {
        val c = controller()
        showStep(c)
        compose.onNodeWithTag("onboarding-main").performClick()
        compose.onNodeWithTag("voice-terms").assertIsDisplayed()
        assertEquals(StepId.Voice, c.state.value.stepId)
        compose.onNodeWithText("Not now").performClick()
        assertEquals(StepId.Voice, c.state.value.stepId)
        assertFalse(termsAccepted)
        assertTrue(downloadsStarted().isEmpty())
        compose.onNodeWithTag("voice-terms").assertDoesNotExistSafe()
    }

    @Test
    fun `accepting the terms starts exactly the chosen voice's download and goes on`() {
        val c = controller()
        showStep(c)
        compose.onNodeWithTag("onboarding-main").performClick()
        compose.onNodeWithText("I have read and accept the model terms").performClick()
        compose.onNodeWithText("Accept & download").performClick()
        assertTrue(termsAccepted)
        assertEquals(listOf(m5), downloadsStarted().map { it.voice })
        assertEquals(StepId.Look, c.state.value.stepId)
    }

    @Test
    fun `tapping Use twice before the commit finishes goes on once and lands on Look`() {
        val c = controller()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val hooks = VoiceHooks.of(c, sizeMb = { 162 }, asksMobileData = { gate.await(); false })
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                OnboardingContent(c, onMode = c::setMode, onOpenLibrary = {}, bookStep = { _, _ -> }, listenPlayer = { fake }, voiceHooks = hooks)
            }
        }
        compose.onNodeWithTag("voice-shortlist-0").performScrollTo().performClick()
        compose.onNodeWithTag("onboarding-main").performClick()
        compose.onNodeWithTag("onboarding-main").performClick()
        gate.complete(Unit)
        compose.waitForIdle()
        assertEquals(StepId.Look, c.state.value.stepId)
    }

    @Test
    fun `Use on a voice without terms starts its download and goes on`() {
        val c = controller()
        showStep(c)
        compose.onNodeWithTag("voice-shortlist-0").performScrollTo().performClick()
        assertTrue(downloadsStarted().isEmpty())
        compose.onNodeWithTag("onboarding-main").performClick()
        assertEquals(listOf(VoiceId.Ava), downloadsStarted().map { it.voice })
        assertEquals(StepId.Look, c.state.value.stepId)
    }

    @Test
    fun `on mobile data Use asks first and Wait for Wi-Fi goes on with no download now`() {
        metered = true
        val c = controller()
        showStep(c)
        compose.onNodeWithTag("voice-shortlist-0").performScrollTo().performClick()
        compose.onNodeWithTag("onboarding-main").performClick()
        compose.onNodeWithText("Download on mobile data?").assertIsDisplayed()
        compose.onNodeWithText("Choose whether to use mobile data for Heart or wait for Wi-Fi.").assertExists()
        assertEquals(StepId.Voice, c.state.value.stepId)
        assertTrue(downloadsStarted().isEmpty())
        compose.onNodeWithTag("voice-wait-wifi").performClick()
        assertEquals(StepId.Look, c.state.value.stepId)
        assertEquals(0, downloadNow)
        assertEquals(listOf(VoiceId.Ava), downloadsStarted().map { it.voice })
    }

    @Test
    fun `on mobile data Download now starts it and goes on`() {
        metered = true
        val c = controller()
        showStep(c)
        compose.onNodeWithTag("voice-shortlist-0").performScrollTo().performClick()
        compose.onNodeWithTag("onboarding-main").performClick()
        compose.onNodeWithText("Download now · 162 MB").performClick()
        assertEquals(1, downloadNow)
        assertEquals(StepId.Look, c.state.value.stepId)
    }

    @Test
    fun `tapping the card that is already selected plays its sample and tapping it again pauses`() {
        val c = controller()
        showStep(c)
        assertEquals(m5, c.state.value.voice)
        assertFalse(fake.isPlaying)
        compose.onNodeWithTag("voice-recommended").performScrollTo().performClick()
        settle()
        assertTrue(fake.isPlaying)
        compose.onNodeWithTag("voice-recommended").performClick()
        settle()
        assertFalse(fake.isPlaying)
    }

    @Test
    fun `playing a sample reports it once for that voice`() {
        val c = controller()
        showStep(c)
        compose.onNodeWithTag("listen-play").performScrollTo().performClick()
        settle()
        assertTrue(fake.isPlaying)
        assertEquals(listOf(OnboardingEvent.VoiceSamplePlayed(m5)), events.filterIsInstance<OnboardingEvent.VoiceSamplePlayed>())
        compose.onNodeWithTag("listen-play").performClick()
        settle()
        assertFalse(fake.isPlaying)
        compose.onNodeWithTag("listen-play").performClick()
        settle()
        assertEquals(1, events.filterIsInstance<OnboardingEvent.VoiceSamplePlayed>().size)
    }

    @Test
    fun `Home's card names a voice the way the voice step does`() {
        var voice by androidx.compose.runtime.mutableStateOf(m5)
        compose.setContent {
            ParrotTheme(EmberMode.Night) { LibraryVoiceCardContent(LibraryCard.Ready(voice), onPlay = {}) }
        }
        listOf(m5, VoiceId.Ava, VoiceId("kokoro:11")).forEach {
            voice = it
            compose.waitForIdle()
            compose.onNodeWithText("Play with ${SetupVoiceCatalog.find(it.readerId)!!.name}").assertExists()
        }
    }
}

private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertDoesNotExistSafe() = assertDoesNotExist()

private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertTextContainsAll(vararg parts: String) {
    parts.forEach { part -> this.assert(hasText(part, substring = true)) }
}
