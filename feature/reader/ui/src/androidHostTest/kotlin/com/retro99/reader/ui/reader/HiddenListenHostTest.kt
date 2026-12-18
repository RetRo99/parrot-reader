package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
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

/**
 * Round 4, item 6 (QA-BUG-0860): the host frame the real ReaderScreen is built from (its Back handler, the semantics of
 * its page, the focus of its key box), composed in hidden-Listen mode and as the user sees it. ReaderScreen itself needs a
 * ReaderViewModel (some sixty injected parts, no fake), so the frame it wraps its content in is what runs here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HiddenListenHostTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private fun show(hidden: Boolean, events: MutableList<String>) = rule.setContent {
        ReaderHostFrame(readerHostBehaviour(hidden = hidden), onSystemBack = { events += "close" }) {
            ReaderKeyBox(readerHostBehaviour(hidden = hidden), onKeyEvent = { false }) {
                Text("Page 12 of 300")
            }
        }
    }

    @Test fun `a hidden reader registers no Back handler so Back is the app's`() {
        show(hidden = true, events = mutableListOf())
        rule.waitForIdle()
        rule.runOnUiThread { assertFalse(rule.activity.onBackPressedDispatcher.hasEnabledCallbacks()) }
    }

    @Test fun `a hidden reader exposes no page text to TalkBack`() {
        show(hidden = true, events = mutableListOf())
        rule.onNodeWithText("Page 12 of 300").assertDoesNotExist()
    }

    @Test fun `a hidden reader asks for no focus`() {
        show(hidden = true, events = mutableListOf())
        rule.waitForIdle()
        rule.onAllNodes(isFocused()).assertCountEquals(0)
    }

    @Test fun `a reader the user sees keeps its Back handler its text and its focus`() {
        val events = mutableListOf<String>()
        show(hidden = false, events = events)
        rule.waitForIdle()
        rule.onNodeWithText("Page 12 of 300").assertExists()
        rule.onAllNodes(isFocused()).assertCountEquals(1)
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertEquals(listOf("close"), events)
        assertTrue(events.isNotEmpty())
    }
}
