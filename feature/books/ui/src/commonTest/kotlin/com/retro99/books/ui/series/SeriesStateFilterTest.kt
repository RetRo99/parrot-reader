package com.retro99.books.ui.series

import com.retro99.books.domain.BookReadingState
import com.retro99.books.ui.series.model.SeriesListUiModel
import kotlin.test.Test
import kotlin.test.assertEquals

/** QA-BUG-0900: the Library's reading-state filter also narrows the Series view, which shows its chip. */
class SeriesStateFilterTest {
    private fun series(uuid: String, books: Int, started: Int = 0, finished: Int = 0) =
        SeriesListUiModel(uuid, uuid, featured = null, coverUrl = null, bookCount = books, finishedCount = finished, startedCount = started)

    private val all = listOf(
        series("untouched", books = 3),
        series("midway", books = 3, started = 1),
        series("done", books = 2, finished = 2),
        series("mixed", books = 3, started = 1, finished = 1),
    )

    private fun BookReadingState?.ids() = all.matchingState(this).map { it.uuid }

    @Test
    fun `no state leaves every series`() = assertEquals(listOf("untouched", "midway", "done", "mixed"), null.ids())

    @Test
    fun `Not started keeps a series with a book not opened`() =
        assertEquals(listOf("untouched", "midway", "mixed"), BookReadingState.NotStarted.ids())

    @Test
    fun `Started keeps a series with a book opened and not finished`() =
        assertEquals(listOf("midway", "mixed"), BookReadingState.Started.ids())

    @Test
    fun `Finished keeps a series with a finished book`() =
        assertEquals(listOf("done", "mixed"), BookReadingState.Finished.ids())
}
