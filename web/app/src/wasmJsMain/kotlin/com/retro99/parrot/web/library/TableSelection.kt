package com.retro99.parrot.web.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.key
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.unit.Constraints
import com.retro99.base.ui.compose.EmberAnchoredMenu
import com.retro99.base.ui.compose.EmberMenuDivider
import com.retro99.base.ui.compose.EmberMenuItem
import org.jetbrains.compose.resources.StringResource
import resources.translations.reader_overflow_more
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberTooltip
import com.retro99.books.ui.list.BooksListIntent
import com.retro99.books.ui.list.BulkSheet
import com.retro99.books.ui.list.BulkDeleteDialog
import com.retro99.books.ui.list.BulkSheets
import com.retro99.books.ui.list.BulkShelfRemoval
import com.retro99.books.ui.list.BulkShelfRemovalDialog
import com.retro99.books.ui.list.removable
import com.retro99.books.ui.list.shelfRemoval
import resources.translations.books_bulk_delete
import resources.translations.books_deselect_all
import resources.translations.books_select_all
import resources.translations.books_bulk_add_to_shelf
import resources.translations.books_bulk_mark_finished
import resources.translations.books_bulk_set_series
import resources.translations.books_bulk_mark_unread
import resources.translations.books_bulk_remove_from_shelf
import resources.translations.books_bulk_tag
import com.retro99.books.ui.list.BooksListViewState
import com.retro99.books.ui.model.BookUiModel
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.books_select_clear
import resources.translations.web_library_selected_count
import resources.translations.web_library_upload_selected
import com.retro99.base.ui.compose.clipFill

/**
 * The table's "N selected" bar (13-library-table.png): the book page's own actions for many books.
 * Upload opens the library's Parrot Cloud sheet with these books ticked; Remove asks first, then
 * does for each book what its page's remove would (delete it from this browser, or take it out of
 * Parrot Cloud), with the shared bar's confirm and notice ([BulkDeleteDialog], [BooksListIntent.OnBulkDelete]).
 * Add to shelf, Tag, Remove from shelf (inside a shelf) and Mark as finished / unread are the
 * library's bulk actions (BOOKFUSION_FEATURES_3 §1), with the phone's sheets and undo bar.
 * One line always: what does not fit goes into a More menu, Mark as unread first, then Delete, then
 * the rest from the end of the line.
 * The cover wall, which has no header box, passes [onSelectAll]: Select all, or Deselect all once [allPicked].
 */
