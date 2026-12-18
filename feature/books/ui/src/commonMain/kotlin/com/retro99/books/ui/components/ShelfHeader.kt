package com.retro99.books.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberChip
import com.retro99.base.ui.compose.accentOnNavActive
import com.retro99.base.ui.compose.onAccentOnNavActive
import com.retro99.base.ui.compose.readableOnNavActive
import com.retro99.base.ui.compose.EmberTooltip
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.emberFocusRing
import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.books.ui.model.BookListViewMode
import com.retro99.books.ui.model.BookSortConfig
import com.retro99.books.ui.model.BookSortOption
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.Res
import resources.translations.books_sort_and_filter
import resources.translations.books_show_as
import resources.translations.books_sort_by_current
import resources.translations.books_view_shelves
import resources.translations.shelves_new
import resources.translations.shelves_books
import resources.translations.books_filters_on
import resources.translations.books_action_view
import resources.translations.books_filters_chip
import resources.translations.books_select
import resources.translations.books_filters_chip_description_active
import resources.translations.books_filters_chip_description_none
import resources.translations.books_shelf_count
import resources.translations.books_shelf_count_one
import resources.translations.books_shelf_title
import resources.translations.books_sort_chip_description
import resources.translations.books_sort_chip_description_single
import resources.translations.books_view_grid
import resources.translations.books_view_list
import com.retro99.base.ui.compose.clipFill

/**
 * "On your shelf" heading. Row one has the title, the book count and the list/cover toggle;
 * row two has the sort chip (with its popover) and the Filters chip.
 */
@Composable
fun ShelfHeader(
    bookCount: Int,
    activeFilterCount: Int,
    onFiltersClicked: () -> Unit,
    sortConfig: BookSortConfig,
    onSortChanged: (BookSortConfig) -> Unit,
    viewMode: BookListViewMode,
    onViewModeChanged: (BookListViewMode) -> Unit,
    modifier: Modifier = Modifier,
    /** A platform's own switch in place of grid/list (the web adds Table); null keeps today's. */
    viewSwitch: (@Composable (onViewModeChanged: (BookListViewMode) -> Unit) -> Unit)? = null,
    /** The picked shelf's name in place of "On your shelf"; it also offers the Shelf order sort. */
    shelfName: String? = null,
    showShelfName: Boolean = true,
    /** Shelf order makes sense only on a hand-made shelf; a smart shelf has no order of its own. */
    shelfOrder: Boolean = shelfName != null,
    /** Wide web: whether the filter column is shown; non-null draws Filters as its toggle. */
    filtersShown: Boolean? = null,
    /** Wide web: the Filters popover, composed by the Filters chip so it anchors there. */
    filtersPopup: (@Composable () -> Unit)? = null,
    /** Wide web with the filter column: one 48 row, title and count, then Filters, Sort and the view switch. */
    oneRow: Boolean = false,
    /** Enters selection mode; null hides Select (no books, or already selecting). */
    onSelect: (() -> Unit)? = null,
    /** Let the sort label yield to the fixed controls on short phone layouts. */
    constrainSort: Boolean = false,
) {
    val colors = Ember.colors
    val type = Ember.type
    // Wide web: a change of count is read out politely, as filters in the column apply at once.
    val countLive = LocalWebPointerLayout.current
    val titleAndCount: @Composable (Modifier) -> Unit = { rowModifier ->
        Row(
            modifier = rowModifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (showShelfName) Text(
                text = shelfName ?: stringResource(StringRes.books_shelf_title),
                style = type.section,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .semantics { heading() },
            )
            Text(
                text = if (!showShelfName) {
                    pluralStringResource(Res.plurals.shelves_books, bookCount, bookCount)
                } else if (bookCount == 1) {
                    stringResource(StringRes.books_shelf_count_one)
                } else {
                    stringResource(StringRes.books_shelf_count, bookCount)
                },
                style = type.meta,
                color = colors.ink2,
                maxLines = 1,
                modifier = if (countLive) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
            )
        }
    }
    val switch: @Composable () -> Unit = {
        if (viewSwitch != null) {
            viewSwitch(onViewModeChanged)
        } else {
            ViewModeSegments(
                viewMode = viewMode,
                onViewModeChanged = onViewModeChanged,
            )
        }
    }
    if (oneRow) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 4.dp)
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            titleAndCount(Modifier.weight(1f))
            onSelect?.let { SelectChip(it) }
            FiltersChip(activeFilterCount, onFiltersClicked, shown = filtersShown, popup = filtersPopup)
            SortChip(
                sortConfig,
                onSortChanged,
                showShelfOrder = shelfOrder,
                modifier = if (constrainSort) Modifier.weight(1f, fill = false) else Modifier,
            )
            switch()
        }
        return
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Title and count take the rest of the row, so the toggle sits at its right end.
            titleAndCount(Modifier.weight(1f))
            switch()
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SortChip(
                sortConfig = sortConfig,
                onSortChanged = onSortChanged,
                showShelfOrder = shelfOrder,
                modifier = Modifier.weight(1f, fill = false),
            )
            FiltersChip(
                activeFilterCount = activeFilterCount,
                onClick = onFiltersClicked,
                shown = filtersShown,
                popup = filtersPopup,
            )
            onSelect?.let { SelectChip(it) }
        }
    }
}

