package com.retro99.books.ui.list

import com.retro99.base.server.ServerType
import com.retro99.books.domain.BookFinishMark
import com.retro99.books.domain.BookReadingState
import com.retro99.books.domain.SmartField
import com.retro99.books.domain.SmartRule
import com.retro99.books.domain.SmartShelf
import com.retro99.books.domain.SmartValues
import com.retro99.books.domain.UserShelf
import com.retro99.books.domain.model.BookHome
import com.retro99.books.ui.model.BookFilterState
import com.retro99.books.ui.model.BookListSettings
import com.retro99.books.ui.model.BookListViewMode
import com.retro99.books.ui.model.BookQuickFilter
import com.retro99.books.ui.model.BookSortConfig
import com.retro99.books.ui.model.BookSortOption
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.SortDirection
import com.retro99.books.ui.model.openingTag
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The phone Library's data: the state filter, the chip row's rule, the Shelves view's groups, viewMode. */
class PhoneLibraryStateTest {
    private val finished = BookFinishMark(finished = true, atMillis = 1L)

    /** Alpha not started, Beta reading, Gamma finished, Delta not started. */
    private val base = BooksListViewState(
        books = listOf(book("a", "Alpha"), book("b", "Beta", opened = "2026-01-01"), book("c", "Gamma"), book("d", "Delta")),
        finishMarks = mapOf("c" to finished),
        bookProgressInfo = mapOf("b" to com.retro99.books.ui.model.BookProgressInfoUiModel("b", 0.2, null, hasAnyCached = true)),
        isLoading = false,
        isCompact = true,
    )

    private fun BooksListViewState.titles() = filteredBooks.map { it.title }

    // Selecting from the Shelves view, and Reset

    @Test
    fun `selecting from the Shelves view draws the grid and leaving it returns to Shelves`() {
        val shelves = base.copy(viewMode = BookListViewMode.SHELVES)
        assertEquals(BookListViewMode.SHELVES, shelves.shownViewMode(compact = true))
        val selecting = shelves.copy(isSelecting = true, selectedBookUuids = setOf("b"))
        assertEquals(BookListViewMode.GRID, selecting.shownViewMode(compact = true))
        assertEquals(listOf("Alpha", "Beta", "Delta", "Gamma"), selecting.titles())
        assertEquals(BookListViewMode.SHELVES, selecting.copy(isSelecting = false).viewMode)
        assertEquals(BookListViewMode.SHELVES, selecting.copy(isSelecting = false).shownViewMode(compact = true))
    }

    @Test
    fun `Reset clears the filters only`() {
        val set = base.copy(filterState = BookFilterState(activeQuickFilters = setOf(BookQuickFilter.FAVORITES), tag = "cosy", homeFilter = BookHome.ThisDevice))
        assertEquals(BookFilterState(), set.clearingFilters())
    }

    @Test
    fun `Reset on a hand shelf stays on the shelf`() {
        val shelf = UserShelf("s1", "Mine", listOf("a"))
        val set = base.copy(shelves = listOf(shelf), filterState = BookFilterState(shelfId = "s1", tag = "cosy"))
        assertEquals(BookFilterState(shelfId = "s1"), set.clearingFilters())
    }

    @Test
    fun `a stored In progress at Compact leaves nothing to Reset`() {
        val state = base.copy(filterState = BookFilterState(activeQuickFilters = setOf(BookQuickFilter.IN_PROGRESS)))
        assertFalse(state.effectiveFilterState.hasActiveFilters)
    }

    // State filter

    @Test
    fun `a state filter shows only that state's books`() {
        assertEquals(listOf("Beta"), base.copy(stateFilter = BookReadingState.Started).titles())
        assertEquals(listOf("Alpha", "Delta"), base.copy(stateFilter = BookReadingState.NotStarted).titles())
        assertEquals(listOf("Gamma"), base.copy(stateFilter = BookReadingState.Finished).titles())
    }

