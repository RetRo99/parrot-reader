package com.retro99.books.ui.list

import com.retro99.base.server.ServerType
import com.retro99.books.domain.UserShelf
import com.retro99.books.domain.model.BookHome
import com.retro99.books.domain.model.toBookDomainModel
import com.retro99.books.ui.model.toUiModel
import com.retro99.server.api.ServerBook
import com.retro99.server.api.ServerBookSeries
import com.retro99.books.ui.detail.tagSuggestions
import com.retro99.books.ui.model.BookFilterState
import com.retro99.books.ui.model.BookListSettings
import com.retro99.books.ui.model.BookSortConfig
import com.retro99.books.ui.model.BookSortOption
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.SortDirection
import com.retro99.books.ui.model.withShelf
import kotlin.test.Test
import kotlin.test.assertEquals

class ShelfAndTagFilterTest {
    private val base = BooksListViewState(
        books = listOf(book("a", "Alpha"), book("b", "Beta"), book("c", "Gamma")),
        shelves = listOf(UserShelf("s1", "Classics", listOf("c", "a")), UserShelf("s2", "Empty", emptyList())),
        bookTags = mapOf("a" to listOf("Cosy"), "b" to listOf("cosy", "Sci-fi")),
    )

    private fun BooksListViewState.titles() = filteredBooks.map { it.title }

    @Test
    fun `a shelf shows only its books`() {
        assertEquals(listOf("Alpha", "Gamma"), base.copy(filterState = BookFilterState(shelfId = "s1")).titles())
        assertEquals(emptyList(), base.copy(filterState = BookFilterState(shelfId = "s2")).titles())
    }

    @Test
    fun `a shelf that no longer exists filters nothing`() {
        assertEquals(listOf("Alpha", "Beta", "Gamma"), base.copy(filterState = BookFilterState(shelfId = "gone")).titles())
    }

    @Test
    fun `a tag matches whatever its case and combines with a shelf`() {
        assertEquals(listOf("Alpha", "Beta"), base.copy(filterState = BookFilterState(tag = "COSY")).titles())
        assertEquals(listOf("Alpha"), base.copy(filterState = BookFilterState(shelfId = "s1", tag = "cosy")).titles())
    }

    @Test
    fun `the filter sheet offers each tag once and a picked tag also narrows other filters`() {
        assertEquals(listOf("Cosy", "Sci-fi"), base.allTags)
        val cosyAndShelf = base.copy(filterState = BookFilterState(tag = "Cosy", shelfId = "s1"))
        assertEquals(listOf("Alpha"), cosyAndShelf.titles())
    }

    @Test
    fun `tags are found by search`() {
        assertEquals(listOf("Beta"), base.copy(searchQuery = "sci").titles())
    }

    @Test
    fun `a book from a file is found by its edited series`() {
        val local = ServerBook(
            uuid = "l", serverId = "local", title = "Smoke", description = null, coverUrl = null,
            authors = listOf("Ann"), narrators = emptyList(), tags = emptyList(),
            series = listOf(ServerBookSeries(id = null, name = "QA Series", sequence = 2f)),
            hasEbook = true, hasAudiobook = false, hasReadaloud = false, isLocal = true,
        ).toBookDomainModel().toUiModel()
        assertEquals(listOf("Smoke"), base.copy(books = listOf(local), searchQuery = "series").titles())
    }

    @Test
    fun `a tag counts as an active filter - the shelf - picked in the row - does not`() {
        assertEquals(1, BookFilterState(shelfId = "s1", tag = "x").activeFilterCount)
        assertEquals(false, BookFilterState(shelfId = "s1").hasActiveFilters)
    }

    @Test
    fun `shelf order sorts by the shelf's own order`() {
        val sorted = base.copy(
            filterState = BookFilterState(shelfId = "s1"),
            sortConfig = BookSortConfig(BookSortOption.SHELF_ORDER),
        )
        assertEquals(listOf("Gamma", "Alpha"), sorted.titles())
    }

    @Test
    fun `picking a shelf opens it in shelf order and All books goes back to the default sort`() {
        val custom = BookListSettings(sortConfig = BookSortConfig(BookSortOption.AUTHOR, SortDirection.DESCENDING))
        val onShelf = custom.withShelf("s1")
        assertEquals("s1", onShelf.filterState.shelfId)
        assertEquals(BookSortConfig(BookSortOption.SHELF_ORDER), onShelf.sortConfig)
        assertEquals(BookListSettings(), onShelf.withShelf(null))
        // A sort the reader chose for All books stays when nothing changes it.
        assertEquals(custom, custom.withShelf(null))
    }

    @Test
    fun `duplicate shelf names ignore case and spaces`() {
        assertEquals(true, isDuplicateShelfName("  to READ ", listOf("To read")))
        assertEquals(false, isDuplicateShelfName("To read soon", listOf("To read")))
    }

    @Test
    fun `tag suggestions match the typed text and skip the book's own tags`() {
        assertEquals(listOf("Sci-fi"), tagSuggestions("sc", listOf("cosy"), base.bookTags))
        assertEquals(listOf("Sci-fi"), tagSuggestions("", listOf("COSY"), base.bookTags))
    }

    @Test
    fun `moving a book stays in range`() {
        assertEquals(listOf("b", "a", "c"), listOf("a", "b", "c").moved(0, 1))
        assertEquals(listOf("a", "b", "c"), listOf("a", "b", "c").moved(0, -1))
        assertEquals(listOf("a", "b", "c"), listOf("a", "b", "c").moved(2, 3))
    }

    private fun book(uuid: String, title: String) = BookUiModel.StorytellerBook(
        uuid = uuid,
        serverId = "st",
        serverType = ServerType.Storyteller,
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
        home = BookHome.Storyteller,
    )
}
