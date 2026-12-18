package com.retro99.books.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.retro99.base.ui.compose.AnchorRulePositionProvider
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.EmberSectionLabel
import com.retro99.books.ui.model.BookSortConfig
import com.retro99.books.ui.model.BookSortOption
import com.retro99.books.ui.model.SortDirection
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.books_sort_a_to_z
import resources.translations.books_sort_author
import resources.translations.books_sort_by
import resources.translations.books_sort_date_added
import resources.translations.books_sort_date_published
import resources.translations.books_sort_highest
import resources.translations.books_sort_lowest
import resources.translations.books_sort_newest
import resources.translations.books_sort_oldest
import resources.translations.books_sort_order
import resources.translations.books_sort_rating
import resources.translations.books_sort_title
import resources.translations.books_sort_z_to_a
import resources.translations.books_sort_shelf_order
import com.retro99.base.ui.compose.clipFill

private val MENU_WIDTH = 262.dp
private val MENU_SCREEN_MARGIN = 12.dp
private val MENU_ANCHOR_GAP = 6.dp

/**
 * Sort popover. Place it inside the box that holds the sort chip: it opens below the chip,
 * left-aligned to it, and is shifted left when it would run off the screen. It has no enter
 * or exit animation, and stays open until dismissed.
 */
@Composable
fun BookSortMenu(
    sortConfig: BookSortConfig,
    onSortChanged: (BookSortConfig) -> Unit,
    onDismiss: () -> Unit,
    /** "Shelf order" only while a shelf is picked. */
    showShelfOrder: Boolean = false,
) {
    val colors = Ember.colors
    val style = Ember.style
    val shape = RoundedCornerShape(18.dp)
    val option = sortConfig.option
    val density = LocalDensity.current
    val webPointer = LocalWebPointerLayout.current
    val provider: PopupPositionProvider = remember(density, webPointer) {
        // Wide web: the shared anchor rule (8 gap, 16 from the window's edge, above when no room below).
        if (webPointer) with(density) { AnchorRulePositionProvider(8.dp.roundToPx(), 16.dp.roundToPx()) } else with(density) {
            BelowAnchorPositionProvider(
                gapPx = MENU_ANCHOR_GAP.roundToPx(),
                marginPx = MENU_SCREEN_MARGIN.roundToPx(),
            )
        }
    }
    val shadow = if (style.isEink) Modifier else Modifier.shadow(12.dp, shape)
    val outlineWidth = if (style.isEink) 2.dp else 1.dp
    // Opened from the keyboard, focus goes to the chosen option, so Tab and arrows move inside.
    val selectedFocus = remember { FocusRequester() }
    val inputModeManager = LocalInputModeManager.current

    Popup(
        popupPositionProvider = provider,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        // Inside the popup, so the option is there to take the focus.
        LaunchedEffect(Unit) {
            if (inputModeManager.inputMode == InputMode.Keyboard) {
                withFrameNanos { } // the popup takes key events from its first frame on
                selectedFocus.requestFocus()
            }
        }
        Column(
            modifier = Modifier
                .width(MENU_WIDTH)
                .then(shadow)
                .clipFill(colors.surface, shape)
                .border(outlineWidth, colors.chipBorder, shape)
                .padding(vertical = 8.dp),
        ) {
            EmberSectionLabel(
                text = stringResource(StringRes.books_sort_by),
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 4.dp),
            )
            Column(Modifier.selectableGroup()) {
                BookSortOption.entries.filter { showShelfOrder || it != BookSortOption.SHELF_ORDER }.forEach { sortOption ->
                    SortOptionRow(
                        label = stringResource(sortOption.labelRes),
                        selected = sortOption == option,
                        focusRequester = selectedFocus.takeIf { sortOption == option },
                        onClick = {
                            if (sortOption != option) onSortChanged(sortConfig.copy(option = sortOption))
                        },
                    )
                }
            }

            // Shelf order is the reader's own order: it has no direction.
            if (option != BookSortOption.SHELF_ORDER) {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    thickness = style.border,
                    color = colors.line,
                )

                EmberSectionLabel(
                    text = stringResource(StringRes.books_sort_order),
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 8.dp),
                )
                OrderToggle(
                    sortConfig = sortConfig,
                    onSortChanged = onSortChanged,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 0.dp),
                )
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun SortOptionRow(
    label: String,
    selected: Boolean,
    focusRequester: FocusRequester?,
    onClick: () -> Unit,
) {
    val colors = Ember.colors
    val style = Ember.style
    val mark = if (style.isEink) colors.chipSelectedText else colors.accent
    val ring = if (selected) mark else colors.ink2

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .background(if (selected) colors.navActive else Color.Transparent)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .border(2.dp, ring, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .background(mark, CircleShape),
                )
            }
        }
        Spacer(modifier = Modifier.width(14.dp))
        Text(
            text = label,
            style = Ember.type.meta.copy(
                fontSize = 16.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            ),
            color = if (selected) colors.chipSelectedText else colors.ink,
            maxLines = 1,
        )
    }
}

