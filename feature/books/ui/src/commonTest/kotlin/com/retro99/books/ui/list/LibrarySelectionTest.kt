package com.retro99.books.ui.list

import com.retro99.base.server.ServerType
import com.retro99.books.domain.model.BookHome
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.LinkedCopyUiModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The table's ticks change the library's one selection, the one the list and grid show. */
class LibrarySelectionTest {
    private val rows = listOf("a", "b", "c", "d", "e")

    @Test
    fun aTickTurnsOneRowOnOrOff() {
        assertEquals(setOf("x", "b"), setOf("x").picking(rows, anchor = null, book = "b", range = false))
        assertEquals(setOf("x"), setOf("x", "b").picking(rows, anchor = "b", book = "b", range = false))
    }

    @Test
    fun shiftPicksEveryRowFromTheAnchorEitherWay() {
        assertEquals(setOf("b", "c", "d"), setOf("b").picking(rows, anchor = "b", book = "d", range = true))
        assertEquals(setOf("b", "c", "d", "e"), setOf("e").picking(rows, anchor = "e", book = "b", range = true))
        // No anchor on screen: a plain tick.
        assertEquals(setOf("c"), emptySet<String>().picking(rows, anchor = "gone", book = "c", range = true))
    }

    @Test
    fun aSetSelectionStartsOrEndsSelectionMode() {
        val picked = BooksListViewState().withSelection(setOf("a", "b"))
        assertTrue(picked.isSelecting)
        assertEquals(setOf("a", "b"), picked.selectedBookUuids)
        val none = picked.withSelection(emptySet())
        assertFalse(none.isSelecting)
        assertEquals(emptySet(), none.selectedBookUuids)
    }

    private val library = BooksListViewState(
        books = listOf(book("a", "Alpha"), book("b", "Beta"), book("c", "Gamma")),
        isLoading = false,
    ).withSelection(setOf("a", "b"))

    @Test
    fun `a search hiding a pick keeps it and only the shown one counts`() {
        val searched = library.copy(searchQuery = "alp")
        assertEquals(setOf("a"), searched.shownPicks())
        assertEquals(setOf("a", "b"), searched.selectedBookUuids)
        assertTrue(searched.isSelecting)
    }

    @Test
    fun `clearing the search shows both picks again`() {
        val cleared = library.copy(searchQuery = "alp").copy(searchQuery = "")
        assertEquals(setOf("a", "b"), cleared.shownPicks())
    }

    @Test
    fun `Select inside a search starts selection with nothing picked`() {
        // QA-BUG-0194
        val searching = BooksListViewState(
            books = listOf(book("a", "Alpha"), book("b", "Alpine"), book("c", "Gamma")),
            isLoading = false,
            searchQuery = "alp",
        ).enteringSelection()
        assertTrue(searching.isSelecting)
        assertEquals(emptySet(), searching.selectedBookUuids)
    }

    @Test
    fun `Select all inside a search picks only the results and a second press clears them`() {
        val searching = BooksListViewState(
            books = listOf(book("a", "Alpha"), book("b", "Alpine"), book("c", "Gamma")),
            isLoading = false,
            searchQuery = "alp",
        ).enteringSelection()
        val all = searching.withAllShownToggled()
        assertEquals(setOf("a", "b"), all.selectedBookUuids)
        assertTrue(all.allShownPicked)
        assertEquals(emptySet(), all.withAllShownToggled().selectedBookUuids)
    }

    @Test
    fun `leaving the search keeps the picks and selection mode`() {
        val picked = BooksListViewState(
            books = listOf(book("a", "Alpha"), book("b", "Alpine"), book("c", "Gamma")),
            isLoading = false,
            searchQuery = "alp",
        ).enteringSelection().withAllShownToggled()
        val left = picked.copy(searchQuery = "", isSearchActive = false)
        assertTrue(left.isSelecting)
        assertEquals(setOf("a", "b"), left.selectedBookUuids)
        assertFalse(left.allShownPicked)
    }

    @Test
    fun `hiding every pick keeps selection mode with nothing counted`() {
        val none = library.copy(searchQuery = "gam")
        assertTrue(none.isSelecting)
        assertEquals(emptySet(), none.shownPicks())
        assertEquals(setOf("a", "b"), none.selectedBookUuids)
    }

    @Test
    fun `a partial emission missing one server keeps the picks until its books return`() {
        val twoServers = BooksListViewState(
            books = listOf(book("a", "Alpha"), book("b", "Beta", serverId = "abs")),
            isLoading = false,
        ).withSelection(setOf("a", "b"))
        val partial = twoServers.copy(books = twoServers.books.filter { it.serverId != "abs" })
        assertEquals(setOf("a"), partial.shownPicks())
        assertEquals(setOf("a", "b"), partial.selectedBookUuids)
        assertEquals(setOf("a", "b"), partial.copy(books = twoServers.books).shownPicks())
    }

