package com.retro99.books.ui.list

import com.retro99.base.server.ServerType
import com.retro99.books.domain.model.BookHome
import com.retro99.books.ui.model.BookSortConfig
import com.retro99.books.ui.model.BookSortOption
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.SortDirection
import kotlin.test.Test
import kotlin.test.assertEquals

class AuthorSortTest {
    private val books = listOf(
        book("1", "Hardening Run", "Hardening Run"),
        book("2", "Emma", "Jane Austen"),
        book("3", "Hobbit", "J. R. R. Tolkien"),
        book("4", "Villette", "Brontë, Charlotte"),
        book("5", "Iliad", "Homer"),
        book("6", "Anonymous"),
        book("7", "Persuasion", "austen, Jane"),
    )

    private fun order(direction: SortDirection) = BooksListViewState(
        books = books,
        sortConfig = BookSortConfig(BookSortOption.AUTHOR, direction),
    ).filteredBooks.map { it.title }

    @Test
    fun `ascending sorts by surname with no author last`() {
        assertEquals(
            listOf("Persuasion", "Emma", "Villette", "Iliad", "Hardening Run", "Hobbit", "Anonymous"),
            order(SortDirection.ASCENDING),
        )
    }

    @Test
    fun `descending is the reverse of ascending`() {
        assertEquals(order(SortDirection.ASCENDING).reversed(), order(SortDirection.DESCENDING))
    }

    private fun book(uuid: String, title: String, author: String? = null) = BookUiModel.StorytellerBook(
        uuid = uuid, serverId = "st", serverType = ServerType.Storyteller, title = title,
        description = null, coverUrl = null, subtitle = null,
        authors = listOfNotNull(author), series = emptyList(), tags = emptyList(),
        statusName = null, rating = null, publicationDate = null, dateAdded = null,
        hasEbook = true, hasAudiobook = false, hasReadaloud = false,
        ebookFilepath = null, audiobookFilepath = null, readaloudFilepath = null,
        home = BookHome.Storyteller,
    )
}
