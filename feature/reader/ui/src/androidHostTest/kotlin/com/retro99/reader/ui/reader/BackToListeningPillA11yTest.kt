package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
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

/** "Back to listening": a 48 dp target with a TalkBack name, and the tap reaches the caller. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-port-xxhdpi")
class BackToListeningPillA11yTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun targetIs48dpNamedAndTapped() {
        var taps = 0
        rule.setContent { ParrotTheme(EmberMode.Day) { BackToListeningPill(onClick = { taps++ }) } }
        rule.onNodeWithText("Back to listening").assertExists()
        val control = rule.onNode(hasClickAction())
        val density = rule.activity.resources.displayMetrics.density
        assertTrue(control.fetchSemanticsNode().size.height >= 48 * density)
        assertEquals(
            "Go to the sentence being read aloud and follow it again",
            control.fetchSemanticsNode().config[SemanticsActions.OnClick].label,
        )
        control.performClick()
        assertEquals(1, taps)
    }
}