@Composable
internal fun OrderToggle(
    sortConfig: BookSortConfig,
    onSortChanged: (BookSortConfig) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val style = Ember.style

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clipFill(colors.bg, CircleShape)
            .border(style.border, colors.chipBorder, CircleShape)
            .padding(3.dp)
            .selectableGroup(),
    ) {
        SortDirection.entries.forEach { direction ->
            val selected = direction == sortConfig.direction
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clipFill(if (selected) colors.navActive else Color.Transparent, CircleShape)
                    .selectable(
                        selected = selected,
                        role = Role.RadioButton,
                        onClick = {
                            if (!selected) onSortChanged(sortConfig.copy(direction = direction))
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(sortConfig.option.directionLabel(direction)),
                    style = Ember.type.meta.copy(
                        fontSize = 15.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                    ),
                    color = if (selected) colors.navActiveContent else colors.ink2,
                    maxLines = 1,
                )
            }
        }
    }
}

private class BelowAnchorPositionProvider(
    private val gapPx: Int,
    private val marginPx: Int,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val maxX = (windowSize.width - popupContentSize.width - marginPx).coerceAtLeast(marginPx)
        return IntOffset(
            x = anchorBounds.left.coerceIn(marginPx, maxX),
            y = anchorBounds.bottom + gapPx,
        )
    }
}

internal val BookSortOption.labelRes
    get() = when (this) {
        BookSortOption.TITLE -> StringRes.books_sort_title
        BookSortOption.AUTHOR -> StringRes.books_sort_author
        BookSortOption.RATING -> StringRes.books_sort_rating
        BookSortOption.DATE_PUBLISHED -> StringRes.books_sort_date_published
        BookSortOption.DATE_ADDED -> StringRes.books_sort_date_added
        BookSortOption.SHELF_ORDER -> StringRes.books_sort_shelf_order
    }

/** Direction wording depends on the field: A → Z, Lowest/Highest, Oldest/Newest. */
internal fun BookSortOption.directionLabel(direction: SortDirection) = when (this) {
    BookSortOption.TITLE, BookSortOption.AUTHOR, BookSortOption.SHELF_ORDER -> if (direction == SortDirection.ASCENDING) {
        StringRes.books_sort_a_to_z
    } else {
        StringRes.books_sort_z_to_a
    }

    BookSortOption.RATING -> if (direction == SortDirection.ASCENDING) {
        StringRes.books_sort_lowest
    } else {
        StringRes.books_sort_highest
    }

    BookSortOption.DATE_PUBLISHED, BookSortOption.DATE_ADDED -> if (direction == SortDirection.ASCENDING) {
        StringRes.books_sort_oldest
    } else {
        StringRes.books_sort_newest
    }
}
