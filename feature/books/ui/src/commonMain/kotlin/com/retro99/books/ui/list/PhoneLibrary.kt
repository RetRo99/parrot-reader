package com.retro99.books.ui.list

import resources.translations.books_add_paste
import resources.translations.books_add_paste_sub
import resources.translations.books_add_paste_sub_text
import resources.translations.books_add_clipboard
import resources.translations.books_add_clipboard_sub
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import resources.translations.books_view_authors
import resources.translations.shelves_menu
import resources.translations.books_state_group
import resources.translations.books_status_show_all
import resources.translations.books_status_line
import resources.translations.books_filter_done
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberChevron
import com.retro99.base.ui.compose.EmberChip
import com.retro99.base.ui.compose.EmberCover
import com.retro99.base.ui.compose.EmberSegmented
import com.retro99.books.domain.BookReadingState
import com.retro99.books.ui.components.FilterGroups
import com.retro99.books.ui.components.FormatFilterChips
import com.retro99.books.ui.model.BookQuickFilter
import com.retro99.books.ui.components.OrderToggle
import com.retro99.books.ui.components.labelRes
import com.retro99.books.ui.components.sourceLabel
import com.retro99.books.ui.components.libraryDockBottomPadding
import com.retro99.books.domain.model.BookHome
import com.retro99.books.ui.model.BookListViewMode
import com.retro99.books.ui.model.BookSortOption
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.lazyListKeys
import com.retro99.translations.StringRes
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.Res
import resources.translations.books_add_audio_folder
import resources.translations.books_add_audio_folder_sub
import resources.translations.books_add_catalogue
import resources.translations.books_add_catalogue_sub
import resources.translations.books_add_device
import resources.translations.books_add_device_sub
import resources.translations.books_add_dropbox
import resources.translations.books_add_dropbox_sub
import resources.translations.books_add_server
import resources.translations.books_add_server_sub
import resources.translations.books_add_title
import resources.translations.books_filter_reset
import resources.translations.books_filter_show_all
import resources.translations.books_filter_show_count
import resources.translations.books_filter_show_count_one
import resources.translations.books_filters_chip
import resources.translations.books_library_title
import resources.translations.books_library_applies_to
import resources.translations.books_library_apply_count
import resources.translations.books_library_full_book_lists
import resources.translations.books_library_shelf_count
import resources.translations.books_view_grid
import resources.translations.books_view_list
import resources.translations.saved_a9_clear
import resources.translations.books_open_shelf_description
import resources.translations.books_sort_and_filter
import resources.translations.books_sort_by
import resources.translations.books_state_finished
import resources.translations.books_state_not_started
import resources.translations.books_state_reading
import resources.translations.shelves_all_books
import resources.translations.shelves_books
import resources.translations.shelves_new

/** No title shows at Compact, but screen readers keep the heading; it is also the screen's 12 top gap. */
@Composable
internal fun LibraryHiddenHeading() {
    val title = stringResource(StringRes.books_library_title)
    Box(
        Modifier.fillMaxWidth().height(12.dp).semantics {
            heading()
            contentDescription = title
        },
    )
}

@Composable
internal fun BookReadingState.chipLabel(): String = stringResource(
    when (this) {
        BookReadingState.Started -> StringRes.books_state_reading
        BookReadingState.NotStarted -> StringRes.books_state_not_started
        BookReadingState.Finished -> StringRes.books_state_finished
    },
)

/** What stands in for the chip row when it is hidden: the shelf the reader is on and the books showing. */
@Composable
internal fun BooksListViewState.shelfNameForSummary(hasHiddenAdditions: Boolean): String? {
    val shelf = selectedShelf?.name ?: selectedSmartShelf?.name
    val state = openStateFilter?.chipLabel()
    if (!hasHiddenAdditions) return shelf ?: state ?: stringResource(StringRes.shelves_all_books)
    val filters = effectiveFilterState
    val restrictions = listOfNotNull(shelf, state).size + filters.activeFilterCount
    if (restrictions != 1 || searchQuery.isNotBlank()) return null
    return shelf ?: state ?: filters.activeQuickFilters.singleOrNull()?.let { stringResource(it.labelRes) }
        ?: filters.homeFilter?.sourceLabel()
}

