package com.retro99.books.ui.model

import com.retro99.books.domain.model.BookHome
import kotlinx.serialization.Serializable

/**
 * Saved with the list settings. A value saved before [homeFilter] existed carried
 * `serverTypeFilter`, which is ignored on decode, so it comes back as no filter.
 */
@Serializable
data class BookFilterState(
    val activeQuickFilters: Set<BookQuickFilter> = emptySet(),
    val homeFilter: BookHome? = null,
    /** A shelf the reader made; ignored while no such shelf exists (deleted, or another profile's). */
    val shelfId: String? = null,
    /** One of the reader's own tags. */
    val tag: String? = null,
) {
    val hasActiveFilters: Boolean
        get() = activeFilterCount > 0

    val activeFilterCount: Int
        // The shelf is picked in the shelves row, not in Filters, so it is not counted here.
        get() = activeQuickFilters.size + listOfNotNull(homeFilter, tag).size
}
