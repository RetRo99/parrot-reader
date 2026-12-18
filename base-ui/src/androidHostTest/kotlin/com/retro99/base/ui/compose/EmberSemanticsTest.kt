package com.retro99.base.ui.compose

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What TalkBack reads from each shared control: role, name, state, headings, and touch size. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EmberSemanticsTest {
    // A library module has no manifest entry for ComponentActivity; register it before the compose rule starts it.
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show(mode: EmberMode = EmberMode.Night, content: @Composable () -> Unit) =
        compose.setContent { ParrotTheme(mode) { content() } }

    private fun hasRole(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    private fun SemanticsNodeInteraction.assertAtLeast48dpTall() = apply {
        val height = getBoundsInRoot().let { it.bottom - it.top }
        assertTrue("height $height", height >= 48.dp)
    }

    @Test
    fun buttonIsANamedButtonThatSaysWhenDisabled() {
        show {
            Column {
                EmberButton("Save", {}, compact = true)
                EmberButton("Off", {}, enabled = false, style = EmberButtonStyle.Text)
            }
        }
        compose.onNode(hasText("Save")).assert(hasRole(Role.Button)).assertIsEnabled().assertAtLeast48dpTall()
        compose.onNode(hasText("Off")).assert(hasRole(Role.Button)).assertIsNotEnabled().assertAtLeast48dpTall()
    }

    @Test
    fun switchRowIsOneSwitchThatSaysOnOrOff() {
        var on by mutableStateOf(false)
        show { EmberSwitchRow("Wi-Fi only", "Downloads wait for Wi-Fi", on, { on = it }) }
        val row = compose.onNode(hasText("Wi-Fi only"))
        row.assert(hasRole(Role.Switch)).assertIsOff().assertAtLeast48dpTall()
        row.assert(hasText("Downloads wait for Wi-Fi")) // title and subtitle read as one item
        row.performClick()
        row.assertIsOn()
        assertTrue(on)
    }

    @Test
    fun settingRowWithClickIsAButton() {
        show { EmberSettingRow("Servers", "2 connected", onClick = {}, trailing = { EmberChevron() }) }
        compose.onNode(hasText("Servers")).assert(hasRole(Role.Button)).assertAtLeast48dpTall()
    }

    @Test
    fun settingRowWithoutClickReadsAsOneItem() {
        show { EmberSettingRow("Signed in as", "reader@example.com") }
        compose.onNode(hasText("Signed in as") and hasText("reader@example.com")).assertExists()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h800dp-mdpi")
    fun settingRowLongGermanStatusKeepsTitleUsableAt320dpAndLargeFont() {
        show {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.3f)) {
                EmberGroupCard(Modifier.width(320.dp)) {
                    EmberSettingRow(
                        "KOReader-Synchronisierung", "Lesefortschritt synchronisieren",
                        icon = Icons.Default.Search,
                        trailing = { Row { Text("Nicht verbunden", fontSize = 14.sp); EmberChevron() } },
                    )
                }
            }
        }
        val title = compose.onNode(hasText("KOReader-Synchronisierung"), useUnmergedTree = true).getBoundsInRoot()
        val titleWidth = title.right - title.left
        assertTrue("Title must keep at least 160 dp at 320 dp and font scale 1.3; was $titleWidth", titleWidth >= 160.dp)
        val status = compose.onNode(hasText("Nicht verbunden"), useUnmergedTree = true).getBoundsInRoot()
        val subtitle = compose.onNode(hasText("Lesefortschritt synchronisieren"), useUnmergedTree = true).getBoundsInRoot()
        assertTrue("Long status must sit below the subtitle", status.top >= subtitle.bottom)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h800dp-mdpi")
    fun settingRowPortugueseStatusSitsBelowTitleAt320dpAndLargeFont() {
        show {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.3f)) {
                EmberGroupCard(Modifier.width(320.dp)) {
                    EmberSettingRow("Diagnóstico", null, icon = Icons.Default.Search, trailing = {
                        Text("Desativado", fontSize = 14.sp)
                        EmberChevron()
                    })
                }
            }
        }
        val title = compose.onNode(hasText("Diagnóstico"), useUnmergedTree = true).getBoundsInRoot()
        val status = compose.onNode(hasText("Desativado"), useUnmergedTree = true).getBoundsInRoot()
        assertTrue("Title must keep a usable width", title.right - title.left >= 90.dp)
        assertTrue("Status must sit below the title", status.top >= title.bottom)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w600dp-h800dp-mdpi")
    fun settingRowShortStatusStaysBesideTitleWhenItFits() {
        show {
            EmberSettingRow("Hardcover", null, modifier = Modifier.width(600.dp), trailing = {
                Text("Connected", fontSize = 14.sp)
                EmberChevron()
            })
        }
        val title = compose.onNode(hasText("Hardcover"), useUnmergedTree = true).getBoundsInRoot()
        val status = compose.onNode(hasText("Connected"), useUnmergedTree = true).getBoundsInRoot()
        assertTrue("Status must remain beside the title", status.left >= title.right && status.top < title.bottom)
    }

    @Test
    fun segmentedIsASelectableGroupOfRadioButtons() {
        var picked by mutableStateOf("Rows")
        show { EmberSegmented(listOf("Rows", "Cards"), picked, { it }, { picked = it }) }
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))
            .onChildren().assertCountEquals(2)
        compose.onNode(hasText("Rows")).assert(hasRole(Role.RadioButton)).assertIsSelected()
        compose.onNode(hasText("Cards")).assert(hasRole(Role.RadioButton)).assertIsNotSelected().performClick()
        compose.onNode(hasText("Cards")).assertIsSelected()
    }

    @Test
    fun disabledSegmentedIsDimmedAndSaysDisabled() {
        // QA-BUG-0294: a disabled choice looked as usable as an enabled one.
        assertEquals(1f, emberDisabledAlpha(enabled = true), 0f)
        assertTrue(emberDisabledAlpha(enabled = false) < 1f)
        show { EmberSegmented(listOf("Rows", "Cards"), "Rows", { it }, {}, enabled = false) }
        compose.onNode(hasText("Cards")).assert(hasRole(Role.RadioButton)).assertIsNotEnabled()
        compose.onNode(hasText("Rows")).assertIsNotEnabled()
    }

    @Test
    fun stepperButtonsAreNamedAndSayWhenDisabled() {
        var speed by mutableStateOf(1.9f)
        show { EmberStepper("Speed", "$speed×", canDecrease = true, canIncrease = speed < 2f, onDecrease = {}, onIncrease = { speed = 2.0f }) }
        // Opening says nothing: the value is not live until a button changes it.
        compose.onNode(hasText("Speed") and hasText("1.9×"))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
        compose.onNode(hasContentDescription("Increase")).performClick()
        compose.onNode(hasContentDescription("Decrease")).assert(hasRole(Role.Button)).assertIsEnabled().assertAtLeast48dpTall()
        compose.onNode(hasContentDescription("Increase")).assert(hasRole(Role.Button)).assertIsNotEnabled()
        compose.onAllNodes(hasText("−") or hasText("+")).assertCountEquals(0)
        // Label and value are one item that is read again when the value changes.
        compose.onNode(hasText("Speed") and hasText("2.0×"))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
    }

    @Test
    fun topBarBackIsNamedAndTitleIsAHeading() {
        show { EmberTopBar("Settings", onBack = {}) }
        compose.onNode(hasContentDescription("Back")).assert(hasRole(Role.Button)).assertAtLeast48dpTall()
        compose.onNode(hasText("Settings")).assert(isHeading())
    }

    @Test
    fun sectionTitlesAreHeadings() {
        show {
            Column {
                EmberSectionHeader("Reading")
                EmberSectionLabel("Sort by")
                EmberEmptyState("No books yet", "Add a book to start.")
            }
        }
        compose.onNode(hasText("Reading")).assert(isHeading())
        compose.onNode(hasText("Sort by")).assert(isHeading())
        compose.onNode(hasText("No books yet")).assert(isHeading())
    }

    @Test
    fun dialogTitleIsAHeading() {
        show {
            EmberDialog(
                onDismissRequest = {},
                title = "Remove book?",
                actions = listOf(EmberDialogAction("Cancel", onClick = {})),
            )
        }
        compose.onNode(hasText("Remove book?")).assert(isHeading())
        compose.onNode(hasText("Cancel")).assert(hasRole(Role.Button)).assertAtLeast48dpTall()
    }

    @Test
    fun einkSheetCanBeClosedByTalkBack() {
        var closed = false
        show(EmberMode.Eink) { EmberBottomSheet(onDismiss = { closed = true }) { EmberDialogBody("Sheet body") } }
        compose.onNode(hasContentDescription("Close")).performSemanticsAction(SemanticsActions.Dismiss)
        assertTrue(closed)
    }

    // QA-BUG-0319: the handle is named "Close" but only the accessibility action closed it; a finger tap did nothing.
    @Test
    fun sheetHandleNamedCloseClosesTheSheetOnATouchTap() {
        var closed = false
        show { EmberBottomSheet(onDismiss = { closed = true }) { EmberDialogBody("Sheet body") } }
        compose.onNode(hasContentDescription("Close")).performClick()
        assertTrue(closed)
    }

    @Test
    fun einkSheetHandleNamedCloseClosesTheSheetOnATouchTap() {
        var closed = false
        show(EmberMode.Eink) { EmberBottomSheet(onDismiss = { closed = true }) { EmberDialogBody("Sheet body") } }
        compose.onNode(hasContentDescription("Close")).performClick()
        assertTrue(closed)
    }

    @Test
    fun fieldIsNamedByItsLabelAndExposesItsError() {
        show { EmberTextField("", {}, label = "Server address", isError = true, errorText = "Enter an address") }
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetText))
            .assert(hasContentDescription("Server address"))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, "Enter an address"))
            .assertAtLeast48dpTall()
        compose.onNode(hasText("Enter an address")).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
    }

    @Test
    fun errorMessageBoxIsALiveRegion() {
        show { EmberMessageBox("Try again later.", title = "Can’t reach the server.", isError = true) }
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion), useUnmergedTree = true)
            .assertExists()
    }

    @Test
    fun chipSaysSelected() {
        show { EmberChip("Unread", selected = true, onClick = {}) }
        compose.onNode(hasText("Unread")).assert(hasRole(Role.Checkbox)).assertIsSelected()
    }

    @Test
    fun progressBarExposesItsProgress() {
        show { EmberProgress(0.25f, 4.dp, Modifier.width(100.dp)) }
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(0.25f, 0f..1f)))
    }

    @Test
    fun progressBarSaysItsProgressAsAPercentageNotAFraction() {
        show { EmberProgress(0.022409f, 4.dp, Modifier.width(100.dp)) }
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "2%"))
    }

    @Test
    fun snackbarHostSpeaksTheMessageThroughTheAnnouncer() {
        val spoken = mutableListOf<String>()
        val state = androidx.compose.material3.SnackbarHostState()
        show { EmberSnackbarHost(state, announce = { spoken += it }) }
        compose.runOnUiThread { kotlinx.coroutines.MainScope().launch { state.showSnackbar("Could not add this file") } }
        compose.waitForIdle()
        assertEquals(listOf("Could not add this file"), spoken)
    }

    @Test
    fun tooltipIconButtonIsANamed48dpButton() {
        show { TooltipIconButton("Search", Icons.Default.Search, {}) }
        compose.onNode(hasContentDescription("Search")).assert(hasRole(Role.Button)).assertAtLeast48dpTall()
            .getBoundsInRoot().let { assertEquals(48.dp, it.right - it.left) }
    }

    @Test
    fun coverFallbackInitialsAreNotRead() {
        show { EmberCover(data = null, cacheKey = null, contentDescription = "Moby Dick", modifier = Modifier.width(60.dp)) }
        compose.onAllNodes(hasText("MD"), useUnmergedTree = true).assertCountEquals(0)
    }
}