/** "Select": selection mode without a long-press or right-click (web-ux-check 02-library #3). */
@Composable
private fun SelectChip(onClick: () -> Unit) {
    val colors = Ember.colors
    Box(modifier = Modifier.minimumInteractiveComponentSize()) {
        Row(
            modifier = Modifier
                .height(38.dp)
                .clipFill(colors.chip, CircleShape)
                .border(Ember.style.border, colors.chipBorder, CircleShape)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Outlined.CheckBox,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = colors.ink,
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(StringRes.books_select),
                style = Ember.type.meta.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                color = colors.ink,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SortChip(
    sortConfig: BookSortConfig,
    onSortChanged: (BookSortConfig) -> Unit,
    showShelfOrder: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val style = Ember.style
    var expanded by remember { mutableStateOf(false) }
    val fieldLabel = stringResource(sortConfig.option.labelRes)
    val directionLabel = stringResource(sortConfig.option.directionLabel(sortConfig.direction))
    val shelfOrder = sortConfig.option == BookSortOption.SHELF_ORDER
    val description = if (shelfOrder) {
        stringResource(StringRes.books_sort_chip_description_single, fieldLabel)
    } else {
        stringResource(StringRes.books_sort_chip_description, fieldLabel, directionLabel)
    }

    Box(modifier = modifier.minimumInteractiveComponentSize()) {
        Row(
            modifier = Modifier
                .height(38.dp)
                .clipFill(colors.chip, CircleShape)
                .border(style.border, colors.chipBorder, CircleShape)
                .clickable(role = Role.DropdownList) { expanded = true }
                .semantics { contentDescription = description }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Outlined.SwapVert,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = colors.ink,
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = if (shelfOrder) fieldLabel else "$fieldLabel · $directionLabel",
                style = Ember.type.meta.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = Icons.Outlined.KeyboardArrowDown,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = colors.ink,
            )
        }

        if (expanded) {
            BookSortMenu(
                sortConfig = sortConfig,
                onSortChanged = onSortChanged,
                onDismiss = { expanded = false },
                showShelfOrder = showShelfOrder,
            )
        }
    }
}

@Composable
private fun FiltersChip(
    activeFilterCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shown: Boolean? = null,
    popup: (@Composable () -> Unit)? = null,
) {
    val colors = Ember.colors
    val style = Ember.style
    // The column's toggle while it shows: soft fill and an accent outline.
    val on = shown == true
    val description = if (activeFilterCount > 0) {
        stringResource(StringRes.books_filters_chip_description_active, activeFilterCount)
    } else {
        stringResource(StringRes.books_filters_chip_description_none)
    }

    Box(modifier = modifier.minimumInteractiveComponentSize()) {
        Row(
            modifier = Modifier
                .height(38.dp)
                .clipFill(if (on) colors.navActive else colors.chip, CircleShape)
                .border(if (on) 1.5.dp else style.border, if (on) colors.accent else colors.chipBorder, CircleShape)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = description }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Outlined.FilterList,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = if (on) readableOnNavActive(colors, colors.ink) else colors.ink,
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(StringRes.books_filters_chip),
                style = Ember.type.meta.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                color = if (on) readableOnNavActive(colors, colors.ink) else colors.ink,
                maxLines = 1,
            )
            if (activeFilterCount > 0) {
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .heightIn(min = 20.dp)
                        .widthIn(min = 20.dp)
                        .background(if (on) accentOnNavActive(colors) else colors.accent, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = activeFilterCount.toString(),
                        style = Ember.type.label.copy(fontSize = 12.sp),
                        color = if (on) onAccentOnNavActive(colors) else colors.onAccent,
                    )
                }
            }
        }
        popup?.invoke()
    }
}

