package com.retro99.onboarding.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.WelcomeHeroPanel
import androidx.compose.ui.unit.dp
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

/**
 * The read-along picture of the fresh-install start screen is the real thing (welcome-start-r1, QA-BUG-2880 to 2882): Frankenstein's
 * opening under "Letter 1", a play button that plays the default voice's bundled clip, a highlight only while it is read.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xxhdpi")
class StartReadAlongComposeTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val fake = FakeListenPlayer(durationSec = 20.0)
    private var signIns = 0

    private fun showStart(
        c: com.retro99.onboarding.domain.OnboardingController = testController(),
        player: com.retro99.onboarding.ui.ListenPlayer = fake,
        fontScale: Float = 1f,
    ) {
        compose.setContent {
            val d = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, fontScale),
            ) {
                ParrotTheme(EmberMode.Day) {
                    OnboardingContent(
                        c, onMode = c::setMode, onOpenLibrary = {}, bookStep = { _, _ -> },
                        askStart = true, onSignIn = { signIns++ }, listenPlayer = { player },
                    )
                }
            }
        }
        settle()
    }

    /** The real start screen: the play button's whole 48 dp target is laid out, on screen, not clipped by any ancestor, and its bottom edge plays. */
    private fun assertPlayTargetIsWholeAndTappable() {
        val node = compose.onNodeWithTag("welcome-play", useUnmergedTree = true)
        val sem = node.fetchSemanticsNode()
        val d = compose.density.density
        val laidOut = sem.size
        assertTrue("laid out ${laidOut.width / d} x ${laidOut.height / d} dp", laidOut.width >= 48 * d && laidOut.height >= 48 * d)
        // boundsInRoot is clipped by the ancestors: a part cut off by a clipping parent shrinks it.
        val visible = sem.boundsInRoot
        assertEquals("clipped to ${visible.height / d} dp of ${laidOut.height / d}", laidOut.height.toFloat(), visible.height, 0.5f)
        assertEquals("clipped width", laidOut.width.toFloat(), visible.width, 0.5f)
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue("inside the window: $visible in $root", visible.top >= root.top && visible.bottom <= root.bottom && visible.left >= root.left && visible.right <= root.right)
        node.performTouchInput { click(androidx.compose.ui.geometry.Offset(width / 2f, height - 1f)) }
        settle()
        assertTrue("a tap on the bottom edge plays", fake.isPlaying)
    }

    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi")
    @Test
    fun thePlayTargetIsWholeOnA360x640Phone() { showStart(); assertPlayTargetIsWholeAndTappable() }

    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi")
    @Test
    fun thePlayTargetIsWholeOnA360x640PhoneAtLargeText() { showStart(fontScale = 1.3f); assertPlayTargetIsWholeAndTappable() }

    @Config(qualifiers = "w390dp-h844dp-port-xxhdpi")
    @Test
    fun thePlayTargetIsWholeOnA390x844Phone() { showStart(); assertPlayTargetIsWholeAndTappable() }

    @Config(qualifiers = "w844dp-h390dp-land-xxhdpi")
    @Test
    fun thePlayTargetIsWholeInTheWideLandscapeLayout() { showStart(); assertPlayTargetIsWholeAndTappable() }

    private fun settle() { compose.waitForIdle(); compose.mainClock.advanceTimeBy(400); compose.waitForIdle() }

    @Test
    fun theStartPageIsFrankensteinsOpeningUnderLetterOne() {
        showStart()
        compose.onNodeWithText("CHAPTER THREE", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("The lamp was still burning", substring = true, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("Letter 1", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("You will rejoice to hear", substring = true, useUnmergedTree = true).assertExists()
    }

    @Test
    fun idleHasNoHighlightNoMadeUpTimeAndAPlayButton() {
        showStart()
        compose.onNodeWithTag("welcome-idle", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("welcome-reading", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("4:12", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Play sample, Heart").assertIsDisplayed()
    }

    @Test
    fun aTapPlaysTheClipWithTheHighlightAndASecondTapPauses() {
        showStart()
        compose.onNodeWithTag("welcome-play").performClick(); settle()
        assertTrue("clip plays", fake.isPlaying)
        compose.onNodeWithTag("welcome-reading", useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription("Pause, Heart").assertExists()
        compose.onNodeWithTag("welcome-play").performClick(); settle()
        assertFalse("clip paused", fake.isPlaying)
        compose.onNodeWithContentDescription("Play sample, Heart").assertExists()
    }

    @Test
    fun theButtonPlaysTheVoiceTheSetupStartsOn() {
        val c = testController().also { it.chooseVoice(com.retro99.onboarding.domain.VoiceId("supertonic:9")) }
        showStart(c)
        compose.onNodeWithContentDescription("Play sample, ${com.retro99.onboarding.domain.VoiceId("supertonic:9").displayName}").assertIsDisplayed()
    }

    @Test
    fun theHighlightEndsWithTheClip() {
        showStart()
        compose.onNodeWithTag("welcome-play").performClick(); settle()
        fake.finish(); settle()
        compose.onNodeWithTag("welcome-idle", useUnmergedTree = true).assertExists()
    }

    @Test
    fun getStartedStopsThePlayingClip() {
        showStart()
        compose.onNodeWithTag("welcome-play").performClick(); settle()
        assertTrue(fake.isPlaying)
        compose.onNodeWithTag("start-setup").performClick(); settle()
        assertFalse("silent after Get started", fake.isPlaying)
    }

    @Test
    fun signInStopsThePlayingClipAndKeepsTheScreen() {
        showStart()
        compose.onNodeWithTag("welcome-play").performClick(); settle()
        compose.onNodeWithTag("start-signin").performClick(); settle()
        assertEquals(1, signIns)
        assertFalse("silent after Sign in", fake.isPlaying)
    }

    @Test
    fun aPanelWithoutAPlayerDrawsNoPill() {
        compose.setContent { ParrotTheme(EmberMode.Day) { WelcomeHeroPanel(height = 400.dp, chapterLabel = "Letter 1") } }
        settle()
        compose.onNodeWithTag("welcome-play", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("4:12", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("welcome-reading", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun theButtonKeepsAFortyEightDpTouchAtTheSmallestDrawingScale() {
        var taps = 0
        val along = com.retro99.base.ui.compose.WelcomeReadAlong(null, false, 0f, "0:12", "Play sample, Heart") { taps++ }
        compose.setContent {
            ParrotTheme(EmberMode.Day) { WelcomeHeroPanel(height = 180.dp, chapterLabel = "Letter 1", readAlong = along) }
        }
        settle()
        val node = compose.onNodeWithTag("welcome-play", useUnmergedTree = true)
        val h = node.fetchSemanticsNode().boundsInRoot.height
        val dp = h / compose.density.density
        assertTrue("touch height $dp dp", dp >= 48f)
        // A touch 40 dp below the top lies outside the drawn pill (19 dp at scale 0.4) but inside the 48 dp target.
        node.performTouchInput { click(androidx.compose.ui.geometry.Offset(width / 2f, 40.dp.toPx())) }
        settle()
        assertEquals(1, taps)
    }

    @Test
    fun aClipThatCannotLoadDrawsNoPill() {
        fake.hasFailed = true
        showStart()
        compose.onNodeWithTag("welcome-play", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("0:20", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("welcome-idle", useUnmergedTree = true).assertExists()
    }

    @Test
    fun aPlayerThatRefusesTheClipDrawsNoPill() {
        val refusing = object : com.retro99.onboarding.ui.ListenPlayer by fake {
            override fun load(uri: String, bytes: ByteArray) = error("bad clip")
        }
        showStart(player = refusing)
        compose.onNodeWithTag("welcome-play", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("0:20", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("welcome-idle", useUnmergedTree = true).assertExists()
    }
}