    @Test
    fun `a state filter agrees with a smart shelf on the same state`() {
        val smart = SmartShelf("s", "To read", matchAll = true, listOf(SmartRule(SmartField.State.id, listOf(SmartValues.STATE_NOT_STARTED))))
        val byShelf = base.copy(smartShelves = listOf(smart), filterState = BookFilterState(shelfId = "s"))
        assertEquals(byShelf.titles(), base.copy(stateFilter = BookReadingState.NotStarted).titles())
    }

    @Test
    fun `at Medium and up the state filter applies and shows as the open chip`() {
        val wide = base.copy(isCompact = false, stateFilter = BookReadingState.Started)
        assertEquals(listOf("Beta"), wide.titles())
        assertEquals(BookReadingState.Started, wide.openStateFilter)
        assertEquals(listOf("Beta"), wide.copy(isCompact = true).titles())
    }

    @Test
    fun `the state filter is not a filter`() {
        val state = base.copy(stateFilter = BookReadingState.Started)
        assertEquals(0, state.filterState.activeFilterCount)
        assertEquals(0, state.effectiveFilterState.activeFilterCount)
    }

    @Test
    fun `a state filter never blocks the empty library`() {
        val empty = BooksListViewState(isLoading = false, isCompact = true, stateFilter = BookReadingState.Finished)
        assertTrue(empty.isLibraryEmpty)
    }

    @Test
    fun `the last book leaving the state falls back to All books`() {
        val state = base.copy(stateFilter = BookReadingState.Finished, finishMarks = emptyMap())
        assertNull(state.openStateFilter)
        assertEquals(4, state.filteredBooks.size)
    }

    @Test
    fun `the state filter does not narrow search`() {
        val state = base.copy(stateFilter = BookReadingState.Finished, searchQuery = "alpha")
        assertEquals(listOf("Alpha"), state.titles())
    }

    @Test
    fun `sheet filters still apply under a state filter`() {
        val state = base.copy(
            stateFilter = BookReadingState.NotStarted,
            favoriteBookUuids = setOf("d"),
            filterState = BookFilterState(activeQuickFilters = setOf(BookQuickFilter.FAVORITES)),
        )
        assertEquals(listOf("Delta"), state.titles())
    }

    @Test
    fun `picking a state clears the shelf and its shelf order`() {
        val onShelf = base.copy(
            shelves = listOf(UserShelf("s1", "Classics", listOf("a"))),
            filterState = BookFilterState(shelfId = "s1"),
            sortConfig = BookSortConfig(BookSortOption.SHELF_ORDER),
        )
        val picked = onShelf.pickingState(BookReadingState.Started)
        assertNull(picked.filterState.shelfId)
        assertEquals(BookSortConfig(), picked.sortConfig)
        assertEquals(BookReadingState.Started, picked.stateFilter)
    }

    @Test
    fun `picking a shelf clears the state and opens in shelf order`() {
        val state = base.copy(shelves = listOf(UserShelf("s1", "Classics", listOf("a"))), stateFilter = BookReadingState.Started)
        val picked = state.pickingShelf("s1")
        assertEquals("s1", picked.filterState.shelfId)
        assertEquals(BookSortOption.SHELF_ORDER, picked.sortConfig.option)
        assertNull(picked.stateFilter)
    }

    @Test
    fun `All books clears the state`() {
        assertNull(base.copy(stateFilter = BookReadingState.Started).pickingShelf(null).stateFilter)
    }

    @Test
    fun `picking a smart shelf keeps the sort`() {
        val smart = SmartShelf("s", "To read", matchAll = true, emptyList())
        val sort = BookSortConfig(BookSortOption.AUTHOR)
        val picked = base.copy(smartShelves = listOf(smart), sortConfig = sort, stateFilter = BookReadingState.Started).pickingShelf("s")
        assertEquals(sort, picked.sortConfig)
        assertNull(picked.stateFilter)
    }

    // Chip counts and the row rule

    @Test
    fun `counts hold only the states with books in chip order`() {
        assertEquals(
            listOf(BookReadingState.Started to 1, BookReadingState.NotStarted to 2, BookReadingState.Finished to 1),
            base.stateCounts.toList(),
        )
        val noneFinished = base.copy(finishMarks = emptyMap())
        assertEquals(listOf(BookReadingState.Started, BookReadingState.NotStarted), noneFinished.stateCounts.keys.toList())
    }

