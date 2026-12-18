package com.retro99.saved.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.sharing.FileSharer
import com.retro99.base.ui.testing.captureWindow
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.testing.InMemoryPreferences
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

/**
 * One picture per card design and format (the card is the same in Day and Night: it goes to other
 * people), and the sheet in both formats and both themes. Recorded once for the quote-card run.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class QuoteCardDesignsScreenshotTest {

    private val preferences = InMemoryPreferences()

    @Before
    fun openKoin() {
        startKoin {
            modules(module {
                single<Analytics> { RecordingAnalytics() }
                single<Preferences> { preferences }
                single<FileSharer> { Sharing }
            })
        }
    }

    @After
    fun closeKoin() = stopKoin()

    private val quote = "It is a truth universally acknowledged, that a single man in possession of a good fortune, must be in want of a wife."

    private fun card(style: QuoteCardStyle, format: QuoteCardFormat) =
        captureWindow("QuoteCard${style.name}${format.name}", "card", PHONE, EmberMode.Night) {
            Box(Modifier.padding(16.dp), contentAlignment = Alignment.TopCenter) {
                QuoteCard(quote, "Pride and Prejudice", "Jane Austen", coverUrl = null, coverKey = null, style = style,
                    size = 300.dp, format = format, coverGround = Color(0xFF4A2B5E))
            }
        }

    @Test fun paperSquare() = card(QuoteCardStyle.Paper, QuoteCardFormat.Square)
    @Test fun nightSquare() = card(QuoteCardStyle.Night, QuoteCardFormat.Square)
    @Test fun emberSquare() = card(QuoteCardStyle.Ember, QuoteCardFormat.Square)
    @Test fun coverSquare() = card(QuoteCardStyle.Cover, QuoteCardFormat.Square)
    @Test fun paperStory() = card(QuoteCardStyle.Paper, QuoteCardFormat.Story)
    @Test fun nightStory() = card(QuoteCardStyle.Night, QuoteCardFormat.Story)
    @Test fun emberStory() = card(QuoteCardStyle.Ember, QuoteCardFormat.Story)
    @Test fun coverStory() = card(QuoteCardStyle.Cover, QuoteCardFormat.Story)

    private fun sheet(format: QuoteCardFormat, mode: EmberMode) {
        preferences.rememberQuoteCardFormat(format)
        captureWindow("QuoteCardSheet${format.name}", "sheet", PHONE, mode) {
            QuoteCardSheet(quote, "Pride and Prejudice", "Jane Austen", coverUrl = null, coverKey = null, onDismiss = {})
        }
    }

    @Test fun sheetSquareDay() = sheet(QuoteCardFormat.Square, EmberMode.Day)
    @Test fun sheetSquareNight() = sheet(QuoteCardFormat.Square, EmberMode.Night)
    @Test fun sheetStoryDay() = sheet(QuoteCardFormat.Story, EmberMode.Day)
    @Test fun sheetStoryNight() = sheet(QuoteCardFormat.Story, EmberMode.Night)

    private object Sharing : FileSharer {
        override fun shareFile(filePath: String, mimeType: String, title: String?) = Unit
        override fun shareText(text: String, title: String?) = Unit
        override fun shareTextAsFile(fileName: String, text: String, mimeType: String, title: String?) = Unit
        override suspend fun saveImage(fileName: String, png: ByteArray) = Unit
        override fun shareImage(fileName: String, png: ByteArray, text: String, title: String?) = Unit
    }

    private companion object {
        const val PHONE = "w411dp-h891dp-port-420dpi"
    }
}
