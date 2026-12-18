package com.retro99.books.ui.list

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.IntentDispatcher
import com.retro99.books.ui.model.BookListViewMode

/**
 * A platform's own ways to show the shelf: the web's cover wall and table. Android provides
 * none, so its grid, list and their switch stay exactly as they are.
 */
interface ShelfViews {
    /** Whether [Shelf] draws the books in this view mode instead of the shared grid or list. */
    fun drawsShelf(viewMode: BookListViewMode): Boolean

    /**
     * The "N selected" bar with every action, drawn in place of the shelf header's toolbar row while
     * selecting (and over search results), instead of the phone's header and bottom actions.
     */
    @Composable
    fun SelectionBar(viewState: BooksListViewState, intentDispatcher: IntentDispatcher<BooksListIntent>, modifier: Modifier)

    /** Takes the place of the grid/list switch in the shelf header. */
    @Composable
    fun ViewSwitch(viewMode: BookListViewMode, onViewModeChanged: (BookListViewMode) -> Unit)

    /**
     * The books, with [topContent] (notes and shelves) scrolling above them and then [toolbar] (the
     * shelf header's row, or [SelectionBar] while selecting), which sticks to the top while selecting.
     */
    @Composable
    fun Shelf(
        viewState: BooksListViewState,
        intentDispatcher: IntentDispatcher<BooksListIntent>,
        topContent: @Composable () -> Unit,
        toolbar: @Composable () -> Unit,
        wide: Boolean,
    )
}

val LocalShelfViews = staticCompositionLocalOf<ShelfViews?> { null }

/**
 * Wide web's filter column: the shelf spans the window behind it, so the wheel and the scrollbar
 * work from the window's edges, and each scroll container keeps its rows inside these insets,
 * beside the filters on the site column. Zero everywhere else.
 */
data class ShelfInsets(val start: Dp = 0.dp, val end: Dp = 0.dp)

val LocalShelfInsets = staticCompositionLocalOf { ShelfInsets() }
