package com.retro99.books.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.IntentDispatcher
import com.retro99.books.ui.list.StateFilterChip
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberSectionLabel
import com.retro99.base.ui.compose.emberFocusRing
import com.retro99.base.ui.compose.onRightClick
import com.retro99.books.domain.model.BookHome
import com.retro99.books.ui.list.BooksListIntent
import com.retro99.books.ui.list.BooksListViewState
import com.retro99.books.ui.list.ManageShelfSheet
import com.retro99.books.ui.list.ManageSmartShelfSheet
import com.retro99.books.ui.list.NewShelfSheet
import com.retro99.books.ui.list.TagFilterBar
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.books_filter_all
import resources.translations.books_filter_format
import resources.translations.books_filter_reset
import resources.translations.books_filter_sheet_title
import resources.translations.books_filter_show_only
import resources.translations.books_filter_source
import resources.translations.shelves_all_books
import resources.translations.shelves_manage
import resources.translations.shelves_new
import resources.translations.shelves_tags
import resources.translations.shelves_title
import com.retro99.base.ui.compose.clipFill

private enum class Mark { None, Radio, Check }

/**
 * Wide web from 1024 (design/WEB_WIDE_LAYOUTS_DESIGN.md §2): the Filters sheet, the shelf chips and
 * the tag bar as one 240 column beside the shelf. Choices apply at once; it scrolls on its own.
 */
@Composable
internal fun LibraryFilterColumn(
    viewState: BooksListViewState,
    intentDispatcher: IntentDispatcher<BooksListIntent>,
    availableHomes: List<BookHome>,
    modifier: Modifier = Modifier,
) {
    val filter = viewState.filterState
    val selectedId = viewState.selectedShelf?.id ?: viewState.selectedSmartShelf?.id
    var creating by remember { mutableStateOf(false) }
    val title = stringResource(StringRes.books_filter_sheet_title)
    Column(
        modifier
            .width(240.dp)
            .fillMaxHeight()
            .verticalScroll(rememberScrollState())
            .semantics { contentDescription = title }
            .padding(top = 16.dp, bottom = 24.dp),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                style = Ember.type.label.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold),
                color = Ember.colors.ink,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            if (selectedId != null || filter.hasActiveFilters) {
                EmberButton(
                    text = stringResource(StringRes.books_filter_reset),
                    onClick = {
                        intentDispatcher(BooksListIntent.OnShelfFilterSelected(null))
                        intentDispatcher(BooksListIntent.OnClearAllFilters)
                    },
                    style = EmberButtonStyle.Text,
                )
            }
        }

        // The reading-state filter in force (carried from another view) is always shown, with its clear (round 3).
        viewState.openStateFilter?.let { state ->
            StateFilterChip(state, onClear = { intentDispatcher(BooksListIntent.OnStateFilterSelected(null)) }, modifier = Modifier.padding(start = 12.dp, bottom = 8.dp))
        }
        Group(stringResource(StringRes.shelves_title), radio = true) {
            if (viewState.hasAnyShelf) {
                ChoiceRow(stringResource(StringRes.shelves_all_books), selectedId == null && viewState.openStateFilter == null, Mark.None) {
                    intentDispatcher(BooksListIntent.OnShelfFilterSelected(null))
                }
            }
            viewState.shelves.forEach { shelf ->
                key(shelf.id) {
                    ShelfRow(shelf.id, shelf.name, selectedId == shelf.id, intentDispatcher) { onDismiss ->
                        ManageShelfSheet(
                            shelf = shelf,
                            shelves = viewState.shelves,
                            books = viewState.books,
                            parrotActive = viewState.parrotActive,
                            intentDispatcher = intentDispatcher,
                            onDismiss = onDismiss,
                        )
                    }
                }
            }
            // shortcut: smart rows carry no filter-lines icon here (ChoiceRow has no icon slot); add one if the column gets icons.
            viewState.smartShelves.forEach { shelf ->
                ShelfRow(shelf.id, shelf.name, selectedId == shelf.id, intentDispatcher) { onDismiss ->
                    ManageSmartShelfSheet(
                        shelf = shelf,
                        bookCount = viewState.smartShelfBooks(shelf).size,
                        parrotActive = viewState.parrotActive,
                        onEdit = { intentDispatcher(BooksListIntent.OnSmartEditorOpened(shelf.id)) },
                        onDelete = { intentDispatcher(BooksListIntent.OnDeleteSmartShelf(shelf.id)) },
                        onDismiss = onDismiss,
                    )
                }
            }
        }
        Box {
            Text(
                text = "+ " + stringResource(StringRes.shelves_new),
                style = Ember.type.meta.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
                color = Ember.colors.accentText,
                modifier = Modifier
                    .fillMaxWidth()
                    .emberFocusRing(CircleShape)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) { creating = true }
                    .heightIn(min = 40.dp)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            )
            if (creating) {
                NewShelfSheet(
                    shelves = viewState.shelves,
                    parrotActive = viewState.parrotActive,
                    onCreate = { name -> intentDispatcher(BooksListIntent.OnCreateShelf(name)) },
                    onDismiss = { creating = false },
                    onMakeSmart = { intentDispatcher(BooksListIntent.OnSmartEditorOpened(null)) },
                )
            }
        }

        TagFilterChips(
            tags = viewState.allTags,
            selectedTag = filter.tag,
            onTagSelected = { intentDispatcher(BooksListIntent.OnTagFilterSelected(it)) },
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        // The picker's "All" clears a tag; the bar is only for a tag no book carries any more.
        filter.tag?.takeIf { viewState.allTags.isEmpty() }?.let { tag ->
            Eyebrow(stringResource(StringRes.shelves_tags))
            TagFilterBar(
                tag = tag,
                bookCount = viewState.filteredBooks.size,
                onClear = { intentDispatcher(BooksListIntent.OnTagFilterSelected(null)) },
                modifier = Modifier,
                minHeight = 40.dp,
            )
        }

        Group(stringResource(StringRes.books_filter_source), radio = true) {
            ChoiceRow(stringResource(StringRes.books_filter_all), filter.homeFilter == null, Mark.Radio) {
                intentDispatcher(BooksListIntent.OnHomeFilterChanged(null))
            }
            availableHomes.forEach { home ->
                ChoiceRow(home.sourceLabel(), filter.homeFilter == home, Mark.Radio) {
                    intentDispatcher(BooksListIntent.OnHomeFilterChanged(home))
                }
            }
        }
        Group(stringResource(StringRes.books_filter_show_only), radio = false) {
            SHOW_ONLY_FILTERS.forEach { quick ->
                ChoiceRow(stringResource(quick.labelRes), quick in filter.activeQuickFilters, Mark.Check) {
                    intentDispatcher(BooksListIntent.OnQuickFilterToggled(quick))
                }
            }
        }
        Group(stringResource(StringRes.books_filter_format), radio = false) {
            FORMAT_FILTERS.forEach { quick ->
                ChoiceRow(stringResource(quick.labelRes), quick in filter.activeQuickFilters, Mark.Check) {
                    intentDispatcher(BooksListIntent.OnQuickFilterToggled(quick))
                }
            }
        }
    }
}

