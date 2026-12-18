package com.retro99.saved.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.replay.LocalReplayHidesWindows
import com.retro99.base.ui.testing.textShownInSessionReplay
import com.retro99.saved.domain.model.SavedBookRef
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.domain.model.SavedItemType
import com.retro99.saved.domain.model.SavedLocation
import com.retro99.saved.domain.readwise.ReadwiseLocal
import com.retro99.saved.ui.readwise.ReadwiseConnectDialog
import com.retro99.saved.ui.selection.SelectionMenuConfig
import com.retro99.saved.ui.selection.SelectionMenuEditor
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * A dialog is a window of its own and PostHog records it. Under the reader (LocalReplayHidesWindows on) the two dialogs the
 * Saved code opens from it, the Readwise connect screen and the "Discard this note?" question, show no text in a recording.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SavedWindowsReplayMaskTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    @After
    fun closeKoin() = stopKoin()

    private fun roots() = rule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes()

    private fun textInTheClear(): List<String> = roots().flatMap { it.textShownInSessionReplay() }

    private fun allText(): List<String> = roots().flatMap { root ->
        fun walk(n: androidx.compose.ui.semantics.SemanticsNode): List<String> =
            n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + n.children.flatMap(::walk)
        walk(root)
    }

    @Test
    fun theSelectionMenuEditorAndItsChooserShowNoTextInAReaderRecording() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                CompositionLocalProvider(LocalReplayHidesWindows provides true) {
                    SelectionMenuEditor(SelectionMenuConfig(), { _, edited -> edited }, {})
                }
            }
        }
        rule.onNodeWithText("Customize menu").assertExists()
        assertTrue(textInTheClear().isEmpty(), "editor text in the clear: ${textInTheClear()}")
        rule.onNodeWithText("When I select text").performScrollTo().performClick()
        rule.onNodeWithText("Save word").assertExists()
        assertTrue(textInTheClear().isEmpty(), "chooser text in the clear: ${textInTheClear()}")
    }

    @Test
    fun theReadwiseConnectDialogShowsNoTextInARecording() {
        startKoin { modules(module { single { fakeReadwiseService(ReadwiseLocal()) } }) }
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                CompositionLocalProvider(LocalReplayHidesWindows provides true) { ReadwiseConnectDialog(onDismiss = {}) }
            }
        }
        rule.waitForIdle()
        assertTrue(allText().isNotEmpty(), "the dialog shows some text, or this test proves nothing")
        val clear = textInTheClear()
        assertTrue(clear.isEmpty(), "Readwise connect dialog text in the clear: $clear")
    }

    @Test
    fun theDiscardNoteDialogShowsNoTextInARecording() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                CompositionLocalProvider(LocalReplayHidesWindows provides true) {
                    SavedNoteEditorSheet(item = bookmark, onSave = {}, onDismiss = {})
                }
            }
        }
        rule.waitForIdle()
        // Unsaved text, then the sheet's close handle: the editor asks before it throws the note away.
        rule.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("my private thought")
        rule.onAllNodesWithContentDescription("Close").onFirst().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Discard this note?").assertExists()
        rule.onNodeWithText("Save note").assertDoesNotExist()
        val clear = textInTheClear()
        assertTrue(clear.isEmpty(), "discard dialog text in the clear: $clear")
        rule.onNodeWithText("Keep editing").performClick()
        rule.onNodeWithText("Discard this note?").assertDoesNotExist()
        rule.onNodeWithText("my private thought").assertExists()
        rule.onNodeWithText("Save note").assertExists()
    }

    private val bookmark = SavedItem(
        id = "b1",
        book = SavedBookRef(key = "library:1", uuid = "u1", title = "Book", author = null),
        type = SavedItemType.Bookmark,
        location = SavedLocation(href = "c1.xhtml", mediaType = null, progression = 0.5, totalProgression = 0.25, position = null, chapterTitle = "Chapter One"),
        anchor = null,
        color = null,
        note = null,
        audio = null,
        snippetPending = false,
        createdAt = Instant.fromEpochMilliseconds(0),
        updatedAt = Instant.fromEpochMilliseconds(0),
        remoteRevision = null,
    )
}
