package com.retro99.reader.ui.audiobook

import com.retro99.books.domain.model.BookDomainModel
import com.retro99.server.api.MediaResource
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class AudiobookFolderTest {

    @Test
    fun `a library audiobook plays from its library folder`() = runTest {
        // Given
        var cacheAsked = false
        val book = libraryBook(MediaResource(mediaType = "audiobook", localPath = "/library/book_audiobook"))

        // When
        val folder = audiobookFolder(book) { cacheAsked = true; "/cache/book" }

        // Then
        assertEquals("/library/book_audiobook" to false, folder to cacheAsked)
    }

    @Test
    fun `any other book plays from the download cache`() = runTest {
        // A library book with only an EPUB, and no book at all
        assertEquals("/cache/book", audiobookFolder(libraryBook(MediaResource(mediaType = "ebook", localPath = "/library/b.epub"))) { "/cache/book" })
        assertEquals("/cache/book", audiobookFolder(null) { "/cache/book" })
    }

    private fun libraryBook(resource: MediaResource) = BookDomainModel.LibraryBook(
        uuid = "book",
        serverId = "local",
        serverType = null,
        title = "Book",
        description = null,
        coverUrl = null,
        author = null,
        publicationDate = null,
        addedAt = "2026-10-16T00:00:00Z",
        lastOpenedAt = null,
        mediaResources = listOf(resource),
    )
}