/**
 * A shelf row: click picks it; long-press, right-click or its "..." button (shown while picked)
 * opens [manage], the same shelf actions the shelf chips open. The menu is composed in the row's
 * Box so on web it opens by the row.
 */
@Composable
private fun ShelfRow(
    id: String,
    name: String,
    chosen: Boolean,
    intentDispatcher: IntentDispatcher<BooksListIntent>,
    manage: @Composable (onDismiss: () -> Unit) -> Unit,
) {
    var managing by remember { mutableStateOf(false) }
    val manageLabel = stringResource(StringRes.shelves_manage)
    Box {
        ChoiceRow(
            label = name,
            selected = chosen,
            mark = Mark.None,
            onLongClick = { managing = true },
            onLongClickLabel = manageLabel,
            trailing = if (!chosen) null else {
                {
                    Box(
                        Modifier
                            .size(40.dp)
                            .emberFocusRing(CircleShape)
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { managing = true }
                            .semantics { contentDescription = manageLabel },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Outlined.MoreHoriz, contentDescription = null, tint = Ember.colors.navActiveContent)
                    }
                }
            },
        ) { intentDispatcher(BooksListIntent.OnShelfFilterSelected(id)) }
        if (managing) manage { managing = false }
    }
}

@Composable
private fun Eyebrow(text: String) {
    EmberSectionLabel(text, Modifier.padding(start = 12.dp, top = 14.dp, bottom = 6.dp))
}

/** An eyebrow and its rows: a radio group (one choice) or a group of tick boxes. */
@Composable
private fun Group(label: String, radio: Boolean, rows: @Composable () -> Unit) {
    Eyebrow(label)
    Column(
        Modifier
            .fillMaxWidth()
            .then(if (radio) Modifier.selectableGroup() else Modifier)
            .semantics { contentDescription = label },
    ) { rows() }
}

/** One 40 row: a shelf (chosen = the selected nav fill), a radio or a tick box. */
@Composable
private fun ChoiceRow(
    label: String,
    selected: Boolean,
    mark: Mark,
    trailing: (@Composable () -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    onClick: () -> Unit,
) {
    val colors = Ember.colors
    val eink = Ember.style.isEink
    val tint = if (eink) colors.chipSelectedText else colors.accent
    val filled = mark == Mark.None && selected
    Row(
        Modifier
            .fillMaxWidth()
            .clipFill(if (filled) colors.navActive else Color.Transparent, CircleShape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .weight(1f)
                .emberFocusRing(CircleShape)
                .clip(CircleShape)
                .then(
                    if (mark == Mark.Check) {
                        Modifier.toggleable(value = selected, role = Role.Checkbox, onValueChange = { onClick() })
                    } else if (onLongClick != null) {
                        // As EmberChip: the mouse twin of the long-press, and the row stays a radio for screen readers.
                        Modifier
                            .onRightClick(onLongClick)
                            .semantics { this.selected = selected }
                            .combinedClickable(role = Role.RadioButton, onLongClickLabel = onLongClickLabel, onLongClick = onLongClick, onClick = onClick)
                    } else {
                        Modifier.selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
                    },
                )
                .heightIn(min = 40.dp)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (mark) {
                Mark.Radio -> Box(
                    Modifier.size(18.dp).border(2.dp, if (selected) tint else colors.ink2, CircleShape),
                    contentAlignment = Alignment.Center,
                ) { if (selected) Box(Modifier.size(8.dp).background(tint, CircleShape)) }
                Mark.Check -> {
                    val box = RoundedCornerShape(5.dp)
                    Box(
                        Modifier.size(18.dp).clipFill(if (selected) tint else Color.Transparent, box)
                            .border(2.dp, if (selected) tint else colors.ink2, box),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (selected) Icon(Icons.Outlined.Check, null, Modifier.size(14.dp), tint = if (eink) colors.surface else colors.onAccent)
                    }
                }
                Mark.None -> Unit
            }
            if (mark != Mark.None) Spacer(Modifier.width(10.dp))
            Text(
                label,
                style = Ember.type.meta.copy(fontSize = 15.sp, fontWeight = if (filled) FontWeight.Bold else FontWeight.Normal),
                color = if (filled) colors.navActiveContent else colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        trailing?.invoke()
    }
}
