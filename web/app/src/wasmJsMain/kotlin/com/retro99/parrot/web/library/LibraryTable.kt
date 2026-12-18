package com.retro99.parrot.web.library

import com.retro99.books.ui.list.RevealCatalogueShelfRow
import com.retro99.books.ui.list.catalogueShelfBook
import com.retro99.books.ui.list.CatalogueEditionSubtitle
import com.retro99.books.domain.model.BookType
import com.retro99.books.ui.detail.mediaLabelRes
import com.retro99.base.ui.compose.siteLink
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowDropUp
import androidx.compose.material3.Checkbox
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.ui.state.ToggleableState
import resources.translations.books_select_all
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.retro99.base.CalendarDateLabel
import com.retro99.base.calendarDateLabel
import com.retro99.base.progressPercentOf
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberCover
import com.retro99.base.ui.compose.EmberProgress
import com.retro99.base.ui.compose.EmberScrollbar
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.base.ui.compose.wideContentMaxWidth
import com.retro99.books.ui.components.homeLabel
import com.retro99.books.ui.components.libraryDockBottomPadding
import com.retro99.books.ui.components.BookHoverTip
import com.retro99.books.ui.list.BooksListIntent
import com.retro99.books.ui.list.BooksListViewState
import com.retro99.books.ui.list.LocalShelfInsets
import com.retro99.books.ui.list.picking
import com.retro99.books.ui.list.foldedSelection
import com.retro99.books.ui.list.withHeaderToggled
import com.retro99.books.ui.model.BookSortConfig
import com.retro99.books.ui.model.BookSortOption
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.domain.model.BookHome
import com.retro99.books.ui.model.SortDirection
import com.retro99.books.ui.model.lazyListKeys
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.book_detail_today
import resources.translations.books_media_audio
import resources.translations.books_media_readaloud
import resources.translations.books_sort_author
import resources.translations.books_sort_title
import resources.translations.date_yesterday
import resources.translations.web_library_column_added
import resources.translations.web_library_column_format
import resources.translations.web_library_column_last_read
import resources.translations.web_library_column_progress
import resources.translations.shelves_smart_state_finished
import resources.translations.web_library_column_where
import resources.translations.web_library_select_book
import resources.translations.web_library_sort_by
import resources.translations.web_library_this_browser

/**
 * A column of the table. [shared] columns sort through the library's own sort (so the Sort chip
 * agrees and the choice is kept); the others sort in the table only. [from] is the table width
 * the column needs to show; [descendingFirst] is the first click's direction.
 */
internal enum class TableColumn(
    val label: StringResource,
    val shared: BookSortOption?,
    val from: Dp,
    val weight: Float,
    val descendingFirst: Boolean = false,
) {
    Title(StringRes.books_sort_title, BookSortOption.TITLE, 0.dp, 2.6f),
    Author(StringRes.books_sort_author, BookSortOption.AUTHOR, 760.dp, 1.6f),
    Format(StringRes.web_library_column_format, null, 960.dp, 0.9f),
    Progress(StringRes.web_library_column_progress, null, 0.dp, 1.5f, descendingFirst = true),
    LastRead(StringRes.web_library_column_last_read, null, 1040.dp, 0.9f, descendingFirst = true),
    Added(StringRes.web_library_column_added, BookSortOption.DATE_ADDED, 1120.dp, 0.9f, descendingFirst = true),
    Where(StringRes.web_library_column_where, null, 640.dp, 1.1f),
}

