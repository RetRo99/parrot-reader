package com.retro99.saved.ui.selection

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-mdpi")
class SelectionMenuEditorTest {
    @get:Rule(order = 0)
    val register = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()
    private var saved: SelectionMenuConfig? = null
    private var dismissals = 0

    private fun show(
        config: SelectionMenuConfig = SelectionMenuConfig(), width: Int = 360, height: Int = 640,
        scale: Float = 1f, capabilities: SelectionMenuCapabilities = SelectionMenuCapabilities(),
        save: (SelectionMenuConfig) -> Unit = { saved = it },
    ) = rule.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
            ParrotTheme(EmberMode.Day) {
                Box(Modifier.size(width.dp, height.dp)) {
                    SelectionMenuEditorHost(config, { _, edited -> save(edited); edited }, { dismissals++ }, capabilities = capabilities)
                }
            }
        }
    }

    private fun choose(label: String) = rule.onNodeWithText(label).performScrollTo().performClick()
    private fun back() = rule.onNodeWithContentDescription("Back").performClick()

    @Test fun backIsSafeWhenACloudUpdateMakesTheExpandedPreviewUnavailable() {
        val config = mutableStateOf(SelectionMenuConfig())
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                SelectionMenuEditorHost(config.value, { _, edited -> edited }, { dismissals++ })
            }
        }
        choose("Preview above my menu")
        rule.onNodeWithText("Show a short definition for a single word.").assertExists()
        rule.runOnIdle { config.value = config.value.copy(opening = SelectionOpening.Note) }
        rule.onNodeWithText("Available when you choose Show menu above.").assertExists()

        back()
        rule.waitForIdle()
        assertEquals(1, dismissals)
    }

    @Test fun anIncomingShortcutClosesItsPendingReplacement() {
        val original = SelectionMenuConfig()
        val config = mutableStateOf(original)
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                SelectionMenuEditorHost(config.value, { _, edited -> saved = edited; edited }, { dismissals++ })
            }
        }
        choose("More")
        choose("Share")
        rule.onNodeWithText("Replace a shortcut").assertExists()
        val synced = original.copy(shortcuts = original.shortcuts.dropLast(1) + SelectionShortcut.Share)
        rule.runOnIdle { config.value = synced }

        rule.onNodeWithText("Replace a shortcut").assertDoesNotExist()
        rule.onNodeWithContentDescription("Remove Share").assertExists()
        rule.onNodeWithContentDescription("Remove Copy").assertExists()
        assertNull(saved)
    }

    @Test fun unsupportedOpeningAndShortcutsStaySavedWhileThePreviewShowsTheUsableMenu() {
        val original = SelectionMenuConfig(listOf(SelectionShortcut.Listen, SelectionShortcut.TranslateSentence, SelectionShortcut.Copy),
            opening = SelectionOpening.Translate)
        show(original, capabilities = SelectionMenuCapabilities(inlineTranslation = false, listen = false))
        val sample = hasAnyAncestor(hasTestTag("selection-menu-preview"))
        rule.onNode(hasText("Copy") and sample).assertExists()
        rule.onNode(hasText("Listen") and sample).assertDoesNotExist()
        rule.onNodeWithText("Translate · Inline translation is unavailable here. Selecting text shows your menu.").assertExists()
        rule.onAllNodesWithText("Unavailable on this device.").assertCountEquals(2)
        choose("When I select text")
        rule.onNodeWithText("Words and phrases · Open a translation.").assertDoesNotExist()
        back()
        choose("More")
        rule.onNodeWithText("Opens your external translator.").assertExists()
        assertNull(saved)
    }

    @Test fun anUnavailableCastShortcutIsKeptButNotOfferedInTheMenu() {
        val original = SelectionMenuConfig(listOf(SelectionShortcut.ThisIs, SelectionShortcut.Search))
        show(original, width = 320, height = 568, scale = 1.5f)
        val popup = hasAnyAncestor(hasTestTag("selection-menu-preview"))
        rule.onNode(hasText("This is…") and popup).assertDoesNotExist()
        rule.onNode(hasText("Search") and popup).assertIsDisplayed()
        rule.onNodeWithText("Cast is unavailable in this version.").performScrollTo().assertIsDisplayed()
        assertNull(saved)
        choose("Add shortcut")
        rule.onNodeWithText("This is…").assertDoesNotExist()
        choose("Share")
        assertEquals(original.shortcuts + SelectionShortcut.Share, saved?.shortcuts)
        rule.onNodeWithContentDescription("Remove This is…").performScrollTo().performClick()
        choose("Add shortcut")
        rule.onNodeWithText("This is…").assertDoesNotExist()
    }

    @Test fun changingTheOpeningSavesImmediatelyWithoutClosingTheEditor() {
        show()
        choose("When I select text")
        choose("Single words · Open the dictionary.")
        assertEquals(SelectionOpening.LookUp, saved?.opening)
        rule.onNodeWithText("Save").assertDoesNotExist()
        rule.onNodeWithText("Single words · Open the dictionary.").assertIsSelected()
        assertEquals(0, dismissals)
    }

    @Test fun translateAndNoteShowTheControlsFromTheirReaderSheets() {
        show(SelectionMenuConfig(opening = SelectionOpening.Translate), width = 320, height = 568, scale = 1.5f)
        rule.onNodeWithText("Original").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Translation (Slovenščina)").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("manj").performScrollTo().assertIsDisplayed()
        choose("When I select text")
        choose("Words and phrases · Open a note you can save.")
        rule.onNodeWithText("Write a note…").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Save note").performScrollTo().assertIsDisplayed().assertIsNotEnabled()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun enlargedLayoutKeepsRestoreAndBackVisible() {
        show(width = 320, height = 568, scale = 1.5f)
        val restore = rule.onNodeWithText("Restore default").assertIsDisplayed()
        rule.onNodeWithContentDescription("Back").assertIsDisplayed()
        rule.onNodeWithText("Save").assertDoesNotExist()
        rule.onNodeWithText("Cancel").assertDoesNotExist()
        val results = mutableListOf<TextLayoutResult>()
        restore.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        val label = results.single()
        assertEquals("Restore default stays whole at 320 dp and 150% type", 1, label.lineCount)
        assertFalse("Restore default is clipped", label.isLineEllipsized(0))
        assertTrue("Restore default fits its measured width", label.getLineRight(0) - label.getLineLeft(0) <= label.size.width + 1)
    }

    @Test fun smallPhoneWithLargeTextKeepsMoreAndReplacementReachable() {
        show(width = 320, height = 568, scale = 1.5f)
        val sections = listOf("Preview", "When I select text", "Preview above my menu", "Shortcuts")
        val sectionTops = sections.map { rule.onNodeWithText(it).fetchSemanticsNode().positionInRoot.y }
        assertTrue("The passage comes first, followed by its three settings: $sectionTops",
            sectionTops.zipWithNext().all { (first, next) -> first < next })
        rule.onNodeWithText("Restore default").assertIsDisplayed()
        choose("More")
        choose("Share")
        rule.onNodeWithText("Replace a shortcut").assertIsDisplayed()
        back()
        rule.onNodeWithText("More actions").assertIsDisplayed()
        choose("Note")
        choose("Listen")
        choose("More")
        choose("Share")
        back()
        back()
        assertEquals(listOf(SelectionShortcut.Highlight, SelectionShortcut.Copy, SelectionShortcut.LookUp, SelectionShortcut.Note), saved?.shortcuts)
        back()
        assertEquals(1, dismissals)
    }

    @Test fun removingLeavesRoomToAddDirectlyFromMoreAndReorder() {
        show()
        rule.onNodeWithContentDescription("Remove Listen").performScrollTo().performClick()
        choose("More")
        choose("Share")
        rule.onNodeWithContentDescription("Move Share up").performScrollTo().performClick()
        assertEquals(listOf(SelectionShortcut.Highlight, SelectionShortcut.Copy, SelectionShortcut.Share, SelectionShortcut.LookUp), saved?.shortcuts)
    }

    @Test fun previewShowsOneWordAndExplainsTheLookupAndSaveWordShortcuts() {
        val original = SelectionMenuConfig(listOf(SelectionShortcut.SaveWord, SelectionShortcut.LookUp), preview = SelectionMenuPreview.Definition)
        show(original, width = 320, height = 568, scale = 1.5f)
        rule.onNodeWithText("There is less time left.").assertIsDisplayed()
        rule.onAllNodesWithText("Word").assertCountEquals(0)
        rule.onAllNodesWithText("Phrase").assertCountEquals(0)
        rule.onAllNodesWithText("Try a phrase").assertCountEquals(0)
        rule.onAllNodesWithText("Try a word").assertCountEquals(0)
        rule.onNodeWithText("less").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Full entry").performScrollTo().assertIsDisplayed()
        rule.onAllNodesWithText("Words only").assertCountEquals(1)
        rule.onNodeWithText("Words or recognized names").performScrollTo().assertIsDisplayed()
        choose("Preview above my menu")
        rule.onNodeWithText("Show a short definition for a single word.").performScrollTo().assertIsDisplayed()
        choose("Preview above my menu")
        assertNull(saved)
    }

    @Test fun saveWordPreviewShowsTheSheetAndCanSwitchToTheMenu() {
        show(SelectionMenuConfig(opening = SelectionOpening.SaveWord), width = 320, height = 568, scale = 1.5f)
        val sheet = hasTestTag("save-word-sheet-preview")
        rule.onNode(sheet).assertExists()
        rule.onNode(hasText("A smaller amount or degree.") and hasAnyAncestor(sheet))
            .performScrollTo().assertIsDisplayed()
        rule.onNode(hasText("Show menu") and hasAnyAncestor(sheet)).performScrollTo().assertIsDisplayed().performClick()
        rule.onNode(sheet).assertDoesNotExist()
        rule.onNodeWithText("More").performScrollTo().assertIsDisplayed()
        choose("Show automatic result")
        rule.onNode(sheet).assertExists()
        rule.onNodeWithText("Restore default").assertIsDisplayed()
        assertNull(saved)
    }

    @Test fun lookUpPreviewShowsTheReaderCardAndCanSwitchToTheMenu() {
        show(SelectionMenuConfig(opening = SelectionOpening.LookUp), width = 320, height = 568, scale = 1.5f)
        val popup = hasTestTag("quick-lookup-preview")
        val passage = rule.onNodeWithText("There is less time left.").assertIsDisplayed()
        val definition = rule.onNode(hasText("A smaller amount or degree.") and hasAnyAncestor(popup))
        definition.assertIsDisplayed()
        assertTrue(passage.fetchSemanticsNode().boundsInRoot.bottom <= definition.fetchSemanticsNode().boundsInRoot.top)
        rule.onNode(hasText("Full entry") and hasAnyAncestor(popup)).assertIsDisplayed().assertIsNotEnabled()
        rule.onNode(hasText("Show menu") and hasAnyAncestor(popup)).assertIsDisplayed().performClick()
        rule.onNode(popup).assertDoesNotExist()
        rule.onNodeWithText("More").assertIsDisplayed()
        choose("Show automatic result")
        rule.onNode(popup).assertIsDisplayed()
        rule.onNodeWithText("Restore default").assertIsDisplayed()
        assertNull(saved)
    }

    @Test fun automaticActionsDisableThePreviewSettingAndRememberItsPreviousValue() {
        show(width = 320, height = 568, scale = 1.5f)
        choose("Preview above my menu")
        choose("Translation")
        rule.onNodeWithText("manj").performScrollTo().assertIsDisplayed()
        choose("When I select text")
        for (description in listOf(
            "Single words · Open the dictionary.", "Words and phrases · Open a translation.",
            "Words and phrases · Open a note you can save.", "Words only · Ask before saving.",
        )) {
            choose(description)
            rule.onNodeWithText("Preview above my menu").assertIsNotEnabled().assertHasNoClickAction()
            rule.onNodeWithText("Available when you choose Show menu above.").assertExists()
        }
        rule.onNodeWithText("less").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("A smaller amount or degree.").assertIsDisplayed()
        rule.onNodeWithText("Saved “less”").assertDoesNotExist()
        choose("When I select text")
        choose("Show menu")
        rule.onNodeWithText("More").performScrollTo().assertIsDisplayed()
        choose("When I select text")
        choose("Show shortcuts and More.")
        rule.onNodeWithText("Preview above my menu").assertIsEnabled().assertHasClickAction()
        rule.onNodeWithText("Available when you choose Show menu above.").assertDoesNotExist()
        choose("Preview above my menu")
        rule.onNodeWithText("Show a translation for a word or phrase.").performScrollTo().assertIsSelected()
        choose("Preview above my menu")
        rule.onNodeWithText("manj").performScrollTo().assertIsDisplayed()
        back()
        assertEquals(SelectionMenuPreview.Translation, saved?.preview)
        assertEquals(SelectionOpening.Menu, saved?.opening)
        assertEquals(1, dismissals)
    }

    @Test fun openingAndPreviewChoicesExpandInPlaceAndKeepTheFooterVisible() {
        show(width = 320, height = 568, scale = 1.5f)
        choose("When I select text")
        rule.onNodeWithText("Customize menu").assertIsDisplayed()
        rule.onNodeWithText("Restore default").assertIsDisplayed()
        rule.onNodeWithText("Words only · Ask before saving.").performScrollTo().assertIsDisplayed()
        choose("Preview above my menu")
        rule.onNodeWithText("Words only · Ask before saving.").assertDoesNotExist()
        rule.onNodeWithText("Show a short definition for a single word.").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Restore default").assertIsDisplayed()
        choose("Preview above my menu")
        rule.onNodeWithText("Show a short definition for a single word.").assertDoesNotExist()
        assertNull(saved)
        assertEquals(0, dismissals)
    }

    @Test fun choosingAnOptionKeepsBothSettingsAvailableForRepeatedChoices() {
        show(width = 320, height = 568, scale = 1.5f)
        choose("When I select text")
        choose("Single words · Open the dictionary.")
        rule.onNodeWithText("Single words · Open the dictionary.").assertIsSelected().assertIsDisplayed()
        choose("Words and phrases · Open a note you can save.")
        rule.onNodeWithText("Words and phrases · Open a note you can save.").assertIsSelected().assertIsDisplayed()
        choose("Show shortcuts and More.")

        choose("Preview above my menu")
        choose("Show a short definition for a single word.")
        rule.onNodeWithText("Show a short definition for a single word.").assertIsSelected().assertIsDisplayed()
        val popup = hasAnyAncestor(hasTestTag("selection-menu-preview"))
        rule.onNode(hasText("A smaller amount or degree.") and popup).performScrollTo().assertIsDisplayed()
        choose("Show a translation for a word or phrase.")
        rule.onNodeWithText("Show a translation for a word or phrase.").assertIsSelected().assertIsDisplayed()
        rule.onNode(hasText("manj") and popup).performScrollTo().assertIsDisplayed()
        rule.onNode(hasText("More") and popup).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Restore default").assertIsDisplayed()
        assertEquals(SelectionMenuPreview.Translation, saved?.preview)
    }

    @Test fun platformBackReturnsOneLevelAndRestoreSavesTheDefaults() {
        val original = SelectionMenuConfig(listOf(SelectionShortcut.SaveWord), SelectionOpening.Note, SelectionMenuPreview.Translation)
        rule.setContent { ParrotTheme(EmberMode.Day) { SelectionMenuEditor(original, { _, edited -> saved = edited; edited }, { dismissals++ }) } }
        choose("When I select text")
        rule.onNodeWithText("Customize menu").assertIsDisplayed()
        rule.onNodeWithText("Words only · Ask before saving.").assertExists()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        rule.onNodeWithText("Customize menu").assertIsDisplayed()
        rule.onNodeWithText("Words only · Ask before saving.").assertDoesNotExist()
        assertEquals(0, dismissals)
        rule.onNodeWithText("Restore default").performClick()
        assertEquals(SelectionMenuConfig(), saved)
    }

    @Test fun failedChangeKeepsTheSavedMenuOpenAndCanBeRetried() {
        var attempts = 0
        show(save = {
            if (++attempts == 1) error("write failed")
            saved = it
        })
        val remove = rule.onNodeWithContentDescription("Remove Listen")
        remove.performScrollTo().performClick()
        rule.onNodeWithText("Couldn’t save your menu. Try the change again.").assertIsDisplayed()
        remove.assertExists()
        assertNull(saved)
        assertEquals(0, dismissals)
        remove.performScrollTo().performClick()
        assertFalse(SelectionShortcut.Listen in saved!!.shortcuts)
        rule.onNodeWithText("Couldn’t save your menu. Try the change again.").assertDoesNotExist()
        assertEquals(0, dismissals)
    }
}
