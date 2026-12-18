package com.retro99.books.ui.list

import com.retro99.books.domain.BookReadingState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** QA-BUG-0900: the Series view is its own screen, so the Library's reading-state filter reaches it through one shared holder. */
class LibraryStateFilterTest {
    @Test
    fun `the Library publishes its filter and the Series view clears it`() {
        val filter = LibraryStateFilter()
        val library = Any().also(filter::claim)
        assertNull(filter.state.value)
        filter.publish(library, BookReadingState.NotStarted)
        assertEquals(BookReadingState.NotStarted, filter.state.value)
        filter.clear()
        assertNull(filter.state.value)
    }

    @Test
    fun `a state the Library no longer shows is dropped`() {
        val filter = LibraryStateFilter()
        val library = Any().also(filter::claim)
        filter.publish(library, BookReadingState.Started)
        filter.publish(library, null)
        assertNull(filter.state.value)
    }

    @Test
    fun `a filter cleared in the Series view clears the Library's own`() {
        val library = BooksListViewState(stateFilter = BookReadingState.Started)
        assertNull(library.followingPublishedStateFilter(null).stateFilter)
        assertEquals(BookReadingState.Started, library.followingPublishedStateFilter(BookReadingState.Started).stateFilter)
    }

    @Test
    fun `only the Library that claimed the filter publishes or releases it`() {
        val filter = LibraryStateFilter()
        val library = Any()
        val addBooksPage = Any()
        filter.claim(library)
        filter.publish(library, BookReadingState.NotStarted)
        // The Add books page is a second list view model: it neither wipes nor sets the filter.
        filter.publish(addBooksPage, null)
        assertEquals(BookReadingState.NotStarted, filter.state.value)
        filter.release(addBooksPage)
        assertEquals(BookReadingState.NotStarted, filter.state.value)
        filter.release(library)
        assertNull(filter.state.value)
    }
}