/**
 * Idea 10 (design/screens/web-ideas-2026-10-15/13-library-table.png): the shelf as rows with
 * columns; click a column's name to sort by it, again to turn the order round. Narrow windows keep
 * the columns that fit. A row opens the book's page, as a cover does; its tick box picks it, and
 * Shift-click picks every row from the last one picked, for the "N selected" bar.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LibraryTable(
    shelfViews: WebShelfViews,
    viewState: BooksListViewState,
    intentDispatcher: IntentDispatcher<BooksListIntent>,
    topContent: @Composable () -> Unit,
    toolbar: @Composable () -> Unit,
    wide: Boolean,
) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val insets = LocalShelfInsets.current
    val tableWidth = minOf(maxWidth - insets.start - insets.end, wideContentMaxWidth) - 48.dp
    val columns = TableColumn.entries.filter { tableWidth >= it.from }
    // A table-only sort, until the library's own sort changes (by a column here or the Sort chip).
    val ownSort = shelfViews.tableSort.takeIf { shelfViews.sharedSort == viewState.sortConfig }
    LaunchedEffect(viewState.sortConfig) {
        if (shelfViews.sharedSort != viewState.sortConfig) shelfViews.tableSort = null
        shelfViews.sharedSort = viewState.sortConfig
    }
    val sorted = ownSort ?: TableColumn.entries.firstOrNull { it.shared == viewState.sortConfig.option }
        ?.let { it to (viewState.sortConfig.direction == SortDirection.DESCENDING) }
    val onSort: (TableColumn) -> Unit = { column ->
        val descending = if (sorted?.first == column) !sorted.second else column.descendingFirst
        if (column.shared != null) {
            shelfViews.tableSort = null
            val direction = if (descending) SortDirection.DESCENDING else SortDirection.ASCENDING
            intentDispatcher(BooksListIntent.OnSortChanged(BookSortConfig(column.shared, direction)))
        } else {
            shelfViews.tableSort = column to descending
        }
    }
    val shelf = viewState.filteredBooks
    val thisBrowser = stringResource(StringRes.web_library_this_browser)
    val whereLabels = shelf.associate { book ->
        book.uuid to book.homes.map { home ->
            viewState.entryLabels[book.serverId]?.takeIf { home == book.home }
                ?: if (home == BookHome.ThisDevice) thisBrowser else homeLabel(home)
        }.joinToString(", ")
    }
    val books = ownSort?.let { (column, descending) ->
        when (column) {
            TableColumn.Format -> shelf.sortedByKey(descending) { formatRank(it) }
            TableColumn.Progress -> shelf.sortedByKey(descending) { viewState.progressSortKey(it) }
            TableColumn.LastRead -> shelf.sortedByKey(descending) { it.lastOpened }
            TableColumn.Where -> shelf.sortedByKey(descending) { whereLabels[it.uuid] }
            else -> shelf
        }
    } ?: shelf
    val keys = books.lazyListKeys()
    // The library's one selection, shared with the list and grid views; picks the filter hides stay in it.
    val picked = viewState.foldedSelection()
    val pick: (Set<String>) -> Unit = { intentDispatcher(BooksListIntent.OnSelectionChanged(it)) }
    var anchor by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(viewState.isSelecting) { if (!viewState.isSelecting) anchor = null }
    var shiftDown by remember { mutableStateOf(false) }
    val selected = books.filter { it.uuid in picked }
    val onPick: (BookUiModel) -> Unit = { book ->
        pick(picked.picking(books.map { it.uuid }, anchor, book.uuid, range = shiftDown))
        anchor = book.uuid
    }
    val rowWidth = Modifier.centredMaxWidth(wideContentMaxWidth).padding(horizontal = 24.dp)

    val tableListState = rememberLazyListState()
    RevealCatalogueShelfRow(viewState, books, if (viewState.isSelecting) 2 else 3, { tableListState.layoutInfo.viewportSize.height }, tableListState::scrollToItem)
    // Shift is read from the press, before the row's click runs.
    Box(Modifier.fillMaxSize().pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Press) shiftDown = event.keyboardModifiers.isShiftPressed
            }
        }
    }) {
        LazyColumn(
            state = tableListState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = insets.start, end = insets.end, bottom = if (wide) 24.dp else libraryDockBottomPadding(isSearchActive = false)),
        ) {
            item(key = "top") { topContent() }
            // While selecting, the toolbar (then the "N selected" bar) sticks with the column header.
            if (!viewState.isSelecting) item(key = "toolbar") { toolbar() }
            stickyHeader(key = "columns") {
                Column(Modifier.fillMaxWidth().background(Ember.colors.bg)) {
                    if (viewState.isSelecting) toolbar()
                    val allState = when (selected.size) {
                        0 -> ToggleableState.Off
                        books.size -> ToggleableState.On
                        else -> ToggleableState.Indeterminate
                    }
                    HeaderRow(columns, sorted, onSort, rowWidth, allState) {
                        pick(picked.withHeaderToggled(books.map { it.uuid }))
                    }
                }
            }
            if (viewState.isLoading) {
                item {
                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Ember.colors.accent)
                    }
                }
            }
            itemsIndexed(books, key = { index, _ -> keys[index] }) { _, book ->
                val open = viewState.openBook(book)
                BookRow(
                    book = book, link = open.link,
                    columns = columns,
                    progress = viewState.bookProgressInfo[book.uuid]?.shownProgression,
                    finished = viewState.isFinished(book),
                    where = whereLabels[book.uuid].orEmpty(),
                    picked = book.uuid in picked,
                    onPick = { onPick(book) },
                    onClick = { if (shiftDown) onPick(book) else intentDispatcher(open) },
                    modifier = rowWidth,
                )
            }
        }
        EmberScrollbar(tableListState)
    }
}

/** Ebooks, then audiobooks, then books with both text and narration. */
private fun formatRank(book: BookUiModel): Int = when {
    book.hasReadaloud -> 2
    book.hasAudiobook -> 1
    else -> 0
}

