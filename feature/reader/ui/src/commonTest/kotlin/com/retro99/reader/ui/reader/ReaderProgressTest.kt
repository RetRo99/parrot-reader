package com.retro99.reader.ui.reader

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.retro99.books.domain.BookLength
import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.model.ChapterInfo
import com.retro99.reader.ui.model.ChapterReadingTimeInfo
import com.retro99.reader.ui.model.PdfPosition
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.model.ReaderThemeUi
import com.retro99.reader.ui.model.renderedPageColor
import com.retro99.reader.ui.publication.PublicationState
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReaderProgressTest {
    private val position = PositionUiModel(
        createdAt = null, href = "c3.xhtml", type = "application/xhtml+xml", title = "Chapter 3",
        progression = 0.4, position = 12, totalProgression = 0.34, chapterIndex = 2, totalChapters = 12,
    )
    private val chapterInfo = ChapterInfo(currentPage = 5, totalPages = 12)
    private val time = ChapterReadingTimeInfo(remainingMinutes = 12, remainingWords = 3000, totalWords = 5000, wordsPerMinute = 250)

    @Test fun oneModelHoldsChapterPagesChapterTimeAndBookPercent() {
        assertEquals(
            ReaderProgress(chapterPage = 5, chapterPages = 12, chapterPercent = 40, chapterMinutesLeft = 12, bookPercent = 34),
            readerProgress(position, chapterInfo, time),
        )
    }

    @Test fun aPdfHasNoChapterPercentBecauseItsChapterIsTheBook() {
        val pdf = position.copy(href = PdfPosition.HREF)
        assertEquals(null, readerProgress(pdf, null, null).chapterPercent)
        assertEquals(34, readerProgress(pdf, null, null).bookPercent)
    }

    // The Gift of the Magi as Gutenberg ships it: 5115 words, the last 2908 the licence.
    private val magi = BookLength(words = 5115, backMatterWords = 2908)

    @Test fun theLastStoryPageShowsAHundredPercentOfBook() {
        val lastStoryPage = position.copy(totalProgression = 0.432)
        assertEquals(100, readerProgress(lastStoryPage, null, null, magi).bookPercent)
    }

    @Test fun withNoStoredLengthTheBookPercentIsRaw() {
        val lastStoryPage = position.copy(totalProgression = 0.432)
        assertEquals(43, readerProgress(lastStoryPage, null, null).bookPercent)
    }

    @Test fun aStoryFinishedByWordsAt71PercentRawIsCompleted() {
        assertEquals(true, completionOf(0.71, magi))
        assertEquals(false, completionOf(0.71, null))
        assertEquals(true, completionOf(0.98, null))
    }

    @Test fun aProgressionOutOfRangeIsNoCompletionAnswer() {
        assertNull(completionOf(Double.NaN, magi))
        assertNull(completionOf(1.5, null))
        assertNull(completionOf(-0.1, null))
    }

    @Test fun nothingKnownMeansNoNumbers() {
        assertEquals(ReaderProgress(), readerProgress(null, null, null))
    }

    @Test fun contentsReadsTheSameModelAsTheFooter() {
        val state = ReaderViewState(
            bookType = BookType.EBOOK,
            bookUuid = "book",
            publicationState = PublicationState(publication = null, settings = ReaderSettingsUiModel(), position = position),
            chapterInfo = chapterInfo,
            chapterReadingTimeInfo = time,
        )
        // ReaderOverlay feeds the footer currentPosition, chapterInfo and chapterReadingTimeInfo.
        assertEquals(readerProgress(state.currentPosition, state.chapterInfo, state.chapterReadingTimeInfo), state.progress)
    }

    private fun contrast(a: Color, b: Color): Float {
        val la = a.luminance() + 0.05f
        val lb = b.luminance() + 0.05f
        return max(la, lb) / min(la, lb)
    }

    @Test fun footerTextOnThePageReachesFourAndAHalfToOneOnEveryReaderTheme() {
        // Match app (SYSTEM) keeps the publisher's light page on the phones and follows the app theme on the web.
        val cases = listOf(ReaderThemeUi.LIGHT, ReaderThemeUi.SEPIA, ReaderThemeUi.DARK).map { Triple(it, false, false) } +
            listOf(false, true).flatMap { web -> listOf(false, true).map { Triple(ReaderThemeUi.SYSTEM, it, web) } }
        for ((theme, appDark, web) in cases) {
            val page = theme.renderedPageColor(appDark, web)
            val ratio = contrast(footerInk(page), page)
            println("footer ink on $theme (app dark $appDark, web $web): ${(ratio * 100).toInt() / 100f}:1")
            assertTrue(ratio >= 4.5f, "$theme footer ink is $ratio:1")
        }
    }
}
