package com.retro99.books.ui.model

import com.retro99.books.domain.model.BookKind
import kotlin.test.Test
import kotlin.test.assertEquals

class ServerBookKindTest {

    private fun serverBook(ebookKind: String?) = BookUiModel.StorytellerBook(
        uuid = "b", serverId = "s", serverType = null, title = "T", description = null, coverUrl = null,
        subtitle = null, authors = emptyList(), series = emptyList(), tags = emptyList(), statusName = null,
        rating = null, publicationDate = null, dateAdded = null, hasEbook = true, hasAudiobook = false,
        hasReadaloud = false, ebookFilepath = null, audiobookFilepath = null, readaloudFilepath = null,
        ebookKind = ebookKind,
    )

    @Test
    fun `a server book takes its ebook kind from the server's format`() {
        assertEquals(BookKind.PDF, serverBook("pdf").kind)
        assertEquals(BookKind.COMIC, serverBook("cbz").kind)
        assertEquals(BookKind.EPUB, serverBook(null).kind)
    }
}
