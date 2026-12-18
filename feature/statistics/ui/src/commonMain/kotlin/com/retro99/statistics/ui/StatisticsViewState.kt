package com.retro99.statistics.ui

import com.retro99.base.result.AppError
import com.retro99.statistics.domain.model.ReadingGoals
import com.retro99.statistics.domain.model.StatisticsOverview
import com.retro99.statistics.domain.model.StatisticsPeriod
import com.retro99.statistics.domain.model.StatisticsRange
import com.retro99.statistics.ui.model.BookReadingStatsUiModel
import com.retro99.statistics.ui.model.ReadingSessionUiModel
import com.retro99.statistics.ui.model.ReadingStatisticsUiModel
import kotlinx.datetime.LocalDate

data class StatisticsViewState(
    val statistics: ReadingStatisticsUiModel? = null,
    val isLoading: Boolean = true,
    val error: AppError? = null,
    val detailState: StatisticsDetailState? = null,
    val range: StatisticsRange = StatisticsRange.WEEK,
    val overview: StatisticsOverview? = null,
    /** Chart bucket selected by the user. */
    val selectedBucketIndex: Int? = null,
    val streakSheetState: StreakSheetState? = null,
    val booksReadDetailState: BooksReadDetailState? = null,
    val sessionsDetailState: SessionsDetailState? = null,
    /** Saved goals; both off by default. */
    val goals: ReadingGoals = ReadingGoals(),
    val isEditingGoals: Boolean = false,
)

/**
 * State for the statistics detail bottom sheet.
 */
data class StatisticsDetailState(
    val period: StatisticsPeriod,
    val books: List<BookReadingStatsUiModel>,
    val isLoading: Boolean = false,
    val error: AppError? = null,
    val isCancelled: Boolean = false,
)

/**
 * State for the streak bottom sheet. [calendarMonth] is the first day of the month shown.
 */
data class StreakSheetState(
    val calendarMonth: LocalDate,
)

/**
 * State for the books read detail bottom sheet.
 */
data class BooksReadDetailState(
    val books: List<BookReadingStatsUiModel>,
    val isLoading: Boolean = false,
    val error: AppError? = null,
    val isCancelled: Boolean = false,
)

/**
 * State for the sessions detail bottom sheet.
 */
data class SessionsDetailState(
    val sessions: List<ReadingSessionUiModel>,
    val totalSessions: Long,
    val isLoading: Boolean = false,
    val error: AppError? = null,
    val isCancelled: Boolean = false,
    /** The tapped session; the sheet shows its detail instead of the list. */
    val selected: SessionDetailState? = null,
)

/**
 * One session's statistics and recap. Viewing never generates a recap.
 */
data class SessionDetailState(
    val session: ReadingSessionUiModel,
    val recap: SessionRecapUiState = SessionRecapUiState.Loading,
    val recapRequestsAllowed: Boolean = false,
    val isRequestingRecap: Boolean = false,
    val recapRequestResult: com.retro99.reader.domain.recap.RecapRequestResult? = null,
    val recapRequestFailed: Boolean = false,
    val recapsAvailable: Boolean = false,
    val recapChapterTitle: String? = null,
    /** The book's counted length, so "Ended at" is its story share as the reader shows it. */
    val length: com.retro99.books.domain.BookLength? = null,
)

internal val SessionDetailState.canRequestRecap: Boolean
    get() = session.recapSessionId != null && recapRequestsAllowed && !isRequestingRecap &&
        recapRequestResult == null && when (val state = recap) {
            SessionRecapUiState.Ready -> true
            // request() wakes normal delivery without skipping its backoff.
            is SessionRecapUiState.FailedRetryable -> true
            is SessionRecapUiState.FailedPermanent -> state.canRetry
            else -> false
        }
