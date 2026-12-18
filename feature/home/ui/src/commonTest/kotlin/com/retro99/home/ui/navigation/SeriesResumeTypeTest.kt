package com.retro99.home.ui.navigation

import com.retro99.analytics.api.continueReadingOpenOperation
import com.retro99.books.domain.model.BookType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SeriesResumeTypeTest {
    @Test fun `resume keeps the saved format among multiple formats`() {
        assertEquals(
            BookType.EBOOK,
            seriesResumeType(setOf(BookType.EBOOK, BookType.READALOUD), savedFormat = BookType.EBOOK),
        )
        assertEquals(
            BookType.AUDIOBOOK,
            seriesResumeType(setOf(BookType.EBOOK, BookType.AUDIOBOOK), savedFormat = BookType.AUDIOBOOK),
        )
    }

    @Test fun `an unknown format opens details when several formats are possible`() {
        assertNull(seriesResumeType(setOf(BookType.EBOOK, BookType.READALOUD), savedFormat = null))
        assertNull(seriesResumeType(emptySet(), savedFormat = null))
    }

    @Test fun `a single available format can resume without a saved format`() {
        assertEquals(BookType.EBOOK, seriesResumeType(setOf(BookType.EBOOK), savedFormat = null))
    }

    @Test fun `series routes with the saved format or opens the format chooser in details`() {
        val formats = setOf(BookType.EBOOK, BookType.READALOUD)
        val resume = assertIs<HomeNavigationIntent.RequestOpenReader>(
            seriesContinueIntent("server", "book", "Title", formats, BookType.EBOOK),
        )
        assertEquals(BookType.EBOOK, resume.bookType)
        assertEquals("book", resume.bookUuid)
        assertEquals(
            HomeDestination.BookDetail("server", "book"),
            assertIs<HomeNavigationIntent.NavigateTo>(
                seriesContinueIntent("server", "book", "Title", formats, null),
            ).destination,
        )
    }
    @Test fun `series resume uses a recognized Continue entry point`() {
        val intent = assertIs<HomeNavigationIntent.RequestOpenReader>(
            seriesContinueIntent("server", "book", "Title", setOf(BookType.EBOOK), savedFormat = null),
        )
        val operation = continueReadingOpenOperation(
            entryPoint = intent.continueReadingEntryPoint,
            mediaType = "ebook",
            correlationId = "6af31aa8-fc32-4f4d-a437-28b3dc4bc7ed",
        )
        assertEquals("series_detail", assertNotNull(operation).entryPoint.value)
    }

}
