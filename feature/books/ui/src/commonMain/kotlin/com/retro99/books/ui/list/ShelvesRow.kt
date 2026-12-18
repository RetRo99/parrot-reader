package com.retro99.books.ui.list

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.IntentDispatcher
import com.retro99.books.domain.BookReadingState
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberChip
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.emberFocusRing
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.Res
import resources.translations.books_chip_description
import resources.translations.shelves_all_books
import resources.translations.shelves_books
import resources.translations.shelves_filter_clear
import resources.translations.shelves_manage
import resources.translations.shelves_new
import resources.translations.shelves_smart_label
import resources.translations.shelves_row_label
import resources.translations.shelves_tag_clear
import resources.translations.shelves_tag_clear_description
import resources.translations.shelves_tagged
import com.retro99.base.ui.compose.clipFill

/** All books opens the row at its start, so it never needs scrolling in on the row's first show. */
internal const val ALL_BOOKS_CHIP = ""

/**
 * The shelves row under the library header: "All books", the reader's shelves in their order
 * (single select; long-press one to manage it) and a "New shelf" chip last. "All books" shows
 * only once a shelf exists. Chips wrap on wide
 * windows. A tag filter shows as a bar under it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ShelvesRow(
    viewState: BooksListViewState,
    intentDispatcher: IntentDispatcher<BooksListIntent>,
    wide: Boolean,
    /** Opens the New shelf sheet (from the chip on wide layouts). */
    onNewShelf: () -> Unit,
    modifier: Modifier = Modifier,
    /** Compact's row: held by the screen, so it keeps its place across views. */
    scrollState: ScrollState = rememberScrollState(),
    /** Compact: the chip last scrolled in, by name, not place. Held by the screen, as the row comes and goes. */
    broughtIn: MutableState<String> = remember { mutableStateOf(ALL_BOOKS_CHIP) },
    /** A short landscape window keeps shelves on one scrollable line. */
    singleLine: Boolean = !wide,
) {
    // Compact: the row exists only with a real choice; a shelf name line stands in.
    if (!wide && !viewState.showChipRow) return
    var managingId by remember { mutableStateOf<String?>(null) }
    val selectedId = viewState.selectedShelf?.id ?: viewState.selectedSmartShelf?.id
    var managingSmartId by remember { mutableStateOf<String?>(null) }
    val rowLabel = stringResource(StringRes.shelves_row_label)
    val manageLabel = stringResource(StringRes.shelves_manage)
    // Wide web: the Manage shelf menu opens by the chip that was held, so it is composed in the chip's Box.
    val webPointer = LocalWebPointerLayout.current
    val manage: @Composable (String) -> Unit = { id ->
        val shelf = viewState.shelves.find { it.id == id }
        if (shelf == null) {
            managingId = null
        } else {
            ManageShelfSheet(
                shelf = shelf,
                shelves = viewState.shelves,
                books = viewState.books,
                parrotActive = viewState.parrotActive,
                intentDispatcher = intentDispatcher,
                onDismiss = { managingId = null },
            )
        }
    }
    // Counted once per change of the books, not on every recomposition (the chip row recomposes as it scrolls).
    val smartCounts = remember(wide, viewState.books, viewState.bookTags, viewState.bookProgressInfo, viewState.finishMarks, viewState.smartShelves) {
        if (wide) emptyMap() else viewState.smartShelves.associate { it.id to viewState.smartShelfBooks(it).size }
    }
    val spoken: @Composable (String, Int) -> String = { name, count ->
        stringResource(StringRes.books_chip_description, name, pluralStringResource(Res.plurals.shelves_books, count, count))
    }
    // Compact: a new pick scrolls into the row, whoever picked it, and only a new pick: a request
    // from a row coming back would reach the grid and undo the grid's place.
    val picked = selectedId ?: viewState.openStateFilter?.name ?: ALL_BOOKS_CHIP
    val requester = remember { BringIntoViewRequester() }
    if (!wide) LaunchedEffect(picked) {
        if (picked == broughtIn.value) return@LaunchedEffect
        broughtIn.value = picked
        withFrameNanos { } // laid out first: a chip with no place yet has nowhere to scroll to
        requester.bringIntoView()
    }
    val pickedChip = if (wide) Modifier else Modifier.bringIntoViewRequester(requester)
    // A filter narrows only what shows, so the selected chip counts that and the others their whole shelf.
    val shownCount: (Boolean, Int) -> Int = { selected, count -> if (selected) viewState.filteredBooks.size else count }
    val chips: @Composable () -> Unit = {
        // With no shelves "All books" would look tappable yet change nothing (Rok, 2026-10-17).
        // Compact has state chips too, so All books is always a choice there.
        if (viewState.hasAnyShelf || !wide) {
            val label = stringResource(StringRes.shelves_all_books)
            val selected = selectedId == null && viewState.openStateFilter == null
            val count = shownCount(selected, viewState.books.size)
            EmberChip(
                label = if (wide) label else "$label $count",
                selected = selected,
                onClick = {
                    // Out of the Shelves view the stored shelf is kept for when it returns: All books clears the state only.
                    if (!wide && !viewState.shelfInScope) intentDispatcher(BooksListIntent.OnStateFilterSelected(null))
                    else intentDispatcher(BooksListIntent.OnShelfFilterSelected(null))
                },
                modifier = if (selected) pickedChip else Modifier,
                role = Role.RadioButton,
                contentDescription = if (wide) null else spoken(label, count),
            )
        }
        // Wide windows have no state chips of their own: only the filter in force, carried from another view or width, shows (round 3).
        val states = if (!wide) viewState.stateCounts else viewState.openStateFilter?.let { mapOf(it to viewState.filteredBooks.size) }.orEmpty()
        states.forEach { (state, total) ->
            val label = state.chipLabel()
            val selected = viewState.openStateFilter == state
            val count = shownCount(selected, total)
            // The active state is a chip with an x: tapping it clears the filter, in every view.
            EmberChip(
                label = if (wide) label else "$label $count",
                selected = selected,
                onClick = { intentDispatcher(BooksListIntent.OnStateFilterSelected(state.takeUnless { selected })) },
                modifier = if (selected) pickedChip else Modifier,
                role = if (selected) Role.Button else Role.RadioButton,
                contentDescription = if (selected) stringResource(StringRes.shelves_filter_clear, label) else spoken(label, count),
                trailingIcon = if (selected) Icons.Outlined.Close else null,
            )
        }
        if (wide || viewState.shelfInScope) viewState.shelves.forEach { shelf ->
            val chip: @Composable () -> Unit = {
                val selected = selectedId == shelf.id
                val count = shownCount(selected, viewState.books.count { it.uuid in shelf.bookUuids })
                EmberChip(
                    label = if (wide) shelf.name else "${shelf.name} $count",
                    selected = selected,
                    onClick = { intentDispatcher(BooksListIntent.OnShelfFilterSelected(shelf.id)) },
                    modifier = if (selected) pickedChip else Modifier,
                    role = Role.RadioButton,
                    onLongClick = { managingId = shelf.id },
                    onLongClickLabel = manageLabel,
                    contentDescription = if (wide) null else spoken(shelf.name, count),
                )
            }
            if (webPointer) {
                Box {
                    chip()
                    if (managingId == shelf.id) manage(shelf.id)
                }
            } else {
                chip()
            }
        }
        if (wide || viewState.shelfInScope) viewState.smartShelves.forEach { shelf ->
            val smartLabel = stringResource(StringRes.shelves_smart_label, shelf.name)
            val selected = selectedId == shelf.id
            val count = shownCount(selected, smartCounts[shelf.id] ?: 0)
            EmberChip(
                label = if (wide) shelf.name else "${shelf.name} $count",
                selected = selected,
                onClick = { intentDispatcher(BooksListIntent.OnShelfFilterSelected(shelf.id)) },
                modifier = if (selected) pickedChip else Modifier,
                role = Role.RadioButton,
                onLongClick = { managingSmartId = shelf.id },
                onLongClickLabel = manageLabel,
                leadingIcon = Icons.Outlined.FilterList,
                contentDescription = if (wide) smartLabel else spoken(smartLabel, count),
            )
        }
        // Compact: New shelf is on the controls line.
        if (wide) NewShelfChip(onClick = onNewShelf)
    }
    val group = modifier
        .fillMaxWidth()
        .semantics { contentDescription = rowLabel }
        .selectableGroup()
    if (!singleLine) {
        FlowRow(
            modifier = group.padding(start = 24.dp, end = 24.dp, top = 10.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) { chips() }
    } else {
        Row(
            modifier = group
                .horizontalScroll(scrollState)
                .padding(start = 24.dp, end = 24.dp, top = 6.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) { chips() }
    }
    // Compact shows a tag by the Filters badge, and clears it in the sheet.
    if (wide) viewState.filterState.tag?.let { tag ->
        TagFilterBar(
            tag = tag,
            bookCount = viewState.filteredBooks.size,
            onClear = { intentDispatcher(BooksListIntent.OnTagFilterSelected(null)) },
        )
    }

    if (!webPointer) managingId?.let { id -> manage(id) }
    managingSmartId?.let { id ->
        val shelf = viewState.smartShelves.find { it.id == id }
        if (shelf == null) {
            managingSmartId = null
        } else {
            ManageSmartShelfSheet(
                shelf = shelf,
                bookCount = viewState.smartShelfBooks(shelf).size,
                parrotActive = viewState.parrotActive,
                onEdit = { intentDispatcher(BooksListIntent.OnSmartEditorOpened(shelf.id)) },
                onDelete = { intentDispatcher(BooksListIntent.OnDeleteSmartShelf(shelf.id)) },
                onDismiss = { managingSmartId = null },
            )
        }
    }
}

/** Outline chip with a plus: opens the New shelf sheet. */
@Composable
private fun NewShelfChip(onClick: () -> Unit) {
    val colors = Ember.colors
    val label = stringResource(StringRes.shelves_new)
    Row(
        modifier = Modifier
            .heightIn(min = 40.dp)
            .emberFocusRing(CircleShape)
            .clip(CircleShape)
            .border(if (Ember.style.isEink) 2.dp else 1.5.dp, colors.chipBorder, CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.accentText)
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            style = Ember.type.meta.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
            color = colors.accentText,
            maxLines = 1,
        )
    }
}

/** "Tagged cozy · 3 books" with a Clear button. */
@Composable
internal fun TagFilterBar(
    tag: String,
    bookCount: Int,
    onClear: () -> Unit,
    modifier: Modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 4.dp),
    minHeight: Dp = 48.dp,
) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(16.dp)
    val text = stringResource(
        StringRes.shelves_tagged,
        tag,
        pluralStringResource(Res.plurals.shelves_books, bookCount, bookCount),
    )
    val start = text.indexOf(tag)
    val clearLabel = stringResource(StringRes.shelves_tag_clear_description)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .clipFill(colors.surface, shape)
            .then(if (Ember.style.isEink) Modifier.border(2.dp, colors.line, shape) else Modifier)
            .padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Sell, contentDescription = null, modifier = Modifier.size(18.dp), tint = colors.accentText)
        Spacer(Modifier.width(10.dp))
        Text(
            text = buildAnnotatedString {
                append(text)
                if (start >= 0) addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, start + tag.length)
            },
            style = Ember.type.meta.copy(fontSize = 14.sp),
            color = colors.ink,
            modifier = Modifier.weight(1f),
        )
        EmberButton(
            text = stringResource(StringRes.shelves_tag_clear),
            onClick = onClear,
            style = EmberButtonStyle.Text,
            modifier = Modifier.semantics { contentDescription = clearLabel },
        )
    }
}

/** The reading-state filter in force as a chip with an x that clears it: the one shape every Library view and layout shows it in. */
@Composable
internal fun StateFilterChip(state: BookReadingState, onClear: () -> Unit, modifier: Modifier = Modifier) {
    val label = state.chipLabel()
    EmberChip(
        label = label,
        selected = true,
        onClick = onClear,
        modifier = modifier,
        role = Role.Button,
        contentDescription = stringResource(StringRes.shelves_filter_clear, label),
        trailingIcon = Icons.Outlined.Close,
    )
}