    @Test
    fun `an action carrying a hidden uuid acts only on the shown one`() {
        // The view model passes every bulk intent's uuids through shownPicks before acting.
        val searched = library.copy(searchQuery = "alp")
        assertEquals(setOf("a"), searched.shownPicks(setOf("a", "b")))
        assertEquals(emptySet(), searched.shownPicks(setOf("b", "gone")))
    }

    @Test
    fun `the table header box changes only the shown rows and keeps hidden picks`() {
        val shown = listOf("a", "c")
        assertEquals(setOf("b", "a", "c"), setOf("b").withHeaderToggled(shown))
        assertEquals(setOf("b"), setOf("b", "a", "c").withHeaderToggled(shown))
        assertEquals(setOf("b", "a", "c"), setOf("b", "a").withHeaderToggled(shown))
    }

    @Test
    fun `a linked book stays picked when its primary copy switches`() {
        fun linked(primary: String, other: String) = BooksListViewState(
            books = listOf(book(primary, "Alpha", copies = listOf(other)), book("b", "Beta")),
            isLoading = false,
        )
        val before = linked(primary = "a1", other = "a2").withSelection(setOf("a1"))
        val after = linked(primary = "a2", other = "a1").withSelection(before.selectedBookUuids)
        assertTrue(after.filteredBooks.first().isPickedIn(after.selectedBookUuids))
        assertEquals(setOf("a2"), after.shownPicks())
        assertEquals(setOf("a2"), after.foldedSelection())
    }

    @Test
    fun `a book gone from the library stays picked but is never counted`() {
        val gone = library.copy(books = library.books.filter { it.uuid != "b" })
        assertEquals(setOf("a"), gone.shownPicks())
        assertEquals(setOf("a", "b"), gone.foldedSelection())
    }

    @Test
    fun revealingASavedBookIncludesItsShelfNeighborsWithTheOriginalFilterIntact() {
        val local = com.retro99.base.server.LOCAL_SERVER_ID
        val neighbor = book("favorite", "Another title")
        val remote = book("saved", "Emma", "other")
        val linked = remote.copy(uuid = "group", linkedCopies = listOf(
            LinkedCopyUiModel("local-copy", local, "saved", "Emma", BookHome.ThisDevice, true, false, false, true)))
        val filtered = BooksListViewState(books = listOf(remote, linked, neighbor), favoriteBookUuids = setOf(neighbor.uuid),
            filterState = com.retro99.books.ui.model.BookFilterState(activeQuickFilters = setOf(com.retro99.books.ui.model.BookQuickFilter.FAVORITES)))
        assertEquals(listOf(neighbor), filtered.filteredBooks)
        val visit = filtered.allBooksVisit("saved")
        assertTrue(linked in visit.filteredBooks)
        assertTrue(neighbor in visit.filteredBooks)
        assertEquals(linked, visit.libraryRowFor("saved"))
        assertEquals(listOf(neighbor), filtered.filteredBooks)
    }

    @Test
    fun catalogueNoticesGroupOnlyLiveAdditionsHiddenByTheCurrentView() {
        val local = com.retro99.base.server.LOCAL_SERVER_ID
        val visible = book("seen", "Emma", local)
        val hidden = book("hidden", "Emma", local)
        val other = book("other", "Other title", local)
        val shelf = BooksListViewState(books = listOf(visible, hidden, other), isLoading = false,
            favoriteBookUuids = setOf("seen"), filterState = com.retro99.books.ui.model.BookFilterState(
                activeQuickFilters = setOf(com.retro99.books.ui.model.BookQuickFilter.FAVORITES)))
        val additions = listOf(visible, hidden, other).map { com.retro99.catalogue.domain.CatalogueAddition("profile", it.uuid, it.title, "Wikisource") }
        val pending = additions + additions.first().copy(libraryBookId = "not-observed-yet")
        assertEquals(additions.drop(1), shelf.hiddenCatalogueAdditions(pending))
        assertTrue(shelf.copy(isLoading = true).hiddenCatalogueAdditions(pending).isEmpty())
        assertTrue(shelf.allBooksVisit("hidden").hiddenCatalogueAdditions(pending).isEmpty())
        assertEquals(listOf(visible), shelf.filteredBooks)
    }

    private fun book(uuid: String, title: String, serverId: String = "st", copies: List<String> = emptyList()) = BookUiModel.StorytellerBook(
        uuid = uuid,
        serverId = serverId,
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
        linkedCopies = copies.map { copy ->
            LinkedCopyUiModel(
                key = copy, serverId = "abs", uuid = copy, title = title, home = BookHome.Storyteller,
                hasEbook = true, hasAudiobook = false, hasReadaloud = false, isDownloaded = false,
            )
        },
    )
}
