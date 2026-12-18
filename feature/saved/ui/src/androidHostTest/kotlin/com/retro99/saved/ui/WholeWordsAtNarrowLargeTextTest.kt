package com.retro99.saved.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.performClick
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.saved.domain.model.SavedSyncState
import com.retro99.saved.domain.readwise.ReadwiseLocal
import com.retro99.saved.ui.readwise.ReadwiseSendRow
import resources.translations.saved_export_save
import resources.translations.saved_export_share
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
import java.util.Locale
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import kotlin.test.assertEquals
import androidx.compose.ui.test.performScrollTo
import kotlin.test.assertTrue
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.height
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.test.onNodeWithText

/**
 * QA-BUG-0441: on a 320 dp screen at 1.3x text, the Notes bottom bar and the Readwise row broke
 * words ("geräteübergrei/fend", "Readwi/se"). Every line of their text must end at a word edge.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class WholeWordsAtNarrowLargeTextTest {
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

    private fun check(language: String, rtl: Boolean = false) {
        Locale.setDefault(Locale.forLanguageTag(language))
        startKoin { modules(module { single { fakeReadwiseService(ReadwiseLocal(connected = false)) } }) }
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.3f)) {
                    CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides
                        if (rtl) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr) {
                    androidx.compose.foundation.layout.Column(Modifier.width(320.dp)) {
                        SavedFooter(SavedSyncState.SignedOut, isEditing = false, canEdit = true, onToggleEdit = {}, onExport = {}, onSignIn = {})
                        ReadwiseSendRow(emptyList(), allBooks = true, onConnect = {}, onNotice = {})
                        // The export sheet's Save and Share (HighlightExportSheet, AnkiDeckPanel).
                        EqualButtonsRow(Modifier.padding(horizontal = 24.dp),
                            first = { m -> com.retro99.base.ui.compose.EmberButton(org.jetbrains.compose.resources.stringResource(com.retro99.translations.StringRes.saved_export_save), onClick = {}, modifier = m) },
                            second = { m -> com.retro99.base.ui.compose.EmberButton(org.jetbrains.compose.resources.stringResource(com.retro99.translations.StringRes.saved_export_share), onClick = {}, modifier = m) })
                    }
                    }
                }
            }
        }
        rule.waitForIdle()
        val checked = assertWholeWords(language)
        if (language == "de") assertStacked("Melde dich an, um geräteübergreifend zu synchronisieren", "Bearbeiten")
        assertEquals(8, checked, "[$language] texts checked: sync line, Edit, Export, Readwise title, status, button, Save, Share")
    }

    private fun assertWholeWords(language: String): Int {
        var checked = 0
        for (node in rule.onAllNodes(androidx.compose.ui.test.isRoot()).fetchSemanticsNodes().flatMap { all(it) }) {
            val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") ?: continue
            val results = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
            val layout = results.firstOrNull()
            assertTrue(layout != null, "[$language] \"$text\" has no text layout to check")
            for (line in 0 until layout.lineCount - 1) {
                val end = layout.getLineEnd(line, visibleEnd = false)
                // A line may end after a space or before one, or after a hyphen that is in the source text itself.
                assertTrue(text[end - 1].isWhitespace() || text[end].isWhitespace() || text[end - 1] == '-',
                    "[$language] \"$text\" breaks inside a word at $end")
            }
            checked++
        }
        return checked
    }

    /** The real export sheet (QA-BUG-2070), every locale, inside its own scroll column. */
    private fun checkSheet(language: String) {
        Locale.setDefault(Locale.forLanguageTag(language))
        val preferences = com.retro99.preferences.testing.InMemoryPreferences()
        startKoin {
            modules(module {
                single<com.retro99.analytics.api.Analytics> { com.retro99.analytics.testing.RecordingAnalytics() }
                single<com.retro99.preferences.api.Preferences> { preferences }
                single { fakeReadwiseService(ReadwiseLocal(connected = false)) }
            })
        }
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.3f)) {
                    androidx.compose.foundation.layout.Box(Modifier.width(320.dp)) {
                        com.retro99.saved.ui.HighlightExportSheet(
                            thisBook = com.retro99.saved.domain.SavedItemsExport.BookNotes("Book", null, emptyList()),
                            allBooks = null, onExport = { _, _ -> }, onDismiss = {},
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
        val folded = assertWholeWords(language)
        // The older formats sit behind "More formats": open it and check them too (17 texts in all: the 7 folded ones and the ten older formats; it was 13 before the three action cards).
        rule.onNode(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription))
            .performClick()
        rule.waitForIdle()
        assertEquals(7, folded, "[$language] texts in the folded export sheet")
        assertEquals(17, assertWholeWords(language), "[$language] texts in the export sheet with More formats open")
    }

    @Test fun exportSheetGerman() = checkSheet("de")
    @Test fun exportSheetFrench() = checkSheet("fr")
    @Test fun exportSheetPortuguese() = checkSheet("pt")
    @Test fun exportSheetSpanish() = checkSheet("es")
    @Test fun exportSheetItalian() = checkSheet("it")
    @Test fun exportSheetEnglish() = checkSheet("en")

    private fun germanAt(widthDp: Int, scale: Float, content: @androidx.compose.runtime.Composable () -> Unit) {
        Locale.setDefault(Locale.GERMAN)
        startKoin { modules(module {
            single<com.retro99.analytics.api.Analytics> { com.retro99.analytics.testing.RecordingAnalytics() }
            single<com.retro99.preferences.api.Preferences> { com.retro99.preferences.testing.InMemoryPreferences() }
            single { fakeReadwiseService(ReadwiseLocal(connected = false)) }
        }) }
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                    androidx.compose.foundation.layout.Box(Modifier.wrapContentSize(Alignment.TopStart).width(widthDp.dp)) { content() }
                }
            }
        }
        rule.waitForIdle()
    }

    // Robolectric's font is narrower than the device's, so the Readwise row stacks here at 280 dp and 1.5x.
    @Test
    fun readwiseRowStacksAt280dpAnd1_5x() {
        germanAt(280, 1.5f) { ReadwiseSendRow(emptyList(), allBooks = true, onConnect = {}, onNotice = {}) }
        assertStacked("Nicht verbunden", "Verbinden")
        assertEquals(3, assertWholeWords("de"), "Readwise title, status, button")
    }

    // The export sheet is a window (its width is the screen's, whatever a Box says), so its Save and Share buttons are
    // checked in the same EqualButtonsRow with the real German labels at 200 dp and 2x: they stack.
    @Test
    fun saveAndShareStackAt200dpAnd2x() {
        germanAt(200, 2f) {
            EqualButtonsRow(Modifier.fillMaxWidth(),
                first = { EmberButton("In Datei speichern", onClick = {}, style = EmberButtonStyle.Soft, modifier = it) },
                second = { EmberButton("Teilen", onClick = {}, modifier = it) })
        }
        assertStacked("In Datei speichern", "Teilen")
    }

    /** [below] sits under [above] with at least 8 dp between: the row dropped its buttons instead of squeezing the text. */
    private fun assertStacked(above: String, below: String) {
        val a = rule.onNodeWithText(above).fetchSemanticsNode().boundsInRoot
        val b = rule.onNodeWithText(below).fetchSemanticsNode().boundsInRoot
        val gap = with(rule.density) { 8.dp.toPx() }
        assertTrue(b.top >= a.bottom + gap - 1f, "\"$below\" top ${b.top} is not 8 dp under \"$above\" bottom ${a.bottom} (above $a, below $b)")
    }

    @Test
    fun noEndContentGivesTheTextTheFullWidth() {
        var width = 0
        rule.setContent {
            WholeWordRow(Modifier.width(320.dp), start = { androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().height(10.dp).onSizeChanged { width = it.width }) }, end = {})
        }
        rule.waitForIdle()
        assertEquals(with(rule.density) { 320.dp.roundToPx() }, width)
    }

    @Test fun germanRightToLeft() = check("de", rtl = true)

    private fun all(n: androidx.compose.ui.semantics.SemanticsNode): List<androidx.compose.ui.semantics.SemanticsNode> =
        listOf(n) + n.children.flatMap { all(it) }

    @Test fun german() = check("de")
    @Test fun english() = check("en")
    @Test fun spanish() = check("es")
    @Test fun french() = check("fr")
    @Test fun italian() = check("it")
    @Test fun portuguese() = check("pt")
}