@Composable
private fun ViewModeSegments(
    viewMode: BookListViewMode,
    onViewModeChanged: (BookListViewMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val style = Ember.style
    val viewModeGroupDescription = stringResource(StringRes.books_action_view)

    Row(
        modifier = modifier
            .clipFill(colors.chip, CircleShape)
            .border(style.border, colors.chipBorder, CircleShape)
            .padding(2.dp)
            .selectableGroup()
            .semantics { contentDescription = viewModeGroupDescription },
    ) {
        SegmentButton(
            icon = Icons.AutoMirrored.Outlined.ViewList,
            label = stringResource(StringRes.books_view_list),
            selected = viewMode == BookListViewMode.LIST,
            onClick = { onViewModeChanged(BookListViewMode.LIST) },
        )
        SegmentButton(
            icon = Icons.Outlined.GridView,
            label = stringResource(StringRes.books_view_grid),
            selected = viewMode == BookListViewMode.GRID,
            onClick = { onViewModeChanged(BookListViewMode.GRID) },
        )
    }
}

/**
 * Compact display controls and one Sort & filter entry. New shelf lives in that sheet.
 * [viewSwitch] is the web's own; null draws List and Grid. Null [onSelect] hides selection.
 */
@Composable
internal fun PhoneLibraryControls(
    activeFilterCount: Int,
    onFilters: () -> Unit,
    onSelect: (() -> Unit)?,
    viewMode: BookListViewMode,
    onViewModeChanged: (BookListViewMode) -> Unit,
    filtersFocus: FocusRequester,
    viewSwitch: (@Composable (onViewModeChanged: (BookListViewMode) -> Unit) -> Unit)? = null,
    /** The list pane of a split keeps the controls as dfix-sideways left them: icon buttons with a count badge. */
    legacy: Boolean = false,
) {
    val colors = Ember.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(start = 24.dp, end = 24.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (legacy) Arrangement.SpaceBetween else Arrangement.Start,
    ) {
        if (legacy) {
            if (viewSwitch != null) viewSwitch(onViewModeChanged) else PhoneViewSwitch(viewMode, onViewModeChanged)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                ControlButton(
                    icon = Icons.Outlined.Tune,
                    label = stringResource(StringRes.books_sort_and_filter),
                    onClick = onFilters,
                    focus = filtersFocus,
                    state = pluralStringResource(Res.plurals.books_filters_on, activeFilterCount, activeFilterCount).takeIf { activeFilterCount > 0 },
                ) {
                    if (activeFilterCount > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 4.dp, y = (-4).dp)
                                .heightIn(min = 20.dp)
                                .widthIn(min = 20.dp)
                                .background(colors.accent, CircleShape)
                                .noSessionReplay().clearAndSetSemantics {},
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = activeFilterCount.toString(),
                                style = Ember.type.label.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
                                color = colors.onAccent,
                            )
                        }
                    }
                }
                onSelect?.let { ControlButton(Icons.Outlined.CheckBox, stringResource(StringRes.books_select), it) }
            }
        } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val filtersLabel = stringResource(StringRes.books_sort_and_filter)
            EmberChip(
                label = if (activeFilterCount > 0) "$filtersLabel · $activeFilterCount" else filtersLabel,
                selected = false,
                onClick = onFilters,
                leadingIcon = Icons.Outlined.Tune,
                modifier = Modifier.heightIn(min = 48.dp).focusRequester(filtersFocus),
                contentDescription = filtersLabel + (pluralStringResource(Res.plurals.books_filters_on, activeFilterCount, activeFilterCount).takeIf { activeFilterCount > 0 }?.let { ", $it" } ?: ""),
            )
            if (viewSwitch != null) viewSwitch(onViewModeChanged) else PhoneViewSwitch(viewMode, onViewModeChanged)
            onSelect?.let { ControlButton(Icons.Outlined.CheckBox, stringResource(StringRes.books_select), it) }

        }
    }
}

