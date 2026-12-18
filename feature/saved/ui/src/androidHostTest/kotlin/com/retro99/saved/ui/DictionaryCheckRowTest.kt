package com.retro99.saved.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.dictionary.DictionaryPackState
import com.retro99.dictionary.checkFailed
import com.retro99.dictionary.checked
import com.retro99.dictionary.checking
import com.retro99.saved.ui.dictionary.DictionaryCheckPill
import com.retro99.saved.ui.dictionary.DictionaryPill
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Tapping "Check for updates" visibly answers: busy pill, then the pill itself reads "Up to date", disabled. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DictionaryCheckRowTest {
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
    fun theTapShowsCheckingThenUpToDate() {
        var state by mutableStateOf(DictionaryPackState(installed = true, bundled = true))
        rule.setContent { ParrotTheme(EmberMode.Day) { Column { DictionaryCheckPill(state) { state = state.checking() } } } }
        rule.onNodeWithText("Check for updates").performClick()
        rule.onNodeWithText("Checking…").assertExists()
        rule.runOnIdle { state = state.checked(updateAvailable = false, updateSizeBytes = 1) }
        rule.onAllNodesWithText("Up to date").assertCountEquals(1)
        rule.onNodeWithText("Up to date").assertIsNotEnabled()
        rule.onNodeWithText("Check for updates").assertDoesNotExist()
    }

    @Test
    fun aFailedCheckGivesTheEnabledPillBack() {
        var state by mutableStateOf(DictionaryPackState(installed = true, bundled = true).checking())
        rule.setContent { ParrotTheme(EmberMode.Day) { DictionaryCheckPill(state) {} } }
        rule.runOnIdle { state = state.checkFailed("offline") }
        rule.onNodeWithText("Check for updates").assertIsEnabled()
    }

    @Test
    fun theBusyPillCannotBeTappedAgain() {
        rule.setContent { ParrotTheme(EmberMode.Day) { DictionaryCheckPill(DictionaryPackState(installed = true, checking = true)) {} } }
        rule.onNodeWithText("Checking…").assertIsNotEnabled()
    }

    /** Both callers of the word card's Remove (reader and Notes) show an Undo bar, so it removes at once with no dialog. */
    @Test
    fun removeOnTheWordCardActsAtOnceBecauseUndoExists() {
        var removed = 0
        rule.setContent { ParrotTheme(EmberMode.Day) { DictionaryPill("Remove", { removed++ }, destructive = true) } }
        rule.onNodeWithText("Remove").performClick()
        org.junit.Assert.assertEquals(1, removed)
    }
}
