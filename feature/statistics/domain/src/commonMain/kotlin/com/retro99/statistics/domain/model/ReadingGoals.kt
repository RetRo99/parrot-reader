package com.retro99.statistics.domain.model

import com.retro99.books.domain.BookFinishMark
import com.retro99.books.domain.BookLength

/**
 * The reader's goals; 0 means the goal is off. Both are off by default. [finishMarks] (book uuid
 * to its hand "Mark as finished" / "Mark as unread") come from the same synced settings; the
 * books goal counts them. [lengths] (book uuid to the copy's counted length, local to this device)
 * decide which sessions reached the end, as on every screen. [syncedReadings] are the furthest
 * places other devices reached, per book and local year, as they synced here (local to this
 * device). [linkIds] (copy uuid to its live link id) make linked copies one book.
 */
data class ReadingGoals(
    val dailyMinutes: Int = 0,
    val booksPerYear: Int = 0,
    val finishMarks: Map<String, BookFinishMark> = emptyMap(),
    val lengths: Map<String, BookLength> = emptyMap(),
    val syncedReadings: List<SyncedReading> = emptyList(),
    val linkIds: Map<String, String> = emptyMap(),
) {
    val isAnySet: Boolean get() = dailyMinutes > 0 || booksPerYear > 0
}

/** The furthest place another device reached in a book, and when, in one local year. */
data class SyncedReading(val bookUuid: String, val progression: Double, val reachedAtMillis: Long)

/**
 * Progress towards [goals], in the device's time zone: reading today, days of this week
 * (from the locale's first day) that reached the daily goal, and books finished in [year].
 * [booksOnTrack]: at least as many books finished as the goal spread evenly over the days of
 * [year] already past.
 */
data class ReadingGoalsProgress(
    val goals: ReadingGoals,
    val todayMs: Long,
    val dailyGoalDaysThisWeek: Int,
    val booksFinishedThisYear: Int,
    val year: Int,
    val booksOnTrack: Boolean,
) {
    val dailyTargetMs: Long get() = goals.dailyMinutes * 60_000L
    val dailyGoalMet: Boolean get() = goals.dailyMinutes > 0 && todayMs >= dailyTargetMs
    val booksToGo: Int get() = (goals.booksPerYear - booksFinishedThisYear).coerceAtLeast(0)
}