@Composable
internal fun phoneShelfLine(viewState: BooksListViewState, hasHiddenAdditions: Boolean): String {
    val name = viewState.shelfNameForSummary(hasHiddenAdditions)
    val count = viewState.filteredBooks.size
    val quantity = pluralStringResource(Res.plurals.shelves_books, count, count)
    return if (name == null) quantity else "$name · $quantity"
}

/** Compact's Shelves view: one row of covers per state and shelf, top to bottom. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PhoneShelvesView(
    viewState: BooksListViewState,
    intentDispatcher: IntentDispatcher<BooksListIntent>,
    state: LazyListState,
    top: @Composable () -> Unit,
    pinned: @Composable () -> Unit,
    onNewShelf: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenGroup: () -> Unit = {},
) {
    val groups = remember(viewState) { viewState.shelfPreviewGroups(keepEmptyShelves = viewState.compactLibrary) }
    LazyColumn(
        state = state,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = if (viewState.compactLibrary) 24.dp else libraryDockBottomPadding(isSearchActive = false)),
    ) {
        item(key = "top") { top() }
        if (!viewState.compactLibrary) stickyHeader(key = "pinned") { pinned() }
        if (viewState.compactLibrary && !viewState.isLoading && !viewState.isSelecting) item(key = "new-shelf") {
            val count = viewState.shelves.size + viewState.smartShelves.size
            CompactLibraryViewActions(
                summary = pluralStringResource(Res.plurals.books_library_shelf_count, count, count),
            ) {
                EmberButton(text = stringResource(StringRes.shelves_new), onClick = onNewShelf, style = EmberButtonStyle.Text)
            }
        }
        if (viewState.isLoading) {
            item(key = "loading") {
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Ember.colors.accent)
                }
            }
        }
        items(groups.size, key = { groups[it].key }) { index ->
            val group = groups[index]
            if (viewState.compactLibrary) {
                val title = when (group) {
                    is ShelvesViewGroup.State -> group.state.chipLabel()
                    is ShelvesViewGroup.Hand -> group.shelf.name
                    is ShelvesViewGroup.Smart -> group.shelf.name
                }
                CompactLibraryPreviewGroup(title, group.books, viewState, intentDispatcher) {
                    val open = when (group) {
                        is ShelvesViewGroup.State -> BooksListIntent.OnLibraryGroupOpened(LibraryGroup.ReadingState(group.state))
                        is ShelvesViewGroup.Hand -> BooksListIntent.OnShelfFilterSelected(group.shelf.id)
                        is ShelvesViewGroup.Smart -> BooksListIntent.OnShelfFilterSelected(group.shelf.id)
                    }
                    onOpenGroup()
                    intentDispatcher(open)
                }
            } else ShelfRow(group, intentDispatcher)
        }
        // A quiet button, not a chip: each shelf is one row above (QA-BUG-2287).
        if (!viewState.compactLibrary && !viewState.isLoading) item(key = "new-shelf") {
            EmberButton(
                text = stringResource(StringRes.shelves_new),
                onClick = onNewShelf,
                style = EmberButtonStyle.Text,
                icon = Icons.Outlined.Add,
                modifier = Modifier.padding(horizontal = 12.dp).heightIn(min = 48.dp),
            )
        }
    }
}

private val ShelvesViewGroup.key: String
    get() = when (this) {
        is ShelvesViewGroup.State -> "state:${state.name}"
        is ShelvesViewGroup.Hand -> "hand:${shelf.id}"
        is ShelvesViewGroup.Smart -> "smart:${shelf.id}"
    }

@Composable
private fun ShelfRow(group: ShelvesViewGroup, intentDispatcher: IntentDispatcher<BooksListIntent>) {
    val colors = Ember.colors
    val title = when (group) {
        is ShelvesViewGroup.State -> group.state.chipLabel()
        is ShelvesViewGroup.Hand -> group.shelf.name
        is ShelvesViewGroup.Smart -> group.shelf.name
    }
    val count = group.books.size
    val description = stringResource(
        StringRes.books_open_shelf_description,
        title,
        pluralStringResource(Res.plurals.shelves_books, count, count),
    )
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clickable(role = Role.Button) {
                    intentDispatcher(
                        when (group) {
                            is ShelvesViewGroup.State -> BooksListIntent.OnStateFilterSelected(group.state)
                            is ShelvesViewGroup.Hand -> BooksListIntent.OnShelfFilterSelected(group.shelf.id)
                            is ShelvesViewGroup.Smart -> BooksListIntent.OnShelfFilterSelected(group.shelf.id)
                        },
                    )
                }
                .semantics(mergeDescendants = true) {
                    heading()
                    contentDescription = description
                }
                .padding(horizontal = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                style = Ember.type.section,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(text = count.toString(), style = Ember.type.label, color = colors.ink2, maxLines = 1)
            EmberChevron()
        }
        CoverRow(group, intentDispatcher)
        Spacer(Modifier.height(10.dp))
        Box(Modifier.padding(horizontal = 24.dp).fillMaxWidth().height(1.dp).background(colors.line))
        Spacer(Modifier.height(14.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CoverRow(group: ShelvesViewGroup, intentDispatcher: IntentDispatcher<BooksListIntent>) {
    val isEink = Ember.style.isEink
    val rowState = rememberLazyListState()
    val keys = group.books.lazyListKeys()
    LazyRow(
        state = rowState,
        // E-ink: pages, not a slide, as a slide cannot be drawn there.
        userScrollEnabled = !isEink,
        modifier = if (isEink) Modifier.einkPaging(rowState) else Modifier,
        contentPadding = PaddingValues(horizontal = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        itemsIndexed(group.books, key = { index, _ -> "${group.key}:${keys[index]}" }) { _, book ->
            ShelfCover(book, intentDispatcher)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShelfCover(book: BookUiModel, intentDispatcher: IntentDispatcher<BooksListIntent>) {
    val author = book.authors.joinToString(", ")
    val name = if (author.isBlank()) book.title else "${book.title}, $author"
    EmberCover(
        data = book.coverUrl,
        cacheKey = book.uuid,
        contentDescription = null,
        fallbackLabel = book.title,
        modifier = Modifier
            .size(width = 92.dp, height = 138.dp)
            .catalogueShelfBook(book)
            .combinedClickable(
                onClick = { intentDispatcher(BooksListIntent.OnBookClicked(book)) },
                onLongClick = { intentDispatcher(BooksListIntent.OnSelectionStarted(book.uuid)) },
            )
            .clearAndSetSemantics { contentDescription = name },
    )
}

@Composable
internal fun Modifier.einkPaging(state: LazyListState): Modifier {
    val scope = rememberCoroutineScope()
    var dragged by remember { mutableFloatStateOf(0f) }
    return pointerInput(state) {
        detectHorizontalDragGestures(
            onDragStart = { dragged = 0f },
            onDragEnd = {
                val page = state.layoutInfo.visibleItemsInfo.size.coerceAtLeast(1)
                val next = state.firstVisibleItemIndex + if (dragged < 0) page else -page
                if (kotlin.math.abs(dragged) > 48.dp.toPx()) scope.launch { state.scrollToItem(next.coerceAtLeast(0)) }
            },
        ) { _, delta -> dragged += delta }
    }
}

/** Compact's Sort sheet. A choice applies at once; the sheet stays for the direction. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SortChoices(
    viewState: BooksListViewState,
    intentDispatcher: IntentDispatcher<BooksListIntent>,
) {
    val sort = viewState.sortConfig
        Column(Modifier.padding(vertical = 16.dp)) {
            Text(
                text = stringResource(StringRes.books_sort_by),
                style = Ember.type.cardTitle,
                color = Ember.colors.ink,
                modifier = Modifier.padding(bottom = 12.dp).semantics { heading() },
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BookSortOption.entries.filter { it != BookSortOption.SHELF_ORDER || viewState.selectedShelf != null }.forEach { option ->
                    EmberChip(
                        label = stringResource(option.labelRes),
                        selected = sort.option == option,
                        onClick = { intentDispatcher(BooksListIntent.OnSortChanged(sort.copy(option = option))) },
                        role = Role.RadioButton,
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }
            if (sort.option != BookSortOption.SHELF_ORDER) {
                OrderToggle(
                    sortConfig = sort,
                    onSortChanged = { intentDispatcher(BooksListIntent.OnSortChanged(it)) },
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        }
}

/** Compact Library previews the matching count until Apply. Other compact panes still apply immediately. */
@Composable
internal fun FiltersSheet(
    viewState: BooksListViewState,
    availableHomes: List<BookHome>,
    intentDispatcher: IntentDispatcher<BooksListIntent>,
    onDismiss: () -> Unit,
    libraryViews: (@Composable () -> Unit)? = null,
    compactScope: String? = null,
) {
    var draft by remember {
        mutableStateOf(
            BooksListIntent.OnLibraryOptionsApplied(viewState.filterState, viewState.stateFilter, viewState.sortConfig, viewState.viewMode),
        )
    }
    val shown = if (compactScope == null) viewState else viewState.copy(
        filterState = draft.filter, stateFilter = draft.state, sortConfig = draft.sort, viewMode = draft.layout,
    )
    val filters = shown.effectiveFilterState
    val change = IntentDispatcher<BooksListIntent> { intent ->
        if (compactScope == null) intentDispatcher(intent) else when (intent) {
            is BooksListIntent.OnSortChanged -> draft = draft.copy(sort = intent.sortConfig)
            is BooksListIntent.OnStateFilterSelected -> draft = draft.copy(state = intent.state)
            else -> Unit
        }
    }
    val toggleFilter: (BookQuickFilter) -> Unit = { filter ->
        if (compactScope == null) intentDispatcher(BooksListIntent.OnQuickFilterToggled(filter))
        else {
            val active = draft.filter.activeQuickFilters
            draft = draft.copy(filter = draft.filter.copy(activeQuickFilters = if (filter in active) active - filter else active + filter))
        }
    }
    EmberBottomSheet(
        onDismiss = onDismiss,
        footer = {
            val label = if (compactScope == null) stringResource(StringRes.books_filter_done) else {
                val count = shown.filteredBooks.size
                stringResource(StringRes.books_library_apply_count, pluralStringResource(Res.plurals.shelves_books, count, count))
            }
            EmberButton(
                text = label,
                onClick = {
                    if (compactScope != null) intentDispatcher(draft)
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 24.dp).padding(bottom = 24.dp).height(52.dp),
            )
        },
    ) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 12.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(StringRes.books_sort_and_filter),
                    style = Ember.type.cardTitle,
                    color = Ember.colors.ink,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                if (filters.hasActiveFilters || (compactScope != null && shown.openStateFilter != null)) EmberButton(
                    text = stringResource(if (compactScope == null) StringRes.books_filter_reset else StringRes.saved_a9_clear),
                    onClick = {
                        if (compactScope == null) intentDispatcher(BooksListIntent.OnClearAllFilters)
                        else draft = draft.copy(filter = shown.clearingFilters(), state = null)
                    },
                    style = EmberButtonStyle.Text,
                )
            }
            libraryViews?.invoke()
            if (compactScope != null) {
                Text(stringResource(StringRes.books_library_applies_to, compactScope), style = Ember.type.meta, color = Ember.colors.ink2)
                StateChoices(shown, change)
                FormatFilterChips(filters, toggleFilter)
            }
            SortChoices(shown, change)
            if (compactScope == null) StateChoices(shown, change)
            if (compactScope != null) {
                Text(
                    stringResource(StringRes.books_library_full_book_lists), style = Ember.type.cardTitle, color = Ember.colors.ink,
                    modifier = Modifier.padding(top = 12.dp, bottom = 8.dp).semantics { heading() },
                )
                EmberSegmented(
                    options = listOf(BookListViewMode.GRID, BookListViewMode.LIST),
                    selected = draft.layout?.takeIf { it == BookListViewMode.LIST } ?: BookListViewMode.GRID,
                    label = { stringResource(if (it == BookListViewMode.LIST) StringRes.books_view_list else StringRes.books_view_grid) },
                    onSelect = { draft = draft.copy(layout = it) },
                    segmentHeight = 48.dp,
                )
            }
            FilterGroups(
                foldMore = true,
                filterState = filters,
                availableHomes = availableHomes,
                onFilterToggle = toggleFilter,
                onHomeFilterChanged = { home ->
                    if (compactScope == null) intentDispatcher(BooksListIntent.OnHomeFilterChanged(home))
                    else draft = draft.copy(filter = draft.filter.copy(homeFilter = home))
                },
                tags = viewState.allTags,
                onTagSelected = { tag ->
                    if (compactScope == null) intentDispatcher(BooksListIntent.OnTagFilterSelected(tag))
                    else draft = draft.copy(filter = draft.filter.copy(tag = tag))
                },
                hideInProgress = true,
                includeFormat = compactScope == null,
            )
        }
    }
}

