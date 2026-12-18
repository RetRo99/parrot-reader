package com.retro99.reader.ui.audiobook

import com.retro99.books.domain.model.BookDomainModel
import com.retro99.books.domain.model.PersonDomainModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AudiobookAuthorLineTest {

    @Test
    fun `a library book shows its author`() {
        assertEquals("Charles Dudley Warner", libraryBook("Charles Dudley Warner").authorLine())
    }

    @Test
    fun `a blank or missing author shows nothing`() {
        assertNull(libraryBook(null).authorLine())
        assertNull(libraryBook("  ").authorLine())
        assertNull(storytellerBook(emptyList()).authorLine())
    }

    @Test
    fun `a Storyteller book joins its authors`() {
        assertEquals("Ann Author, Bob Writer", storytellerBook(listOf("Ann Author", "Bob Writer")).authorLine())
    }

    private fun libraryBook(author: String?) = BookDomainModel.LibraryBook(
        uuid = "book",
        serverId = "local",
        serverType = null,
        title = "Book",
        description = null,
        coverUrl = null,
        author = author,
        publicationDate = null,
        addedAt = "2026-10-17T00:00:00Z",
        lastOpenedAt = null,
        mediaResources = emptyList(),
    )

    private fun storytellerBook(authors: List<String>) = BookDomainModel.StorytellerBook(
        uuid = "book",
        serverId = "storyteller",
        serverType = null,
        title = "Book",
        description = null,
        coverUrl = null,
        id = 1,
        language = null,
        createdAt = null,
        updatedAt = null,
        publicationDate = null,
        rating = null,
        suffix = null,
        subtitle = null,
        ebookCoverUrl = null,
        audiobookCoverUrl = null,
        authors = authors.map { PersonDomainModel(uuid = it, id = null, name = it, fileAs = null, createdAt = null, updatedAt = null) },
        narrators = emptyList(),
        creators = emptyList(),
        series = emptyList(),
        tags = emptyList(),
        collections = emptyList(),
        status = null,
        ebook = null,
        audiobook = null,
        readaloud = null,
    )
}
