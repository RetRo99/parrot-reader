package com.retro99.home.ui.navigation

import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.model.BookDomainModel
import com.retro99.books.ui.list.ImportedBookToOpen
import com.retro99.server.api.MediaResource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** QA-BUG-0321: what the library does with a book it just imported, for each type, from the import result to the screen that opens. */
class ImportedBookNavigationTest {
    private fun screenFor(mediaType: String): Pair<BookType, Boolean> {
        val imported = ImportedBookToOpen("book-1", BookType.fromValue(mediaType))
        val intent = openImportedBookIntent(imported.bookId, imported.bookType)
        assertEquals(LOCAL_SERVER_ID, intent.serverId)
        assertEquals("book-1", intent.bookUuid)
        // The same function HomeNavigationViewModel opens the reader with (QA-BUG-0336).
        val destination = readerDestination(intent.serverId, intent.bookUuid, intent.bookType)
        assertEquals("book-1", destination.bookUuid)
        return destination.bookType to destination.opensAudiobookPlayer()
    }

    @Test
    fun `an imported audiobook opens the audiobook player`() {
        assertEquals(BookType.AUDIOBOOK to true, screenFor("audiobook"))
    }

    @Test
    fun `an imported ebook opens the reader as an ebook`() {
        assertEquals(BookType.EBOOK to false, screenFor("ebook"))
    }

    @Test
    fun `an imported narrated epub opens the reader as a read-along not an ebook and not the player`() {
        val (type, player) = screenFor("readaloud")
        assertEquals(BookType.READALOUD, type)
        assertFalse(player)
        assertTrue(screenFor("pdf").first == BookType.EBOOK)
    }

    private fun libraryBook(vararg resources: MediaResource) = BookDomainModel.LibraryBook(
        uuid = "book-1", serverId = LOCAL_SERVER_ID, serverType = null, title = "t", description = null, coverUrl = null,
        author = null, publicationDate = null, addedAt = "2026-11-14", lastOpenedAt = null, mediaResources = resources.toList(),
    )

    @Test
    fun `a downloaded audiobook opens as an audiobook from the Downloads list`() {
        assertEquals(BookType.AUDIOBOOK, libraryBookTypeToOpen(libraryBook(MediaResource("audiobook", localPath = "/books/a.m4b"))))
    }

    @Test
    fun `a downloaded ebook and a book that cannot be read open as an ebook`() {
        assertEquals(BookType.EBOOK, libraryBookTypeToOpen(libraryBook(MediaResource("ebook", localPath = "/books/a.epub"))))
        assertEquals(BookType.EBOOK, libraryBookTypeToOpen(null))
    }

    @Test
    fun `a book whose audio is only in Parrot Cloud opens as the type it holds on this device`() {
        val book = libraryBook(MediaResource("audiobook"), MediaResource("ebook", localPath = "/books/a.epub"))
        assertEquals(BookType.EBOOK, libraryBookTypeToOpen(book))
    }

    @Test
    fun `a narrated epub opened from another app opens as the read-along it was stored as`() {
        val book = libraryBook(MediaResource("readaloud", localPath = "/library/b_readaloud.epub"))
        assertEquals(BookType.READALOUD, deepLinkTypeToOpen(LOCAL_SERVER_ID, BookType.EBOOK, book))
    }

    @Test
    fun `an open request keeps its own type for a book not found here or on a server`() {
        assertEquals(BookType.AUDIOBOOK, deepLinkTypeToOpen(LOCAL_SERVER_ID, BookType.AUDIOBOOK, null))
        assertEquals(BookType.READALOUD, deepLinkTypeToOpen("abs-1", BookType.READALOUD, libraryBook(MediaResource("ebook", localPath = "/a.epub"))))
        assertEquals(BookType.EBOOK, deepLinkTypeToOpen(LOCAL_SERVER_ID, BookType.EBOOK, libraryBook(MediaResource("readaloud"))))
    }
}