    @Test
    fun `counts cover the library whatever the filters`() {
        val filtered = base.copy(filterState = BookFilterState(activeQuickFilters = setOf(BookQuickFilter.FAVORITES)))
        assertEquals(base.stateCounts, filtered.stateCounts)
    }

    @Test
    fun `one book in one state with no shelves has no row`() {
        assertFalse(BooksListViewState(books = listOf(book("a", "Alpha"))).showChipRow)
    }

    @Test
    fun `an empty library has no row`() {
        assertFalse(BooksListViewState().showChipRow)
    }

    @Test
    fun `two states with books make a real choice`() {
        assertTrue(BooksListViewState(books = listOf(book("a", "Alpha"), book("b", "Beta", opened = "2026-01-01")), bookProgressInfo = base.bookProgressInfo).showChipRow)
    }

    @Test
    fun `many books in one state with no shelves have no row`() {
        assertFalse(BooksListViewState(books = listOf(book("a", "Alpha"), book("b", "Beta"))).showChipRow)
    }

    @Test
    fun `one state with a hand shelf has a row`() {
        val state = BooksListViewState(books = listOf(book("a", "Alpha")), shelves = listOf(UserShelf("s", "Empty", emptyList())))
        assertTrue(state.showChipRow)
    }

    @Test
    fun `one state with a smart shelf has a row`() {
        val state = BooksListViewState(books = listOf(book("a", "Alpha")), smartShelves = listOf(SmartShelf("s", "Any", true, emptyList())))
        assertTrue(state.showChipRow)
    }

    // IN_PROGRESS at Compact

    private val inProgress = BookFilterState(activeQuickFilters = setOf(BookQuickFilter.IN_PROGRESS))

    @Test
    fun `stored IN_PROGRESS is off at Compact and not rewritten`() {
        val state = base.copy(filterState = inProgress)
        assertEquals(4, state.filteredBooks.size)
        assertEquals(0, state.effectiveFilterState.activeFilterCount)
        assertEquals(inProgress, state.filterState)
    }

    @Test
    fun `stored IN_PROGRESS stays on at Medium and up`() {
        val state = base.copy(isCompact = false, filterState = inProgress)
        assertEquals(listOf("Beta"), state.titles())
        assertEquals(1, state.effectiveFilterState.activeFilterCount)
    }

    @Test
    fun `stored IN_PROGRESS does not block the empty library at Compact`() {
        assertTrue(BooksListViewState(isLoading = false, isCompact = true, filterState = inProgress).isLibraryEmpty)
    }

    @Test
    fun `other filters stay on at Compact beside IN_PROGRESS`() {
        val state = base.copy(
            favoriteBookUuids = setOf("a"),
            filterState = BookFilterState(activeQuickFilters = setOf(BookQuickFilter.IN_PROGRESS, BookQuickFilter.FAVORITES)),
        )
        assertEquals(listOf("Alpha"), state.titles())
        assertEquals(1, state.effectiveFilterState.activeFilterCount)
    }

    // Shelves view groups

    private fun BooksListViewState.groupNames() = shelvesViewGroups.map { group ->
        when (group) {
            is ShelvesViewGroup.State -> group.state.name
            is ShelvesViewGroup.Hand -> group.shelf.name
            is ShelvesViewGroup.Smart -> group.shelf.name
        } to group.books.map { it.title }
    }

    @Test
    fun `groups run states then hand shelves then smart shelves`() {
        val state = base.copy(
            shelves = listOf(UserShelf("h", "Classics", listOf("d", "a"))),
            smartShelves = listOf(SmartShelf("s", "To read", true, listOf(SmartRule(SmartField.State.id, listOf(SmartValues.STATE_NOT_STARTED))))),
        )
        assertEquals(
            listOf(
                "Started" to listOf("Beta"),
                "NotStarted" to listOf("Alpha", "Delta"),
                "Finished" to listOf("Gamma"),
                "Classics" to listOf("Alpha", "Delta"),
                "To read" to listOf("Alpha", "Delta"),
            ),
            state.groupNames(),
        )
    }