/** Sorted by [key]; books without one stay at the end in either direction. */
internal fun <T : Comparable<T>> List<BookUiModel>.sortedByKey(descending: Boolean, key: (BookUiModel) -> T?): List<BookUiModel> {
    val (have, missing) = partition { key(it) != null }
    // Stable both ways: rows that tie keep the shelf's order.
    return (if (descending) have.sortedByDescending { key(it)!! } else have.sortedBy { key(it)!! }) + missing
}

@Composable
private fun HeaderRow(
    columns: List<TableColumn>,
    sorted: Pair<TableColumn, Boolean>?,
    onSort: (TableColumn) -> Unit,
    modifier: Modifier,
    allState: ToggleableState,
    onToggleAll: () -> Unit,
) {
    val colors = Ember.colors
    Column(modifier) {
        Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
            // Tri-state: mixed while some rows are ticked; a click picks every row, or none when all are.
            val allLabel = stringResource(StringRes.books_select_all)
            TriStateCheckbox(
                state = allState,
                onClick = onToggleAll,
                modifier = Modifier.width(TickWidth).semantics { contentDescription = allLabel },
                colors = CheckboxDefaults.colors(checkedColor = colors.accent, uncheckedColor = colors.ink2, checkmarkColor = colors.onAccent),
            )
            columns.forEach { column ->
                val name = stringResource(column.label)
                val sortBy = stringResource(StringRes.web_library_sort_by, name)
                val arrow = sorted?.takeIf { it.first == column }?.second
                Row(
                    Modifier
                        .weight(column.weight)
                        .clickable(role = Role.Button, onClick = { onSort(column) })
                        .semantics { contentDescription = sortBy }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        name,
                        style = Ember.type.label,
                        fontWeight = if (arrow != null) FontWeight.Bold else null,
                        color = if (arrow != null) colors.ink else colors.ink2,
                        maxLines = 1,
                    )
                    if (arrow != null) {
                        Icon(if (arrow) Icons.Filled.ArrowDropDown else Icons.Filled.ArrowDropUp, contentDescription = null, tint = colors.ink, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
        HorizontalDivider(color = colors.line)
    }
}

@Composable
private fun BookRow(
    book: BookUiModel,
    link: String,
    columns: List<TableColumn>,
    progress: Double?,
    finished: Boolean,
    where: String,
    picked: Boolean,
    onPick: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val colors = Ember.colors
    val type = Ember.type
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    Column(modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .background(if (hovered || picked) colors.surfaceSelected else colors.bg)
                .hoverable(hover)
                .catalogueShelfBook(book)
                .siteLink(link)
                .clickable(onClick = onClick),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val pickLabel = stringResource(StringRes.web_library_select_book, book.title)
            Box(
                Modifier.width(TickWidth).heightIn(min = 52.dp)
                    .toggleable(value = picked, role = Role.Checkbox, onValueChange = { onPick() })
                    .semantics { contentDescription = pickLabel },
                contentAlignment = Alignment.Center,
            ) {
                Checkbox(
                    checked = picked,
                    onCheckedChange = null,
                    modifier = Modifier.size(20.dp),
                    colors = CheckboxDefaults.colors(checkedColor = colors.accent, uncheckedColor = colors.ink2, checkmarkColor = colors.onAccent),
                )
            }
            columns.forEach { column ->
                Cell(column.weight) {
                    when (column) {
                        TableColumn.Title -> BookHoverTip(book, progress, finished = finished) { Row(verticalAlignment = Alignment.CenterVertically) {
                            EmberCover(
                                data = book.coverUrl,
                                cacheKey = book.uuid,
                                contentDescription = null,
                                fallbackLabel = book.title,
                                modifier = Modifier.size(width = 22.dp, height = 32.dp),
                            )
                            Column(Modifier.padding(start = 12.dp)) {
                                CellText(book.title, color = colors.ink, bold = true)
                                CatalogueEditionSubtitle(book)
                                // With no Author column, the author goes under the title.
                                if (TableColumn.Author !in columns && book.authors.isNotEmpty()) CellText(book.authors.joinToString(", "))
                            }
                        } }
                        TableColumn.Author -> CellText(book.authors.joinToString(", "))
                        TableColumn.Format -> CellText(formatLabels(book))
                        TableColumn.Progress -> ProgressCell(progress, finished)
                        TableColumn.LastRead -> CellText(dateText(book.lastOpened))
                        TableColumn.Added -> CellText(dateText(book.dateAdded))
                        TableColumn.Where -> CellText(where)
                    }
                }
            }
        }
        HorizontalDivider(color = colors.line)
    }
}

private val TickWidth = 40.dp

@Composable
private fun RowScope.Cell(weight: Float, content: @Composable () -> Unit) {
    Box(Modifier.weight(weight).padding(horizontal = 8.dp, vertical = 8.dp)) { content() }
}

@Composable
private fun CellText(text: String, color: androidx.compose.ui.graphics.Color = Ember.colors.ink2, bold: Boolean = false) {
    Text(
        text,
        style = Ember.type.meta,
        color = color,
        fontWeight = if (bold) FontWeight.SemiBold else null,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun ProgressCell(progress: Double?, finished: Boolean) {
    if (finished) {
        // As the book page: Finished in place of the percent and its bar.
        Text(stringResource(StringRes.shelves_smart_state_finished), style = Ember.type.meta, color = Ember.colors.success,
            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        return
    }
    val percent = progressPercentOf(progress)
    Row(verticalAlignment = Alignment.CenterVertically) {
        EmberProgress(
            progress = (progress ?: 0.0).toFloat(),
            height = Ember.style.progressHeightSmall,
            modifier = Modifier.weight(1f).clearAndSetSemantics { },
        )
        Text("$percent%", style = Ember.type.meta, color = Ember.colors.ink2, modifier = Modifier.width(48.dp).padding(start = 10.dp), maxLines = 1)
    }
}

@Composable
private fun formatLabels(book: BookUiModel): String = listOfNotNull(
    mediaLabelRes(BookType.EBOOK, book.kind).takeIf { book.hasEbook },
    StringRes.books_media_audio.takeIf { book.hasAudiobook },
    StringRes.books_media_readaloud.takeIf { book.hasReadaloud },
).map { stringResource(it) }.joinToString(" · ")

/** As the book page writes a date: Today, Yesterday or a short date; a dash when there is none. */
@Composable
private fun dateText(raw: String?): String = when (val label = calendarDateLabel(raw)) {
    CalendarDateLabel.Today -> stringResource(StringRes.book_detail_today)
    CalendarDateLabel.Yesterday -> stringResource(StringRes.date_yesterday)
    is CalendarDateLabel.Medium -> label.text
    null -> "—"
}
