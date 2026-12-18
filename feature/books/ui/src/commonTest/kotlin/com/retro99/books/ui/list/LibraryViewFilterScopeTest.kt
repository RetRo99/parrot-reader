package com.retro99.books.ui.list

import com.retro99.base.server.ServerType
import com.retro99.books.domain.BookFinishMark
import com.retro99.books.domain.BookReadingState
import com.retro99.books.domain.UserShelf
import com.retro99.books.domain.model.BookHome
import com.retro99.books.ui.model.BookFilterState
import com.retro99.books.ui.model.BookListSettings
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.SeriesUiModel
import com.retro99.books.ui.model.openingTag
import com.retro99.books.ui.model.withShelf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** QA-BUG-0774: the reading-state filter carries across Library views; a shelf belongs to the Shelves view. */
class LibraryViewFilterScopeTest {
    private val shelf = UserShelf("s1", "Mine", listOf("a", "c"))

    /** Alpha and Delta not started, Gamma finished; the shelf holds Alpha and Gamma. */
    private val base = BooksListViewState(
        books = listOf(book("a", "Alpha"), book("c", "Gamma"), book("d", "Delta")),
        finishMarks = mapOf("c" to BookFinishMark(finished = true, atMillis = 1L)),
        shelves = listOf(shelf),
        filterState = BookFilterState(shelfId = "s1"),
        isLoading = false,
        isCompact = true,
    )

    private fun BooksListViewState.titles() = filteredBooks.map { it.title }.sorted()

    @Test
    fun `which filters apply in which view`() {
        assertEquals(FilterScope(state = true, shelf = true), LibraryView.Shelves.filterScope(compact = true))
        for (view in listOf(LibraryView.All, LibraryView.Authors, LibraryView.Series)) {
            assertEquals(FilterScope(state = true, shelf = false), view.filterScope(compact = true))
        }
        for (view in LibraryView.entries) assertEquals(FilterScope(state = true, shelf = true), view.filterScope(compact = false))
    }

    @Test
    fun `the shelf shows in the Shelves view and is left out of the others`() {
        assertEquals(listOf("Alpha", "Gamma"), base.copy(libraryView = LibraryView.Shelves).titles())
        assertEquals(listOf("Alpha", "Delta", "Gamma"), base.copy(libraryView = LibraryView.All).titles())
        assertEquals(listOf("Alpha", "Delta", "Gamma"), base.copy(libraryView = LibraryView.Authors).titles())
    }

    @Test
    fun `coming back to Shelves restores the shelf`() {
        val away = base.copy(libraryView = LibraryView.All)
        assertNull(away.selectedShelf)
        assertEquals("s1", away.filterState.shelfId)
        assertEquals(shelf, away.copy(libraryView = LibraryView.Shelves).selectedShelf)
    }

    @Test
    fun `a window that is not compact keeps the shelf in every view`() {
        assertEquals(listOf("Alpha", "Gamma"), base.copy(isCompact = false, libraryView = LibraryView.All).titles())
    }

    @Test
    fun `the reading state carries across views`() {
        val state = base.copy(filterState = BookFilterState(), stateFilter = BookReadingState.NotStarted)
        for (view in LibraryView.entries) assertEquals(listOf("Alpha", "Delta"), state.copy(libraryView = view).titles())
    }

    @Test
    fun `a state picked in another view keeps the shelf for Shelves`() {
        val picked = base.copy(libraryView = LibraryView.All).pickingState(BookReadingState.NotStarted)
        assertEquals("s1", picked.filterState.shelfId)
        assertEquals(BookReadingState.NotStarted, picked.stateFilter)
        assertEquals(listOf("Alpha"), picked.copy(libraryView = LibraryView.Shelves).titles())
    }

    @Test
    fun `a state picked in the Shelves view still gives the shelf way`() {
        val picked = base.copy(libraryView = LibraryView.Shelves).pickingState(BookReadingState.NotStarted)
        assertNull(picked.filterState.shelfId)
    }

    @Test
    fun `an active state always keeps the chip row so its chip can be cleared`() {
        val lone = BooksListViewState(books = listOf(book("a", "Alpha"), book("d", "Delta")), isLoading = false, isCompact = true)
        assertFalse(lone.showChipRow)
        val chosen = lone.copy(stateFilter = BookReadingState.NotStarted)
        assertTrue(chosen.showChipRow)
        assertEquals(BookReadingState.NotStarted, chosen.droppingEmptyStateFilter().stateFilter)
    }

    @Test
    fun `shelf chips show only where shelves apply`() {
        assertTrue(base.copy(libraryView = LibraryView.Shelves).showChipRow)
        val oneStateWithShelf = base.copy(books = listOf(book("a", "Alpha"), book("d", "Delta")), finishMarks = emptyMap())
        assertTrue(oneStateWithShelf.copy(libraryView = LibraryView.Shelves).showChipRow)
        assertFalse(oneStateWithShelf.copy(libraryView = LibraryView.All).showChipRow)
    }

    @Test
    fun `whole library search expands an open shelf without dropping reading filters`() {
        val searching = base.copy(
            libraryView = LibraryView.Shelves, compactLibrary = true, stateFilter = BookReadingState.NotStarted,
            isSearchActive = true, searchQuery = "a",
        )
        assertEquals(listOf("Alpha"), searching.titles())
        val expanded = searching.copy(searchWholeLibrary = true)
        assertEquals(listOf("Alpha", "Delta"), expanded.titles())
        assertEquals(shelf, expanded.selectedShelf)
    }

