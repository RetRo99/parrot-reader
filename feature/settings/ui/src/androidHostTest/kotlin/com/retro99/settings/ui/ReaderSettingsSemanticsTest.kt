package com.retro99.settings.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.settings.ui.model.ReaderThemeUiModel
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What TalkBack gets from the reader settings controls: names, roles, selection, groups. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderSettingsSemanticsTest {

    @Before
    fun registerActivity() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }

    private fun render(content: @Composable () -> Unit, checks: ComposeUiTest.() -> Unit) = runComposeUiTest {
        setContent { ParrotTheme(EmberMode.Night) { Column { content() } } }
        checks()
    }

    private val isSelectableGroup = SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup)
    private fun hasRole(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    @Test
    fun highlightSwatchesAreNamedRadioButtonsInAGroup() = render({
        HighlightColorSwatches(
            title = "Highlight color",
            presets = listOf(0x80FFEB3B.toInt(), 0x8081C784.toInt(), 0x12345678),
            selectedColor = 0x8081C784.toInt(),
            onColorSelected = {},
        )
    }) {
        onNodeWithContentDescription("Yellow").assert(hasRole(Role.RadioButton)).assertIsNotSelected()
        onNodeWithContentDescription("Green").assertIsSelected()
        onNodeWithContentDescription("Color 3").assertIsNotSelected() // not a known preset: named by position
        onNodeWithContentDescription("Custom color").assert(hasRole(Role.RadioButton)).assertIsNotSelected()
        // The check mark no longer repeats "Selected" on top of the selected state.
        onAllNodesWithContentDescriptionSelected().assertCountEquals(0)
        onNode(isSelectableGroup).assertExists()
    }

    @Test
    fun einkSwatchesOfferGrayscalePresetsWithoutTheColorPicker() = runComposeUiTest {
        val lightGray = 0xFFE0E0E0.toInt()
        var chosenColor: Int? = null
        setContent {
            ParrotTheme(EmberMode.Eink) {
                HighlightColorSwatches(
                    title = "Highlight color",
                    presets = listOf(lightGray, 0xFF404040.toInt()),
                    selectedColor = 0x80FFEB3B.toInt(),
                    onColorSelected = { chosenColor = it },
                )
            }
        }
        onNodeWithContentDescription("Custom color").assertDoesNotExist()
        onNodeWithContentDescription("Lightest gray").performClick()
        runOnIdle { assertEquals(lightGray, chosenColor) }
    }

    private fun ComposeUiTest.onAllNodesWithContentDescriptionSelected() =
        onAllNodes(hasContentDescription("Selected"), useUnmergedTree = true)

    @Test
    fun segmentedPillIsAGroupOfRadioButtons() = render({
        SegmentedPill(options = listOf("Left", "Justify"), selected = "Justify", label = { it }, onSelected = {})
    }) {
        onNodeWithText("Left").assert(hasRole(Role.RadioButton)).assertIsNotSelected()
        onNodeWithText("Justify").assertIsSelected()
        onNode(isSelectableGroup).assertExists()
    }

    @Test
    fun tabRowTabsAreSelectableTabsInAGroup() = render({
        ReaderTabRow(
            tabs = listOf(ReaderSettingsTab.TEXT to "Text", ReaderSettingsTab.PAGE to "Page"),
            selected = ReaderSettingsTab.PAGE,
            onSelected = {},
        )
    }) {
        onNodeWithText("Text").assert(hasRole(Role.Tab)).assertIsNotSelected()
        onNodeWithText("Page").assertIsSelected()
        onNode(isSelectableGroup).assertExists()
    }

    @Test
    fun pageColorTilesReadTheirNameOnly() = render({
        PageColorTiles(
            selected = ReaderThemeUiModel.SEPIA,
            enabledThemes = ReaderThemeUiModel.entries.toSet(),
            onSelected = {},
        )
    }) {
        onNode(hasText("Sepia")).assertIsSelected().assert(hasRole(Role.RadioButton))
        // The "Aa" sample is not read out.
        onAllNodesWithText("Aa").assertCountEquals(0)
        onNode(isSelectableGroup).assertExists()
    }

    @Test
    fun stepperValueIsAnnouncedAndButtonsAreNamed() = render({
        StepperRow(title = "Margins", value = "16", hint = null, onDecrease = {}, onIncrease = {})
    }) {
        onNodeWithText("16").assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        onNode(hasContentDescription("Decrease Margins")).assert(hasRole(Role.Button))
        onNode(hasContentDescription("Increase Margins")).assert(hasRole(Role.Button))
    }

    // QA-BUG-2299 2350 2398: colour, size and font first; the rarer text options sit behind one row.
    @Test
    fun textTabHidesBoldnessUntilMoreTextOptionsIsOpened() = render({
        TextTab(viewState = SettingsViewState(), intentDispatcher = com.retro99.base.ui.IntentDispatcher {}, onAddFont = {})
    }) {
        onNodeWithText("Page color").assertExists()
        onNodeWithText("Text size").assertExists()
        onAllNodesWithText("Boldness").assertCountEquals(0)
        onAllNodesWithText("Simplify text styles").assertCountEquals(0)
        onNodeWithText("More text options").performClick()
        onNodeWithText("Boldness").assertExists()
    }

    // Round 2: the row says whether it is open.
    @Test
    fun moreTextOptionsSaysCollapsedThenExpanded() = render({
        TextTab(viewState = SettingsViewState(), intentDispatcher = com.retro99.base.ui.IntentDispatcher {}, onAddFont = {})
    }) {
        val state = { text: String -> SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text) }
        onNodeWithText("More text options").assert(state("Collapsed")).performClick()
        onNodeWithText("More text options").assert(state("Expanded"))
    }

    // QA-BUG-2300: the text size buttons are 48dp.
    @Test
    fun stepperButtonsAre48dp() = render({
        StepperRow(title = "Text size", value = "100%", hint = null, onDecrease = {}, onIncrease = {})
    }) {
        onNode(hasContentDescription("Decrease Text size")).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
    }

    // QA-BUG-2299: four tabs, the first being Text.
    @Test
    fun fourTabsAreSelectableTabs() = render({
        ReaderTabRow(
            tabs = listOf(
                ReaderSettingsTab.TEXT to "Text", ReaderSettingsTab.PAGE to "Page",
                ReaderSettingsTab.READ_ALOUD to "Listen", ReaderSettingsTab.WORDS to "Words",
            ),
            selected = ReaderSettingsTab.TEXT,
            onSelected = {},
        )
    }) {
        onAllNodes(hasRole(Role.Tab)).assertCountEquals(4)
        onNodeWithText("Text").assertIsSelected()
        onNodeWithText("Words").assertIsNotSelected()
    }
}
