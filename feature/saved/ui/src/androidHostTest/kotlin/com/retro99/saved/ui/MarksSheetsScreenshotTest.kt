package com.retro99.saved.ui

import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.sharing.FileSharer
import com.retro99.base.ui.testing.captureWindow
import com.retro99.dictionary.DictionaryEntry
import com.retro99.dictionary.DictionaryGroup
import com.retro99.dictionary.DictionarySense
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.saved.domain.SavedItemsExport
import com.retro99.saved.domain.model.HighlightColor
import com.retro99.saved.domain.model.SavedBookRef
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.domain.model.SavedItemType
import com.retro99.saved.domain.model.SavedLocation
import com.retro99.saved.domain.model.TextAnchor
import kotlin.time.Instant
import com.retro99.saved.domain.readwise.ReadwiseLocal
import com.retro99.saved.ui.dictionary.DictionaryAttributionSheet
import com.retro99.saved.ui.dictionary.DictionaryEntrySheet
import com.retro99.saved.ui.dictionary.LookupOption
import com.retro99.saved.ui.dictionary.OptionSheet
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The sheets of QA-BUG-2339 2341 2342 2343 in Night, as the approved reader.html AFTER draws them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class MarksSheetsScreenshotTest {
    @Before
    fun openKoin() {
        startKoin {
            modules(module {
                single<Analytics> { RecordingAnalytics() }
                single<Preferences> { InMemoryPreferences() }
                single { fakeReadwiseService(ReadwiseLocal(connected = false)) }
                single<FileSharer> { object : FileSharer {
                    override fun shareFile(filePath: String, mimeType: String, title: String?) = Unit
                    override fun shareText(text: String, title: String?) = Unit
                    override fun shareTextAsFile(fileName: String, text: String, mimeType: String, title: String?) = Unit
                    override suspend fun saveImage(fileName: String, png: ByteArray) = Unit
                    override fun shareImage(fileName: String, png: ByteArray, text: String, title: String?) = Unit
                } }
            })
        }
    }

    @After
    fun closeKoin() = stopKoin()

    private fun phone(screen: String, content: @androidx.compose.runtime.Composable () -> Unit) =
        captureWindow(screen, "phone", "w411dp-h891dp-port-xxhdpi", EmberMode.Night, content = content)

    private fun highlight(id: String) = SavedItem(
        id = id,
        book = SavedBookRef(key = "library:1", uuid = "u1", title = "Alice's Adventures in Wonderland", author = null),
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

    @Test fun exportSheetOpensOnThreeCards() = phone("ExportSheetCards") {
        HighlightExportSheet(
            SavedItemsExport.BookNotes("Alice's Adventures in Wonderland", null, listOf(highlight("h1"), highlight("h2"), highlight("h3"))),
            null, { _, _ -> }, {},
        )
    }

    private val lookupOptions = listOf(
        LookupOption("parrot", "Parrot’s dictionary", "English, offline. Look up in… opens other apps."),
        LookupOption("ask", "Ask each time", "Look up in… lists the apps that can define a word."),
        LookupOption("app:a", "Ask ChatGPT", "ChatGPT", iconId = "process:a/b"),
        LookupOption("app:c", "Aard", null, iconId = "process:c/d"),
        LookupOption("app:e", "Translate", "Google Translate", iconId = "process:e/f"),
    )

    @Test fun lookupWithSheetGroupsRowsInTwoCards() = phone("LookupWithSheet") { OptionSheet("Look up words with", lookupOptions, selected = "app:a", onPick = {}) }

    @Test fun lookupWithSheetDay() =
        captureWindow("LookupWithSheet", "phone", "w411dp-h891dp-port-xxhdpi", EmberMode.Day) { OptionSheet("Look up words with", lookupOptions, selected = "parrot", onPick = {}) }

    @Test fun lookupWithSheetEink() =
        captureWindow("LookupWithSheet", "phone", "w411dp-h891dp-port-xxhdpi", EmberMode.Eink) { OptionSheet("Look up words with", lookupOptions, selected = "app:a", onPick = {}) }

    @Test fun dictionaryEntryHasAboutRowAndOneDone() = phone("DictionaryEntrySheet") {
        DictionaryEntrySheet(
            DictionaryEntry("again", "əˈɡen", listOf(DictionaryGroup("adverb", listOf(DictionarySense("another time; once more", "Say it again."))))),
            onDismiss = {}, onCopy = {},
        )
    }

    private fun fivePillEntry() = DictionaryEntry("again", "əˈɡen", listOf(DictionaryGroup("adverb", listOf(DictionarySense("another time; once more", "Say it again.")))))

    /** The word card of a saved word: Copy, Highlight, Save, Edit and Remove at once. */
    @Test fun dictionaryEntryWithFivePills() = phone("DictionaryEntryFivePills") {
        DictionaryEntrySheet(fivePillEntry(), onDismiss = {}, onCopy = {}, onHighlight = {}, onSave = {}, onEdit = {}, onDelete = {})
    }

    @Test fun dictionaryEntryWithFivePillsAtDoubleText() {
        org.robolectric.RuntimeEnvironment.setFontScale(2f)
        phone("DictionaryEntryFivePills_scale20") {
            DictionaryEntrySheet(fivePillEntry(), onDismiss = {}, onCopy = {}, onHighlight = {}, onSave = {}, onEdit = {}, onDelete = {})
        }
        org.robolectric.RuntimeEnvironment.setFontScale(1f)
    }

    @Test fun attributionIsPlainTextWithDone() = phone("DictionaryAttributionSheet") { DictionaryAttributionSheet(onDismiss = {}) }
}
