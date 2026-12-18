package com.retro99.saved.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.saved.domain.SavedItemsExport
import com.retro99.saved.domain.model.SavedSyncState
import com.retro99.saved.domain.readwise.ReadwiseLocal
import com.retro99.saved.ui.readwise.ReadwiseSendRow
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
import org.robolectric.annotation.GraphicsMode
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * QA-BUG-0441 round 3: at a normal phone width and font scale 1.0 the rows that now use
 * [WholeWordRow] and [EqualButtonsRow] must lay out as the old Row did: side by side, children
 * centred in the row (ReadwiseSendRow has a 64 dp minimum height).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-port-xhdpi")
class WholeWordRowNormalSizeTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val oldLocale = Locale.getDefault()

    @After
    fun reset() {
        Locale.setDefault(oldLocale)
        stopKoin()
    }

    private fun koin() {
        Locale.setDefault(Locale.ENGLISH)
        startKoin {
            modules(module {
                single<Analytics> { RecordingAnalytics() }
                single<Preferences> { InMemoryPreferences() }
                single { fakeReadwiseService(ReadwiseLocal(connected = false)) }
            })
        }
    }

    private fun bounds(text: String): Rect = rule.onNodeWithText(text).fetchSemanticsNode().boundsInRoot
    private fun tag(tag: String): Rect = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
    private val px1 = 1f

    @Test
    fun readwiseRowCentresItsTextAndButtonInTheMinimumHeight() {
        koin()
        rule.setContent { ParrotTheme(EmberMode.Day) { Box(Modifier.width(360.dp)) { ReadwiseSendRow(emptyList(), true, {}, {}) } } }
        rule.waitForIdle()
        val rowCentre = with(rule.density) { 32.dp.toPx() }
        val button = bounds("Connect")
        val title = bounds("Send to Readwise")
        val meta = bounds("Not connected")
        assertEquals(rowCentre, button.center.y, px1, "button centre ${button.center.y}")
        assertEquals(rowCentre, (title.top + meta.bottom) / 2, px1, "text block centre")
        assertTrue(button.left >= meta.right, "button is beside the text")
        assertEquals(with(rule.density) { 360.dp.toPx() }, button.right, px1)
    }

    /** The old layout, written out: a Row with a weight(1f) start, a 12 dp gap and the end content. */
    @Composable
    private fun OldRow(prefix: String, min: androidx.compose.ui.unit.Dp) {
        Row(Modifier.fillMaxWidth().heightIn(min = min).testTag("$prefix-row"), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).testTag("$prefix-start")) { androidx.compose.foundation.text.BasicText("Sign in to sync across devices") }
            Spacer(Modifier.width(12.dp))
            Box(Modifier.testTag("$prefix-end")) { Box(Modifier.width(90.dp).height(48.dp)) }
        }
    }

    @Composable
    private fun NewRow(prefix: String, min: androidx.compose.ui.unit.Dp) {
        WholeWordRow(Modifier.fillMaxWidth().heightIn(min = min).testTag("$prefix-row"),
            start = { Box(Modifier.testTag("$prefix-start")) { androidx.compose.foundation.text.BasicText("Sign in to sync across devices") } },
            end = { Box(Modifier.testTag("$prefix-end")) { Box(Modifier.width(90.dp).height(48.dp)) } })
    }

    @Test
    fun newRowGivesTheOldRowsBoundsWithAndWithoutAMinimumHeight() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                Column(Modifier.width(360.dp)) {
                    OldRow("o64", 64.dp); NewRow("n64", 64.dp)
                    OldRow("o0", 0.dp); NewRow("n0", 0.dp)
                }
            }
        }
        rule.waitForIdle()
        for (m in listOf("64", "0")) {
            val orow = tag("o$m-row"); val nrow = tag("n$m-row")
            for (part in listOf("row", "end")) {
                val o = tag("o$m-$part"); val n = tag("n$m-$part")
                assertEquals(o.top - orow.top, n.top - nrow.top, px1, "$m $part top")
                assertEquals(o.left, n.left, px1, "$m $part left")
                assertEquals(o.height, n.height, px1, "$m $part height")
            }
            // The start's width differs only in being bounded; its text position must match.
            val o = tag("o$m-start"); val n = tag("n$m-start")
            assertEquals(o.top - orow.top, n.top - nrow.top, px1, "$m start top")
            assertEquals(o.left, n.left, px1, "$m start left")
        }
    }

    @Test
    fun footerStaysOnOneRowWithEditAndExportRightAndCentred() {
        koin()
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                Box(Modifier.width(360.dp)) {
                    SavedFooter(SavedSyncState.SignedOut, isEditing = false, canEdit = true, onToggleEdit = {}, onExport = {}, onSignIn = {})
                }
            }
        }
        rule.waitForIdle()
        val text = bounds("Sign in to sync across devices"); val edit = bounds("Edit"); val export = bounds("Export")
        assertTrue(text.right <= edit.left && edit.right <= export.left, "text, Edit, Export in one line")
        assertEquals(text.center.y, edit.center.y, 2f, "Edit centred against the text")
        assertEquals(edit.center.y, export.center.y, px1)
        assertEquals(with(rule.density) { (360 - 16).dp.toPx() }, export.right, 2f)
    }

    @Test
    fun exportSheetSaveAndShareSitSideBySideAtEqualWidthTwelveDpApart() {
        koin()
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                Box(Modifier.width(360.dp)) {
                    HighlightExportSheet(SavedItemsExport.BookNotes("Book", null, emptyList()), null, { _, _ -> }, {})
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("More formats").performScrollTo().performClick()
        rule.onNodeWithText("Save to file").performScrollTo()
        val save = bounds("Save to file")
        val share = bounds("Share")
        assertEquals(save.top, share.top, px1)
        assertEquals(save.width, share.width, px1)
        assertEquals(save.right + with(rule.density) { 12.dp.toPx() }, share.left, px1)
    }

    @Test
    fun equalButtonsRowGivesTheOldTwoWeightRowsBounds() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                Column(Modifier.width(360.dp)) {
                    Row(Modifier.fillMaxWidth().testTag("o-row"), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.weight(1f).height(48.dp).testTag("o-a")); Box(Modifier.weight(1f).height(48.dp).testTag("o-b"))
                    }
                    EqualButtonsRow(Modifier.fillMaxWidth().testTag("n-row"),
                        first = { Box(it.height(48.dp).testTag("n-a")) }, second = { Box(it.height(48.dp).testTag("n-b")) })
                }
            }
        }
        rule.waitForIdle()
        for (p in listOf("a", "b")) {
            val o = tag("o-$p"); val n = tag("n-$p")
            val orow = tag("o-row"); val nrow = tag("n-row")
            assertEquals(o.left, n.left, px1, "$p left"); assertEquals(o.width, n.width, px1, "$p width")
            assertEquals(o.top - orow.top, n.top - nrow.top, px1, "$p top"); assertEquals(o.height, n.height, px1, "$p height")
        }
    }
}
