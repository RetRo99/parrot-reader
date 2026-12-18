package com.retro99.books.ui.model

import kotlinx.serialization.Serializable

@Serializable
data class BookListSettings(
    val filterState: BookFilterState = BookFilterState(),
    val sortConfig: BookSortConfig = BookSortConfig(),
    /**
     * Null: the reader has not picked a view (see BooksListViewState.shownViewMode). Default LIST on
     * purpose: LIST was the old default and defaults are not encoded, so a row without this key is
     * a list reader's, and only null is written out. A reader with no row at all starts at null.
     */
    val viewMode: BookListViewMode? = BookListViewMode.LIST,
    /** Written by a route that means the whole library; the Library's own saves leave it false, so its echo keeps the chip. */
    val clearsStateChip: Boolean = false,
)

internal val BookListSettings.opensWholeLibrary: Boolean
    get() = clearsStateChip && filterState.shelfId == null

/** Picks a shelf (null is "All books"). A shelf opens in shelf order; leaving it goes back to the default sort. */
/** A smart shelf ([smart]) keeps the library's sort: it has no Shelf order. */
fun BookListSettings.withShelf(shelfId: String?, smart: Boolean = false): BookListSettings = copy(
    filterState = filterState.copy(shelfId = shelfId),
    sortConfig = when {
        shelfId != null && !smart -> BookSortConfig(BookSortOption.SHELF_ORDER)
        sortConfig.option == BookSortOption.SHELF_ORDER -> BookSortConfig()
        else -> sortConfig
    },
)

/** The whole library with [tag], from outside the Library: any state chip gives way, even if [tag] is stored already. */
fun BookListSettings.openingTag(tag: String): BookListSettings =
    withShelf(null).let { it.copy(filterState = it.filterState.copy(tag = tag), clearsStateChip = true) }
