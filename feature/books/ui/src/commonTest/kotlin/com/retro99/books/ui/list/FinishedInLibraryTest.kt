package com.retro99.books.ui.list

import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.base.server.ServerType
import com.retro99.books.domain.BookFinishMark
import com.retro99.books.domain.BookLength
import com.retro99.books.domain.BookReadingState
import com.retro99.books.domain.model.BookDomainModel
import com.retro99.books.ui.model.BookFilterState
import com.retro99.books.ui.model.BookProgressInfoUiModel
import com.retro99.books.ui.model.BookQuickFilter
import com.retro99.books.ui.model.toUiModel
import kotlin.test.Test
import kotlin.test.assertEquals

/** Item 1: the library's quick filter, sort and states follow BookFinish like the smart shelves. */
class FinishedInLibraryTest {
    private val magi = BookLength(words = 5_115, backMatterWords = 2_908)

    private fun book(uuid: String, lastOpenedAt: String? = null) = BookDomainModel.LibraryBook(
        uuid = uuid, serverId = LOCAL_SERVER_ID, serverType = ServerType.Local, title = "Book $uuid",
        description = null, coverUrl = null, author = null, publicationDate = null,
        addedAt = "2026-10-01T00:00:00Z", lastOpenedAt = lastOpenedAt, mediaResources = emptyList(),
    ).toUiModel()

    private fun info(uuid: String, progression: Double?, length: BookLength? = null) =
        BookProgressInfoUiModel(uuid, progression, null, hasAnyCached = true, length = length)

    private val finishedByWords = book("words")
    private val marked = book("marked")
    private val reading = book("reading")
    private val openedAtZero = book("zero")
    private val openedNoPosition = book("opened", lastOpenedAt = "2026-10-20T00:00:00Z")
    private val untouched = book("untouched")

    private val state = BooksListViewState(
        books = listOf(finishedByWords, marked, reading, openedAtZero, openedNoPosition, untouched),
        bookProgressInfo = mapOf(
            // 46 percent raw is past the story's end: only the licence is left.
            "words" to info("words", 0.46, magi),
            "marked" to info("marked", 0.3),
            "reading" to info("reading", 0.3),
            "zero" to info("zero", 0.0),
        ),
        finishMarks = mapOf("marked" to BookFinishMark(true, 10)),
        isLoading = false,
    )

    @Test
    fun aFinishedBookIsNotInProgress() {
        val inProgress = state.copy(filterState = BookFilterState(activeQuickFilters = setOf(BookQuickFilter.IN_PROGRESS)))
        assertEquals(setOf("reading"), inProgress.filteredBooks.map { it.uuid }.toSet())
    }

    @Test
    fun eachBookHasTheSharedState() {
        assertEquals(BookReadingState.Finished, state.readingState(finishedByWords))
        assertEquals(BookReadingState.Finished, state.readingState(marked))
        assertEquals(BookReadingState.Started, state.readingState(reading))
        assertEquals(BookReadingState.NotStarted, state.readingState(untouched))
    }

    @Test
    fun aBookOpenedAtZeroIsNotStarted() {
        // QA-BUG-0193: Started means the reader moved past the first page.
        assertEquals(BookReadingState.NotStarted, state.readingState(openedAtZero))
        assertEquals(BookReadingState.NotStarted, state.readingState(openedNoPosition))
    }

    @Test
    fun anAudiobookAndAPdfWithARealPlaceAreStartedAndOnTheFirstPageAreNot() {
        // QA-BUG-0193: one rule on the saved place for every format; audiobooks and PDFs save a progression like any book.
        val audiobook = book("audio")
        val pdf = book("pdf")
        val pdfPageOne = book("pdf-one")
        val media = BooksListViewState(
            books = listOf(audiobook, pdf, pdfPageOne),
            bookProgressInfo = mapOf(
                "audio" to BookProgressInfoUiModel("audio", 0.05, null, hasAnyCached = true, totalDurationMs = 7_200_000, bookTimeMs = 360_000),
                // A PDF saves (page - 1) / pages: page 2 of 10 is 0.1, page 1 is 0.
                "pdf" to info("pdf", 0.1, BookLength(pages = 10)),
                "pdf-one" to info("pdf-one", 0.0, BookLength(pages = 10)),
            ),
            isLoading = false,
        )
        assertEquals(BookReadingState.Started, media.readingState(audiobook))
        assertEquals(BookReadingState.Started, media.readingState(pdf))
        assertEquals(BookReadingState.NotStarted, media.readingState(pdfPageOne))
    }

    @Test
    fun theProgressSortPutsFinishedBooksWithTheEnd() {
        assertEquals(1.0, state.progressSortKey(finishedByWords))
        assertEquals(1.0, state.progressSortKey(marked))
        assertEquals(0.3, state.progressSortKey(reading))
        assertEquals(0.0, state.progressSortKey(untouched))
    }
}
