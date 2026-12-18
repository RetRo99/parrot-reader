package com.retro99.books.ui

import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.base.server.ServerType
import com.retro99.books.domain.BookFinishMark
import com.retro99.books.domain.BookLength
import com.retro99.books.domain.BookReadingState
import com.retro99.books.domain.SmartField
import com.retro99.books.domain.SmartRule
import com.retro99.books.domain.SmartShelf
import com.retro99.books.domain.SmartValues
import com.retro99.books.domain.model.BookDomainModel
import com.retro99.books.domain.model.BookProgressInfoDomainModel
import com.retro99.books.domain.model.BookWithProgressDomainModel
import com.retro99.books.domain.model.SeriesDomainModel
import com.retro99.books.domain.model.buildSeriesBrowse
import com.retro99.books.domain.model.links.BookLink
import com.retro99.books.domain.model.links.copyKey
import com.retro99.books.ui.detail.BookDetailViewState
import com.retro99.books.ui.list.BooksListViewState
import com.retro99.books.ui.model.toUiModel
import com.retro99.books.domain.model.BookType
import com.retro99.statistics.domain.ReadingGoalsCalculator
import com.retro99.statistics.domain.model.ReadingGoals
import com.retro99.statistics.domain.model.ReadingSessionDomainModel
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The series row, the book page and a smart shelf say the same of one copy. */
class FinishedAgreesEverywhereTest {

    private fun copy(uuid: String, lastOpenedAt: String?) = BookDomainModel.LibraryBook(
        uuid = uuid, serverId = LOCAL_SERVER_ID, serverType = ServerType.Local, title = "Pair",
        description = null, coverUrl = null, author = null, publicationDate = null,
        addedAt = "2026-10-01T00:00:00Z", lastOpenedAt = lastOpenedAt, mediaResources = emptyList(),
        series = listOf(SeriesDomainModel("s", "Saga", null, 1.0, null, null)),
    )

    private data class Seen(val row: BookReadingState, val pageFinished: Boolean, val shelves: Set<String>)

    /** What each screen shows for [shown], the copy whose progress the series row shows. */
    private fun seen(
        shown: BookDomainModel,
        progress: BookProgressInfoDomainModel,
        others: List<BookDomainModel>,
        marks: Map<String, BookFinishMark>,
    ): Seen {
        val entries = others.map { BookWithProgressDomainModel(it, null) } + BookWithProgressDomainModel(shown, progress)
        val links = if (others.isEmpty()) emptyList() else listOf(BookLink("pair", (others + shown).map { it.copyKey() }.toSet()))
        val row = buildSeriesBrowse(emptyList(), entries, links, marks).single().books.single()
        assertEquals(shown.uuid, row.book.uuid)
        val page = BookDetailViewState(progressInfo = progress.toUiModel(), finishMark = marks[shown.uuid]).withFinishState()
        val list = BooksListViewState(
            books = listOf(shown.toUiModel()),
            bookProgressInfo = mapOf(shown.uuid to progress.toUiModel()),
            finishMarks = marks,
        )
        val states = listOf(SmartValues.STATE_NOT_STARTED, SmartValues.STATE_READING, SmartValues.STATE_FINISHED)
            .filter { state ->
                list.smartShelfBooks(SmartShelf("s", "S", true, listOf(SmartRule(SmartField.State.id, listOf(state)))), 0L).isNotEmpty()
            }.toSet()
        return Seen(row.state, page.isFinished, states)
    }

    @Test
    fun aLinkedCopyIsNotFinishedBecauseTheOtherCopyWasMarked() {
        val marked = copy("a", lastOpenedAt = null)
        val shown = copy("b", lastOpenedAt = "2026-10-20T00:00:00Z")
        val seen = seen(
            shown,
            BookProgressInfoDomainModel("b", 0.5, null, false, false, false),
            others = listOf(marked),
            marks = mapOf("a" to BookFinishMark(true, 10)),
        )
        assertEquals(Seen(BookReadingState.Started, false, setOf(SmartValues.STATE_READING)), seen)
    }

