package com.retro99.books.ui.list

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.ViewCarousel
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberChevron
import com.retro99.base.ui.compose.EmberCheckboxRow
import com.retro99.base.ui.compose.EmberRowDivider
import com.retro99.base.ui.compose.EmberSegmented
import com.retro99.base.ui.compose.EmberSettingRow
import com.retro99.base.ui.compose.EmberTooltip
import com.retro99.base.ui.compose.emberFocusRing
import com.retro99.base.ui.compose.tipAnchor
import com.retro99.books.ui.components.BookGridCard
import com.retro99.books.domain.UserShelf
import com.retro99.books.ui.components.BookItemCard
import com.retro99.books.ui.components.sourceLabel
import com.retro99.books.ui.model.BookQuickFilter
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.lazyListKeys
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.Res
import resources.translations.books_dock_add_description
import resources.translations.books_bulk_add_to_shelf
import resources.translations.books_library_add_to_this_shelf
import resources.translations.books_filter_audiobook
import resources.translations.books_filter_cached
import resources.translations.books_filter_ebook
import resources.translations.books_filter_favorites
import resources.translations.books_filter_in_progress
import resources.translations.books_filter_in_series
import resources.translations.books_filter_readaloud
import resources.translations.books_library_all_authors
import resources.translations.books_library_all_series
import resources.translations.books_library_all_shelves
import resources.translations.books_library_back_to_overview
import resources.translations.books_library_browse_all
import resources.translations.books_library_browse_authors
import resources.translations.books_library_browse_scope
import resources.translations.books_library_browse_series
import resources.translations.books_library_browse_shelves
import resources.translations.books_library_browse_viewing
import resources.translations.books_library_filter_count
import resources.translations.books_library_filtered_by
import resources.translations.books_library_no_matching_group_books
import resources.translations.books_library_no_group_books
import resources.translations.books_library_no_shelf_candidates
import resources.translations.books_library_open_group
import resources.translations.books_library_select_books
import resources.translations.books_library_select_shown
import resources.translations.books_library_this_author
import resources.translations.books_library_this_series
import resources.translations.books_library_this_shelf
import resources.translations.books_library_whole_library
import resources.translations.books_media_comic
import resources.translations.books_media_pdf
import resources.translations.books_sort_and_filter
import resources.translations.books_view_authors
import resources.translations.books_view_shelves
import resources.translations.catalogue_see_all
import resources.translations.home_tab_series
import resources.translations.queue_browse_library
import resources.translations.saved_a9_clear
import resources.translations.books_dock_search
import resources.translations.shelves_all_books
import resources.translations.shelves_books
import resources.translations.shelves_manage

@Composable
internal fun LibraryView.title(): String = stringResource(
    when (this) {
        LibraryView.All -> StringRes.shelves_all_books
        LibraryView.Shelves -> StringRes.books_view_shelves
        LibraryView.Authors -> StringRes.books_view_authors
        LibraryView.Series -> StringRes.home_tab_series
    },
)

@Composable
internal fun BooksListViewState.compactGroupTitle(): String? =
    (when (val group = libraryGroup) {
        is LibraryGroup.Author -> group.name
        is LibraryGroup.Series -> group.name
        is LibraryGroup.ReadingState -> group.state.chipLabel()
        null -> null
    }) ?: selectedShelf?.name ?: selectedSmartShelf?.name

internal val BooksListViewState.compactFilterCount: Int
    get() = effectiveFilterState.activeFilterCount + if (openStateFilter == null) 0 else 1

