package com.retro99.books.domain.model

import com.retro99.books.domain.BookReadingState

/** The book to read after the last finished one in [seriesName]. */
data class ContinueSeriesItem(
    val seriesKey: String,
    val seriesName: String,
    val book: BookDomainModel,
    val position: Double?,
    /** When the finished book before it was last read, for ordering; null when unknown. */
    val finishedAtMillis: Long?,
)

/**
 * "Continue series": for each series on each server, the book right after the last finished one,
 * when it is in the library (or on that server) and not started. Same-named series on different
 * servers are different series, so a book on one server never follows a finished book of another;
 * a book linked across servers belongs to each of them. Books are taken in the series' order;
 * both need a number, so a book with none is never "after" another, and the next number must be
 * higher. Series read most recently come first.
 */
fun continueSeries(series: List<SeriesBrowseEntry>): List<ContinueSeriesItem> = series.flatMap { entry ->
    val servers = entry.books.flatMap { book -> book.servers() }.distinct()
    servers.mapNotNull { server ->
        val ordered = entry.books.filter { it.position != null && server in it.servers() }
        val lastFinished = ordered.indexOfLast { it.finished }
        if (lastFinished < 0) return@mapNotNull null
        val done = ordered[lastFinished]
        val next = ordered.getOrNull(lastFinished + 1) ?: return@mapNotNull null
        if (next.state != BookReadingState.NotStarted || next.position!! <= done.position!!) return@mapNotNull null
        ContinueSeriesItem("$server|${entry.key}", entry.name, next.book, next.position, done.positionAtMillis)
    }
}.distinctBy { it.book.serverId to it.book.uuid }
    .sortedWith(compareByDescending<ContinueSeriesItem> { it.finishedAtMillis ?: Long.MIN_VALUE }.thenBy { normalisedSeriesName(it.seriesName) })

/** Every server the book is on: the copy shown and each copy linked to it. */
private fun SeriesBrowseBook.servers(): Set<String> = sources.map { it.serverId }.toSet() + book.serverId
