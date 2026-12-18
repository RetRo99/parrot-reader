package com.retro99.books.ui.list

import com.retro99.base.server.ServerType
import com.retro99.books.domain.SmartField
import com.retro99.books.domain.model.BookHome
import com.retro99.books.domain.BookFileTransfer
import com.retro99.books.ui.components.visibleCloudUploads
import com.retro99.books.ui.detail.showCloudLocations
import com.retro99.books.ui.detail.showUploadWait
import com.retro99.books.ui.edit.showCloudEditNote
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.showHomeBadge
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The copy sweep: what is left on the book screens while Parrot Cloud takes no books. */
class CloudSyncOnlySweepTest {
    private fun book(home: BookHome, uuid: String = "1") = BookUiModel.StorytellerBook(
        uuid = uuid, serverId = "s", serverType = ServerType.Storyteller, title = "t",
        description = null, coverUrl = null, subtitle = null,
        authors = emptyList(), series = emptyList(), tags = emptyList(),
        statusName = null, rating = null, publicationDate = null, dateAdded = null,
        hasEbook = true, hasAudiobook = false, hasReadaloud = false,
        ebookFilepath = null, audiobookFilepath = null, readaloudFilepath = null,
        home = home,
    )

    private fun upload() = BookFileTransfer(
        transferId = "t", serverId = "parrot-cloud", libraryBookId = "book", direction = "upload",
        mediaType = "ebook", state = "transferring", bytesTransferred = 45L, totalBytes = 100L,
        attemptCount = 1, lastError = null,
    )

    private fun sources(enabled: Boolean) =
        BooksListViewState(books = listOf(book(BookHome.ThisDevice)), bookStorageEnabled = enabled)
            .smartOptions(SmartField.Source).map { it.value }

    @Test
    fun `the smart shelf source choices offer Parrot Cloud only with book storage on`() {
        assertTrue("cloud" in sources(enabled = true))
        assertFalse("cloud" in sources(enabled = false))
        assertEquals(listOf("device", "storyteller", "abs"), sources(enabled = false))
    }

    @Test
    fun `a Parrot Cloud book and a device book are two homes on the shelf only with book storage on`() {
        val books = listOf(book(BookHome.ThisDevice, "1"), book(BookHome.ParrotCloud, "2"))

        assertTrue(books.showHomeBadge(bookStorageEnabled = true))
        assertFalse(books.showHomeBadge(bookStorageEnabled = false))
    }

    @Test
    fun `signed in to Parrot Cloud never makes a home badge while book storage is off`() {
        val books = listOf(book(BookHome.ParrotCloud, "2"))

        assertTrue(books.showHomeBadge(signedInToCloud = true, bookStorageEnabled = true))
        assertFalse(books.showHomeBadge(signedInToCloud = true, bookStorageEnabled = false))
    }

    @Test
    fun `the state's server badge follows the same rule`() {
        val books = listOf(book(BookHome.ThisDevice, "1"), book(BookHome.ParrotCloud, "2"))

        assertTrue(BooksListViewState(books = books, bookStorageEnabled = true).showServerBadge)
        assertFalse(BooksListViewState(books = books, bookStorageEnabled = false).showServerBadge)
    }

    @Test
    fun `the Parrot Cloud row on a book page shows only with an account and book storage on`() {
        assertTrue(showCloudLocations(parrotActive = true, bookStorageEnabled = true))
        assertFalse(showCloudLocations(parrotActive = true, bookStorageEnabled = false))
        assertFalse(showCloudLocations(parrotActive = false, bookStorageEnabled = true))
    }

    @Test
    fun `a book with narration audio never shows the Parrot Cloud row`() {
        assertFalse(showCloudLocations(parrotActive = true, bookStorageEnabled = true, hasNarration = true))
    }

    @Test
    fun `a narrated edition's saved file name drops what file systems refuse`() {
        assertEquals("Emma_ a_b (narrated).epub", com.retro99.books.ui.detail.narratedFileName("Emma: a/b (narrated)"))
        assertEquals("Narrated book.epub", com.retro99.books.ui.detail.narratedFileName("  "))
    }

    @Test
    fun `available after upload finishes shows only with book storage on`() {
        assertTrue(showUploadWait(awaitingUpload = true, bookStorageEnabled = true))
        assertFalse(showUploadWait(awaitingUpload = true, bookStorageEnabled = false))
        assertFalse(showUploadWait(awaitingUpload = false, bookStorageEnabled = true))
    }

    @Test
    fun `the saves to your Parrot Cloud library note shows only with book storage on`() {
        assertTrue(showCloudEditNote(syncsToCloud = true, bookStorageEnabled = true))
        assertFalse(showCloudEditNote(syncsToCloud = true, bookStorageEnabled = false))
        assertFalse(showCloudEditNote(syncsToCloud = false, bookStorageEnabled = true))
    }

    @Test
    fun `the uploading to Parrot Cloud line on a book card shows only with book storage on`() {
        val uploads = listOf(upload())

        assertEquals(uploads, visibleCloudUploads(uploads, bookStorageEnabled = true))
        assertEquals(emptyList(), visibleCloudUploads(uploads, bookStorageEnabled = false))
    }
}
