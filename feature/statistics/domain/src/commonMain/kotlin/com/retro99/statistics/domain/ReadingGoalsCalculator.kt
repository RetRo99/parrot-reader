package com.retro99.statistics.domain

import com.retro99.books.domain.BookFinish
import com.retro99.books.domain.BookFinishMarks
import com.retro99.statistics.domain.model.ReadingGoals
import com.retro99.statistics.domain.model.ReadingGoalsProgress
import com.retro99.statistics.domain.model.ReadingSessionDomainModel
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * Goal progress from the session ledger. Reading time counts on the local day a session
 * started (as on the dashboard). A book counts once in a local year that holds one of its
 * finish events no later "Mark as unread" cancels: a session that carried it to the end by the
 * shared rule ([BookFinish.reached] with the copy's length: at most 1,500 words left, the last page,
 * or [FINISHED_PROGRESSION] when the length is not known) or, after its latest unread mark, any
 * session ending there; its hand "Mark as finished"; or a synced reading at the end (a place
 * another device reached that year, at the time it was read there; a later one a little lower is
 * kept too, so a reread finished after "Mark as unread" counts). Saved positions are not
 * an input: a linked copy's written position or a deleted book's would count as a finish, and a
 * reread would undo one. Synced readings are events instead: this device's linked-copy writes are
 * never recorded, a deleted book's rows go with it, and moving back never lowers a row. Linked
 * copies are one book: events are keyed by the live link id, and the latest mark among the
 * linked copies decides (at the same time, finished wins).
 */
object ReadingGoalsCalculator {

    /** The shared rule's line for "finished" when a copy's length is not known ([BookFinish]). */
    const val FINISHED_PROGRESSION = BookFinish.PROGRESSION

    fun progress(
        goals: ReadingGoals,
        sessions: List<ReadingSessionDomainModel>,
        today: LocalDate,
        timeZone: TimeZone,
        firstDayOfWeek: DayOfWeek,
    ): ReadingGoalsProgress {
        fun Long.localDate() = Instant.fromEpochMilliseconds(this).toLocalDateTime(timeZone).date
        val msByDay = sessions.groupBy({ it.startTime.localDate() }, { it.durationMs })
            .mapValues { (_, durations) -> durations.sum() }
        val weekStart = StatisticsOverviewCalculator.startOfWeek(today, firstDayOfWeek)
        val target = goals.dailyMinutes * 60_000L
        val daysMet = if (target <= 0L) 0 else (0 until 7)
            .map { offset -> weekStart.plus(offset, DateTimeUnit.DAY) }
            .count { day -> day <= today && (msByDay[day] ?: 0L) >= target }
        // Linked copies are one book; a copy outside a live link is its own.
        fun book(uuid: String) = goals.linkIds[uuid] ?: uuid
        val marks = goals.finishMarks.entries.groupBy({ book(it.key) }, { it.value })
            .mapValues { (_, bookMarks) -> BookFinishMarks.latest(bookMarks)!! }
        // A later "Mark as unread" cancels a finish; at the same moment, finished wins. Unread at 0 is
        // an undone mark, which means no mark (as BookFinish.isFinished reads it).
        fun unreadAt(uuid: String) = marks[book(uuid)]?.takeIf { !it.finished && it.atMillis != 0L }?.atMillis
        val readFinishes = sessions
            .filter { session ->
                val length = goals.lengths[session.bookUuid]
                val crossed = !BookFinish.reached(session.startProgression, length)
                val afterUnread = unreadAt(session.bookUuid)?.let { session.endTime >= it } == true
                BookFinish.reached(session.endProgression, length) && (crossed || afterUnread)
            }
            .map { session -> session.bookUuid to session.endTime }
        val handFinishes = goals.finishMarks.filterValues { it.finished }.map { (uuid, mark) -> uuid to mark.atMillis }
        val syncedFinishes = goals.syncedReadings
            .filter { reading -> BookFinish.reached(reading.progression, goals.lengths[reading.bookUuid]) }
            .map { reading -> reading.bookUuid to reading.reachedAtMillis }
        val finished = (readFinishes + handFinishes + syncedFinishes)
            .filter { (uuid, at) -> unreadAt(uuid)?.let { it > at } != true && at.localDate().year == today.year }
            .distinctBy { (uuid, _) -> book(uuid) }
            .size
        return ReadingGoalsProgress(
            goals = goals,
            todayMs = msByDay[today] ?: 0L,
            dailyGoalDaysThisWeek = daysMet,
            booksFinishedThisYear = finished,
            year = today.year,
            booksOnTrack = finished >= goals.booksPerYear * (today.dayOfYear - 1) / LocalDate(today.year, 12, 31).dayOfYear,
        )
    }
}
