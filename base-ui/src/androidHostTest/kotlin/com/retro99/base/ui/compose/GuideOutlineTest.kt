package com.retro99.base.ui.compose

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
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

/** A coach mark and its caret carry the ring's outline colour in every mode (owner: the Day caret was nearly invisible). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xxhdpi")
class GuideOutlineTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun check(mode: EmberMode, eink: Boolean) {
        var expected = Color.Unspecified
        compose.setContent {
            ParrotTheme(mode) {
                expected = markOutlineColor(Ember.style.isEink, Ember.colors.accent, Ember.colors.ink)
                Column(Modifier.padding(24.dp)) {
                    CoachMark(
                        text = "Tap the cover.", paneTitle = "Tip", gotItLabel = "Got it", turnOffLabel = "Turn off tips", dismissLabel = "Dismiss tip",
                        onGotIt = {}, onTurnOff = {}, onClose = {}, onEsc = {}, modifier = Modifier.testTag("card"),
                    )
                    TipCaret(up = true, Modifier.testTag("caret"))
                }
            }
        }
        compose.waitForIdle()
        assertEquals(if (eink) 3.dp else 2.dp, markOutlineWidth(eink))
        val want = expected.toArgb()
        val card = compose.onNodeWithTag("card").captureToImage().toPixelMap()
        val edge = card.width / 2
        val top = (0 until 4).map { y -> card[edge, y] }
        assertTrue("card top edge has no $mode outline colour", top.any { it.toArgb() == want })
        val caret = compose.onNodeWithTag("caret").captureToImage().toPixelMap()
        val hits = (0 until caret.height).sumOf { y -> (0 until caret.width).count { x -> caret[x, y].toArgb() == want } }
        assertTrue("caret has only $hits outline pixels in $mode", hits >= 20)
    }

    @Test fun dayCardAndCaretCarryTheOutlineColour() = check(EmberMode.Day, eink = false)
    @Test fun nightCardAndCaretCarryTheOutlineColour() = check(EmberMode.Night, eink = false)
    @Test fun einkCardAndCaretCarryTheOutlineColour() = check(EmberMode.Eink, eink = true)
}
