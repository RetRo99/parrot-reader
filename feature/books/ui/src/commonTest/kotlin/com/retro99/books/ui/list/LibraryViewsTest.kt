package com.retro99.books.ui.list

import com.retro99.books.ui.model.*
import kotlin.test.Test
import kotlin.test.assertEquals

class LibraryViewsTest {
    @Test fun `Library has four ordered views`() {
        assertEquals(listOf("Shelves", "Series", "Authors", "All"), LibraryView.entries.map { it.name })
    }

    @Test fun `navigation display preserves the stored sort and filter state`() {
        val state = BooksListViewState(viewMode = BookListViewMode.LIST,
            sortConfig = BookSortConfig(BookSortOption.AUTHOR, SortDirection.DESCENDING),
            filterState = BookFilterState(tag = "cosy"))
        assertEquals(BookListViewMode.SHELVES, state.libraryDisplayMode(LibraryView.Shelves, compact = true))
        assertEquals(BookListViewMode.LIST, state.libraryDisplayMode(LibraryView.All, compact = true))
        assertEquals(BookListViewMode.LIST, state.libraryDisplayMode(LibraryView.Shelves, compact = false))
        assertEquals(BookSortConfig(BookSortOption.AUTHOR, SortDirection.DESCENDING), state.sortConfig)
        assertEquals("cosy", state.filterState.tag)
        assertEquals(BookListViewMode.GRID, state.copy(viewMode = BookListViewMode.SHELVES).libraryDisplayMode(LibraryView.All, true))
        assertEquals(BookListViewMode.GRID, state.copy(isSelecting = true, viewMode = BookListViewMode.SHELVES).libraryDisplayMode(LibraryView.Shelves, true))
    }

    @Test fun `authors group coauthors once and sort names without blank groups`() {
        val a = BookUiModel.StorytellerBook(
            uuid = "a", serverId = "s", serverType = com.retro99.base.server.ServerType.Storyteller,
            title = "Alpha", authors = listOf(" Zed ", "Amy", "Amy", " "),
            description = null, coverUrl = null, subtitle = null, series = emptyList(), tags = emptyList(),
            statusName = null, rating = null, publicationDate = null, dateAdded = null,
            hasEbook = true, hasAudiobook = false, hasReadaloud = false,
            ebookFilepath = null, audiobookFilepath = null, readaloudFilepath = null,
        )
        assertEquals(listOf("Amy", "Zed"), libraryAuthors(listOf(a)).keys.toList())
        assertEquals(listOf(a), libraryAuthors(listOf(a))["Amy"])
        assertEquals(emptyMap(), libraryAuthors(emptyList()))
    }

    @Test fun `Shelves is the stored view and survives a restart through the stored mode`() {
        assertEquals(BookListViewMode.SHELVES, storedModeFor(LibraryView.Shelves, BookListViewMode.LIST))
        assertEquals(null, storedModeFor(LibraryView.Shelves, BookListViewMode.SHELVES))
        assertEquals(LibraryView.Shelves, LibraryView.restored(BookListViewMode.SHELVES))
        assertEquals(LibraryView.All, LibraryView.restored(BookListViewMode.GRID))
        assertEquals(LibraryView.All, LibraryView.restored(null))
    }

    @Test fun `leaving Shelves stores a grid and Series or an unchanged mode store nothing`() {
        assertEquals(BookListViewMode.GRID, storedModeFor(LibraryView.All, BookListViewMode.SHELVES))
        assertEquals(null, storedModeFor(LibraryView.All, BookListViewMode.LIST))
        assertEquals(null, storedModeFor(LibraryView.Series, BookListViewMode.SHELVES))
    }

    // QA-BUG-0772: Series is its own page and stays transient, Authors is stored like Shelves.
    @Test fun `Authors is stored and restored after a restart`() {
        assertEquals(BookListViewMode.AUTHORS, storedModeFor(LibraryView.Authors, BookListViewMode.LIST))
        assertEquals(BookListViewMode.AUTHORS, storedModeFor(LibraryView.Authors, BookListViewMode.SHELVES))
        assertEquals(null, storedModeFor(LibraryView.Authors, BookListViewMode.AUTHORS))
        assertEquals(LibraryView.Authors, LibraryView.restored(BookListViewMode.AUTHORS))
    }

    @Test fun `leaving Authors stores a grid or Shelves and Series stores nothing`() {
        assertEquals(BookListViewMode.GRID, storedModeFor(LibraryView.All, BookListViewMode.AUTHORS))
        assertEquals(BookListViewMode.SHELVES, storedModeFor(LibraryView.Shelves, BookListViewMode.AUTHORS))
        assertEquals(null, storedModeFor(LibraryView.Series, BookListViewMode.AUTHORS))
    }

    @Test fun `compact Authors shows a list and its stored mode uses a grid outside that view`() {
        val state = BooksListViewState(viewMode = BookListViewMode.AUTHORS)
        assertEquals(BookListViewMode.GRID, state.shownViewMode(compact = true))
        assertEquals(BookListViewMode.GRID, state.shownViewMode(compact = false))
        assertEquals(BookListViewMode.LIST, state.libraryDisplayMode(LibraryView.Authors, compact = true))
        assertEquals(BookListViewMode.GRID, state.libraryDisplayMode(LibraryView.All, compact = true))
        assertEquals(BookListViewMode.GRID, state.copy(isSelecting = true).libraryDisplayMode(LibraryView.Authors, compact = true))
    }

    @Test fun `the List and Grid control marks the layout on screen in every view`() {
        assertEquals(BookListViewMode.LIST, BookListViewMode.AUTHORS.forSwitch())
        assertEquals(BookListViewMode.GRID, BookListViewMode.SHELVES.forSwitch())
        assertEquals(BookListViewMode.LIST, BookListViewMode.LIST.forSwitch())
        assertEquals(BookListViewMode.GRID, BookListViewMode.GRID.forSwitch())
    }
}
