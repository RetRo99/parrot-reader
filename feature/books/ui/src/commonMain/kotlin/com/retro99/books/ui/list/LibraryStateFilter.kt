package com.retro99.books.ui.list

import com.retro99.books.domain.BookReadingState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The Library's reading-state filter, shared with the Series view: that view is its own screen, so it
 * cannot read the Library's state. The Library's list view model [claim]s it and [publish]es the filter in force; the Series view shows
 * it and may [clear] it (QA-BUG-0900). Never stored.
 */
class LibraryStateFilter {
    private val current = MutableStateFlow<BookReadingState?>(null)
    private var owner: Any? = null
    val state: StateFlow<BookReadingState?> = current

    /** The Library's own list view model takes the filter; the Add books page's, a second one, never does (round 3). */
    fun claim(owner: Any) {
        this.owner = owner
    }

    fun publish(owner: Any, state: BookReadingState?) {
        if (owner === this.owner) current.value = state
    }

    /** The owner is gone: with no Library left the Series view has no filter to show. */
    fun release(owner: Any) {
        if (owner !== this.owner) return
        this.owner = null
        current.value = null
    }

    /** The Series view's x: the Library's own filter follows. */
    fun clear() {
        current.value = null
    }

    companion object {
        /** The one filter of the app. */
        val shared = LibraryStateFilter()
    }
}

/** The Series view cleared the filter (published null): the Library's own goes too. */
fun BooksListViewState.followingPublishedStateFilter(published: BookReadingState?): BooksListViewState =
    if (published == null && stateFilter != null) copy(stateFilter = null) else this
