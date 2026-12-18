package com.retro99.books.ui.list

import com.retro99.books.domain.model.BookHome
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.MediaResourceUiModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QueueableBooksTest {
    private fun library(uuid: String, mediaType: String, localPath: String?) = BookUiModel.LibraryBook(
        uuid = uuid, serverId = "parrot", serverType = null, title = uuid, description = null, coverUrl = null,
        author = null, publicationDate = null, addedAt = "2026-11-13", lastOpenedAt = null, home = BookHome.ThisDevice,
        mediaResources = listOf(MediaResourceUiModel(mediaType, localPath, "Available", null, null, null)),
    )

    @Test
    fun `an audiobook on this device can be queued`() {
        assertTrue(library("a", "audiobook", "/books/a").queueable())
    }

    @Test
    fun `a Parrot Cloud audiobook that is not on this device cannot be queued`() {
        assertFalse(library("a", "audiobook", null).queueable())
    }

    @Test
    fun `a book with no audiobook cannot be queued`() {
        assertFalse(library("a", "ebook", "/books/a").queueable())
    }

    @Test
    fun `a pick is split into what is queued and what needs downloading first`() {
        val onDevice = library("a", "audiobook", "/books/a")
        val pick = listOf(onDevice, library("b", "audiobook", null), library("c", "ebook", "/c")).queuePick()
        assertEquals(listOf<BookUiModel>(onDevice), pick.books)
        assertEquals(1, pick.notOnDevice)
    }
}
