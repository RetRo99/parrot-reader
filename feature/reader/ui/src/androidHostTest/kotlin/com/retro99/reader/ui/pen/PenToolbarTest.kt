package com.retro99.reader.ui.pen

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import org.junit.Rule
import kotlin.test.assertEquals
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Every pen control is on screen, named for TalkBack and at least 48dp, at a phone and at a phone-sideways width. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w900dp-h400dp")
class PenToolbarTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private val labels = listOf(
        "Black ink", "Amber", "Rose", "Sage", "Sky", "Undo", "Redo", "Thin line", "Medium line", "Thick line",
    )

    private fun check(width: Int) {
        rule.setContent {
            ParrotTheme(EmberMode.Night) { PenToolbar(PenMode().apply { active = true }, Modifier.width(width.dp)) }
        }
        listOf("Pen", "Eraser", "Move", "Done").forEach {
            rule.onNodeWithText(it).assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        }
        labels.forEach { label ->
            rule.onNode(hasContentDescription(label)).assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        }
    }

    @Test fun everyControlIsNamedAndBigEnoughOnAPhone() = check(360)

    @Test fun everyControlIsNamedAndBigEnoughPhoneSideways() = check(900)

    @Test fun undoAndRedoAreEnabledOnlyWhenThereIsSomethingToUndoOrRedo() {
        val mode = PenMode().apply { active = true }
        var undone = 0
        var redone = 0
        mode.undo = { undone++ }
        mode.redo = { redone++ }
        rule.setContent { ParrotTheme(EmberMode.Night) { PenToolbar(mode, Modifier.width(360.dp)) } }
        rule.onNode(hasContentDescription("Undo")).assertIsNotEnabled()
        rule.onNode(hasContentDescription("Redo")).assertIsNotEnabled()

        rule.runOnIdle { mode.canUndo = true }
        rule.onNode(hasContentDescription("Undo")).assertIsEnabled()
        rule.onNode(hasContentDescription("Redo")).assertIsNotEnabled()
        rule.onNode(hasContentDescription("Undo")).performClick()
        assertEquals(1, undone)

        rule.runOnIdle {
            mode.canUndo = false
            mode.canRedo = true
        }
        rule.onNode(hasContentDescription("Undo")).assertIsNotEnabled()
        rule.onNode(hasContentDescription("Redo")).assertIsEnabled()
        rule.onNode(hasContentDescription("Redo")).performClick()
        assertEquals(1, redone)
    }
}
