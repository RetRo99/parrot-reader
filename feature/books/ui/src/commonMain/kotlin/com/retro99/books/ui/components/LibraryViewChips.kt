package com.retro99.books.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberChip
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.books_library_view_group
import resources.translations.books_view_shelves
import resources.translations.books_view_authors
import resources.translations.books_view_all
import resources.translations.home_tab_books
import resources.translations.home_tab_series

/**
 * The Library's two views, Books and Series (redesign rule 1: Series is a view of the Library, not a
 * tab). One choice at a time, shown on the Library's first screen and on the Series list.
 */
@Composable
fun LibraryViewChips(
    seriesSelected: Boolean,
    onBooks: () -> Unit,
    onSeries: () -> Unit,
    modifier: Modifier = Modifier,
    /** 24 on the Library's shelf, 20 on the Series list (the width of its search field). */
    horizontalPadding: Dp = 24.dp,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(start = horizontalPadding, end = horizontalPadding, bottom = 8.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        EmberChip(
            label = stringResource(StringRes.home_tab_books),
            selected = !seriesSelected,
            onClick = onBooks,
            modifier = Modifier.heightIn(min = 48.dp),
            role = Role.RadioButton,
        )
        EmberChip(
            label = stringResource(StringRes.home_tab_series),
            selected = seriesSelected,
            onClick = onSeries,
            modifier = Modifier.heightIn(min = 48.dp),
            role = Role.RadioButton,
        )
    }
}

/** A5 navigation; the A3 switch above remains the incumbent wide/standalone Series control. */
@Composable
fun LibraryViews(
    selected: com.retro99.books.ui.list.LibraryView,
    onSelected: (com.retro99.books.ui.list.LibraryView) -> Unit,
    modifier: Modifier = Modifier,
) {
    val group = stringResource(StringRes.books_library_view_group)
    val selectedChip = remember { BringIntoViewRequester() }
    LaunchedEffect(selected) {
        withFrameNanos { }
        selectedChip.bringIntoView()
    }
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 24.dp).selectableGroup()
            .semantics { contentDescription = group },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        com.retro99.books.ui.list.LibraryView.entries.forEach { view ->
            val label = when (view) {
                com.retro99.books.ui.list.LibraryView.Shelves -> StringRes.books_view_shelves
                com.retro99.books.ui.list.LibraryView.Series -> StringRes.home_tab_series
                com.retro99.books.ui.list.LibraryView.Authors -> StringRes.books_view_authors
                com.retro99.books.ui.list.LibraryView.All -> StringRes.books_view_all
            }
            EmberChip(
                label = stringResource(label), selected = view == selected,
                onClick = { onSelected(view) }, role = Role.RadioButton,
                modifier = Modifier.heightIn(min = 48.dp).then(
                    if (view == selected) Modifier.bringIntoViewRequester(selectedChip) else Modifier,
                ),
            )
        }
    }
}
