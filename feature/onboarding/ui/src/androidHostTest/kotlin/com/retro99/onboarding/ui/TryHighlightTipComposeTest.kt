package com.retro99.onboarding.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.onboarding.domain.StepId
import com.retro99.onboarding.domain.Variant
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Highlights tip's preview is a try-it: press and hold a sentence to highlight it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-port-xxhdpi")
class TryHighlightTipComposeTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show(mode: EmberMode = EmberMode.Day) =
        compose.setContent { ParrotTheme(mode) { TipContent(StepId.Notes, Variant.Fr, onBack = {}, onSignIn = {}) } }

    @Test
    fun pressAndHoldHighlightsThatSentenceAndShowsTheLine() {
        show()
        compose.onNodeWithTag("tip-notes-done").assertDoesNotExist()
        compose.onNodeWithTag("tip-sentence-0").assertIsNotSelected().performTouchInput { longClick() }
        compose.onNodeWithTag("tip-sentence-0").assertIsSelected()
        compose.onNodeWithTag("tip-sentence-1").assertIsNotSelected()
        compose.onNodeWithText("That’s it. In a book, this also lets you pick a colour or add a note.").assertExists()
    }

    @Test
    fun theScreenReaderActionDoesTheSame() {
        show()
        val actions = compose.onNodeWithTag("tip-sentence-1").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Highlight"), actions.map { it.label })
        compose.runOnUiThread { actions.single().action() }
        compose.onNodeWithTag("tip-sentence-1").assertIsSelected()
        compose.onNodeWithTag("tip-sentence-0").assertIsNotSelected()
        compose.onNodeWithText("That’s it. In a book, this also lets you pick a colour or add a note.").assertExists()
    }

    @Test
    fun everySentenceIsAtLeast44dpTall() {
        show()
        compose.onNodeWithTag("tip-sentence-0").assertHeightIsAtLeast(44.dp)
        compose.onNodeWithTag("tip-sentence-1").assertHeightIsAtLeast(44.dp)
    }

    @Test
    fun einkHighlightWorksToo() {
        show(EmberMode.Eink)
        compose.onNodeWithTag("tip-sentence-0").performTouchInput { longClick() }
        compose.onNodeWithTag("tip-sentence-0").assertIsSelected()
    }
}

