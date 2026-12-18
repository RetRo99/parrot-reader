package com.retro99.statistics.ui.model

import com.retro99.statistics.ui.readingTimeText
import com.retro99.base.formatTimeOfDay
import com.retro99.base.ui.compose.TextWrapper
import com.retro99.books.domain.model.BookType
import com.retro99.statistics.domain.model.BookReadingStatsDomainModel
import com.retro99.statistics.domain.model.ReadingSessionDomainModel
import com.retro99.statistics.domain.model.ReadingStatisticsDomainModel
import com.retro99.translations.StringRes
import resources.translations.statistics_session_speed
import com.retro99.base.formatRecentDate

data class ReadingStatisticsUiModel(
    val totalSessions: Long,
    val totalBooksRead: Long,
)

data class BookReadingStatsUiModel(
    val bookUuid: String,
    val bookTitle: String,
    val coverUrl: String?,
    val totalTimeMs: Long,
    val totalTimeFormatted: TextWrapper,
    val sessionCount: Long,
)

data class ReadingSessionUiModel(
    val id: Long,
    val bookUuid: String,
    val bookTitle: String,
    val bookType: BookType = BookType.EBOOK,
    val startTime: Long,
    val durationMs: Long,
    val durationFormatted: TextWrapper,
    val dateFormatted: String,
    val readingSpeedFormatted: TextWrapper,
    val startTimeFormatted: String = "",
    val endTimeFormatted: String = "",
    val readingSpeedWpm: Int = 0,
    /** Pages turned forward by the reader; null when none were counted. */
    val pagesRead: Int? = null,
    val startProgression: Double? = null,
    val endProgression: Double? = null,
    /** Links to the recap of the same reader session; null when none was recorded. */
    val recapSessionId: String? = null,
)

fun ReadingStatisticsDomainModel.toUiModel() = ReadingStatisticsUiModel(
    totalSessions = totalSessions,
    totalBooksRead = totalBooksRead,
)

fun BookReadingStatsDomainModel.toBookUiModel(): BookReadingStatsUiModel {
    return BookReadingStatsUiModel(
        bookUuid = bookUuid,
        bookTitle = bookTitle,
        coverUrl = coverUrl,
        totalTimeMs = totalDurationMs,
        totalTimeFormatted = readingTimeText(totalDurationMs),
        sessionCount = sessionCount,
    )
}

fun ReadingSessionDomainModel.toSessionUiModel(): ReadingSessionUiModel {
    return ReadingSessionUiModel(
        id = id,
        bookUuid = bookUuid,
        bookTitle = bookTitle,
        bookType = bookType,
        startTime = startTime,
        durationMs = durationMs,
        durationFormatted = readingTimeText(durationMs),
        dateFormatted = formatSessionDate(startTime),
        readingSpeedFormatted = formatReadingSpeed(readingSpeedWpm ?: 0),
        startTimeFormatted = formatTimeOfDay(startTime),
        endTimeFormatted = formatTimeOfDay(endTime),
        readingSpeedWpm = readingSpeedWpm ?: 0,
        pagesRead = pagesRead,
        startProgression = startProgression,
        endProgression = endProgression,
        recapSessionId = recapSessionId,
    )
}

private fun formatReadingSpeed(wpm: Int): TextWrapper {
    return TextWrapper.Resource(StringRes.statistics_session_speed, wpm)
}

private fun formatSessionDate(timestamp: Long): String = "${formatRecentDate(timestamp)}, ${formatTimeOfDay(timestamp)}"
