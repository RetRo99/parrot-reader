package com.retro99.saved.ui

import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.sharing.FileSharer
import com.retro99.base.ui.testing.captureWindow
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
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * The Galaxy Z Fold 3's outer screen, 320 dp wide: the narrowest phone seen (fold-findings,
 * 2026-10-17). "Ember" was cut to "Embe" and "Remove…" wrapped there.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class SavedNarrowScreenshotTest {

    private val preferences = InMemoryPreferences().apply { rememberQuoteCardStyle(QuoteCardStyle.Ember) }

    @Before
    fun openKoin() {
        startKoin {
            modules(
                module {
                    single<Analytics> { RecordingAnalytics() }
                    single<Preferences> { preferences }
                    single<FileSharer> { NoSharing }
                },
            )
        }
    }

    @After
    fun closeKoin() = stopKoin()

    @Test
    fun quoteCardStylesKeepWholeLabels() = foldOuter("QuoteCardSheet") {
        QuoteCardSheetContent(quote = "again", title = "Alice's Adventures in Wonderland", author = "Lewis Carroll",
            coverUrl = null, coverKey = null, onDismiss = {}, clipRequest = null, customiseOpen = true)
    }

    @Test
    fun highlightActionsKeepWholeLabels() = foldOuter("HighlightSheet") {
        SavedItemDetailSheet(highlight, onDismiss = {}, onColor = {}, onEditNote = {}, onCopy = {}, onShare = {},
            onRemove = {}, onShareImage = {})
    }

    private fun foldOuter(screen: String, content: @androidx.compose.runtime.Composable () -> Unit) =
        captureWindow(screen, "foldOuter", "w320dp-h872dp-port-420dpi", EmberMode.Night, content = content)

    private val highlight = SavedItem(
        id = "h1",
        book = SavedBookRef(key = "library:1", uuid = "u1", title = "Book", author = null),
        type = SavedItemType.Highlight,
        location = SavedLocation(href = "c1.xhtml", mediaType = null, progression = 0.5, totalProgression = 0.25, position = null, chapterTitle = "Chapter One"),
        anchor = TextAnchor(before = null, quote = "Down, down, down. There was nothing else to do, so Alice soon began talking again.", after = null),
        color = HighlightColor.Default,
        note = null,
        audio = null,
        snippetPending = false,
        createdAt = Clock.System.now(), // "saved just now" stays the same picture every year
        updatedAt = Instant.fromEpochMilliseconds(0),
        remoteRevision = null,
    )

    private object NoSharing : FileSharer {
        override fun shareFile(filePath: String, mimeType: String, title: String?) = Unit
        override fun shareText(text: String, title: String?) = Unit
        override fun shareTextAsFile(fileName: String, text: String, mimeType: String, title: String?) = Unit
        override suspend fun saveImage(fileName: String, png: ByteArray) = Unit
        override fun shareImage(fileName: String, png: ByteArray, text: String, title: String?) = Unit
    }
}