@Composable
internal fun CompactLibraryToolbar(
    title: String,
    openGroupView: LibraryView?,
    filterCount: Int,
    browseFocus: FocusRequester,
    filtersFocus: FocusRequester,
    onBack: () -> Unit,
    onBrowse: () -> Unit,
    onSearch: () -> Unit,
    onFilters: () -> Unit,
    onAdd: () -> Unit,
) {
    val colors = Ember.colors
    val browseLabel = stringResource(StringRes.books_library_browse_scope, title)
    val filtersLabel = if (filterCount > 0) stringResource(StringRes.books_library_filter_count, filterCount)
        else stringResource(StringRes.books_sort_and_filter)
    Row(
        Modifier.fillMaxWidth().background(colors.bg).heightIn(min = 56.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (openGroupView != null) LibraryToolbarIcon(
            Icons.AutoMirrored.Outlined.ArrowBack,
            stringResource(StringRes.books_library_back_to_overview, openGroupView.title()),
            onBack,
        )
        Row(
            Modifier.weight(1f).heightIn(min = 48.dp).focusRequester(browseFocus).emberFocusRing(CircleShape)
                .clickable(role = Role.Button, onClickLabel = stringResource(StringRes.queue_browse_library), onClick = onBrowse)
                .semantics(mergeDescendants = true) { heading(); contentDescription = browseLabel }
                .padding(start = if (openGroupView == null) 8.dp else 0.dp, end = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                style = if (openGroupView != null) Ember.type.screenTitle.copy(fontSize = 21.sp, lineHeight = 24.sp)
                    else Ember.type.screenTitle.copy(fontSize = 24.sp, lineHeight = 30.sp),
                color = colors.ink,
                maxLines = if (openGroupView != null) 2 else 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(Icons.Outlined.ExpandMore, null, Modifier.size(18.dp), tint = colors.ink2)
        }
        LibraryToolbarIcon(Icons.Outlined.Search, stringResource(StringRes.books_dock_search), onSearch)
        LibraryToolbarIcon(
            Icons.Outlined.Tune, filtersLabel, onFilters, Modifier.focusRequester(filtersFocus), badge = filterCount,
        )
        LibraryToolbarIcon(
            Icons.Outlined.Add, stringResource(StringRes.books_dock_add_description), onAdd,
            Modifier.tipAnchor("add"), filled = true,
        )
    }
}

@Composable
private fun LibraryToolbarIcon(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    badge: Int = 0,
) {
    val colors = Ember.colors
    EmberTooltip(label) {
        IconButton(onClick, modifier.size(48.dp).emberFocusRing(CircleShape)) {
            Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) {
                val fill = if (filled) Modifier.size(38.dp).background(colors.navActive, CircleShape) else Modifier
                Box(fill, contentAlignment = Alignment.Center) {
                    Icon(icon, label, Modifier.size(24.dp), tint = if (filled) colors.softInk else colors.ink)
                }
                if (badge > 0) {
                    Text(
                        badge.toString(), style = Ember.type.label, color = colors.onAccent,
                        modifier = Modifier.align(Alignment.TopEnd).background(colors.accent, CircleShape)
                            .padding(horizontal = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun CompactLibraryBrowse(
    view: LibraryView,
    groupTitle: String?,
    onView: (LibraryView) -> Unit,
    onSelect: (() -> Unit)?,
    onManage: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    EmberBottomSheet(onDismiss = onDismiss) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text(
                stringResource(StringRes.queue_browse_library), style = Ember.type.cardTitle, color = Ember.colors.ink,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp).semantics { heading() },
            )
            if (groupTitle != null) {
                Text(
                    stringResource(StringRes.books_library_browse_viewing, groupTitle),
                    style = Ember.type.meta, color = Ember.colors.ink2,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
                )
            }
            listOf(LibraryView.All, LibraryView.Shelves, LibraryView.Authors, LibraryView.Series).forEach { option ->
                val selected = option == view && groupTitle == null
                EmberSettingRow(
                    title = if (option == view && groupTitle != null) option.allGroupsTitle() else option.title(),
                    subtitle = stringResource(
                        when (option) {
                            LibraryView.All -> StringRes.books_library_browse_all
                            LibraryView.Shelves -> StringRes.books_library_browse_shelves
                            LibraryView.Authors -> StringRes.books_library_browse_authors
                            LibraryView.Series -> StringRes.books_library_browse_series
                        },
                    ),
                    icon = when (option) {
                        LibraryView.All -> Icons.Outlined.Book
                        LibraryView.Shelves, LibraryView.Series -> Icons.Outlined.ViewCarousel
                        LibraryView.Authors -> Icons.Outlined.PersonOutline
                    },
                    selected = selected,
                    onClick = { onView(option) },
                    trailing = { if (selected) Icon(Icons.Outlined.Check, null, tint = Ember.colors.accentText) else EmberChevron() },
                )
            }
            if (onSelect != null || onManage != null) EmberRowDivider()
            if (onSelect != null) EmberSettingRow(
                title = stringResource(StringRes.books_library_select_books),
                subtitle = stringResource(StringRes.books_library_select_shown),
                icon = Icons.Outlined.CheckBox,
                onClick = onSelect,
            )
            if (onManage != null) EmberSettingRow(
                title = stringResource(StringRes.shelves_manage), subtitle = null,
                icon = Icons.Outlined.ViewCarousel, onClick = onManage, trailing = { EmberChevron() },
            )
        }
    }
}

@Composable
private fun LibraryView.allGroupsTitle(): String = stringResource(
    when (this) {
        LibraryView.All -> StringRes.shelves_all_books
        LibraryView.Shelves -> StringRes.books_library_all_shelves
        LibraryView.Authors -> StringRes.books_library_all_authors
        LibraryView.Series -> StringRes.books_library_all_series
    },
)

@Composable
internal fun CompactLibraryViewActions(
    summary: String,
    action: @Composable () -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 20.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = summary, style = Ember.type.meta, color = Ember.colors.ink2,
            modifier = Modifier.weight(1f),
        )
        action()
    }
}

@Composable
internal fun CompactLibrarySearchScope(view: LibraryView, wholeLibrary: Boolean, onScopeChanged: (Boolean) -> Unit) {
    EmberSegmented(
        options = listOf(false, true),
        selected = wholeLibrary,
        label = {
            stringResource(
                if (it) StringRes.books_library_whole_library else when (view) {
                    LibraryView.Authors -> StringRes.books_library_this_author
                    LibraryView.Series -> StringRes.books_library_this_series
                    else -> StringRes.books_library_this_shelf
                },
            )
        },
        onSelect = onScopeChanged,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        segmentHeight = 48.dp,
    )
}

@Composable
internal fun CompactLibraryFilterSummary(state: BooksListViewState, onClear: () -> Unit) {
    if (state.compactFilterCount == 0) return
    val filters = state.effectiveFilterState
    val labels = filters.activeQuickFilters.sortedBy { it.ordinal }.map { filter ->
        stringResource(
            when (filter) {
                BookQuickFilter.FAVORITES -> StringRes.books_filter_favorites
                BookQuickFilter.IN_PROGRESS -> StringRes.books_filter_in_progress
                BookQuickFilter.CACHED -> StringRes.books_filter_cached
                BookQuickFilter.HAS_EBOOK -> StringRes.books_filter_ebook
                BookQuickFilter.HAS_AUDIOBOOK -> StringRes.books_filter_audiobook
                BookQuickFilter.HAS_READALOUD -> StringRes.books_filter_readaloud
                BookQuickFilter.HAS_PDF -> StringRes.books_media_pdf
                BookQuickFilter.HAS_COMIC -> StringRes.books_media_comic
                BookQuickFilter.IN_SERIES -> StringRes.books_filter_in_series
            },
        )
    } + listOfNotNull(state.openStateFilter?.chipLabel(), filters.homeFilter?.sourceLabel(), filters.tag)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)
            .background(Ember.colors.surface, CircleShape).padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(StringRes.books_library_filtered_by, labels.joinToString(" · ")),
            style = Ember.type.meta, color = Ember.colors.ink2,
            modifier = Modifier.weight(1f).padding(vertical = 8.dp),
        )
        EmberButton(
            stringResource(StringRes.saved_a9_clear), onClear, style = EmberButtonStyle.Text,
            contentColor = Ember.colors.ink,
        )
    }
}

