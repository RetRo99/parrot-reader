package com.retro99.statistics.domain.model

/** Totals over all reading sessions; the rest of the dashboard is the [StatisticsOverview]. */
data class ReadingStatisticsDomainModel(
    val totalSessions: Long,
    val totalBooksRead: Long,
)
