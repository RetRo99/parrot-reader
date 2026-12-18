package com.retro99.onboarding.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.onboarding.domain.StepId
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * QA-BUG-2870: the voice step on a 360x640 phone at font scale 1.3. The window is 600 dp high: a real 640 dp phone loses about 24 dp to the status
 * bar and 16 dp to the gesture bar, and Robolectric has no insets (the emulator screenshot voice-step-r2/fix1/large-playing.png is the evidence). Every voice card is whole above the main button and the passage keeps
 * room for at least four whole lines (25 sp each) above the play row.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h600dp-port-xxhdpi", fontScale = 1.3f)
class VoiceLargeTextComposeTest : ListenComposeBase() {
    @Test
    fun everyVoiceCardIsWholeAboveTheMainButtonAndThePassageShowsFourWholeLines() {
        var density by mutableStateOf<Density?>(null)
        val c = controllerAtListen()
        compose.setContent {
            ParrotTheme(EmberMode.Day) {
                density = LocalDensity.current
                OnboardingContent(c, onMode = c::setMode, onOpenLibrary = {}, bookStep = { _, _ -> }, listenPlayer = { fake })
            }
        }
        settle()
        val mainTop = compose.onNodeWithTag("onboarding-main").fetchSemanticsNode().boundsInRoot.top
        listOf("voice-recommended", "voice-shortlist-0", "voice-shortlist-1").forEach { tag ->
            val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
            val b = node.boundsInRoot // clipped by the scrolling page: a card cut at the bottom is shorter than its own size
            assertTrue("$tag shows ${b.height} of ${node.size.height} px", b.height >= node.size.height - 1f)
            assertTrue("$tag bottom ${b.bottom} is under the main button at $mainTop", b.bottom <= mainTop)
        }
        val passage = compose.onNodeWithTag("listen-passage").fetchSemanticsNode().boundsInRoot // the visible part
        val fourLines = with(density!!) { 4 * 25.sp.toPx() }
        assertTrue("the passage is ${passage.height}px high, four lines need $fourLines", passage.height >= fourLines)
    }
}