/** Reading and Not started live in the sheet now, not as chips under the header (QA-BUG-2260). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StateChoices(viewState: BooksListViewState, intentDispatcher: IntentDispatcher<BooksListIntent>) {
    val states = viewState.stateCounts.keys
    if (states.size < 2) return
    Text(
        text = stringResource(StringRes.books_state_group),
        style = Ember.type.cardTitle,
        color = Ember.colors.ink,
        modifier = Modifier.padding(top = 8.dp, bottom = 12.dp).semantics { heading() },
    )
    FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        states.forEach { state ->
            val selected = viewState.openStateFilter == state
            EmberChip(
                label = state.chipLabel(),
                selected = selected,
                onClick = { intentDispatcher(BooksListIntent.OnStateFilterSelected(state.takeUnless { selected })) },
                role = Role.RadioButton,
                modifier = Modifier.heightIn(min = 48.dp),
            )
        }
    }
}

/** The line under the controls: what shows (shelf or state, count) and how it is sorted. A shelf gets its menu and a way back to all books. */
@Composable
internal fun PhoneStatusLine(
    viewState: BooksListViewState,
    intentDispatcher: IntentDispatcher<BooksListIntent>,
    view: LibraryView,
    hasHiddenAdditions: Boolean,
) {
    val what = if (view == LibraryView.Authors) {
        "${stringResource(StringRes.books_view_authors)} · ${libraryAuthors(viewState.filteredBooks).size}"
    } else phoneShelfLine(viewState, hasHiddenAdditions)
    val narrowed = view != LibraryView.Authors &&
        (viewState.selectedShelf != null || viewState.selectedSmartShelf != null || viewState.openStateFilter != null)
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 24.dp, end = if (narrowed) 12.dp else 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (view == LibraryView.Shelves) what else stringResource(StringRes.books_status_line, what, stringResource(viewState.sortConfig.option.labelRes)),
            style = Ember.type.meta,
            color = Ember.colors.ink2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        if (narrowed) {
            EmberButton(
                text = stringResource(StringRes.books_status_show_all),
                onClick = {
                    if (viewState.selectedShelf != null || viewState.selectedSmartShelf != null) intentDispatcher(BooksListIntent.OnShelfFilterSelected(null))
                    else intentDispatcher(BooksListIntent.OnStateFilterSelected(null))
                },
                style = EmberButtonStyle.Text,
            )
        }
        if (viewState.selectedShelf != null && view != LibraryView.Authors) {
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(StringRes.shelves_menu), tint = Ember.colors.ink)
                }
                if (menu) ManageShelfSheet(
                    shelf = viewState.selectedShelf!!,
                    shelves = viewState.shelves,
                    books = viewState.books,
                    parrotActive = viewState.parrotActive,
                    intentDispatcher = intentDispatcher,
                    onDismiss = { menu = false },
                )
            }
        }
    }
}
