package com.retro99.books.domain.model

import com.retro99.books.domain.BookFinishMark
import com.retro99.books.domain.model.links.testServerBook
import kotlin.test.Test
import kotlin.test.assertEquals

class ContinueSeriesTest {
    private fun book(
        id: String,
        position: Double?,
        progress: Double? = null,
        mark: BookFinishMark? = null,
        at: Long? = null,
        server: String = "storyteller-1",
        alsoOn: List<String> = emptyList(),
    ) = SeriesBrowseBook(
        key = id, book = testServerBook(id, title = id, serverId = server), position = position, progress = progress,
        sources = (listOf(server) + alsoOn).map { SeriesSource(it, id) }, mark = mark, positionAtMillis = at,
    )

    private fun series(name: String, vararg books: SeriesBrowseBook) =
        SeriesBrowseEntry(seriesBrowseKey(name), name, emptyList(), books.toList())

    private fun titles(vararg entries: SeriesBrowseEntry) = continueSeries(entries.toList()).map { it.book.title }

    @Test
    fun `the book after the last finished one is shown`() {
        assertEquals(listOf("two"), titles(series("S", book("one", 1.0, 1.0), book("two", 2.0), book("three", 3.0))))
    }

    @Test
    fun `nothing finished shows nothing`() {
        assertEquals(emptyList(), titles(series("S", book("one", 1.0, 0.4), book("two", 2.0))))
    }

    @Test
    fun `a next book already started is not shown`() {
        assertEquals(emptyList(), titles(series("S", book("one", 1.0, 1.0), book("two", 2.0, 0.1))))
    }

    @Test
    fun `a finished last book has nothing after it`() {
        assertEquals(emptyList(), titles(series("S", book("one", 1.0, 1.0), book("two", 2.0, 1.0))))
    }

    @Test
    fun `the last finished one counts when an earlier one is not finished`() {
        assertEquals(listOf("three"), titles(series("S", book("one", 1.0), book("two", 2.0, 1.0), book("three", 3.0))))
    }

    @Test
    fun `a hand mark counts as finished`() {
        assertEquals(listOf("two"), titles(series("S", book("one", 1.0, mark = BookFinishMark(true, 5)), book("two", 2.0))))
    }

    @Test
    fun `a number gap is stepped over`() {
        assertEquals(listOf("four"), titles(series("S", book("two", 2.0, 1.0), book("four", 4.0))))
    }

    @Test
    fun `books without a number are not in the order`() {
        assertEquals(emptyList(), titles(series("S", book("one", 1.0, 1.0), book("extra", null))))
    }

    @Test
    fun `a same number is not the next book`() {
        assertEquals(emptyList(), titles(series("S", book("one", 1.0, 1.0), book("also one", 1.0))))
    }

    @Test
    fun `series read most recently come first`() {
        val older = series("Old", book("o1", 1.0, 1.0, at = 10), book("o2", 2.0))
        val newer = series("New", book("n1", 1.0, 1.0, at = 99), book("n2", 2.0))
        val unknown = series("Alpha", book("a1", 1.0, 1.0), book("a2", 2.0))
        assertEquals(listOf("n2", "o2", "a2"), titles(older, unknown, newer))
    }

    @Test
    fun `a series with one book shows nothing`() {
        assertEquals(emptyList(), titles(series("S", book("one", 1.0, 1.0))))
    }

    @Test
    fun `same-named series on different servers are not one series`() {
        assertEquals(
            emptyList(),
            titles(series("Saga", book("one", 1.0, 1.0, server = "a"), book("two", 2.0, server = "b"))),
        )
    }

    @Test
    fun `each server continues its own series with its own key`() {
        val items = continueSeries(
            listOf(
                series(
                    "Saga",
                    book("a1", 1.0, 1.0, server = "a"), book("a2", 2.0, server = "a"),
                    book("b1", 1.0, 1.0, server = "b"), book("b2", 2.0, server = "b"),
                ),
            ),
        )
        assertEquals(setOf("a2", "b2"), items.map { it.book.title }.toSet())
        assertEquals(2, items.map { it.seriesKey }.toSet().size)
    }

    @Test
    fun `a book linked across two servers joins both`() {
        assertEquals(
            listOf("two"),
            titles(series("Saga", book("one", 1.0, 1.0, server = "a", alsoOn = listOf("b")), book("two", 2.0, server = "b"))),
        )
    }

    @Test
    fun `a book on both servers is shown once`() {
        val items = continueSeries(
            listOf(series("Saga", book("one", 1.0, 1.0, server = "a", alsoOn = listOf("b")), book("two", 2.0, server = "a", alsoOn = listOf("b")))),
        )
        assertEquals(listOf("two"), items.map { it.book.title })
    }
}
