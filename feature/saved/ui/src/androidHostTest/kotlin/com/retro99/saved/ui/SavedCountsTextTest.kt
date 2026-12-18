package com.retro99.saved.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.saved.domain.model.SavedCounts
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The counts line of the export sheet and the saved lists: every part in the app's language. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "de")
class SavedCountsTextTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun show(counts: SavedCounts) = rule.setContent { ParrotTheme(EmberMode.Day) { Text(savedCountsText(counts)) } }

    @Test
    fun wordsAreCountedInGerman() {
        show(SavedCounts(bookmarks = 0, highlights = 0, words = 5, notes = 0))
        rule.onNodeWithText("5 Wörter").assertExists()
    }

    @Test
    fun oneWordIsSingular() {
        show(SavedCounts(bookmarks = 0, highlights = 0, words = 1, notes = 0))
        rule.onNodeWithText("1 Wort").assertExists()
    }
}