@Composable
private fun PhoneViewSwitch(
    viewMode: BookListViewMode,
    onViewModeChanged: (BookListViewMode) -> Unit,
) {
    val colors = Ember.colors
    val group = stringResource(StringRes.books_show_as)
    val segment: @Composable (BookListViewMode, ImageVector, StringResource) -> Unit = { mode, icon, label ->
        SegmentButton(
            icon = icon,
            label = stringResource(label),
            selected = viewMode == mode,
            onClick = { onViewModeChanged(mode) },
            height = 42.dp,
            iconSize = 18.dp,
            shape = RectangleShape,
        )
    }
    Row(
        modifier = Modifier
            .height(42.dp)
            .border(if (Ember.style.isEink) 2.dp else 1.5.dp, colors.line, CircleShape)
            .clip(CircleShape)
            .selectableGroup()
            .semantics { contentDescription = group },
    ) {
        segment(BookListViewMode.LIST, Icons.AutoMirrored.Outlined.ViewList, StringRes.books_view_list)
        segment(BookListViewMode.GRID, Icons.Outlined.GridView, StringRes.books_view_grid)
    }
}

/**
 * A 42 circle on the line. Touch still gets 48, as Compose widens a smaller clickable's hit area by
 * itself; minimumInteractiveComponentSize would make it take 48 of the line, which a 360 phone has not got.
 */
@Composable
private fun ControlButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    focus: FocusRequester? = null,
    state: String? = null,
    mark: @Composable BoxScope.() -> Unit = {},
) {
    val colors = Ember.colors
    Box {
        Box(
            modifier = (if (focus != null) Modifier.focusRequester(focus) else Modifier)
                .size(42.dp)
                .emberFocusRing(CircleShape)
                .clipFill(colors.surface, CircleShape)
                .border(if (Ember.style.isEink) 2.dp else 1.5.dp, colors.line, CircleShape)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics {
                    contentDescription = label
                    state?.let { stateDescription = it }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = colors.ink)
        }
        mark()
    }
}

@Composable
private fun SegmentButton(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    height: Dp = 30.dp,
    iconSize: Dp = 16.dp,
    shape: Shape = CircleShape,
) {
    val colors = Ember.colors

    EmberTooltip(label) {
        Box(
            modifier = Modifier
                .size(width = 38.dp, height = height)
                .clipFill(if (selected) colors.accent else Color.Transparent, shape)
                .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                modifier = Modifier.size(iconSize),
                tint = if (selected) colors.onAccent else colors.ink2,
            )
        }
    }
}