    @Test
    fun `empty groups hide`() {
        val state = base.copy(shelves = listOf(UserShelf("h", "Empty", emptyList())), finishMarks = emptyMap())
        assertEquals(listOf("Started", "NotStarted"), state.groupNames().map { it.first })
    }

    @Test
    fun `filters apply and a group they empty hides`() {
        val state = base.copy(
            shelves = listOf(UserShelf("h", "Classics", listOf("c"))),
            favoriteBookUuids = setOf("a"),
            filterState = BookFilterState(activeQuickFilters = setOf(BookQuickFilter.FAVORITES)),
        )
        assertEquals(listOf("NotStarted" to listOf("Alpha")), state.groupNames())
    }

    @Test
    fun `sort applies inside each group`() {
        val state = base.copy(sortConfig = BookSortConfig(BookSortOption.TITLE, SortDirection.DESCENDING))
        assertEquals(listOf("Delta", "Alpha"), state.groupNames()[1].second)
    }

    @Test
    fun `groups ignore the picked shelf and state`() {
        val shelf = UserShelf("h", "Classics", listOf("a"))
        val state = base.copy(shelves = listOf(shelf), filterState = BookFilterState(shelfId = "h"), stateFilter = BookReadingState.Finished)
        assertEquals(4, state.shelvesViewGroups.size)
    }

    @Test
    fun `a book can sit in several groups`() {
        val state = base.copy(shelves = listOf(UserShelf("h", "Mine", listOf("b"))))
        assertEquals(2, state.groupNames().count { "Beta" in it.second })
    }

    // viewMode

    @Test
    fun `null is grid at Compact and list at Medium and up`() {
        val state = BooksListViewState()
        assertNull(state.viewMode)
        assertEquals(BookListViewMode.GRID, state.shownViewMode(compact = true))
        assertEquals(BookListViewMode.LIST, state.shownViewMode(compact = false))
    }

    @Test
    fun `a picked view shows on every width`() {
        BookListViewMode.entries.filter { it != BookListViewMode.SHELVES && it != BookListViewMode.AUTHORS }.forEach { mode ->
            val state = BooksListViewState(viewMode = mode)
            assertEquals(mode, state.shownViewMode(compact = true))
            assertEquals(mode, state.shownViewMode(compact = false))
        }
    }

    @Test
    fun `stored SHELVES shows as grid on wide layouts and is not overwritten`() {
        val state = BooksListViewState(viewMode = BookListViewMode.SHELVES)
        assertEquals(BookListViewMode.GRID, state.shownViewMode(compact = false))
        assertEquals(BookListViewMode.SHELVES, state.viewMode)
        assertEquals(BookListViewMode.SHELVES, state.shownViewMode(compact = true))
    }

    @Test
    fun `stored SHELVES shows as grid inside a shelf or a state`() {
        val mine = base.copy(viewMode = BookListViewMode.SHELVES, shelves = listOf(UserShelf("h", "Mine", listOf("a"))))
        assertEquals(BookListViewMode.SHELVES, mine.shownViewMode(compact = true))
        assertEquals(BookListViewMode.GRID, mine.pickingShelf("h").shownViewMode(compact = true))
        assertEquals(BookListViewMode.GRID, mine.pickingState(BookReadingState.Started).shownViewMode(compact = true))
    }

    @Test
    fun `a saved shelf that is gone counts as All books for the view`() {
        val state = base.copy(viewMode = BookListViewMode.SHELVES, filterState = BookFilterState(shelfId = "gone"))
        assertEquals(BookListViewMode.SHELVES, state.shownViewMode(compact = true))
    }

    // Review fixes: New shelf, stored settings, an emptied chip, Reset

    @Test
    fun `the bulk New shelf never opens the new shelf`() {
        assertFalse(base.opensNewShelf(openIt = false))
        assertFalse(base.copy(isSelecting = true, selectedBookUuids = setOf("a")).opensNewShelf(openIt = true))
    }