    @Test
    fun `opening another shelf preserves the active reading filter in Compact Library`() {
        val before = base.copy(
            compactLibrary = true, libraryView = LibraryView.Shelves, stateFilter = BookReadingState.Finished,
            libraryGroup = LibraryGroup.ReadingState(BookReadingState.Finished),
        )
        val opened = before.pickingShelf(shelf.id)
        assertEquals(shelf, opened.selectedShelf)
        assertNull(opened.libraryGroup)
        assertEquals(listOf("Gamma"), opened.titles())
        assertEquals(shelf.id, opened.clearingFilters().shelfId)
    }

    @Test
    fun `saved compact settings keep the reading filter on an open shelf`() {
        val state = base.copy(
            compactLibrary = true, libraryView = LibraryView.Shelves, stateFilter = BookReadingState.Finished,
        )
        val saved = BookListSettings(filterState = state.filterState)
        assertEquals(listOf("Gamma"), state.applyingSettings(saved).titles())
    }

    @Test
    fun `opening a book tag leaves the old compact group`() {
        val group = LibraryGroup.ReadingState(BookReadingState.Finished)
        val state = base.copy(
            compactLibrary = true, libraryView = LibraryView.Shelves, libraryGroup = group,
            filterState = BookFilterState(), bookTags = mapOf("c" to listOf("cosy"), "d" to listOf("cosy")),
        )
        assertEquals(group, state.applyingSettings(BookListSettings()).libraryGroup)
        val tagged = state.applyingSettings(BookListSettings().openingTag("cosy"))
        assertNull(tagged.libraryGroup)
        assertEquals(listOf("Delta", "Gamma"), tagged.titles())
    }

    @Test
    fun `opening a book tag replaces the previous title search in Compact Library`() {
        val state = base.copy(
            compactLibrary = true, libraryView = LibraryView.All, filterState = BookFilterState(),
            isSearchActive = true, searchQuery = "Gamma", searchWholeLibrary = true,
            bookTags = mapOf("c" to listOf("cosy"), "d" to listOf("cosy")),
        )
        assertEquals(listOf("Gamma"), state.titles())
        assertEquals("Gamma", state.applyingSettings(BookListSettings()).searchQuery)
        val tagged = state.applyingSettings(BookListSettings().openingTag("cosy"))
        assertFalse(tagged.isSearchActive)
        assertFalse(tagged.searchWholeLibrary)
        assertEquals("", tagged.searchQuery)
        assertEquals(listOf("Delta", "Gamma"), tagged.titles())
    }

    @Test
    fun `opening a named shelf replaces the previous reading group in Compact Library`() {
        val state = base.copy(
            compactLibrary = true, libraryView = LibraryView.Shelves, filterState = BookFilterState(),
            libraryGroup = LibraryGroup.ReadingState(BookReadingState.Finished),
        )
        assertEquals(listOf("Gamma"), state.titles())
        val opened = state.applyingSettings(BookListSettings().withShelf(shelf.id))
        assertNull(opened.libraryGroup)
        assertEquals(shelf, opened.selectedShelf)
        assertEquals(listOf("Alpha", "Gamma"), opened.titles())
    }

    @Test
    fun `a filtered overview keeps named shelves even when their preview has no matches`() {
        val narrowed = base.copy(
            compactLibrary = true, libraryView = LibraryView.Shelves,
            filterState = BookFilterState(tag = "cosy"), bookTags = mapOf("d" to listOf("cosy")),
        )
        val named = narrowed.shelfPreviewGroups(keepEmptyShelves = true).filterIsInstance<ShelvesViewGroup.Hand>().single()
        assertEquals(shelf, named.shelf)
        assertTrue(named.books.isEmpty())
    }

    @Test
    fun `authors narrow the open group and series books keep their numbered order`() {
        val alpha = book("a", "Alpha").copy(authors = listOf(" Ada "), series = listOf(SeriesUiModel("s", "Voyages", 2.0)))
        val gamma = book("c", "Gamma").copy(authors = listOf("Grace"), series = listOf(SeriesUiModel("s", "Voyages (alternate edition)", 1.0)))
        val grouped = base.copy(books = listOf(alpha, gamma), compactLibrary = true, libraryView = LibraryView.Authors)
        assertEquals(listOf("Alpha"), grouped.copy(libraryGroup = LibraryGroup.Author("Ada")).titles())
        val series = librarySeries(grouped.books).entries.single()
        assertEquals(listOf(gamma, alpha), series.value)
        assertEquals(listOf(gamma, alpha), grouped.copy(libraryView = LibraryView.Series, libraryGroup = series.key).filteredBooks)
    }

    @Test
    fun `book cards share the source badge calculation until the Library changes`() {
        val local = book("local", "Local").copy(home = BookHome.ThisDevice)
        var reads = 0
        val countedBooks = object : AbstractList<BookUiModel>() {
            override val size = 200
            override fun get(index: Int): BookUiModel {
                reads++
                return local
            }
        }
        val state = BooksListViewState(books = countedBooks)
        assertFalse(state.showServerBadge)
        val firstBadgeReads = reads

        repeat(24) { assertFalse(state.showServerBadge) }

        assertEquals(firstBadgeReads, reads)
        assertTrue(state.copy(books = listOf(local, book("server", "Server"))).showServerBadge)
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
        lastOpened = null,
    )
}
