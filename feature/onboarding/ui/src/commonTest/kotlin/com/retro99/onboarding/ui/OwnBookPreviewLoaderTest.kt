package com.retro99.onboarding.ui

import com.retro99.books.domain.BookExcerpt
import com.retro99.books.domain.BookExcerptReader
import com.retro99.books.domain.model.BookDomainModel.LibraryBook
import com.retro99.server.api.MediaResource
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** What the card learns from the library book and its file (QA-BUG-2877). */
class OwnBookPreviewLoaderTest {
    private class Reader(val result: BookExcerpt?) : BookExcerptReader {
        val calls = mutableListOf<Pair<String, Boolean>>()
        override suspend fun read(filePath: String, isPdf: Boolean): BookExcerpt? { calls += filePath to isPdf; return result }
    }

    private fun book(vararg resources: MediaResource, author: String? = "Marcus Aurelius", cover: String? = "file:///cover.png") = LibraryBook(
        uuid = "b1", serverId = "local", serverType = null, title = "The Meditations", description = null, coverUrl = cover,
        author = author, publicationDate = null, addedAt = "2026-11-30", lastOpenedAt = null, mediaResources = resources.toList(),
    )

    private val epub = MediaResource(mediaType = "ebook", localPath = "/books/a.epub", kind = "epub")
    private val pdf = MediaResource(mediaType = "ebook", localPath = "/books/a.pdf", kind = "pdf")

    @Test
    fun `an epub is read as an epub and its author cover and lines come back`() = runTest {
        val reader = Reader(BookExcerpt.Lines("A Scandal in Bohemia", "To Sherlock Holmes she is always the woman."))
        val preview = loadOwnBookPreview(book(epub), reader)
        assertEquals(listOf("/books/a.epub" to false), reader.calls)
        assertEquals(OwnBookPreview("Marcus Aurelius", "file:///cover.png", PreviewText.Lines("A Scandal in Bohemia", "To Sherlock Holmes she is always the woman.")), preview)
    }

    @Test
    fun `a pdf is read as a pdf and a scan is unavailable`() = runTest {
        val reader = Reader(BookExcerpt.NoText)
        assertEquals(PreviewText.Unavailable, loadOwnBookPreview(book(pdf), reader).text)
        assertEquals(listOf("/books/a.pdf" to true), reader.calls)
    }

    @Test
    fun `a platform that reads no text shows no block but keeps author and cover`() = runTest {
        val preview = loadOwnBookPreview(book(epub), Reader(null))
        assertEquals(OwnBookPreview("Marcus Aurelius", "file:///cover.png", PreviewText.None), preview)
    }

    @Test
    fun `a book with no file on this device or no book at all has no text and asks nothing`() = runTest {
        val reader = Reader(BookExcerpt.NoText)
        assertEquals(PreviewText.None, loadOwnBookPreview(book(MediaResource(mediaType = "ebook", localPath = null)), reader).text)
        assertEquals(OwnBookPreview(), loadOwnBookPreview(null, reader))
        assertEquals(emptyList(), reader.calls)
    }

    @Test
    fun `a blank author is no author`() = runTest {
        assertEquals(null, loadOwnBookPreview(book(epub, author = "  "), Reader(null)).author)
    }
}
