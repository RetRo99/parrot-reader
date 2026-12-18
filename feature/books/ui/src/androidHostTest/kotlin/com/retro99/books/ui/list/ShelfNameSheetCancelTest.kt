package com.retro99.books.ui.list

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** QA-BUG-2290 (Rename shelf): the shelf name sheet has a Cancel that closes it without saving. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-port-mdpi")
class ShelfNameSheetCancelTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun newShelfSheetHasACancelThatDismissesWithoutCreating() {
        var created = 0
        var dismissed = 0
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                NewShelfSheet(shelves = emptyList(), parrotActive = false, onCreate = { created++ }, onDismiss = { dismissed++ })
            }
        }
        rule.onNodeWithText("Cancel").assertIsDisplayed().performClick()
        assertEquals(1, dismissed)
        assertEquals(0, created)
    }
}
