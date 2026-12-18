package com.retro99.onboarding.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.onboarding.domain.LibraryCard
import com.retro99.onboarding.domain.OnboardingController
import com.retro99.onboarding.domain.StepId
import com.retro99.onboarding.domain.VoiceId
import com.retro99.onboarding.domain.VoiceStatus
import org.junit.Assert.assertEquals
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

/** The voice step and Home's card in each download state (spec 8). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-port-xxhdpi")
class VoiceComposeTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var status by mutableStateOf<VoiceStatus?>(VoiceStatus.Idle(162))
    private var downloadNowTaps = 0

    private val readAlongPlayer = FakeListenPlayer()

    private fun showStep(step: StepId): OnboardingController {
        val controller = testController().also { it.go(step) }
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                OnboardingContent(
                    controller, onMode = controller::setMode, onOpenLibrary = {}, voiceStatus = status,
                    onDownloadNow = { downloadNowTaps++ }, bookStep = { _, _ -> }, listenPlayer = { readAlongPlayer },
                )
            }
        }
        return controller
    }

    private fun showVoiceStep() = showStep(StepId.Voice)

    @Test
    fun theVoiceStepShowsNoDownloadStatusBecauseNothingDownloadsYet() {
        showVoiceStep()
        compose.onNodeWithTag("voice-status").assertDoesNotExist()
    }

    @Test
    fun theSummaryStatusFollowsTheDownload() {
        showStep(StepId.Done)
        compose.onNodeWithTag("voice-status").performScrollTo().assertTextEquals("Downloads on Wi-Fi")
        status = VoiceStatus.Downloading(VoiceId.Theo, 42, 100)
        compose.onNodeWithTag("voice-status").assertTextEquals("Downloading 42% · Read now")
        status = VoiceStatus.Done(VoiceId.Theo)
        compose.onNodeWithTag("voice-status").assertTextEquals("On this phone")
        status = VoiceStatus.Failed(VoiceId.Theo)
        compose.onNodeWithTag("voice-status").assertTextEquals("Download paused · Read now")
    }

    @Test
    fun theSpeedStepperMovesAQuarterStepAndStopsAtTheEnds() {
        val c = showVoiceStep()
        compose.onNodeWithTag("voice-speed").performScrollTo().performClick()
        compose.onNodeWithTag("speed-row").assertExists()
        compose.onNodeWithContentDescription("Faster").performClick()
        assertEquals(1.25f, c.state.value.speed)
        c.setSpeed(3.0f)
        compose.onNodeWithContentDescription("Faster").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Slower").assertIsEnabled()
        compose.onNodeWithTag("speed-done").performClick()
        compose.onNodeWithTag("speed-row").assertDoesNotExist()
    }

    @Test
    fun theReadyCardNamesTheVoiceAndSpeedLikeTheVoiceStep() {
        val c = testController().also { it.go(StepId.Done) }
        compose.setContent {
            ParrotTheme(EmberMode.Night) { OnboardingContent(c, onMode = c::setMode, onOpenLibrary = {}, bookStep = { _, _ -> }) }
        }
        compose.onNodeWithText("Read aloud by Heart at 1x").assertExists()
    }

    @Test
    fun theCardBeforeTheVoiceIsReady() {
        var card by mutableStateOf<LibraryCard>(LibraryCard.Preparing(VoiceId.Theo, VoiceStatus.Downloading(VoiceId.Theo, 3, 162)))
        var plays = 0
        compose.setContent {
            ParrotTheme(EmberMode.Night) { LibraryVoiceCardContent(card, onPlay = { plays++ }) }
        }
        compose.onNodeWithText("Downloading Michael · 3 of 162 MB").assertExists()
        compose.onNodeWithText("Available when the download finishes.").assertExists()
        compose.onNodeWithText("Play with Michael").assertIsNotEnabled()
        card = LibraryCard.Ready(VoiceId.Theo)
        compose.onNodeWithText("Play with Michael").assertIsEnabled()
        compose.onNodeWithText("Available when the download finishes.").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, plays) }
        compose.onNodeWithText("Play with Michael").performClick()
        compose.runOnIdle { assertEquals(1, plays) }
    }

    @Test
    fun aFinishedSetupWithNoVoiceOffersToDownloadItAndStartsNothingItself() {
        var taps = 0
        var plays = 0
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                LibraryVoiceCardContent(LibraryCard.NotStarted(VoiceId.Ava, 162), onPlay = { plays++ }, onDownloadVoice = { taps++ })
            }
        }
        compose.onNodeWithText("Play with Heart").assertIsNotEnabled()
        compose.onNodeWithText("Download the voice · 162 MB").performClick()
        compose.runOnIdle {
            assertEquals(1, taps)
            assertEquals(0, plays)
        }
    }

    @Test
    fun theGuideHearsTheVoiceIsNotReadyOnceTheReadyCardLeaves() {
        val guide = object : com.retro99.base.ui.compose.GuideEvents {
            override fun event(name: String) {}
            override fun voiceReady(ready: Boolean) { readyLog += ready }
            override fun willTeach(id: String) = false
            @androidx.compose.runtime.Composable override fun HintSlot(id: String) {}
        }
        var show by mutableStateOf(true)
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(com.retro99.base.ui.compose.LocalGuideEvents provides guide) {
                ParrotTheme(EmberMode.Night) { if (show) LibraryVoiceCardContent(LibraryCard.Ready(VoiceId.Theo), onPlay = {}) }
            }
        }
        compose.waitForIdle()
        show = false
        compose.waitForIdle()
        assertEquals(false, readyLog.last())
    }

    private val readyLog = mutableListOf<Boolean>()
}