    @Test
    fun `New shelf from the Sort and filter sheet opens it at Compact only`() {
        assertTrue(base.opensNewShelf(openIt = true))
        assertFalse(base.copy(isCompact = false).opensNewShelf(openIt = true))
    }

    @Test
    fun `stored settings that carry a shelf clear the state chip`() {
        val chip = base.copy(stateFilter = BookReadingState.Started)
        val withShelf = chip.applyingSettings(BookListSettings(filterState = BookFilterState(shelfId = "s1")))
        assertNull(withShelf.stateFilter)
        assertEquals("s1", withShelf.filterState.shelfId)
        assertEquals(BookReadingState.Started, chip.applyingSettings(BookListSettings()).stateFilter)
    }

    @Test
    fun `a tag opened from a book page clears the state chip`() {
        val chip = base.copy(stateFilter = BookReadingState.Finished)
        val opened = chip.applyingSettings(BookListSettings().openingTag("cosy"))
        assertNull(opened.stateFilter)
        assertEquals("cosy", opened.filterState.tag)
        assertNull(opened.filterState.shelfId)
    }

    @Test
    fun `a tag already stored and opened from a book page still clears the state chip`() {
        val stored = BookListSettings(filterState = BookFilterState(tag = "cosy"))
        val chip = base.copy(filterState = stored.filterState, stateFilter = BookReadingState.Finished)
        assertNull(chip.applyingSettings(stored.openingTag("cosy")).stateFilter)
    }

    @Test
    fun `the Library's own save of a tag keeps the state chip`() {
        val chip = base.copy(stateFilter = BookReadingState.Finished)
        assertEquals(BookReadingState.Finished, chip.applyingSettings(BookListSettings(filterState = BookFilterState(tag = "cosy"))).stateFilter)
    }

    @Test
    fun `the chip stays when deletion leaves one state so it can still be cleared`() {
        val oneState = base.copy(books = listOf(book("a", "Alpha"), book("d", "Delta")), stateFilter = BookReadingState.NotStarted)
        assertTrue(oneState.showChipRow)
        assertEquals(BookReadingState.NotStarted, oneState.droppingEmptyStateFilter().stateFilter)
        val gone = oneState.copy(books = emptyList()).droppingEmptyStateFilter()
        assertNull(gone.stateFilter)
    }

    @Test
    fun `the chip stays when the last shelf goes with one state left`() {
        val shelf = UserShelf(id = "s1", name = "Keep", bookUuids = emptyList())
        val oneState = base.copy(books = listOf(book("a", "Alpha")), shelves = listOf(shelf), stateFilter = BookReadingState.NotStarted)
        assertEquals(BookReadingState.NotStarted, oneState.droppingEmptyStateFilter().stateFilter)
        assertEquals(BookReadingState.NotStarted, oneState.copy(shelves = emptyList()).droppingEmptyStateFilter().stateFilter)
    }

    @Test
    fun `a state that empties clears the chip for real and a later book does not bring it back`() {
        val chip = base.copy(stateFilter = BookReadingState.Finished)
        assertEquals(BookReadingState.Finished, chip.droppingEmptyStateFilter().stateFilter)
        val emptied = chip.copy(finishMarks = emptyMap()).droppingEmptyStateFilter()
        assertNull(emptied.stateFilter)
        assertNull(emptied.copy(finishMarks = mapOf("c" to finished)).openStateFilter)
    }

    @Test
    fun `Reset at Compact leaves a stored In progress alone`() {
        val state = base.copy(filterState = BookFilterState(activeQuickFilters = setOf(BookQuickFilter.IN_PROGRESS, BookQuickFilter.FAVORITES), tag = "x"))
        assertEquals(setOf(BookQuickFilter.IN_PROGRESS), state.clearingFilters().activeQuickFilters)
        assertNull(state.clearingFilters().tag)
        assertTrue(state.copy(isCompact = false).clearingFilters().activeQuickFilters.isEmpty())
    }

    private fun book(uuid: String, title: String, opened: String? = null) = BookUiModel.StorytellerBook(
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
        lastOpened = opened,
    )
}
