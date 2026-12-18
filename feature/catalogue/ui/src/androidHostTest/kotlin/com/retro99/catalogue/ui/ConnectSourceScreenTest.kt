package com.retro99.catalogue.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.catalogue.ui.sources.ConnectSourceKind
import com.retro99.catalogue.ui.sources.ConnectSourceScreen
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.retro99.base.ui.compose.GuideEvents
import com.retro99.base.ui.compose.LocalGuideEvents
import com.retro99.catalogue.ui.sources.connectedCountRose
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** D3: Connect a source says what each source needs before anyone types, and each row opens its own form. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ConnectSourceScreenTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val chosen = mutableListOf<ConnectSourceKind>()

    private fun show(webdav: Boolean = true, dropbox: Boolean = true, connected: Int? = null) = rule.setContent {
        ParrotTheme(EmberMode.Day) { ConnectSourceScreen(onBack = {}, onChoose = { chosen += it }, webdav = webdav, dropbox = dropbox, connectedCount = connected) }
    }

    // First-time guide, part 2: the empty state the Connect tip belongs to.
    @Test
    fun nothingConnectedShowsTheEmptyStateAboveTheChoices() {
        show(connected = 0)
        rule.onNodeWithText("No libraries connected").assertExists()
        rule.onNodeWithText("Bring in books you already keep somewhere else. Parrot reads and plays them like any other book.").assertExists()
        rule.onNodeWithText("Audiobookshelf").assertExists()
    }

    @Test
    fun theEmptyStateIsNotShownWhileTheCountIsUnknownOrAboveZero() {
        show(connected = null)
        rule.onAllNodesWithText("No libraries connected").assertCountEquals(0)
    }

    @Test
    fun aConnectedLibraryHidesTheEmptyState() {
        show(connected = 2)
        rule.onAllNodesWithText("No libraries connected").assertCountEquals(0)
    }

    @Test
    fun theEmptyStateFitsEveryModeAtEverySize() {
        com.retro99.base.ui.testing.assertFitsScreenInEveryMode {
            ConnectSourceScreen(onBack = {}, onChoose = {}, webdav = true, dropbox = true, connectedCount = 0)
        }
        com.retro99.base.ui.testing.assertFitsScreenInEveryMode(fontScale = 2f) {
            ConnectSourceScreen(onBack = {}, onChoose = {}, webdav = true, dropbox = true, connectedCount = 0)
        }
    }

    @Test
    fun eachRowSaysWhatItNeeds() {
        show()
        rule.onNodeWithText("Connect a source").assertExists()
        rule.onNodeWithText("Book catalogue (OPDS)").assertDoesNotExist()
        rule.onAllNodesWithText("Needs your server address and an account.").assertCountEquals(2)
        rule.onNodeWithText("Most ask for an account.").assertExists()
        rule.onNodeWithText("Signs in with Dropbox.").assertExists()
    }

    @Test
    fun rowsOpenTheirOwnForm() {
        show()
        rule.onNodeWithText("Book catalogue (OPDS)").assertDoesNotExist()
        rule.onNodeWithText("Audiobookshelf").performClick()
        rule.onNodeWithText("Storyteller").performClick()
        rule.onNodeWithText("WebDAV").performScrollTo().performClick()
        rule.onNodeWithText("Dropbox").performScrollTo().performClick()
        assertEquals(ConnectSourceKind.entries - ConnectSourceKind.Opds, chosen)
    }

    @Test
    fun webdavAndDropboxAreLeftOutWhereTheyAreNotOffered() {
        show(webdav = false, dropbox = false)
        rule.onAllNodesWithText("WebDAV").assertCountEquals(0)
        rule.onAllNodesWithText("Dropbox").assertCountEquals(0)
    }

    // Review fix: the done line says "Connected" only after a connect, not on entry with a source already there.
    private class Recorder : GuideEvents {
        val events = mutableListOf<String>()
        override fun event(name: String) { events += name }
        override fun voiceReady(ready: Boolean) = Unit
        override fun willTeach(id: String) = false
        @Composable override fun HintSlot(id: String) = Unit
    }

    private fun showWith(recorder: Recorder, count: () -> Int?) = rule.setContent {
        ParrotTheme(EmberMode.Day) {
            CompositionLocalProvider(LocalGuideEvents provides recorder) {
                ConnectSourceScreen(onBack = {}, onChoose = {}, webdav = true, dropbox = true, connectedCount = count())
            }
        }
    }

    @Test
    fun opening_with_a_source_already_connected_sends_nothing() {
        val r = Recorder()
        showWith(r) { 2 }
        rule.waitForIdle()
        assertEquals(emptyList<String>(), r.events)
    }

    @Test
    fun the_list_loading_to_a_source_that_was_already_there_sends_nothing() {
        val r = Recorder()
        var count by mutableStateOf<Int?>(null)
        showWith(r) { count }
        count = 1
        rule.waitForIdle()
        assertEquals(emptyList<String>(), r.events)
    }

    @Test
    fun a_source_added_during_the_visit_sends_connected_once() {
        val r = Recorder()
        var count by mutableStateOf<Int?>(0)
        showWith(r) { count }
        count = 1
        rule.waitForIdle()
        assertEquals(listOf("connected"), r.events)
    }

    @Test
    fun the_rise_rule() {
        kotlin.test.assertFalse(connectedCountRose(null, 1))
        kotlin.test.assertFalse(connectedCountRose(1, 1))
        kotlin.test.assertFalse(connectedCountRose(2, 1))
        kotlin.test.assertFalse(connectedCountRose(1, null))
        kotlin.test.assertTrue(connectedCountRose(0, 1))
        kotlin.test.assertTrue(connectedCountRose(1, 2))
    }
}
