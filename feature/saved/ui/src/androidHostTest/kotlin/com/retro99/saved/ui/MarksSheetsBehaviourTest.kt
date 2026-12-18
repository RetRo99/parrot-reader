package com.retro99.saved.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.sharing.FileSharer
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.saved.domain.model.HighlightColor
import com.retro99.saved.domain.model.SavedBookRef
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.domain.model.SavedItemType
import com.retro99.saved.domain.model.SavedLocation
import com.retro99.saved.domain.model.TextAnchor
import org.junit.After
import org.junit.Before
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
import kotlin.test.assertEquals
import kotlin.time.Instant

/** What the highlight sheet and the quote card do with their folded controls (QA-BUG-2322 2352 2424). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MarksSheetsBehaviourTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun openKoin() {
        startKoin { modules(module {
            single<Analytics> { RecordingAnalytics() }
            single<Preferences> { InMemoryPreferences() }
            single<FileSharer> { object : FileSharer {
                override fun shareFile(filePath: String, mimeType: String, title: String?) = Unit
                override fun shareText(text: String, title: String?) = Unit
                override fun shareTextAsFile(fileName: String, text: String, mimeType: String, title: String?) = Unit
                override suspend fun saveImage(fileName: String, png: ByteArray) = Unit
                override fun shareImage(fileName: String, png: ByteArray, text: String, title: String?) = Unit
            } }
        }) }
    }

    @After fun closeKoin() = stopKoin()

    private val highlight = SavedItem(
        id = "h1",
        book = SavedBookRef(key = "library:1", uuid = "u1", title = "Book", author = null),
        type = SavedItemType.Highlight,
        location = SavedLocation(href = "c1.xhtml", mediaType = null, progression = 0.5, totalProgression = 0.25, position = null, chapterTitle = "Chapter One"),
        anchor = TextAnchor(before = null, quote = "Down, down, down.", after = null),
        color = HighlightColor.Default,
        note = null,
        audio = null,
        snippetPending = false,
        createdAt = Instant.fromEpochMilliseconds(0),
        updatedAt = Instant.fromEpochMilliseconds(0),
        remoteRevision = null,
    )

    private var removed = 0
    private var sharedText = 0
    private var sharedImage = 0

    private fun showDetail(item: SavedItem = highlight, withImage: Boolean = true, tags: SavedTagEditing? = null) {
        rule.setContent {
            ParrotTheme(EmberMode.Night) {
                SavedItemDetailSheet(
                    item, onDismiss = {}, onColor = {}, onEditNote = {}, onCopy = {},
                    onShare = { sharedText++ }, onRemove = { removed++ },
                    onShareImage = if (withImage) ({ sharedImage++ }) else null,
                    tags = tags,
                )
            }
        }
        rule.waitForIdle()
    }

    @Test fun `Remove asks first and Keep it leaves the highlight alone`() {
        showDetail()
        rule.onNodeWithText("Remove…").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Remove this highlight?").assertExists()
        assertEquals(0, removed)
        rule.onNodeWithText("Keep it").performClick()
        rule.waitForIdle()
        assertEquals(0, removed)
        rule.onAllNodesWithText("Remove this highlight?").assertCountEquals(0)
    }

    @Test fun `Remove in the question removes it once`() {
        showDetail()
        rule.onNodeWithText("Remove…").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Remove").performClick()
        rule.waitForIdle()
        assertEquals(1, removed)
    }

    @Test fun `Share opens a menu with text and image when the highlight can be an image`() {
        showDetail()
        rule.onNodeWithText("Share").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Share as text").assertExists()
        rule.onNodeWithText("Share as image").performClick()
        rule.waitForIdle()
        assertEquals(1, sharedImage)
        assertEquals(0, sharedText)
    }

    @Test fun `Share as text from the menu shares the text`() {
        showDetail()
        rule.onNodeWithText("Share").performClick()
        rule.onNodeWithText("Share as text").performClick()
        rule.waitForIdle()
        assertEquals(1, sharedText)
        assertEquals(0, sharedImage)
    }

    @Test fun `Share with no image option shares at once without a menu`() {
        showDetail(withImage = false)
        rule.onNodeWithText("Share").performClick()
        rule.waitForIdle()
        assertEquals(1, sharedText)
        rule.onAllNodesWithText("Share as text").assertCountEquals(0)
    }

    @Test fun `tags stay behind Add tag until it is tapped`() {
        showDetail(tags = SavedTagEditing(suggestions = emptyList(), synced = true, onAdd = {}, onRemove = {}))
        rule.onNodeWithText("Add tag").assertExists()
        // The "New tag" field's label is not a text node, so look for the editable field itself.
        rule.onAllNodes(androidx.compose.ui.test.hasSetTextAction()).assertCountEquals(0)
        rule.onNodeWithText("Add tag").performClick()
        rule.waitForIdle()
        rule.onNode(androidx.compose.ui.test.hasSetTextAction()).assertExists()
        rule.onAllNodesWithText("Add tag").assertCountEquals(0)
    }

    @Test fun `a highlight that already has tags shows them with no Add tag link`() {
        showDetail(item = highlight.copy(tags = listOf("joy")), tags = SavedTagEditing(emptyList(), true, {}, {}))
        rule.onNodeWithText("joy").assertExists()
        rule.onAllNodesWithText("Add tag").assertCountEquals(0)
    }

    private fun showQuoteCard() {
        rule.setContent { ParrotTheme(EmberMode.Night) { QuoteCardSheet("Down, down, down.", "Book", null, null, null, {}) } }
        rule.waitForIdle()
    }

    private fun state(value: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, value)

    @Test fun `the quote card opens with Customise folded and its controls hidden`() {
        showQuoteCard()
        rule.onNode(state("collapsed")).assertExists()
        rule.onNodeWithText("Customise").assertExists()
        rule.onAllNodesWithText("Edit text").assertCountEquals(0)
        rule.onAllNodesWithText("Story").assertCountEquals(0)
    }

    @Test fun `Customise opens the controls and a second tap folds them away`() {
        showQuoteCard()
        rule.onNodeWithText("Customise").performClick()
        rule.waitForIdle()
        rule.onNode(state("expanded")).assertExists()
        rule.onNodeWithText("Story").assertExists()
        rule.onNodeWithText("Customise").performClick()
        rule.waitForIdle()
        rule.onNode(state("collapsed")).assertExists()
        rule.onAllNodesWithText("Story").assertCountEquals(0)
    }
}
