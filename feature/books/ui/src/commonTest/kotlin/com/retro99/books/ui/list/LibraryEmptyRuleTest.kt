package com.retro99.books.ui.list

import com.retro99.base.result.AppError
import com.retro99.books.ui.model.BookFilterState
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LibraryEmptyRuleTest {
    private val loadedEmpty = BooksListViewState(isLoading = false)

    @Test
    fun `a loaded library with no books and nothing picked is empty`() {
        assertTrue(loadedEmpty.isLibraryEmpty)
    }

    @Test
    fun `still loading is not empty`() {
        assertFalse(loadedEmpty.copy(isLoading = true).isLibraryEmpty)
    }

    @Test
    fun `a search is not the empty library`() {
        assertFalse(loadedEmpty.copy(searchQuery = "austen").isLibraryEmpty)
    }

    @Test
    fun `a picked shelf is not the empty library`() {
        assertFalse(loadedEmpty.copy(filterState = BookFilterState(shelfId = "shelf-1")).isLibraryEmpty)
    }

    @Test
    fun `a failed load is not the empty library`() {
        assertFalse(loadedEmpty.copy(error = AppError.NotFoundError("load failed")).isLibraryEmpty)
    }
}