@Composable
internal fun CompactLibraryPreviewGroup(
    title: String,
    books: List<BookUiModel>,
    viewState: BooksListViewState,
    dispatch: IntentDispatcher<BooksListIntent>,
    onOpen: () -> Unit,
) {
    val colors = Ember.colors
    val count = pluralStringResource(Res.plurals.shelves_books, books.size, books.size)
    val openLabel = stringResource(StringRes.books_library_open_group, title, count)
    Column(Modifier.fillMaxWidth().padding(bottom = 20.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .then(if (viewState.isSelecting) Modifier else Modifier.clickable(role = Role.Button, onClick = onOpen))
                .semantics(mergeDescendants = true) {
                    heading()
                    if (!viewState.isSelecting) contentDescription = openLabel
                }
                .padding(horizontal = 20.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = Ember.type.section, color = colors.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(count, style = Ember.type.meta, color = colors.ink2)
            }
            if (!viewState.isSelecting) {
                Text(stringResource(StringRes.catalogue_see_all), style = Ember.type.meta, color = colors.ink2)
                EmberChevron()
            }
        }
        when (books.size) {
            0 -> Text(
                stringResource(if (viewState.compactFilterCount > 0) StringRes.books_library_no_matching_group_books else StringRes.books_library_no_group_books),
                style = Ember.type.meta, color = colors.ink2, modifier = Modifier.padding(horizontal = 20.dp),
            )
            1 -> {
                val book = books.single()
                val open = viewState.openBook(book)
                BookItemCard(
                    book = book,
                    onClick = { dispatch(if (viewState.isSelecting) BooksListIntent.OnSelectionToggled(book.uuid) else open) },
                    onFavoriteClick = { dispatch(BooksListIntent.OnFavoriteClicked(book.uuid)) },
                    isFavorite = book.uuid in viewState.favoriteBookUuids,
                    progressInfo = viewState.bookProgressInfo[book.uuid],
                    finished = viewState.isFinished(book),
                    showServerBadge = viewState.showServerBadge,
                    sourceLabel = viewState.entryLabels[book.serverId],
                    activeCloudUploads = viewState.activeCloudUploads[book.uuid].orEmpty(),
                    onLongClick = { dispatch(BooksListIntent.OnSelectionStarted(book.uuid)) }.takeUnless { viewState.isSelecting },
                    link = open.link.takeUnless { viewState.isSelecting },
                    selected = if (viewState.isSelecting) book.isPickedIn(viewState.selectedBookUuids) else null,
                    showDivider = false,
                )
            }
            else -> {
                val rowState = rememberLazyListState()
                val keys = books.lazyListKeys()
                val eink = Ember.style.isEink
                LazyRow(
                    state = rowState, userScrollEnabled = !eink,
                    modifier = if (eink) Modifier.einkPaging(rowState) else Modifier,
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    itemsIndexed(books, key = { index, _ -> keys[index] }) { _, book ->
                        val open = viewState.openBook(book)
                        BookGridCard(
                            book = book,
                            isFavorite = book.uuid in viewState.favoriteBookUuids,
                            onClick = { dispatch(if (viewState.isSelecting) BooksListIntent.OnSelectionToggled(book.uuid) else open) },
                            onFavoriteClick = { dispatch(BooksListIntent.OnFavoriteClicked(book.uuid)) },
                            modifier = Modifier.width(92.dp),
                            progressInfo = viewState.bookProgressInfo[book.uuid],
                            showServerBadge = viewState.showServerBadge,
                            sourceLabel = viewState.entryLabels[book.serverId],
                            activeCloudUploads = viewState.activeCloudUploads[book.uuid].orEmpty(),
                            onLongClick = { dispatch(BooksListIntent.OnSelectionStarted(book.uuid)) }.takeUnless { viewState.isSelecting },
                            link = open.link.takeUnless { viewState.isSelecting },
                            selected = if (viewState.isSelecting) book.isPickedIn(viewState.selectedBookUuids) else null,
                            finished = viewState.isFinished(book),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun CompactLibraryShelfPicker(
    shelf: UserShelf,
    books: List<BookUiModel>,
    dispatch: IntentDispatcher<BooksListIntent>,
    onDismiss: () -> Unit,
) {
    var picked by remember(shelf.id) { mutableStateOf(emptySet<String>()) }
    val candidates = remember(books, shelf.bookUuids) {
        val onShelf = shelf.bookUuids.toSet()
        books.filterNot { it.uuid in onShelf }.sortedBy { it.title.lowercase() }
    }
    EmberBottomSheet(
        onDismiss = onDismiss,
        footer = {
            EmberButton(
                text = stringResource(StringRes.books_bulk_add_to_shelf),
                onClick = {
                    dispatch(BooksListIntent.OnBulkAddToShelves(picked, setOf(shelf.id), fromLibraryPicker = true))
                    onDismiss()
                },
                enabled = picked.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().padding(20.dp),
            )
        },
    ) {
        Text(
            stringResource(StringRes.books_library_add_to_this_shelf), style = Ember.type.cardTitle, color = Ember.colors.ink,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp).semantics { heading() },
        )
        if (candidates.isEmpty()) Text(
            stringResource(StringRes.books_library_no_shelf_candidates), style = Ember.type.meta,
            color = Ember.colors.ink2, modifier = Modifier.padding(20.dp),
        )
        LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(horizontal = 20.dp)) {
            val keys = candidates.lazyListKeys()
            itemsIndexed(candidates, key = { index, _ -> keys[index] }) { _, book ->
                EmberCheckboxRow(
                    title = book.title,
                    state = if (book.uuid in picked) ToggleableState.On else ToggleableState.Off,
                    meta = book.authors.joinToString(", ").takeIf { it.isNotBlank() },
                    onClick = { picked = if (book.uuid in picked) picked - book.uuid else picked + book.uuid },
                )
            }
        }
    }
}
