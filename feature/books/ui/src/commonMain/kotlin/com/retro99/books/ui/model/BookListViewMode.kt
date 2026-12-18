package com.retro99.books.ui.model

import kotlinx.serialization.Serializable

@Serializable
enum class BookListViewMode {
    LIST,
    GRID,
    SHELVES,

    /** The Library's Authors view: stored so it comes back after a restart; drawn as the grid. Older builds read it as a list. */
    AUTHORS,
}

