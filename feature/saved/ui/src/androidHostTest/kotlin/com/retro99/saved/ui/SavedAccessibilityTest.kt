package com.retro99.saved.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import com.retro99.saved.ui.library.DownloadPrompt
import com.retro99.saved.ui.library.NotesHighlightsContent
import com.retro99.saved.ui.library.NotesHighlightsIntent
import com.retro99.saved.ui.library.NotesHighlightsViewState
import com.retro99.saved.ui.library.SavedCollectionNotice
import com.retro99.saved.ui.library.SavedSyncStatusLine
import com.retro99.saved.domain.model.SavedSyncState
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.sp
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.saved.domain.model.HighlightColor
import com.retro99.saved.domain.model.SavedBookRef
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.domain.model.SavedItemType
import com.retro99.saved.domain.model.SavedLocation
import com.retro99.saved.domain.model.SavedWord
import com.retro99.saved.domain.model.TextAnchor
import com.retro99.saved.ui.dictionary.DictionaryPill
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

/** Pins what TalkBack gets from the saved-items controls fixed in the 2026-10-15 audit. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SavedAccessibilityTest {
    // Library modules have no manifest entry for ComponentActivity: register it before the rule launches it.
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun show(fontScale: Float = 1f, content: @Composable () -> Unit) {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale), content = content)
            }
        }
    }

    @Test
    fun colourDotsAreRadioButtonsNamedOnceWithOneSelected() {
        show { HighlightColorDots(selected = HighlightColor.Rose, onSelect = {}) }
        val radios = rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        radios.assertCountEquals(HighlightColor.entries.size)
        radios.filter(isSelected()).assertCountEquals(1)
        // The state comes from `selected`; the label must not say "selected" a second time.
        radios.filter(isSelected())[0].assertContentDescriptionEquals("Rose")
    }

    @Test
    fun savedRowUsesStoryProgressForVisualAndAccessibilityText() {
        show {
            SavedItemRow(item = bookmark, isEditing = false, onClick = {}, onLongClick = {}, onDelete = {},
                length = com.retro99.books.domain.BookLength(words = 1000, backMatterWords = 100))
        }
        rule.onAllNodes(hasContentDescription("27 percent", substring = true)).assertCountEquals(1)
    }

    @Test
    fun savedBookmarkRowUsesReadiumPositionForVisualAndAccessibilityText() {
        val item = bookmark.copy(location = bookmark.location.copy(href = "ch3.xhtml", progression = 0.13525059914556634, totalProgression = 0.18887051802081725))
        val entries = listOf("before.xhtml" to 15L * 1024, "ch3.xhtml" to 5L * 1024, "after.xhtml" to 63L * 1024)
        show {
            SavedItemRow(item = item, isEditing = false, onClick = {}, onLongClick = {}, onDelete = {},
                length = com.retro99.books.domain.BookLength(words = 29568, backMatterWords = 2907), entries = entries)
        }
        rule.onAllNodes(hasContentDescription("21 percent", substring = true)).assertCountEquals(1)
        rule.onNodeWithText("21%", substring = true, useUnmergedTree = true).assertExists()
    }

    @Test
    fun savedWordRowShowsVerifiedPageInTextAndAccessibility() {
        val word = savedWord()
        savedPagePercentages.readerOpened()
        savedPagePercentages.invalidate()
        show {
            val window = LocalWindowInfo.current.containerSize
            SideEffect {
                savedPagePercentages.window(window.width, window.height)
                savedPagePercentages.settled(savedPagePercentages.generation)
                savedPagePercentages.record(word.id, word.pageMeasurementKey(), 16.0 / 83, savedPagePercentages.generation)
            }
            SavedItemRow(item = word, isEditing = false, onClick = {}, onLongClick = {}, onDelete = {},
                length = com.retro99.books.domain.BookLength(words = 29568, backMatterWords = 2907))
        }
        rule.onAllNodes(hasContentDescription("page in the current layout, 21 percent", substring = true)).assertCountEquals(1)
        rule.onNodeWithText("21%", substring = true, useUnmergedTree = true).assertExists()
    }

    @Test
    fun savedWordRowOmitsAnUnverifiedPageInTextAndAccessibility() {
        val word = savedWord()
        savedPagePercentages.readerOpened()
        savedPagePercentages.invalidate()
        show {
            SavedItemRow(item = word, isEditing = false, onClick = {}, onLongClick = {}, onDelete = {},
                length = com.retro99.books.domain.BookLength(words = 29568, backMatterWords = 2907))
        }
        rule.onAllNodes(hasContentDescription("page percentage unavailable in the current layout", substring = true)).assertCountEquals(1)
        rule.onAllNodes(hasText("%", substring = true), useUnmergedTree = true).assertCountEquals(0)
    }

    private fun savedWord() = bookmark.copy(
        id = "word1",
        type = SavedItemType.Word,
        anchor = TextAnchor(before = "in a", quote = "melancholy", after = "tone"),
        word = SavedWord(selected = "melancholy", headword = "melancholy", language = "en", gloss = "sad", partOfSpeech = "adjective"),
        location = bookmark.location.copy(href = "ch3.xhtml", progression = 0.2591434823382307, totalProgression = 0.1963339447191705),
    )

    @Test
    fun savedRowNamesItsLongPress() {
        show { SavedItemRow(item = bookmark, isEditing = false, onClick = {}, onLongClick = {}, onDelete = {}) }
        val label = rule.onAllNodes(hasClickAction())[0].fetchSemanticsNode().config.getOrNull(SemanticsActions.OnLongClick)?.label
        assertEquals("Show details", label)
    }

    @Test
    fun dictionaryPillsKeepEveryLabelWholeAtDoubleTextSize() {
        val labels = listOf("Copy", "Highlight word", "Save word", "Edit note", "Remove")
        show(fontScale = 2f) {
            androidx.compose.foundation.layout.Box(Modifier.width(411.dp)) {
                com.retro99.saved.ui.EqualWidthFlowRow(labels, com.retro99.base.ui.compose.Ember.type.label.copy(fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), 44.dp) {
                    labels.forEach { DictionaryPill(it, onClick = {}, modifier = Modifier.weight(1f)) }
                }
            }
        }
        val tops = HashSet<Float>()
        // Every label is one line (the same height as the shortest) and sits inside its pill: none wrapped, none cut.
        val oneLine = rule.onNodeWithText("Copy", useUnmergedTree = true).fetchSemanticsNode().size.height
        labels.forEach { label ->
            val pill = rule.onNodeWithText(label).fetchSemanticsNode()
            tops += pill.boundsInRoot.top
            val text = rule.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode()
            assertTrue(text.size.height <= oneLine * 1.2f, "$label wrapped: ${text.size.height}px against $oneLine")
            assertTrue(text.size.width <= pill.size.width && text.size.height <= pill.size.height, "$label is cut: ${text.size} in ${pill.size}")
        }
        assertTrue(tops.size > 1, "five pills at 2x text stayed on one row")
    }

    @Test
    fun emptyCollectionExplainsAllFourKindsAndRestoresFromSync() {
        var restored = false
        show { SavedCollectionNotice(false, true, { restored = true }, {}) }
        rule.onNodeWithText("Highlights, notes, bookmarks and words you save while reading appear here.").assertExists()
        rule.onNodeWithText("Sync & sources").performClick()
        assertTrue(restored)
        rule.onNodeWithText("Clear filters").assertDoesNotExist()
    }

    @Test
    fun noMatchesOffersClearFiltersInsteadOfTheEmptyCollectionAction() {
        var cleared = false
        show { SavedCollectionNotice(false, false, {}, { cleared = true }) }
        rule.onNodeWithText("No saved items match your search and filters.").assertExists()
        rule.onNodeWithText("Clear filters").performClick()
        assertTrue(cleared)
        rule.onNodeWithText("Sync & sources").assertDoesNotExist()
    }

    @Test
    fun loadingDoesNotClaimTheCollectionIsEmpty() {
        show { SavedCollectionNotice(true, true, {}, {}) }
        rule.onNodeWithText("Sync & sources").assertDoesNotExist()
        rule.onNodeWithText("Clear filters").assertDoesNotExist()
    }

    @Test
    fun signedOutStatusLineButtonSignsIn() {
        var signIn = 0
        var retry = 0
        show { SavedSyncStatusLine(SavedSyncState.SignedOut, onSignIn = { signIn++ }, onRetry = { retry++ }) }
        rule.onNodeWithText("Sign in to sync across devices").assertExists()
        rule.onNodeWithText("Your saved items stay on this device until you do.").assertExists()
        rule.onNodeWithText("Sign in").performClick()
        assertEquals(1, signIn)
        assertEquals(0, retry)
    }

    @Test
    fun failedStatusLineButtonRetriesAndDoesNotAskToSignIn() {
        var signIn = 0
        var retry = 0
        show { SavedSyncStatusLine(SavedSyncState.Failed, onSignIn = { signIn++ }, onRetry = { retry++ }) }
        rule.onNodeWithText("Sync to Parrot Cloud failed", substring = true).assertExists()
        rule.onNodeWithText("Retry sync").performClick()
        assertEquals(1, retry)
        assertEquals(0, signIn)
    }

    @Test
    fun aSignedInReadersUnavailableBookNamesItsRecoveryDestination() {
        var openedSources = false
        show {
            NotesHighlightsContent(
                state = NotesHighlightsViewState(
                    items = listOf(bookmark),
                    bookKey = bookmark.book.key,
                    unavailableItemId = bookmark.id,
                    syncState = SavedSyncState.Synced(null),
                ),
                dispatch = IntentDispatcher { },
                bookKey = bookmark.book.key,
                showBack = true,
                onSignIn = { error("Unavailable copies must open Sync & sources") },
                onOpenSources = { openedSources = true },
            )
        }
        rule.onNodeWithText("Sync & sources").performClick()
        assertTrue(openedSources)
    }

    @Test
    fun theMissingCopyPromptSaysTheActionOpensBookDetails() {
        val actions = mutableListOf<NotesHighlightsIntent>()
        show {
            NotesHighlightsContent(
                state = NotesHighlightsViewState(
                    items = listOf(bookmark),
                    bookKey = bookmark.book.key,
                    downloadPrompt = DownloadPrompt("source", "book", "Book"),
                ),
                dispatch = IntentDispatcher { actions += it },
                bookKey = bookmark.book.key,
                showBack = true,
                onSignIn = {},
                onOpenSources = {},
            )
        }
        rule.onNodeWithText("Open book details").performClick()
        assertEquals(listOf<NotesHighlightsIntent>(NotesHighlightsIntent.ConfirmDownload), actions)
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

    @Test
    fun theDictionaryStripExplainsNameCoverageForAnotherLanguage() {
        show {
            com.retro99.saved.ui.dictionary.DefinitionStrip(
                com.retro99.dictionary.DefinitionState.EnglishOnly, onMore = {}, onDownload = {},
            )
        }
        rule.onNodeWithText("General word definitions are available in English. You can also look up names in this book.").assertExists()
        rule.onNodeWithText("Tap Look up in… to open this word in another dictionary.").assertExists()
    }

    /** The pack card's row ("Remove update…", "Check for updates") at 2x text: whole labels, on as many lines as it takes. */
    @Test
    fun dictionaryPackCardRowKeepsLabelsWholeAtDoubleTextSize() {
        val state = com.retro99.dictionary.DictionaryPackState(installed = true, bundled = false, updateAvailable = true)
        show(fontScale = 2f) {
            androidx.compose.foundation.layout.Box(Modifier.width(411.dp)) {
                com.retro99.saved.ui.dictionary.DictionaryPackCardRow(state, onDownload = {}, onRemove = {}, onCheck = {}, canCheck = true)
            }
        }
        val oneLine = rule.onNodeWithText("Remove update…", useUnmergedTree = true).fetchSemanticsNode().size.height
        listOf("Remove update…", "Check for updates").forEach { label ->
            val pill = rule.onNodeWithText(label).fetchSemanticsNode()
            val text = rule.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode()
            assertTrue(text.size.height <= oneLine * 1.2f, "$label wrapped: ${text.size.height}px against $oneLine")
            assertTrue(text.size.width <= pill.size.width && text.size.height <= pill.size.height, "$label is cut: ${text.size} in ${pill.size}")
        }
    }

    /** E-ink labels sit on a hatched patch with a 2dp outline: the flow row's chrome allowance must cover it. */
    @Test
    fun dictionaryPillsKeepEveryLabelWholeOnEink() {
        val labels = listOf("Copy", "Highlight word", "Save word", "Edit note", "Remove")
        rule.setContent {
            ParrotTheme(EmberMode.Eink) {
                androidx.compose.foundation.layout.Box(Modifier.width(360.dp)) {
                    com.retro99.saved.ui.EqualWidthFlowRow(labels, com.retro99.base.ui.compose.Ember.type.label.copy(fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), 52.dp) {
                        labels.forEach { DictionaryPill(it, onClick = {}, modifier = Modifier.weight(1f), enabled = it != "Edit note") }
                    }
                }
            }
        }
        val oneLine = rule.onNodeWithText("Copy", useUnmergedTree = true).fetchSemanticsNode().size.height
        labels.forEach { label ->
            val pill = rule.onNodeWithText(label).fetchSemanticsNode()
            val text = rule.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode()
            assertTrue(text.size.height <= oneLine * 1.2f, "$label wrapped on e-ink")
            assertTrue(text.size.width <= pill.size.width, "$label is cut on e-ink: ${text.size} in ${pill.size}")
        }
    }

    @Test
    @Config(qualifiers = "w1280dp-h900dp-land-mdpi")
    fun desktopDictionaryUsesOneCloseIconAndKeepsDone() {
        val entry = com.retro99.dictionary.DictionaryEntry(
            "run", groups = listOf(com.retro99.dictionary.DictionaryGroup("verb", listOf(com.retro99.dictionary.DictionarySense("To move quickly.")))),
        )
        var dismissals = 0
        show {
            CompositionLocalProvider(LocalWebPointerLayout provides true) {
                com.retro99.saved.ui.dictionary.DictionaryEntrySheet(entry, onDismiss = { dismissals++ }, onCopy = {})
            }
        }
        val closeIcon = (hasContentDescription("Close") or hasContentDescription("Close dictionary")) and hasClickAction()
        rule.onAllNodes(closeIcon).assertCountEquals(1)
        rule.onNodeWithText("Done").performClick()
        assertEquals(1, dismissals)
    }

    /** A long entry at 2x text: the definitions scroll, the actions stay on screen (Remove is the one a reader must reach). */
    @Test
    fun removeStaysOnScreenForALongEntryAtDoubleTextSize() {
        val senses = (1..12).map { com.retro99.dictionary.DictionarySense("definition number $it of a word with many meanings", "Example sentence $it.") }
        val entry = com.retro99.dictionary.DictionaryEntry("run", null, listOf(com.retro99.dictionary.DictionaryGroup("verb", senses)))
        RuntimeEnvironment.setQualifiers("w411dp-h891dp-port-xxhdpi")
        show(fontScale = 2f) {
            com.retro99.saved.ui.dictionary.DictionaryEntrySheet(entry, onDismiss = {}, onCopy = {}, onHighlight = {}, onSave = {}, onEdit = {}, onDelete = {})
        }
        rule.onNodeWithText("definition number 1 of a word with many meanings").assertIsDisplayed()
        rule.onNodeWithText("Remove").assertIsDisplayed()
        rule.onNodeWithText("Copy").assertIsDisplayed()
    }
}
