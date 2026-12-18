package com.retro99.statistics.domain

import com.retro99.books.domain.BookFinishMark
import com.retro99.books.domain.model.BookType
import com.retro99.statistics.domain.model.ReadingGoals
import com.retro99.statistics.domain.model.ReadingSessionDomainModel
import com.retro99.statistics.domain.model.SyncedReading
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReadingGoalsCalculatorTest {

    private val utc = TimeZone.UTC
    private val ljubljana = TimeZone.of("Europe/Ljubljana")
    private val goals = ReadingGoals(dailyMinutes = 20, booksPerYear = 12)

    private fun session(
        start: LocalDateTime,
        minutes: Long,
        zone: TimeZone = utc,
        book: String = "book",
        from: Double? = 0.1,
        to: Double? = 0.2,
    ): ReadingSessionDomainModel {
        val startMs = start.toInstant(zone).toEpochMilliseconds()
        return ReadingSessionDomainModel(
            id = startMs, bookUuid = book, bookTitle = book, bookType = BookType.EBOOK,
            startTime = startMs, endTime = startMs + minutes * 60_000L, durationMs = minutes * 60_000L,
            pagesRead = null, startProgression = from, endProgression = to, readingSpeedWpm = 200,
        )
    }

    private fun progress(
        sessions: List<ReadingSessionDomainModel>,
        today: LocalDate,
        zone: TimeZone = utc,
        firstDay: DayOfWeek = DayOfWeek.MONDAY,
        goals: ReadingGoals = this.goals,
    ) = ReadingGoalsCalculator.progress(goals, sessions, today, zone, firstDay)

    @Test
    fun todayAddsUpSessionsAndMeetsTheGoalAtTheTarget() {
        val today = LocalDate(2026, 10, 16)
        val result = progress(
            listOf(
                session(LocalDateTime(2026, 10, 16, 8, 0), 12),
                session(LocalDateTime(2026, 10, 16, 21, 0), 8),
                session(LocalDateTime(2026, 10, 15, 21, 0), 60),
            ),
            today,
        )
        assertEquals(20 * 60_000L, result.todayMs)
        assertTrue(result.dailyGoalMet)
        assertFalse(progress(emptyList(), today).dailyGoalMet)
    }

    @Test
    fun daysMetCountOnlyThisWeekFromTheLocaleFirstDay() {
        // Friday 16 October 2026. Monday weeks start on the 12th, Sunday weeks on the 11th.
        val today = LocalDate(2026, 10, 16)
        val sessions = listOf(
            session(LocalDateTime(2026, 10, 10, 9, 0), 30), // Saturday before: neither week
            session(LocalDateTime(2026, 10, 11, 9, 0), 30), // Sunday
            session(LocalDateTime(2026, 10, 12, 9, 0), 30), // Monday
            session(LocalDateTime(2026, 10, 13, 9, 0), 5), // under the goal
            session(LocalDateTime(2026, 10, 16, 9, 0), 25),
        )
        assertEquals(2, progress(sessions, today, firstDay = DayOfWeek.MONDAY).dailyGoalDaysThisWeek)
        assertEquals(3, progress(sessions, today, firstDay = DayOfWeek.SUNDAY).dailyGoalDaysThisWeek)
        assertEquals(0, progress(sessions, today, goals = ReadingGoals(booksPerYear = 5)).dailyGoalDaysThisWeek)
    }

    @Test
    fun aLateSessionCountsOnTheLocalDayItStarted() {
        // 23:30 UTC on the 15th is 01:30 on the 16th in Ljubljana (summer time).
        val late = session(LocalDateTime(2026, 10, 15, 23, 30), 25, zone = utc)
        val today = LocalDate(2026, 10, 16)
        assertEquals(25 * 60_000L, progress(listOf(late), today, zone = ljubljana).todayMs)
        assertEquals(0L, progress(listOf(late), today, zone = utc).todayMs)
    }

    @Test
    fun booksCountWhenASessionCarriesThemPastTheEnd() {
        val today = LocalDate(2026, 10, 16)
        val sessions = listOf(
            session(LocalDateTime(2026, 3, 1, 9, 0), 30, book = "a", from = 0.9, to = 1.0),
            // The same book finished again counts once.
            session(LocalDateTime(2026, 6, 1, 9, 0), 30, book = "a", from = 0.5, to = 0.99),
            // Opened again at the end: not a new finish.
            session(LocalDateTime(2026, 7, 1, 9, 0), 5, book = "b", from = 0.99, to = 1.0),
            // Not finished.
            session(LocalDateTime(2026, 8, 1, 9, 0), 30, book = "c", from = 0.2, to = 0.9),
            // Finished last year.
            session(LocalDateTime(2025, 12, 20, 9, 0), 30, book = "d", from = 0.8, to = 1.0),
            // No start position recorded: counts.
            session(LocalDateTime(2026, 9, 1, 9, 0), 30, book = "e", from = null, to = 0.985),
        )
        assertEquals(2, progress(sessions, today).booksFinishedThisYear)
    }

    @Test
    fun theYearTurnsAtLocalMidnight() {
        // Finished 23:50 UTC on 31 December 2026 = 00:50 on 1 January 2027 in Ljubljana.
        val finish = session(LocalDateTime(2026, 12, 31, 23, 20), 30, book = "a", from = 0.9, to = 1.0)
        assertEquals(1, progress(listOf(finish), LocalDate(2027, 1, 1), zone = ljubljana).booksFinishedThisYear)
        assertEquals(0, progress(listOf(finish), LocalDate(2027, 1, 1), zone = utc).booksFinishedThisYear)
        assertEquals(1, progress(listOf(finish), LocalDate(2026, 12, 31), zone = utc).booksFinishedThisYear)
    }

    @Test
    fun onTrackComparesFinishedBooksWithTheYearGonePast() {
        val finish = session(LocalDateTime(2026, 2, 1, 9, 0), 30, book = "a", from = 0.9, to = 1.0)
        // 1 January: nothing is due yet.
        assertTrue(progress(emptyList(), LocalDate(2026, 1, 1)).booksOnTrack)
        // 2 July, 182 of 365 days past: 12 a year wants 5 by now.
        assertFalse(progress(listOf(finish), LocalDate(2026, 7, 2)).booksOnTrack)
        assertTrue(progress(listOf(finish), LocalDate(2026, 7, 2), goals = ReadingGoals(booksPerYear = 2)).booksOnTrack)
        val result = progress(listOf(finish), LocalDate(2026, 7, 2))
        assertEquals(2026, result.year)
        assertEquals(11, result.booksToGo)
    }

    @Test
    fun goalsAreOffByDefault() {
        assertFalse(ReadingGoals().isAnySet)
        assertTrue(ReadingGoals(dailyMinutes = 10).isAnySet)
    }

    @Test
    fun handMarkedBooksCountTowardTheBooksGoal() {
        val today = LocalDate(2026, 10, 16)
        fun at(month: Int, day: Int) = LocalDateTime(2026, month, day, 12, 0).toInstant(utc).toEpochMilliseconds()
        val readToEnd = session(LocalDateTime(2026, 3, 1, 9, 0), 30, book = "read", from = 0.9, to = 1.0)
        val marks = mapOf(
            "hand" to BookFinishMark(finished = true, atMillis = at(5, 1)),
            // Finished by reading and by hand: still one book.
            "read" to BookFinishMark(finished = true, atMillis = at(4, 1)),
            // Marked unread after it was marked finished.
            "undone" to BookFinishMark(finished = false, atMillis = at(6, 2)),
            // Marked finished last year.
            "old" to BookFinishMark(finished = true, atMillis = LocalDateTime(2025, 12, 1, 12, 0).toInstant(utc).toEpochMilliseconds()),
        )
        val undoneRead = session(LocalDateTime(2026, 6, 1, 9, 0), 30, book = "undone", from = 0.9, to = 1.0)
        val withMarks = goals.copy(finishMarks = marks)
        assertEquals(2, progress(listOf(readToEnd, undoneRead), today, goals = withMarks).booksFinishedThisYear)
        // Read to the end again after "Mark as unread": counts.
        val readAgain = session(LocalDateTime(2026, 9, 1, 9, 0), 30, book = "undone", from = 0.5, to = 1.0)
        assertEquals(3, progress(listOf(readToEnd, undoneRead, readAgain), today, goals = withMarks).booksFinishedThisYear)
        // "Mark as unread" on a book finished by reading takes it out of the count.
        val unread = goals.copy(finishMarks = mapOf("read" to BookFinishMark(finished = false, atMillis = at(4, 1))))
        assertEquals(0, progress(listOf(readToEnd), today, goals = unread).booksFinishedThisYear)
    }

    @Test
    fun aBookCountsAtTheSharedRulesLine() {
        val today = LocalDate(2026, 10, 16)
        val line = com.retro99.books.domain.BookFinish.PROGRESSION
        val sessions = listOf(
            session(LocalDateTime(2026, 3, 1, 9, 0), 30, book = "at", from = 0.5, to = line),
            session(LocalDateTime(2026, 3, 2, 9, 0), 30, book = "under", from = 0.5, to = 0.979),
        )
        assertEquals(1, progress(sessions, today).booksFinishedThisYear)
        // The book page and series say "Finished" for the same book.
        assertTrue(com.retro99.books.domain.BookFinish.isFinished(line, null))
        assertFalse(com.retro99.books.domain.BookFinish.isFinished(0.979, null))
    }

    // The goal and the screens agree on which books are finished (the shared rule, BookFinish),
    // and the goal counts a book in the year it finished.

    private val october = LocalDate(2026, 10, 24)
    private fun millis(year: Int, month: Int, day: Int) = LocalDateTime(year, month, day, 12, 0).toInstant(utc).toEpochMilliseconds()

    @Test
    fun unreadThenReadPast98LaterCountsOnce() {
        val first = session(LocalDateTime(2026, 2, 1, 9, 0), 30, book = "again", from = 0.9, to = 0.99)
        val again = session(LocalDateTime(2026, 5, 1, 9, 0), 30, book = "again", from = 0.5, to = 0.99)
        val withMark = goals.copy(
            finishMarks = mapOf("again" to BookFinishMark(finished = false, atMillis = millis(2026, 4, 1))),
        )
        assertEquals(1, progress(listOf(first, again), october, goals = withMark).booksFinishedThisYear)
    }

    @Test
    fun readPast98ThenMarkedUnreadDoesNotCount() {
        val crossed = session(LocalDateTime(2026, 2, 1, 9, 0), 30, book = "undone", from = 0.9, to = 0.99)
        val unread = goals.copy(
            finishMarks = mapOf("undone" to BookFinishMark(finished = false, atMillis = millis(2026, 3, 1))),
        )
        assertEquals(0, progress(listOf(crossed), october, goals = unread).booksFinishedThisYear)
    }

    @Test
    fun aFinishAndAnUnreadMarkAtTheSameMomentCountAsFinished() {
        val crossed = session(LocalDateTime(2026, 2, 1, 9, 0), 30, book = "tie", from = 0.9, to = 0.99)
        val mark = mapOf("tie" to BookFinishMark(finished = false, atMillis = crossed.endTime))
        assertEquals(1, progress(listOf(crossed), october, goals = goals.copy(finishMarks = mark)).booksFinishedThisYear)
    }

    @Test
    fun unreadThenReadOnAbove98WithNoNewCrossingCounts() {
        val crossed = session(LocalDateTime(2026, 2, 1, 9, 0), 30, book = "on", from = 0.9, to = 0.99)
        // Paged back under 98% and on again, in one session that starts above the line.
        val readOn = session(LocalDateTime(2026, 5, 1, 9, 0), 10, book = "on", from = 0.985, to = 0.99)
        val readAgain = goals.copy(
            finishMarks = mapOf("on" to BookFinishMark(finished = false, atMillis = millis(2026, 4, 1))),
        )
        assertEquals(1, progress(listOf(crossed, readOn), october, goals = readAgain).booksFinishedThisYear)
        // A session after the mark that ends exactly at the line counts too.
        val atLine = session(LocalDateTime(2026, 5, 1, 9, 0), 10, book = "on", from = 0.98, to = 0.98)
        assertEquals(1, progress(listOf(crossed, atLine), october, goals = readAgain).booksFinishedThisYear)
    }

    // Fix round 2: the goal counts finish events (a session ending at the line, a hand mark) that
    // no later "Mark as unread" cancels; saved positions are not an input.

    @Test
    fun aLinkedCopyWrittenFromTheReadCopyDoesNotAddASecondCount() {
        // Copy A read to the end; WriteCopyPositionUseCase wrote copy B's position at A's reading time.
        val readA = session(LocalDateTime(2026, 3, 1, 9, 0), 30, book = "copyA", from = 0.5, to = 0.99)
        // Copy B has no session and its written position is not an input: only A's session counts.
        assertEquals(1, progress(listOf(readA), october).booksFinishedThisYear)
    }

    @Test
    fun aBookFinishedThisYearAndThenRereadTo40StillCounts() {
        val finished = session(LocalDateTime(2026, 3, 1, 9, 0), 30, book = "reread", from = 0.5, to = 0.99)
        val reread = session(LocalDateTime(2026, 6, 1, 9, 0), 30, book = "reread", from = 0.0, to = 0.4)
        assertEquals(1, progress(listOf(finished, reread), october).booksFinishedThisYear)
    }

    @Test
    fun aSessionAtTheLineThenMarkedUnreadDoesNotCount() {
        val crossed = session(LocalDateTime(2026, 2, 1, 9, 0), 30, book = "undone", from = 0.9, to = 0.99)
        val readOn = session(LocalDateTime(2026, 2, 2, 9, 0), 5, book = "undone", from = 0.99, to = 1.0)
        val unread = goals.copy(finishMarks = mapOf("undone" to BookFinishMark(finished = false, atMillis = millis(2026, 3, 1))))
        assertEquals(0, progress(listOf(crossed, readOn), october, goals = unread).booksFinishedThisYear)
    }

    @Test
    fun finishedLastYearAndOpenedAtTheEndThisYearCountsInLastYearOnly() {
        val lastYear = session(LocalDateTime(2025, 12, 1, 9, 0), 30, book = "old", from = 0.5, to = 0.99)
        val thisYear = session(LocalDateTime(2026, 3, 1, 9, 0), 10, book = "old", from = 0.99, to = 0.99)
        assertEquals(0, progress(listOf(lastYear, thisYear), october).booksFinishedThisYear)
        assertEquals(1, progress(listOf(lastYear, thisYear), LocalDate(2025, 12, 31)).booksFinishedThisYear)
        // Read again from the start and past the line this year: a new finish this year (as on main).
        val readAgain = session(LocalDateTime(2026, 4, 1, 9, 0), 30, book = "old", from = 0.5, to = 0.99)
        assertEquals(1, progress(listOf(lastYear, thisYear, readAgain), october).booksFinishedThisYear)
    }

    @Test
    fun anUndoneMarkIsNoMarkAndOpeningAtTheEndThisYearCountsNothing() {
        // Undo of a first mark saves unread at time 0, which the screens read as no mark.
        val lastYear = session(LocalDateTime(2025, 12, 1, 9, 0), 30, book = "old", from = 0.5, to = 0.99)
        val thisYear = session(LocalDateTime(2026, 3, 1, 9, 0), 10, book = "old", from = 0.99, to = 0.99)
        val undone = goals.copy(finishMarks = mapOf("old" to BookFinishMark(finished = false, atMillis = 0L)))
        assertEquals(0, progress(listOf(lastYear, thisYear), october, goals = undone).booksFinishedThisYear)
    }

    @Test
    fun aDeletedBooksPositionAt99AddsNothing() {
        // Positions outlive a deleted book; they are not an input, and with no session or mark there is no finish.
        assertEquals(0, progress(emptyList(), october).booksFinishedThisYear)
    }

    // Finished by words: the goal's finish events use the shared "reached" test with the copy's length.

    private val big = com.retro99.books.domain.BookLength(words = 500_000)

    @Test
    fun aSessionEndingWith1000WordsLeftCountsAndOneAt98Point5OfABigBookDoesNot() {
        val withLength = goals.copy(lengths = mapOf("big" to big, "end" to big))
        val at985 = session(LocalDateTime(2026, 3, 1, 9, 0), 30, book = "big", from = 0.5, to = 0.985)
        val nearEnd = session(LocalDateTime(2026, 3, 2, 9, 0), 30, book = "end", from = 0.5, to = 1.0 - 1_000.0 / 500_000)
        assertEquals(1, progress(listOf(at985, nearEnd), october, goals = withLength).booksFinishedThisYear)
        // Without a length the 98 percent line counts both, as before.
        assertEquals(2, progress(listOf(at985, nearEnd), october).booksFinishedThisYear)
    }

    @Test
    fun aSessionStartingPast98ButBeforeTheWordsLineCrossesIt() {
        val withLength = goals.copy(lengths = mapOf("big" to big))
        val finish = session(LocalDateTime(2026, 3, 1, 9, 0), 30, book = "big", from = 0.985, to = 0.999)
        assertEquals(1, progress(listOf(finish), october, goals = withLength).booksFinishedThisYear)
        // Already past the words line when it started: no new finish.
        val reread = session(LocalDateTime(2026, 3, 1, 9, 0), 30, book = "big", from = 0.998, to = 0.999)
        assertEquals(0, progress(listOf(reread), october, goals = withLength).booksFinishedThisYear)
    }

    @Test
    fun aShortBookAndAPdfFinishByTheirLength() {
        val lengths = mapOf("short" to com.retro99.books.domain.BookLength(words = 3_000), "pdf" to com.retro99.books.domain.BookLength(pages = 10))
        val short = session(LocalDateTime(2026, 3, 1, 9, 0), 30, book = "short", from = 0.3, to = 0.96)
        val pdf = session(LocalDateTime(2026, 3, 2, 9, 0), 30, book = "pdf", from = 0.5, to = 0.9)
        assertEquals(2, progress(listOf(short, pdf), october, goals = goals.copy(lengths = lengths)).booksFinishedThisYear)
        assertEquals(0, progress(listOf(short, pdf), october).booksFinishedThisYear)
    }

    @Test
    fun unreadThenReadToTheWordsLineLaterCountsOnce() {
        val marks = mapOf("big" to BookFinishMark(finished = false, atMillis = millis(2026, 4, 1)))
        val withBoth = goals.copy(finishMarks = marks, lengths = mapOf("big" to big))
        val before = session(LocalDateTime(2026, 2, 1, 9, 0), 30, book = "big", from = 0.5, to = 0.999)
        val again = session(LocalDateTime(2026, 5, 1, 9, 0), 30, book = "big", from = 0.999, to = 0.999)
        assertEquals(1, progress(listOf(before, again), october, goals = withBoth).booksFinishedThisYear)
        val notFar = session(LocalDateTime(2026, 5, 1, 9, 0), 30, book = "big", from = 0.5, to = 0.985)
        assertEquals(0, progress(listOf(before, notFar), october, goals = withBoth).booksFinishedThisYear)
    }

    // Synced finishes (docs/finished-everywhere-plan.md, item 2): positions another device reached, recorded as events.

    private fun synced(book: String, progression: Double, year: Int, month: Int, day: Int) =
        SyncedReading(book, progression, millis(year, month, day))

    @Test
    fun aSyncedFinishCountsInTheYearItWasReached() {
        val withRows = goals.copy(syncedReadings = listOf(synced("abs", 1.0, 2026, 3, 1), synced("old", 1.0, 2025, 12, 1)))
        assertEquals(1, progress(emptyList(), october, goals = withRows).booksFinishedThisYear)
        assertEquals(1, progress(emptyList(), LocalDate(2025, 12, 31), goals = withRows).booksFinishedThisYear)
    }

    @Test
    fun aSyncedRowBelowTheLineDoesNotCount() {
        val withRows = goals.copy(
            syncedReadings = listOf(synced("big", 0.985, 2026, 3, 1), synced("plain", 0.5, 2026, 3, 1)),
            lengths = mapOf("big" to big),
        )
        assertEquals(0, progress(emptyList(), october, goals = withRows).booksFinishedThisYear)
    }

    @Test
    fun aSyncedFinishAndASessionOfTheSameReadingCountOnce() {
        val read = session(LocalDateTime(2026, 3, 1, 9, 0), 30, book = "book", from = 0.5, to = 1.0)
        val withRow = goals.copy(syncedReadings = listOf(synced("book", 1.0, 2026, 3, 1)))
        assertEquals(1, progress(listOf(read), october, goals = withRow).booksFinishedThisYear)
    }

    @Test
    fun linkedCopiesCountOnceAcrossSessionsMarksAndSyncedRows() {
        val linked = goals.copy(
            linkIds = mapOf("ebook" to "link-1", "audio" to "link-1"),
            syncedReadings = listOf(synced("audio", 1.0, 2026, 4, 1)),
            finishMarks = mapOf("ebook" to BookFinishMark(finished = true, atMillis = millis(2026, 5, 1))),
        )
        val read = session(LocalDateTime(2026, 3, 1, 9, 0), 30, book = "ebook", from = 0.5, to = 1.0)
        assertEquals(1, progress(listOf(read), october, goals = linked).booksFinishedThisYear)
        // Not linked: two books.
        assertEquals(2, progress(listOf(read), october, goals = linked.copy(linkIds = emptyMap())).booksFinishedThisYear)
    }

    @Test
    fun aRereadFinishedElsewhereAfterUnreadCountsWhenALittleLower() {
        val rows = listOf(synced("abs", 0.997, 2026, 3, 1), synced("abs", 0.993, 2026, 9, 1))
        val unread = goals.copy(syncedReadings = rows, finishMarks = mapOf("abs" to BookFinishMark(finished = false, atMillis = millis(2026, 5, 1))))
        assertEquals(1, progress(emptyList(), october, goals = unread).booksFinishedThisYear)
    }

    @Test
    fun aLaterUnreadMarkCancelsASyncedFinish() {
        val rows = listOf(synced("abs", 1.0, 2026, 3, 1))
        val unread = goals.copy(syncedReadings = rows, finishMarks = mapOf("abs" to BookFinishMark(finished = false, atMillis = millis(2026, 4, 1))))
        assertEquals(0, progress(emptyList(), october, goals = unread).booksFinishedThisYear)
        // Unread on a linked copy cancels too: the latest mark among the linked copies decides.
        val onOtherCopy = goals.copy(
            syncedReadings = rows,
            linkIds = mapOf("abs" to "link", "ebook" to "link"),
            finishMarks = mapOf("ebook" to BookFinishMark(finished = false, atMillis = millis(2026, 4, 1))),
        )
        assertEquals(0, progress(emptyList(), october, goals = onOtherCopy).booksFinishedThisYear)
    }

    @Test
    fun aSyncedFinishAtTheSameMomentAsAnUnreadMarkWins() {
        val sameMoment = goals.copy(
            syncedReadings = listOf(synced("abs", 1.0, 2026, 3, 1)),
            finishMarks = mapOf("abs" to BookFinishMark(finished = false, atMillis = millis(2026, 3, 1))),
        )
        assertEquals(1, progress(emptyList(), october, goals = sameMoment).booksFinishedThisYear)
    }

    @Test
    fun aRereadAfterASyncedFinishKeepsIt() {
        // The row is the furthest reached that year; reading again from the start later adds a low session, no removal.
        val withRow = goals.copy(syncedReadings = listOf(synced("abs", 1.0, 2026, 3, 1)))
        val reread = session(LocalDateTime(2026, 6, 1, 9, 0), 30, book = "abs", from = 0.0, to = 0.3)
        assertEquals(1, progress(listOf(reread), october, goals = withRow).booksFinishedThisYear)
    }
}