@Composable
internal fun SelectionBar(
    selected: List<BookUiModel>,
    viewState: BooksListViewState,
    intentDispatcher: IntentDispatcher<BooksListIntent>,
    onClear: () -> Unit,
    modifier: Modifier,
    onSelectAll: (() -> Unit)? = null,
    allPicked: Boolean = false,
) {
    val colors = Ember.colors
    val uploadIds = remember(selected, viewState.cloudBackupBooks) {
        val ids = selected.mapTo(HashSet()) { it.uuid }
        viewState.cloudBackupBooks.map { it.id }.filter { it in ids }
    }
    val removable = remember(selected) { selected.removable() }
    var confirming by remember { mutableStateOf(false) }
    var confirmingShelfRemoval by remember { mutableStateOf<BulkShelfRemoval?>(null) }
    var sheet by remember { mutableStateOf<BulkSheet?>(null) }
    val uuids = remember(selected) { selected.mapTo(LinkedHashSet()) { it.uuid } }
    val currentOnClear by rememberUpdatedState(onClear)
    var menuOpen by remember { mutableStateOf(false) }
    val dialogOpen by rememberUpdatedState(confirming || confirmingShelfRemoval != null || sheet != null || menuOpen)
    DisposableEffect(Unit) {
        // Escape in the dialog closes only the dialog.
        val listener = onEscapeKey { if (!dialogOpen) currentOnClear() }
        onDispose { removeKeyListener(listener) }
    }

    val shelfRemoval = viewState.shelfRemoval(uuids)
    val actions = listOfNotNull(
        BarAction(StringRes.books_bulk_add_to_shelf, uuids.isNotEmpty()) { sheet = BulkSheet.Shelf },
        BarAction(StringRes.books_bulk_tag, uuids.isNotEmpty()) { sheet = BulkSheet.Tag },
        BarAction(StringRes.books_bulk_set_series, uuids.isNotEmpty()) { sheet = BulkSheet.Series },
        BarAction(StringRes.books_bulk_remove_from_shelf, true) {
            confirmingShelfRemoval = shelfRemoval
        }.takeIf { shelfRemoval != null },
        BarAction(StringRes.books_bulk_mark_finished, uuids.isNotEmpty()) {
            intentDispatcher(BooksListIntent.OnBulkMarkFinished(uuids, finished = true))
        },
        BarAction(StringRes.books_bulk_mark_unread, uuids.isNotEmpty()) {
            intentDispatcher(BooksListIntent.OnBulkMarkFinished(uuids, finished = false))
        },
        BarAction(StringRes.web_library_upload_selected, uploadIds.isNotEmpty()) {
            intentDispatcher(BooksListIntent.OnCloudBackupClicked)
            intentDispatcher(BooksListIntent.OnCloudBackupSelectNone)
            uploadIds.forEach { intentDispatcher(BooksListIntent.OnCloudBackupBookToggled(it, selected = true)) }
        }.takeIf { viewState.supportsCloudBackup },
        BarAction(
            StringRes.books_bulk_delete,
            removable.isNotEmpty() && !viewState.bulkDeleting,
            destructive = true,
            loading = viewState.bulkDeleting,
        ) { confirming = true },
    )
    // The actions that did not fit on the line, set by the layout below; they sit in the More menu.
    var hidden by remember { mutableStateOf(emptySet<StringResource>()) }
    val lead = if (onSelectAll != null) 2 else 1
    Layout(
        // 64 tall in all, the toolbar row's height, so the rows below do not move.
        modifier = modifier.padding(vertical = 10.dp).clipFill(colors.surface, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 2.dp),
        content = {
            Text(
                stringResource(StringRes.web_library_selected_count, selected.size),
                style = Ember.type.label,
                fontWeight = FontWeight.Bold,
                color = colors.accentText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (onSelectAll != null) {
                EmberButton(
                    text = stringResource(if (allPicked) StringRes.books_deselect_all else StringRes.books_select_all),
                    onClick = onSelectAll,
                    style = EmberButtonStyle.Text,
                    compact = true,
                )
            }
            actions.forEach { action ->
                key(action.label) {
                    EmberButton(
                        text = stringResource(action.label),
                        onClick = action.onClick,
                        // Out of sight in the More menu: not read or reached here.
                        modifier = if (action.label in hidden) Modifier.clearAndSetSemantics {} else Modifier,
                        style = EmberButtonStyle.Soft,
                        compact = true,
                        destructive = action.destructive,
                        enabled = action.enabled && action.label !in hidden,
                        loading = action.loading,
                    )
                }
            }
            Box {
                val more = stringResource(StringRes.reader_overflow_more)
                EmberButton(
                    text = more,
                    onClick = { menuOpen = true },
                    modifier = if (hidden.isEmpty()) Modifier.clearAndSetSemantics {} else Modifier,
                    style = EmberButtonStyle.Soft,
                    compact = true,
                    enabled = actions.any { it.label in hidden && it.enabled },
                )
                if (menuOpen) EmberAnchoredMenu(onDismiss = { menuOpen = false }, label = more) {
                    actions.filter { it.label in hidden }.forEach { action ->
                        if (action.destructive) EmberMenuDivider()
                        EmberMenuItem(
                            text = stringResource(action.label),
                            onClick = { if (action.enabled) { menuOpen = false; action.onClick() } },
                            modifier = if (action.enabled) Modifier else Modifier.alpha(0.5f).semantics { disabled() },
                            destructive = action.destructive,
                        )
                    }
                }
            }
            val clearLabel = stringResource(StringRes.books_select_clear)
            EmberTooltip(clearLabel) {
                IconButton(onClick = onClear, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Outlined.Close, contentDescription = clearLabel, tint = colors.ink)
                }
            }
        },
    ) { measurables, constraints ->
        val gap = 8.dp.roundToPx()
        val controls = measurables.drop(1).mapIndexed { index, measurable ->
            // Give Select all a bounded share so a translated label still leaves room for More.
            val maxWidth = if (lead == 2 && index == 0) constraints.maxWidth / 3 else constraints.maxWidth
            measurable.measure(Constraints(maxWidth = maxWidth, maxHeight = constraints.maxHeight))
        }
        val reserved = controls.take(lead - 1).sumOf { it.width + gap } +
            controls[lead + actions.size - 1].width + controls.last().width + 2 * gap
        val count = measurables.first().measure(Constraints(
            maxWidth = (constraints.maxWidth - reserved).coerceAtLeast(0),
            maxHeight = constraints.maxHeight,
        ))
        val placeables = listOf(count) + controls
        val actionRange = lead until lead + actions.size
        val more = placeables[lead + actions.size]
        val fixed = (0 until lead).sumOf { placeables[it].width + gap } + placeables.last().width
        val shown = actionRange.toMutableSet()
        fun needed() = fixed + shown.sumOf { placeables[it].width + gap } + if (shown.size < actions.size) more.width + gap else 0
        // The least-used go first: Mark as unread, Delete, then the rest from the end of the line.
        val order = actionRange.sortedBy { i ->
            when (actions[i - lead].label) {
                StringRes.books_bulk_mark_unread -> -1000
                StringRes.books_bulk_delete -> -999
                else -> -i
            }
        }
        for (i in order) if (needed() > constraints.maxWidth) shown -= i
        val nowHidden = actionRange.filter { it !in shown }.mapTo(HashSet()) { actions[it - lead].label }
        if (nowHidden != hidden) hidden = nowHidden
        val height = placeables.maxOf { it.height }.coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(constraints.maxWidth, height) {
            var x = 0
            fun place(p: Placeable) { p.place(x, (height - p.height) / 2); x += p.width + gap }
            (0 until lead).forEach { place(placeables[it]) }
            actionRange.filter { it in shown }.forEach { place(placeables[it]) }
            if (shown.size < actions.size) place(more)
            placeables.last().let { it.place(constraints.maxWidth - it.width, (height - it.height) / 2) }
        }
    }

    BulkSheets(sheet, uuids, viewState, intentDispatcher, onClose = { sheet = null })
    confirmingShelfRemoval?.let { request ->
        BulkShelfRemovalDialog(request, intentDispatcher, onDismiss = { confirmingShelfRemoval = null })
    }

    if (confirming) {
        BulkDeleteDialog(
            removable,
            kept = selected.size - removable.size,
            onDismiss = { confirming = false },
            onConfirm = { confirming = false; intentDispatcher(BooksListIntent.OnBulkDelete(removable)) },
        )
    }
}

private class BarAction(
    val label: StringResource,
    val enabled: Boolean,
    val destructive: Boolean = false,
    val loading: Boolean = false,
    val onClick: () -> Unit,
)

// The canvas does not always hold the browser's focus, so Escape is heard on the document.
private fun onEscapeKey(handler: () -> Unit): JsAny =
    js("{ const f = (e) => { if (e.key === 'Escape') handler(); }; document.addEventListener('keydown', f); return f; }")

private fun removeKeyListener(listener: JsAny): Unit = js("document.removeEventListener('keydown', listener)")
