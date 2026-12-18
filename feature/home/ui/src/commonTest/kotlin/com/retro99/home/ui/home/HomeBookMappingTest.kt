package com.retro99.home.ui.home

import com.retro99.books.domain.BookFinishMark
import com.retro99.books.domain.BookReadingState
import com.retro99.books.domain.model.BookDomainModel
import com.retro99.books.domain.model.BookProgressInfoDomainModel
import com.retro99.books.domain.model.BookHome
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.domain.model.links.LinkedCopy
import com.retro99.books.domain.model.BookWithProgressDomainModel
import com.retro99.server.api.MediaResource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A library entry becomes a Home book with the same state every library view shows. */
class HomeBookMappingTest {
    private fun entry(
        progression: Double?,
        lastOpened: Long? = null,
        positionAt: Long? = null,
        media: List<MediaResource> = listOf(MediaResource("readaloud")),
        author: String? = "Jane Austen",
    ) = BookWithProgressDomainModel(
        book = BookDomainModel.LibraryBook("u", "s", null, "Emma", null, "http://c", author, null, "2026-01-01", null, media),
        progressInfo = progression?.let {
            BookProgressInfoDomainModel("u", it, null, false, false, false, positionAtMillis = positionAt)
        },
        lastOpenedMillis = lastOpened,
    )

    @Test
    fun `a book with a saved position is started and shows its percent`() {
        val book = entry(0.4, positionAt = 50).toHomeBook(null)
        assertEquals(BookReadingState.Started, book.state)
        assertEquals(40, book.percent)
        assertEquals("Jane Austen", book.author)
        assertEquals(BookType.READALOUD, book.bookType)
    }

    @Test
    fun `a book never opened is not started`() {
        assertEquals(BookReadingState.NotStarted, entry(null).toHomeBook(null).state)
    }

    @Test
    fun `a hand finished mark makes a started book finished`() {
        assertEquals(BookReadingState.Finished, entry(0.4, positionAt = 50).toHomeBook(BookFinishMark(true, 100)).state)
    }

    @Test
    fun `the read time is the later of the position and the last opened time`() {
        assertEquals(90L, entry(0.4, lastOpened = 90, positionAt = 50).toHomeBook(null).lastReadMillis)
        assertNull(entry(null).toHomeBook(null).lastReadMillis)
    }

    @Test
    fun `a blank author is no author and a book with no files defaults to an ebook`() {
        val book = entry(0.1, media = emptyList(), author = " ").toHomeBook(null)
        assertNull(book.author)
        assertEquals(BookType.EBOOK, book.bookType)
    }

    @Test
    fun `a book with an ebook and an audiobook defaults to the ebook whatever the file order`() {
        val media = listOf(MediaResource("audiobook"), MediaResource("ebook"))
        assertEquals(BookType.EBOOK, entry(0.1, media = media).toHomeBook(null).bookType)
    }

    @Test
    fun `a book with a readaloud and an audiobook defaults to the readaloud`() {
        val media = listOf(MediaResource("audiobook"), MediaResource("readaloud"))
        assertEquals(BookType.READALOUD, entry(0.1, media = media).toHomeBook(null).bookType)
    }

    @Test
    fun `a book with only an audiobook defaults to the audiobook`() {
        assertEquals(BookType.AUDIOBOOK, entry(0.1, media = listOf(MediaResource("audiobook"))).toHomeBook(null).bookType)
    }

    @Test
    fun `the copies of a linked book carry their servers`() {
        val other = LinkedCopy(CopyKey(CopySource.Storyteller, "o"), "s2", "o", "Emma", BookHome.Storyteller, false, false, false, false)
        val withCopies = entry(0.4).let { it.copy(book = it.book.withLinkedCopies(listOf(other))) }
        assertEquals(setOf(HomeCopy("s", "u"), HomeCopy("s2", "o")), withCopies.toHomeBook(null).copies)
    }
}
