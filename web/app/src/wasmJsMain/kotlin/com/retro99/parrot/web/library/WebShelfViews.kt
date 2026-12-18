package com.retro99.parrot.web.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.TableRows
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.Ember
import com.retro99.books.ui.list.BooksListIntent
import com.retro99.books.ui.list.BooksListViewState
import com.retro99.books.ui.list.ShelfViews
import com.retro99.books.ui.list.allShownPicked
import com.retro99.books.ui.list.foldedSelection
import com.retro99.books.ui.model.BookListViewMode
import com.retro99.books.ui.model.BookSortConfig
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.books_action_view
import resources.translations.books_view_grid
import resources.translations.books_view_list
import resources.translations.web_library_view_table
import com.retro99.base.ui.compose.clipFill

/**
 * The web's library views: the cover wall in place of the grid, and a table beside list and grid.
 * The shared library screen draws them through [ShelfViews]; its view model is used as it is.
 */
internal class WebShelfViews(tableShown: Boolean = false) : ShelfViews {
    // shortcut: the table choice lasts while the tab is open (the shared view mode has no third
    // value); keep it in the preferences if people want it back after a reload.
    private var table by mutableStateOf(tableShown)
    var tableSort by mutableStateOf<Pair<TableColumn, Boolean>?>(null)
    var sharedSort: BookSortConfig? = null

    fun copyForVisit() = WebShelfViews(table).also { copy ->
        copy.tableSort = tableSort
        copy.sharedSort = sharedSort
    }

    override fun drawsShelf(viewMode: BookListViewMode) = table || viewMode == BookListViewMode.GRID

    @Composable
    override fun SelectionBar(viewState: BooksListViewState, intentDispatcher: IntentDispatcher<BooksListIntent>, modifier: Modifier) {
        val picked = viewState.foldedSelection()
        SelectionBar(
            selected = viewState.filteredBooks.filter { it.uuid in picked },
            viewState = viewState,
            intentDispatcher = intentDispatcher,
            onClear = { intentDispatcher(BooksListIntent.OnSelectionCleared) },
            modifier = modifier,
            onSelectAll = { intentDispatcher(BooksListIntent.OnSelectAll) },
            allPicked = viewState.allShownPicked,
        )
    }

    @Composable
    override fun ViewSwitch(viewMode: BookListViewMode, onViewModeChanged: (BookListViewMode) -> Unit) {
        val colors = Ember.colors
        val description = stringResource(StringRes.books_action_view)
        Row(
            Modifier
                .clipFill(colors.chip, CircleShape)
                .border(Ember.style.border, colors.chipBorder, CircleShape)
                .padding(2.dp)
                .selectableGroup()
                .semantics { contentDescription = description },
        ) {
            Segment(Icons.AutoMirrored.Outlined.ViewList, stringResource(StringRes.books_view_list), !table && viewMode == BookListViewMode.LIST) {
                table = false
                onViewModeChanged(BookListViewMode.LIST)
            }
            Segment(Icons.Outlined.GridView, stringResource(StringRes.books_view_grid), !table && viewMode == BookListViewMode.GRID) {
                table = false
                onViewModeChanged(BookListViewMode.GRID)
            }
            Segment(Icons.Outlined.TableRows, stringResource(StringRes.web_library_view_table), table) { table = true }
        }
    }

    @Composable
    override fun Shelf(
        viewState: BooksListViewState,
        intentDispatcher: IntentDispatcher<BooksListIntent>,
        topContent: @Composable () -> Unit,
        toolbar: @Composable () -> Unit,
        wide: Boolean,
    ) {
        if (table) LibraryTable(this, viewState, intentDispatcher, topContent, toolbar, wide) else CoverWall(viewState, intentDispatcher, topContent, toolbar, wide)
    }
}

/** The same look as the shared grid/list switch's segments. */
@Composable
private fun Segment(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = Ember.colors
    Box(
        Modifier
            .size(width = 38.dp, height = 30.dp)
            .clipFill(if (selected) colors.accent else Color.Transparent, CircleShape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, modifier = Modifier.size(16.dp), tint = if (selected) colors.onAccent else colors.ink2)
    }
}
