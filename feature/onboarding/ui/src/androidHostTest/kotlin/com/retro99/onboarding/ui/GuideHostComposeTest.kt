package com.retro99.onboarding.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.LocalGuideEvents
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.tipAnchor
import com.retro99.onboarding.domain.guide.GuideEngine
import com.retro99.onboarding.domain.guide.GuideStore
import com.retro99.preferences.testing.InMemoryPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

/** The host: the coach mark by its control, Back and the buttons, the "Turn off tips" notice, and the one-line slot. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xxhdpi")
class GuideHostComposeTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val analytics = RecordingAnalytics()
    private val engine = GuideEngine(GuideStore(InMemoryPreferences()), analytics, CoroutineScope(Dispatchers.Unconfined))
    private var anchorTaps = 0
    private val connect = "Already keep books on a server? Connect Storyteller, Audiobookshelf and more."

    // E-ink shows a tip with no delay, which keeps these tests off the clock.
    private fun show() = compose.setContent {
        ParrotTheme(EmberMode.Eink) {
            GuideHost(engine, Modifier.fillMaxSize()) {
                Column(Modifier.padding(16.dp)) {
                    Text("Connect a server", Modifier.tipAnchor("connect-row").clickable { anchorTaps++ })
                    LocalGuideEvents.current.HintSlot("rd-zones")
                }
            }
        }
        Unit
    }

    private fun mark() {
        show(); compose.waitForIdle()
        compose.runOnUiThread { engine.event("menu:add") }
        compose.waitForIdle()
    }

    @Test
    fun theCoachMarkAppearsByItsControlWithTheTipText() {
        mark()
        compose.onNodeWithText(connect).assertExists()
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Tip")).assertExists()
    }

    @Test
    fun theCoachMarkNeverCoversItsControl() {
        mark()
        val a = compose.onNodeWithText("Connect a server").getBoundsInRoot()
        val m = compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Tip")).getBoundsInRoot()
        val overlap = a.left < m.right && m.left < a.right && a.top < m.bottom && m.top < a.bottom
        assertFalse("mark $m covers control $a", overlap)
    }

    @Test
    fun theControlHasARingAndTheCardACaretWhileTheTipIsUp() {
        mark()
        val a = compose.onNodeWithText("Connect a server").getBoundsInRoot()
        val ring = compose.onNodeWithTag("guide-ring").getBoundsInRoot()
        assertTrue("ring $ring does not enclose control $a", ring.left < a.left && ring.top < a.top && ring.right > a.right && ring.bottom > a.bottom)
        val caret = compose.onNodeWithTag("guide-caret").getBoundsInRoot()
        assertEquals(20f, (caret.right - caret.left).value, 0.5f)
        assertEquals(10f, (caret.bottom - caret.top).value, 0.5f)
        val card = compose.onNodeWithTag("guide-card").getBoundsInRoot()
        assertFalse("card $card covers the ring $ring", card.left < ring.right && ring.left < card.right && card.top < ring.bottom && ring.top < card.bottom)
        compose.onNodeWithText("Got it").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("guide-ring").assertDoesNotExist()
    }

    @Test
    fun theControlStillWorksWhileTheTipShows() {
        mark()
        compose.onNodeWithText("Connect a server").performClick()
        assertEquals(1, anchorTaps)
    }

    @Test
    fun systemBackClosesTheTipBeforeAnythingElse() {
        mark()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertTrue(engine.current.value == null)
        compose.onNodeWithText(connect).assertDoesNotExist()
    }

    @Test
    fun gotItClosesAndTheTipIsNotShownAgain() {
        mark()
        compose.onNodeWithText("Got it").performClick()
        compose.waitForIdle()
        assertTrue(engine.current.value == null)
        compose.runOnUiThread { engine.event("menu:add") }
        compose.waitForIdle()
        compose.onNodeWithText(connect).assertDoesNotExist()
    }

    @Test
    fun turnOffTipsSwitchesThemOffAndPointsToSettings() {
        mark()
        compose.onNodeWithText("Turn off tips").performClick()
        compose.waitForIdle()
        assertFalse(engine.tipsOn.value)
        compose.onNodeWithText("Tips are off. You can turn them back on in Settings > Help.").assertExists()
    }

    @Test
    fun aCompactPlayerSettingTipDoesNotUseTheFloatingCoachMark() {
        compose.setContent {
            CompositionLocalProvider(LocalWindowWidthClass provides WindowWidthClass.Compact) {
                ParrotTheme(EmberMode.Eink) {
                    GuideHost(engine, Modifier.fillMaxSize()) {
                        Column {
                            Box(Modifier.size(1.dp).tipAnchor("player-inline"))
                            Text("Pause", Modifier.tipAnchor("play").clickable { anchorTaps++ })
                            LocalGuideEvents.current.InlinePlayerTip()
                            Text("Speed", Modifier.tipAnchor("speed"))
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.runOnUiThread { repeat(2) { engine.event("play") } }
        compose.waitForIdle()
        assertEquals("pl-speed", engine.current.value?.tip?.id)
        compose.onNodeWithTag("guide-card").assertDoesNotExist()
        val pause = compose.onNodeWithText("Pause")
        val note = compose.onNodeWithText("Change how fast Parrot reads.")
        assertTrue(pause.getBoundsInRoot().bottom <= note.getBoundsInRoot().top)
        pause.performTouchInput { click() }
        assertEquals(1, anchorTaps)
    }

    @Test
    fun aWidePlayerSettingCoachMarkKeepsItsOriginalCopy() {
        compose.setContent {
            CompositionLocalProvider(LocalWindowWidthClass provides WindowWidthClass.Medium) {
                ParrotTheme(EmberMode.Eink) {
                    GuideHost(engine, Modifier.fillMaxSize()) {
                        Text("Speed", Modifier.tipAnchor("speed"))
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.runOnUiThread { repeat(2) { engine.event("play") } }
        compose.waitForIdle()
        compose.onNodeWithTag("guide-card").assertExists()
        compose.onNodeWithText("Change the reading speed, from 0.5× to 2×.").assertExists()
    }

    @Test
    fun theOneLineHintFillsItsSlotAsAPoliteLiveRegion() {
        show(); compose.waitForIdle()
        compose.runOnUiThread { engine.event("enter:reader") }
        compose.waitForIdle()
        val line = compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        assertNotNull(line.fetchSemanticsNode())
        compose.onNodeWithText("Tap the middle for controls. Tap the edges or swipe to turn the page.").assertExists()
    }
}
