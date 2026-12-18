package com.retro99.books.ui.list

import com.retro99.base.server.ServerType
import com.retro99.books.domain.model.BookHome
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.lazyListKeys
import kotlin.test.Test
import kotlin.test.assertEquals

class LibraryListKeysTest {

    @Test
    fun `the same server added twice gives every library row its own key`() {
        // Given: one Audiobookshelf server added under two addresses, both returning the same book
        val state = BooksListViewState(
            books = listOf(
                serverBook(serverId = "abs-proxy", uuid = "b95e48dd"),
                serverBook(serverId = "abs-direct", uuid = "b95e48dd"),
                serverBook(serverId = "abs-direct", uuid = "c0ffee"),
            ),
        )

        // When
        val keys = state.filteredBooks.lazyListKeys()

        // Then: both copies stay listed, each under a key of its own
        assertEquals(3, keys.size)
        assertEquals(keys.size, keys.toSet().size, "keys: $keys")
    }

    @Test
    fun `without a duplicate server the keys are the book uuids as before`() {
        // Given
        val books = listOf(
            serverBook(serverId = "storyteller", uuid = "s1", title = "A"),
            serverBook(serverId = "abs", uuid = "a1", title = "B"),
        )

        val shown = BooksListViewState(books = books).filteredBooks

        // When
        val keys = shown.lazyListKeys()

        // Then
        assertEquals(shown.map { book -> book.uuid }, keys)
    }

    private fun serverBook(serverId: String, uuid: String, title: String = "Epsilon Meadow") =
        BookUiModel.StorytellerBook(
            uuid = uuid,
            serverId = serverId,
            serverType = ServerType.Audiobookshelf,
            title = title,
            description = null,
            coverUrl = null,
            subtitle = null,
            authors = emptyList(),
            series = emptyList(),
            tags = emptyList(),
            statusName = null,
            rating = null,
            publicationDate = null,
            dateAdded = null,
            hasEbook = true,
            hasAudiobook = false,
            hasReadaloud = false,
            ebookFilepath = null,
            audiobookFilepath = null,
            readaloudFilepath = null,
            home = BookHome.Audiobookshelf,
        )
}
