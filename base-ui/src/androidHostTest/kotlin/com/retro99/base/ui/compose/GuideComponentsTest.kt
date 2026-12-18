package com.retro99.base.ui.compose

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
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

/** The two tip components: what a screen reader hears, how big the targets are, and the E-ink style. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GuideComponentsTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val closed = mutableListOf<String>()
    private fun show(mode: EmberMode = EmberMode.Day, content: @Composable () -> Unit) =
        compose.setContent { ParrotTheme(mode) { content() } }

    @Composable
    private fun mark() = CoachMark(
        text = "Tap the middle of the page to show the controls.",
        paneTitle = "Tip", gotItLabel = "Got it", turnOffLabel = "Turn off tips", dismissLabel = "Dismiss tip",
        onGotIt = { closed += "got_it" }, onTurnOff = { closed += "tips_off" }, onClose = { closed += "close" }, onEsc = { closed += "esc" },
    )

    @Composable
    private fun line() = HintLine(
        text = "Press and hold a sentence to highlight it.", dismissLabel = "Dismiss tip",
        onClose = { closed += "close" }, onEsc = { closed += "esc" },
    )

    @Test
    fun coachMarkIsAPaneTitledTip() {
        show { mark() }
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Tip")).assertExists()
        compose.onNodeWithText("Tap the middle of the page to show the controls.").assertExists()
    }

    @Test
    fun coachMarkButtonsCloseItTheirOwnWay() {
        show { mark() }
        compose.onNodeWithText("Got it").performClick()
        compose.onNodeWithText("Turn off tips").performClick()
        compose.onNodeWithContentDescription("Dismiss tip").performClick()
        assertEquals(listOf("got_it", "tips_off", "close"), closed)
    }

    @Test
    fun coachMarkTargetsAreAtLeast44dpAndWidthAtMost320dp() {
        show { mark() }
        listOf(compose.onNodeWithText("Got it"), compose.onNodeWithText("Turn off tips"), compose.onNodeWithContentDescription("Dismiss tip")).forEach {
            val b = it.getBoundsInRoot()
            assertTrue("h ${b.bottom - b.top}", b.bottom - b.top >= 44.dp)
            assertTrue("w ${b.right - b.left}", b.right - b.left >= 44.dp)
        }
        val root = compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Tip")).getBoundsInRoot()
        assertTrue(root.right - root.left <= 320.dp)
    }

    @Test
    fun escapeClosesTheCoachMarkWhenItHasFocus() {
        show { mark() }
        compose.waitForIdle()
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Tip"))
            .performKeyInput { pressKey(Key.Escape) }
        assertEquals(listOf("esc"), closed)
    }

    @Test
    fun hintLineIsAPoliteLiveRegionNamedByItsText() {
        show { line() }
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)).assert(hasText("Press and hold a sentence to highlight it.", substring = true))
    }

    @Test
    fun hintLineDoesNotTakeFocusAndItsCrossSaysDismissTip() {
        show { line() }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Dismiss tip").assertExists().performClick()
        assertEquals(listOf("close"), closed)
        assertFalse(compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)).fetchSemanticsNode().config.contains(SemanticsProperties.Focused) && compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)).fetchSemanticsNode().config[SemanticsProperties.Focused])
    }

    @Test
    fun hintLineCrossIsAtLeast44dp() {
        show { line() }
        val b = compose.onNodeWithContentDescription("Dismiss tip").getBoundsInRoot()
        assertTrue(b.bottom - b.top >= 44.dp && b.right - b.left >= 44.dp)
    }

    @Test
    fun einkStyleHasThickBordersAndFifteenSpHintText() {
        assertEquals(3.dp, guideBorder(eink = true, mark = true))
        assertEquals(2.dp, guideBorder(eink = true, mark = false))
        assertEquals(1.dp, guideBorder(eink = false, mark = true))
        assertEquals(15f, guideTextSize(eink = true, mark = false).value, 0f)
        assertTrue(guideTextSize(eink = false, mark = false).value >= 13f)
        assertTrue(guideTextSize(eink = false, mark = true).value >= 13f)
    }

    @Test
    fun einkRendersBothComponents() {
        show(EmberMode.Eink) { mark(); line() }
        compose.onNodeWithText("Got it").assertExists()
        compose.onNodeWithText("Press and hold a sentence to highlight it.", substring = true).assertExists()
    }

    @Test
    fun anchorsAreRegisteredWhileComposedAndRemovedAfter() {
        val anchors = TipAnchors()
        var shown = androidx.compose.runtime.mutableStateOf(true)
        compose.setContent {
            ParrotTheme(EmberMode.Day) {
                androidx.compose.runtime.CompositionLocalProvider(LocalTipAnchors provides anchors) {
                    if (shown.value) androidx.compose.material3.Text("x", Modifier.tipAnchor("toc"))
                }
            }
        }
        compose.waitForIdle()
        assertEquals(setOf("toc"), anchors.ids)
        shown.value = false
        compose.waitForIdle()
        assertEquals(emptySet<String>(), anchors.ids)
    }

    @Test
    fun aControlLeavingDoesNotDropTheOneThatReplacedIt() {
        // The Library swaps its list for its grid: the list item leaves after the grid item registered "continue".
        val anchors = TipAnchors()
        val grid = androidx.compose.runtime.mutableStateOf(false)
        compose.setContent {
            ParrotTheme(EmberMode.Day) {
                androidx.compose.runtime.CompositionLocalProvider(LocalTipAnchors provides anchors) {
                    androidx.compose.foundation.layout.Column {
                        if (grid.value) androidx.compose.material3.Text("grid", Modifier.tipAnchor("continue"))
                        else androidx.compose.material3.Text("list", Modifier.tipAnchor("continue"))
                    }
                }
            }
        }
        compose.waitForIdle()
        grid.value = true
        compose.waitForIdle()
        assertEquals(setOf("continue"), anchors.ids)
    }

    @Test
    fun theDefaultGuideDoesNothing() {
        NoGuideEvents.event("controls")
        assertFalse(NoGuideEvents.willTeach("rd-zones"))
    }

    @Test
    fun theCaretIsAtLeast20By10dp() {
        assertTrue(CaretWidth >= 20.dp)
        assertTrue(CaretHeight >= 10.dp)
    }

    @Test
    fun theButtonsKeepTheCardsInnerPaddingOnTheRightAndBottom() {
        show { mark() }
        val card = compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Tip")).getBoundsInRoot()
        val gotIt = compose.onNodeWithText("Got it").getBoundsInRoot()
        assertTrue("Got it ${gotIt.right} too near the right edge ${card.right}", gotIt.right <= card.right - CardPadEnd + 0.5.dp)
        assertTrue("Got it ${gotIt.bottom} too near the bottom edge ${card.bottom}", gotIt.bottom <= card.bottom - CardPadBottom + 0.5.dp)
    }
}