    @Test
    fun readPast98AfterMarkingUnreadIsFinishedOnEveryScreen() {
        val book = copy("b", lastOpenedAt = null)
        val marks = mapOf("b" to BookFinishMark(false, 20))
        val later = seen(book, BookProgressInfoDomainModel("b", 0.99, null, false, false, false, positionAtMillis = 30), emptyList(), marks)
        assertEquals(Seen(BookReadingState.Finished, true, setOf(SmartValues.STATE_FINISHED)), later)
        val earlier = seen(book, BookProgressInfoDomainModel("b", 0.99, null, false, false, false, positionAtMillis = 10), emptyList(), marks)
        assertEquals(Seen(BookReadingState.Started, false, setOf(SmartValues.STATE_READING)), earlier)
    }

    // Finished by words: every screen and the yearly goal read the shown copy's own length.

    /** Whether the yearly goal counts [book] after one session from 30 percent to [to] on that copy. */
    private fun goalCounts(book: String, to: Double, lengths: Map<String, BookLength>, marks: Map<String, BookFinishMark> = emptyMap()): Boolean {
        val at = 1_790_000_000_000L // 2026-09-21
        val session = ReadingSessionDomainModel(
            id = 1, bookUuid = book, bookTitle = book, bookType = BookType.EBOOK, startTime = at, endTime = at + 60_000,
            durationMs = 60_000, pagesRead = null, startProgression = 0.3, endProgression = to, readingSpeedWpm = 200,
        )
        val goals = ReadingGoals(booksPerYear = 12, finishMarks = marks, lengths = lengths)
        return ReadingGoalsCalculator.progress(goals, listOf(session), LocalDate(2026, 10, 24), TimeZone.UTC, DayOfWeek.MONDAY)
            .booksFinishedThisYear == 1
    }

    @Test
    fun aBigBookAt98Point5IsNotFinishedOnAnyScreenOrTheGoal() {
        val book = copy("b", lastOpenedAt = null)
        val big = BookLength(words = 500_000)
        val at985 = seen(book, BookProgressInfoDomainModel("b", 0.985, null, false, false, false, length = big), emptyList(), emptyMap())
        assertEquals(Seen(BookReadingState.Started, false, setOf(SmartValues.STATE_READING)), at985)
        assertFalse(goalCounts("b", 0.985, mapOf("b" to big)))
        val last = 1.0 - 1_000.0 / 500_000
        val atEnd = seen(book, BookProgressInfoDomainModel("b", last, null, false, false, false, length = big), emptyList(), emptyMap())
        assertEquals(Seen(BookReadingState.Finished, true, setOf(SmartValues.STATE_FINISHED)), atEnd)
        assertTrue(goalCounts("b", last, mapOf("b" to big)))
    }

    @Test
    fun aShortBookAt96IsFinishedOnEveryScreenAndTheGoal() {
        val book = copy("b", lastOpenedAt = null)
        val short = BookLength(words = 3_000)
        val seen = seen(book, BookProgressInfoDomainModel("b", 0.96, null, false, false, false, length = short), emptyList(), emptyMap())
        assertEquals(Seen(BookReadingState.Finished, true, setOf(SmartValues.STATE_FINISHED)), seen)
        assertTrue(goalCounts("b", 0.96, mapOf("b" to short)))
        assertFalse(goalCounts("b", 0.96, emptyMap()))
    }

    @Test
    fun theShownCopysLengthDecidesForLinkedCopies() {
        val other = copy("a", lastOpenedAt = null)
        val shown = copy("b", lastOpenedAt = "2026-10-20T00:00:00Z")
        // The other copy is short (it would be finished at 98.5 percent); the shown one is long.
        val lengths = mapOf("a" to BookLength(words = 3_000), "b" to BookLength(words = 500_000))
        val seen = seen(shown, BookProgressInfoDomainModel("b", 0.985, null, false, false, false, length = lengths["b"]), listOf(other), emptyMap())
        assertEquals(Seen(BookReadingState.Started, false, setOf(SmartValues.STATE_READING)), seen)
        assertFalse(goalCounts("b", 0.985, lengths))
        assertTrue(goalCounts("a", 0.985, lengths))
    }

    @Test
    fun aPdfsLastPageIsFinishedOnEveryScreenAndTheGoal() {
        val book = copy("b", lastOpenedAt = null)
        val pdf = BookLength(pages = 10)
        val seen = seen(book, BookProgressInfoDomainModel("b", 0.9, null, false, false, false, length = pdf), emptyList(), emptyMap())
        assertEquals(Seen(BookReadingState.Finished, true, setOf(SmartValues.STATE_FINISHED)), seen)
        assertTrue(goalCounts("b", 0.9, mapOf("b" to pdf)))
    }
}
