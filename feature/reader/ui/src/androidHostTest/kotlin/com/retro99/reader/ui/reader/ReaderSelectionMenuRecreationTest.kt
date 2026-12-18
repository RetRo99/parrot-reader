package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performScrollTo
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.GuideEvents
import com.retro99.base.ui.compose.LocalGuideEvents
import com.retro99.base.ui.compose.NoGuideEvents
import com.retro99.base.ui.lookup.AndroidTextHandoff
import com.retro99.base.ui.testing.Frame
import com.retro99.base.ui.translate.NoSentenceTranslator
import com.retro99.books.domain.model.BookType
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.reader.ui.di.ReaderScope
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.navigator.BookController
import com.retro99.reader.ui.navigator.PageRect
import com.retro99.reader.ui.navigator.PageSize
import com.retro99.reader.ui.navigator.PageText
import com.retro99.reader.ui.publication.PublicationState
import com.retro99.reader.ui.reader.saved.ReaderSavedState
import com.retro99.reader.ui.reader.saved.ReaderTextSelection
import com.retro99.reader.ui.reader.saved.ReaderSavedTranslationTest.Reader
import com.retro99.reader.ui.recap.ReaderRecapViewModel
import com.retro99.saved.ui.dictionary.LookupPlatform
import com.retro99.saved.ui.dictionary.LookupSettings
import com.retro99.saved.ui.dictionary.TranslationPlatform
import com.retro99.saved.ui.selection.SelectionMenuSettings
import com.retro99.saved.ui.selection.SelectionOpening
import com.retro99.saved.ui.selection.SelectionShortcut
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.koin.core.logger.Level
import org.koin.mp.KoinPlatform
import org.koin.mp.KoinPlatform.getKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderSelectionMenuRecreationTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()
    private val preferences = InMemoryPreferences()
    private val settings = SelectionMenuSettings(preferences)

    @Before fun koin() {
        KoinPlatform.startKoin(emptyList(), Level.NONE)
        getKoin().createScope<ReaderScope>("book").declare<BookController>(NoBook)
        getKoin().declare(ReaderRecapViewModel("book", NoRecaps, NoRecapSettings, NoDismissals, RecordingAnalytics()))
        getKoin().declare(settings)
        getKoin().declare(LookupSettings(preferences))
        getKoin().declare(LookupPlatform(AndroidTextHandoff(RuntimeEnvironment.getApplication())))
        getKoin().declare(TranslationPlatform(NoSentenceTranslator))
    }

    @After fun stop() = stopKoin()

    private suspend fun TestScope.select(reader: Reader, word: String) {
        reader.native = PageText(word, rect = PageRect(100.0, 180.0, 150.0, 200.0), viewport = PageSize(360.0, 640.0))
        reader.events.emit(true)
        runCurrent()
        advanceTimeBy(200)
        runCurrent()
    }

    @Test fun rotationKeepsAutosavedEditsAndTheNestedChooserUntilBack() = restore(freshOwner = false)
    @Test fun restoredEditorProtectsANewReaderOwnerUntilBack() = restore(freshOwner = true)

    @Test fun firstUseSelectionHintDoesNotCompeteWithAnActiveSelection() {
        var saved by mutableStateOf(ReaderSavedState())
        val position = PositionUiModel(null, "chapter.xhtml", "application/xhtml+xml", null, null, null, null, null, null)
        val view = ReaderViewState(bookType = BookType.EBOOK, bookUuid = "book",
            publicationState = PublicationState(publication = null, settings = ReaderSettingsUiModel(showProgressBar = true), position = position))
        val guide = object : GuideEvents by NoGuideEvents {
            @Composable override fun HintSlot(id: String) {
                if (id == "rd-highlight") Text("Selection gesture hint")
            }
        }
        rule.setContent {
            Frame(EmberMode.Day) {
                CompositionLocalProvider(LocalGuideEvents provides guide) {
                    ReaderOverlayContent("book", view.copy(saved = saved), IntentDispatcher { })
                }
            }
        }
        rule.onNodeWithText("Selection gesture hint").assertExists()
        rule.runOnIdle {
            saved = ReaderSavedState(selection = ReaderTextSelection(
                "chapter.xhtml", "application/xhtml+xml",
                PageText("word", rect = PageRect(100.0, 180.0, 150.0, 200.0)),
            ))
        }
        rule.onNodeWithText("More").assertExists()
        rule.onNodeWithText("Selection gesture hint").assertDoesNotExist()
    }

    private fun restore(freshOwner: Boolean) = runTest {
        fun startReader() = Reader(backgroundScope).also { it.startMenu(SelectionOpening.Menu) }
        var reader = startReader()
        runCurrent()
        select(reader, "word")
        var saved by mutableStateOf(reader.state)
        val position = PositionUiModel(null, "chapter.xhtml", "application/xhtml+xml", null, null, null, null, null, null)
        val view = ReaderViewState(bookType = BookType.EBOOK, bookUuid = "book",
            publicationState = PublicationState(publication = null, settings = ReaderSettingsUiModel(), position = position))
        val restoration = StateRestorationTester(rule)
        restoration.setContent {
            Frame(EmberMode.Day) {
                ReaderOverlayContent("book", view.copy(saved = saved), IntentDispatcher { intent ->
                    if (intent is ReaderIntent.Saved) {
                        reader.items.handle(intent.action)
                        saved = reader.state
                    }
                })
            }
        }
        fun tap(label: String) = rule.onNodeWithText(label).performScrollTo().performClick()
        // The native page takes pointer events under the overlay. Invoke its actual toolbar controls via
        // accessibility so this restoration test is independent of Robolectric's page viewport coordinates.
        rule.onNodeWithText("More").performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithText("Customize menu").performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithContentDescription("Remove Listen").performScrollTo().performClick()
        assertEquals(listOf(SelectionShortcut.Highlight, SelectionShortcut.Copy, SelectionShortcut.LookUp),
            settings.current.shortcuts)
        tap("More")
        tap("Share")
        tap("More")
        tap("Note")
        rule.onNodeWithText("Replace a shortcut").assertExists()

        if (freshOwner) {
            reader = startReader()
            runCurrent()
            select(reader, "word")
        }
        restoration.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("Replace a shortcut").assertExists()
        select(reader, "interrupted")
        assertEquals("the editor keeps the selection it opened from", "word", reader.state.selection?.text?.quote)
        tap("Copy")
        assertEquals(listOf(SelectionShortcut.Highlight, SelectionShortcut.Note, SelectionShortcut.LookUp, SelectionShortcut.Share),
            settings.current.shortcuts)
        rule.onNodeWithContentDescription("Back").performClick()
        select(reader, "after")
        assertEquals("the next native range is accepted", "after", reader.state.selection?.text?.quote)
    }
}
