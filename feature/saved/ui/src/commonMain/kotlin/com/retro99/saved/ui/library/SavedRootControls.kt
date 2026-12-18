package com.retro99.saved.ui.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.retro99.saved.domain.SavedItemsExport
import com.retro99.saved.domain.model.SavedFilter
import com.retro99.saved.ui.SavedFilterChips
import com.retro99.saved.ui.readwise.ReadwiseStrip

/** What sits above the Saved root's list: the type tabs and the tag bar. [row] is the page-width modifier. */
@Composable
fun SavedRootControls(
    exportBooks: List<SavedItemsExport.BookNotes>,
    filter: SavedFilter,
    onFilter: (SavedFilter) -> Unit,
    tagsButton: (@Composable () -> Unit)?,
    tagBar: @Composable () -> Unit,
    row: Modifier,
) {
    ReadwiseStrip(exportBooks, row.padding(start = 20.dp, end = 20.dp, top = 8.dp))
    SavedFilterChips(filter, onFilter, row.padding(horizontal = 20.dp, vertical = 8.dp), tagsButton)
    Box(row.padding(horizontal = 20.dp)) { tagBar() }
}
