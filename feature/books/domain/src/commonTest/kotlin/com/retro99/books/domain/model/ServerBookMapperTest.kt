package com.retro99.books.domain.model

import com.retro99.server.api.ServerBook
import com.retro99.server.api.ServerType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ServerBookMapperTest {

    @Test
    fun `toBookDomainModel keeps the language and identifiers of a server book`() {
        // Given
        val serverBook = serverBook(isLocal = false, serverType = ServerType.Audiobookshelf)

        // When
        val book = assertIs<BookDomainModel.StorytellerBook>(serverBook.toBookDomainModel())

        // Then
        assertEquals("en", book.language)
        assertEquals("9780261102217", book.isbn)
        assertEquals("B007978NPG", book.asin)
    }

    @Test
    fun `toBookDomainModel keeps the isbn of a library book`() {
        // Given
        val serverBook = serverBook(isLocal = true, serverType = ServerType.Local)

        // When
        val book = assertIs<BookDomainModel.LibraryBook>(serverBook.toBookDomainModel())

        // Then
        assertEquals("9780261102217", book.isbn)
    }

    @Test
    fun `an ebook of a kind this platform cannot read is left out`() {
        val epub = serverBook(isLocal = false, serverType = ServerType.Audiobookshelf)
        assertIs<BookDomainModel.StorytellerBook>(epub.toBookDomainModel()).also { book ->
            assertEquals(null, book.ebook?.kind)
            assertEquals(true, book.ebook != null)
        }
        // A kind this platform's reader does not open yet (none once every reader has landed).
        BookKind.entries.firstOrNull { kind -> kind !in ReaderCapabilities.readableKinds }?.let { unreadable ->
            val book = epub.copy(ebookKind = unreadable.value)
            assertEquals(null, assertIs<BookDomainModel.StorytellerBook>(book.toBookDomainModel()).ebook)
        }
        val pdf = epub.copy(ebookKind = "pdf")
        assertEquals(false, pdf.copy(ebookKind = "mobi").hasReadableEbookKind(BookKind.entries.toSet()))
        assertEquals(true, pdf.hasReadableEbookKind(setOf(BookKind.EPUB, BookKind.PDF)))
        assertEquals(true, epub.copy(ebookKind = "cbz").hasReadableEbookKind(setOf(BookKind.EPUB, BookKind.COMIC)))
    }

    @Test
    fun `a book whose files are missing on the server carries that to its media`() {
        val missing = serverBook(isLocal = false, serverType = ServerType.Audiobookshelf).copy(hasAudiobook = true, missingOnServer = true)
        val book = assertIs<BookDomainModel.StorytellerBook>(missing.toBookDomainModel())
        assertEquals(1, book.ebook?.missing)
        assertEquals(1, book.audiobook?.missing)
        val present = assertIs<BookDomainModel.StorytellerBook>(serverBook(isLocal = false, serverType = ServerType.Audiobookshelf).toBookDomainModel())
        assertEquals(null, present.ebook?.missing)
    }

    private fun serverBook(isLocal: Boolean, serverType: ServerType) = ServerBook(
        uuid = "book-1",
        serverId = "server-1",
        title = "The Hobbit",
        description = null,
        coverUrl = null,
        authors = listOf("J. R. R. Tolkien"),
        narrators = emptyList(),
        series = emptyList(),
        tags = emptyList(),
        hasEbook = true,
        hasAudiobook = false,
        hasReadaloud = false,
        isLocal = isLocal,
        serverType = serverType,
        language = "en",
        isbn = "9780261102217",
        asin = "B007978NPG",
    )
}
