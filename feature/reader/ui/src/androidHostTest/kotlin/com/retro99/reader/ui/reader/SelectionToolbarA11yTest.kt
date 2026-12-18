package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.reader.ui.navigator.PageRect
import com.retro99.reader.ui.navigator.PageSize
import com.retro99.reader.ui.navigator.PageText
import com.retro99.reader.ui.reader.saved.ReaderTextSelection
import com.retro99.reader.ui.reader.saved.SavedAction
import com.retro99.reader.ui.reader.saved.SelectionToolbar
import com.retro99.saved.ui.selection.SelectionMenuConfig
import com.retro99.saved.ui.selection.SelectionMenuPreview
import com.retro99.saved.ui.selection.SelectionOpening
import com.retro99.saved.ui.selection.SelectionShortcut
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * QA-BUG-0170: the selection card sat in a second window (a Compose Popup), which the app window's
 * accessibility tree does not list, so TalkBack and uiautomator never saw Note, Copy, Search and
 * Share. It must be part of the reader's own tree: one root, with its buttons in it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SelectionToolbarA11yTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private val selection = ReaderTextSelection(
        href = "c1.xhtml",
        mediaType = "application/xhtml+xml",
        text = PageText(
            quote = "hidden",
            rect = PageRect(left = 100.0, top = 200.0, right = 160.0, bottom = 220.0),
            viewport = PageSize(width = 400.0, height = 800.0),
        ),
    )

    private val actions = mutableListOf<SavedAction>()

    private fun show(
        translate: Boolean = true, mode: EmberMode = EmberMode.Day, readFromHere: Boolean = true,
        at: ReaderTextSelection = selection, width: Int = 400, height: Int = 800, fontScale: Float = 1f,
        definition: com.retro99.dictionary.DefinitionState? = null,
        config: SelectionMenuConfig = SelectionMenuConfig(), opening: SelectionOpening? = null,
        customize: (() -> Unit)? = null,
    ) = rule.setContent {
        val base = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
        ParrotTheme(mode) {
            Box(Modifier.size(width.dp, height.dp)) {
                SelectionToolbar(
                    selection = at,
                    pageTopDp = 0f,
                    bottomObstructionDp = 0f,
                    topObstructionDp = 0f,
                    isDarkPage = false,
                    onSaved = { actions += it },
                    modifier = Modifier.size(width.dp, height.dp),
                    translate = translate,
                    readFromHere = readFromHere,
                    definition = definition,
                    config = config, sentence = true, fixPronunciation = true,
                    automaticOpening = opening,
                    onCustomize = customize,
                )
            }
        }
        }
    }

    @Test fun theCardIsPartOfTheReadersOwnAccessibilityTree() {
        show()
        rule.onAllNodes(isRoot()).assertCountEquals(1)
    }

    @Test fun theRowIsHighlightCopyLookUpAndMoreAndTheRestIsBehindThem() {
        show()
        for (label in listOf("Highlight", "Copy", "Look up", "Listen", "More")) rule.onNodeWithText(label).assertHasClickAction()
        for (label in listOf("Note", "Search", "Share", "Quote card", "Translate")) rule.onAllNodesWithText(label).assertCountEquals(0)
    }

    @Test fun aPhraseFiltersSavedWordActionsAndKeepsTheRestInOrder() {
        val phrase = selection.copy(text = selection.text.copy(quote = "a quiet morning"))
        show(at = phrase, width = 320, fontScale = 1.5f, config = SelectionMenuConfig(
            shortcuts = listOf(SelectionShortcut.SaveWord, SelectionShortcut.Share, SelectionShortcut.Copy),
            preview = SelectionMenuPreview.Definition,
        ))
        rule.onAllNodesWithText("Save word").assertCountEquals(0)
        rule.onAllNodesWithText("Full entry").assertCountEquals(0)
        val share = rule.onNodeWithText("Share").fetchSemanticsNode().boundsInRoot
        assertTrue(share.left < rule.onNodeWithText("Copy").fetchSemanticsNode().boundsInRoot.left)
        rule.onNodeWithText("More").performClick()
        rule.onAllNodesWithText("Share").assertCountEquals(1)
        rule.onNodeWithText("Note").assertHasClickAction()
    }

    @Test fun longShortcutsAndMoreRemainReachableInAShortReaderWindow() {
        show(width = 320, height = 220, fontScale = 1.5f, config = SelectionMenuConfig(
            shortcuts = listOf(SelectionShortcut.FixPronunciation, SelectionShortcut.TranslateSentence,
                SelectionShortcut.QuoteCard, SelectionShortcut.Highlight),
            preview = SelectionMenuPreview.Translation,
        ))
        rule.onNodeWithText("More").performScrollTo().assertIsDisplayed().performClick()
        rule.onNodeWithText("Copy").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(listOf<SavedAction>(SavedAction.CopySelection), actions)
    }

    @Test fun centeredSelectionInAShortWindowKeepsCustomizeTappable() {
        var opened = false
        val middle = selection.copy(text = selection.text.copy(rect = PageRect(100.0, 170.0, 160.0, 200.0)))
        show(at = middle, width = 320, height = 320, fontScale = 1.5f, customize = { opened = true },
            config = SelectionMenuConfig(shortcuts = listOf(SelectionShortcut.FixPronunciation,
                SelectionShortcut.TranslateSentence, SelectionShortcut.QuoteCard, SelectionShortcut.Highlight)))
        rule.onNodeWithText("More").performScrollTo().performClick()
        val customize = rule.onNodeWithText("Customize menu").assertIsDisplayed()
        val bounds = customize.fetchSemanticsNode().boundsInRoot
        assertTrue("Customize must fit inside the reader", bounds.height > 0 && bounds.bottom <= 320 * rule.activity.resources.displayMetrics.density)
        customize.performClick()
        assertTrue(opened)
    }

    @Test fun quickLookUpHasAnExplicitWayBackToTheSameSelection() {
        show(opening = SelectionOpening.LookUp, width = 320, fontScale = 1.5f)
        rule.onNodeWithText("Full entry").assertHasClickAction()
        rule.onNodeWithText("Show menu").performClick()
        assertEquals(listOf<SavedAction>(SavedAction.ShowSelectionMenu), actions)
    }

    @Test fun backFromAutomaticLookUpDismissesTheSelection() {
        show(opening = SelectionOpening.LookUp, customize = {})
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertEquals(listOf<SavedAction>(SavedAction.DismissSelection), actions)
    }

    @Test fun fullEntryUsesTheConfiguredLookupProviderEvenWhenThePreviewHasALocalMatch() {
        val entry = com.retro99.dictionary.DictionaryEntry("hidden", groups = listOf(
            com.retro99.dictionary.DictionaryGroup("adjective", listOf(com.retro99.dictionary.DictionarySense("Out of view."))),
        ))
        show(opening = SelectionOpening.LookUp, definition = com.retro99.dictionary.DefinitionState.Found(entry))
        rule.onNodeWithText("Full entry").performClick()
        assertEquals(listOf<SavedAction>(SavedAction.LookUpSelection), actions)
    }

    @Test fun emptyCustomRowStillExposesEveryAvailableActionThroughMore() {
        show(config = SelectionMenuConfig(shortcuts = emptyList()))
        rule.onAllNodesWithText("Copy").assertCountEquals(0)
        rule.onNodeWithText("More").performClick()
        rule.onNodeWithText("Copy").performClick()
        assertEquals(listOf<SavedAction>(SavedAction.CopySelection), actions)
    }

    @Test fun moreOpensSearchAndShareAsButtons() {
        show()
        rule.onNodeWithText("More").performClick()
        for (label in listOf("Search", "Share")) rule.onNodeWithText(label).assertHasClickAction()
    }

    @Test fun highlightOpensTheColoursAndNote() {
        show()
        rule.onNodeWithText("Highlight").performClick()
        rule.onNodeWithText("Note").assertHasClickAction().performClick()
        assertEquals(listOf<SavedAction>(SavedAction.NoteSelection), actions)
    }

    @Test fun copyDoesWhatItSays() {
        show()
        rule.onNodeWithText("Copy").performClick()
        assertEquals(listOf<SavedAction>(SavedAction.CopySelection), actions)
    }

    @Test fun lookUpInAndTranslateAreButtonsThatSendTheirActions() {
        show()
        rule.onNodeWithText("Look up").assertHasClickAction().performClick()
        rule.onNodeWithText("More").performClick()
        rule.onNodeWithText("Translate").performScrollTo().assertIsDisplayed().assertHasClickAction().performClick()
        assertEquals(listOf<SavedAction>(SavedAction.LookUpSelection, SavedAction.TranslateSelection), actions)
    }

    // Look up always opens Parrot's sheet, which says what the dictionary cannot give (and has the way out): More repeats none of it.
    private fun assertMoreRepeatsNoDefinition(state: com.retro99.dictionary.DefinitionState) {
        show(definition = state)
        rule.onNodeWithText("More").performClick()
        rule.onNodeWithText("Search").assertHasClickAction()
        rule.onAllNodesWithText("No definition", substring = true).assertCountEquals(0)
        rule.onAllNodesWithText("General word definitions", substring = true).assertCountEquals(0)
    }

    @Test fun moreDoesNotRepeatTheNoDefinitionTheLookUpSheetSays() =
        assertMoreRepeatsNoDefinition(com.retro99.dictionary.DefinitionState.NotFound("hidden"))

    @Test fun moreDoesNotRepeatTheEnglishOnlyNoticeTheLookUpSheetSays() =
        assertMoreRepeatsNoDefinition(com.retro99.dictionary.DefinitionState.EnglishOnly)

    @Test fun quoteCardIsAButtonThatSendsItsAction() {
        show()
        rule.onNodeWithText("More").performClick()
        rule.onNodeWithText("Quote card").assertHasClickAction().performClick()
        assertEquals(listOf<SavedAction>(SavedAction.QuoteCardSelection), actions)
    }

    @Test fun translateIsLeftOutWhenThePersonTurnedItOff() {
        show(translate = false)
        rule.onNodeWithText("Look up").assertHasClickAction()
        rule.onAllNodesWithText("Translate").assertCountEquals(0)
    }

    @Test fun listenReadsAloudFromTheSelection() {
        show()
        rule.onNodeWithText("Listen").assertHasClickAction().performClick()
        assertEquals(listOf<SavedAction>(SavedAction.ReadFromHere), actions)
    }

    @Test fun listenIsLeftOutWhereTheBookCannotReadFromTheSelection() {
        show(readFromHere = false)
        rule.onAllNodesWithText("Listen").assertCountEquals(0)
    }

    // E-ink has no colours: Highlight is one tap, and Note is a button in More (as it was a button of its own before).
    @Test fun einkHighlightsInOneTapAndKeepsNoteInMore() {
        show(mode = EmberMode.Eink)
        rule.onNodeWithText("Highlight").performClick()
        rule.onNodeWithText("More").performClick()
        rule.onNodeWithText("Note").assertHasClickAction().performClick()
        rule.onNodeWithText("Share").assertHasClickAction().performClick()
        rule.onNodeWithText("Quote card").assertHasClickAction().performClick()
        assertEquals(
            listOf(SavedAction.Highlight(com.retro99.saved.domain.model.HighlightColor.Default),
                SavedAction.NoteSelection, SavedAction.ShareSelection, SavedAction.QuoteCardSelection),
            actions,
        )
    }

    private fun bottomSelection() = selection.copy(text = selection.text.copy(rect = PageRect(left = 100.0, top = 700.0, right = 160.0, bottom = 720.0)))

    // QA-BUG-2450: More never opens over the selected line.
    @Test fun moreOpensBelowASelectionNearTheTop() {
        show()
        rule.onNodeWithText("More").performClick()
        val density = rule.activity.resources.displayMetrics.density
        assertTrue("the list starts under the selected line", rule.onNodeWithText("Search").fetchSemanticsNode().boundsInRoot.top >= 220 * density)
    }

    @Test fun moreOpensAboveASelectionNearTheBottomInsteadOfCoveringIt() {
        show(at = bottomSelection())
        rule.onNodeWithText("More").performClick()
        val density = rule.activity.resources.displayMetrics.density
        val toolbar = rule.onNodeWithText("More").fetchSemanticsNode().boundsInRoot
        assertTrue("the toolbar ends above the selected line, was ${toolbar.bottom}", toolbar.bottom <= 700 * density)
        assertTrue("the list ends above the selected line", rule.onNodeWithText("Search").fetchSemanticsNode().boundsInRoot.bottom <= 700 * density)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w440dp-h840dp-mdpi")
    fun onePinnedShortcutStaysCompactAndOverflowShowsTwoColumns() {
        show(customize = {}, config = SelectionMenuConfig(shortcuts = listOf(SelectionShortcut.Search)))
        val search = rule.onNodeWithText("Search").fetchSemanticsNode().boundsInRoot
        val density = rule.activity.resources.displayMetrics.density
        assertTrue("One shortcut must remain a compact button", search.width <= 112 * density)
        rule.onNodeWithText("More").performClick()
        val highlight = rule.onNodeWithText("Highlight").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val copy = rule.onNodeWithText("Copy").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("The first two overflow actions share a row", highlight.top == copy.top && highlight.right <= copy.left)
        rule.onNodeWithText("Customize menu").assertIsDisplayed()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun largeTextUsesOneColumnAndKeepsCustomizeVisible() {
        show(width = 320, height = 568, fontScale = 1.5f, customize = {},
            config = SelectionMenuConfig(shortcuts = listOf(SelectionShortcut.Search)))
        rule.onNodeWithText("More").performClick()
        val highlight = rule.onNodeWithText("Highlight").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val copy = rule.onNodeWithText("Copy").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("Overflow labels stack when two columns would split a word", highlight.bottom <= copy.top)
        rule.onNodeWithText("Customize menu").assertIsDisplayed()
    }

    @Test fun tallOverflowScrollsOnTheLargerSideAndKeepsTheSelectionVisible() {
        val selected = selection.copy(text = selection.text.copy(
            rect = PageRect(100.0, 250.0, 160.0, 270.0),
            viewport = PageSize(320.0, 460.0),
        ))
        var customized = false
        show(at = selected, width = 320, height = 460, customize = { customized = true })
        rule.onNodeWithText("More").performClick()
        val customize = rule.onNodeWithText("Customize menu").assertIsDisplayed()
        val bounds = customize.fetchSemanticsNode().boundsInRoot
        val density = rule.activity.resources.displayMetrics.density
        assertTrue("More must stop before the selected text: ${bounds.bottom}", bounds.bottom <= (250 - 12) * density)
        rule.onNodeWithText("Translate sentence").performScrollTo().assertIsDisplayed()
        customize.performClick()
        assertTrue(customized)
    }

    // QA-BUG-2468: every label whole on one line, all in the same type, on a 360dp and a 400dp phone.
    private fun assertRowLabelsFit(width: Int, fontScale: Float) {
        show(width = width, fontScale = fontScale)
        val sizes = listOf("Highlight", "Copy", "Look up", "Listen", "More").map { label ->
            val layout = mutableListOf<TextLayoutResult>()
            rule.onNodeWithText(label).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layout)
            val result = layout.single()
            assertTrue("$label at ${width}dp ×$fontScale: ${result.lineCount} lines, width ${result.size.width}px, " +
                "intrinsic ${result.multiParagraph.intrinsics.maxIntrinsicWidth}px, overflow ${result.didOverflowWidth}, " +
                "constraints ${result.layoutInput.constraints}", !result.didOverflowWidth && result.lineCount == 1)
            result.layoutInput.style.fontSize
        }
        assertEquals("one type size across the row at ${width}dp x$fontScale: $sizes", 1, sizes.toSet().size)
    }

    @Test fun everyRowLabelFitsOnOneLineInOneSizeAt360dp() = assertRowLabelsFit(360, 1f)

    @Test fun everyRowLabelFitsOnOneLineInOneSizeAt400dp() = assertRowLabelsFit(400, 1f)

    // Robolectric's text metrics are too narrow to reproduce the clipping itself (checked: it passes even at 3x), so the shrink rule
    @Test fun everyRowLabelFitsOnOneLineInOneSizeAt400dpWithLargerText() = assertRowLabelsFit(400, 1.3f)

    @Test fun everyRowLabelFitsOnOneLineInOneSizeAt360dpWithLargerText() = assertRowLabelsFit(360, 1.3f)

    @Test fun everyRowLabelFitsOnOneLineInOneSizeAt400dpWithLargestText() = assertRowLabelsFit(400, 1.5f)

    @Test fun everyRowLabelFitsOnOneLineInOneSizeAt360dpWithLargestText() = assertRowLabelsFit(360, 1.5f)
}
