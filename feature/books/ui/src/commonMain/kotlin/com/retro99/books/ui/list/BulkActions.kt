package com.retro99.books.ui.list

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.LocalInListPane
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.EmberButtonStyle
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import com.retro99.base.ui.compose.EmberFormSheet
import com.retro99.base.ui.compose.EmberTextField
import com.retro99.books.ui.edit.SeriesSuggestionChips
import resources.translations.books_bulk_set_series
import resources.translations.queue_add
import resources.translations.queue_notice_bulk
import resources.translations.queue_notice_bulk_skipped
import resources.translations.queue_notice_none
import resources.translations.queue_play_next
import resources.translations.books_bulk_set_series_body
import resources.translations.books_bulk_set_series_title
import resources.translations.books_bulk_series_set
import resources.translations.books_bulk_series_failed
import resources.translations.books_bulk_series_not_allowed
import resources.translations.books_bulk_series_device_edits
import resources.translations.books_bulk_set_series_save
import resources.translations.edit_details_series_label
import resources.translations.general_cancel
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.BookmarkRemove
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.EmberSelectionAction
import com.retro99.base.ui.compose.EmberSelectionActions
import com.retro99.base.ui.compose.EmberUndoBar
import com.retro99.books.ui.model.BookUiModel
import com.retro99.translations.StringRes
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.Res
import resources.translations.books_bulk_add_to_shelf
import resources.translations.books_bulk_added_many
import resources.translations.books_bulk_added_one
import resources.translations.books_bulk_delete
import resources.translations.books_bulk_remove_menu
import resources.translations.books_bulk_delete_failed
import resources.translations.books_bulk_deleted
import resources.translations.books_bulk_deleted_some_failed
import resources.translations.books_bulk_mark_finished
import resources.translations.books_bulk_mark_unread
import resources.translations.books_bulk_marked_finished
import resources.translations.books_bulk_marked_unread
import resources.translations.books_bulk_more
import resources.translations.books_bulk_remove_from_named_shelf
import resources.translations.books_bulk_remove_from_shelf_title
import resources.translations.books_bulk_removed
import resources.translations.books_bulk_tag
import resources.translations.books_bulk_tags_saved
import resources.translations.saved_bar_undo
import resources.translations.web_library_upload_selected

/** Which bulk sheet is open. */
enum class BulkSheet { Shelf, Tag, Series }

/** The shelf, tag, and series forms for [books]; phone and the web table share them. */
@Composable
fun BulkSheets(
    open: BulkSheet?,
    books: Set<String>,
    viewState: BooksListViewState,
    intentDispatcher: IntentDispatcher<BooksListIntent>,
    onClose: () -> Unit,
) {
    when (open) {
        BulkSheet.Shelf -> BulkShelfSheet(
            books = books,
            shelves = viewState.shelves,
            parrotActive = viewState.parrotActive,
            onCreateShelf = { intentDispatcher(BooksListIntent.OnCreateShelf(it)) },
            onApply = { ids -> intentDispatcher(BooksListIntent.OnBulkAddToShelves(books, ids)) },
            onDismiss = onClose,
        )
        BulkSheet.Tag -> BulkTagSheet(
            books = books,
            bookTags = viewState.bookTags,
            onApply = { add, remove -> intentDispatcher(BooksListIntent.OnBulkSetTags(books, add, remove)) },
            onDismiss = onClose,
        )
        BulkSheet.Series -> BulkSeriesSheet(
            books = books.size,
            knownSeries = viewState.books.flatMap { book -> book.series.map { it.name } },
            onApply = { name -> intentDispatcher(BooksListIntent.OnBulkSetSeries(books, name)) },
            onDismiss = onClose,
        )
        null -> Unit
    }
}

/** "Set series for N books": the Series field with the library's names, as in Edit details. */
@Composable
internal fun BulkSeriesSheet(books: Int, knownSeries: List<String>, onApply: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    val apply = { if (name.isNotBlank()) { onApply(name); onDismiss() } }
    EmberFormSheet(
        title = pluralStringResource(Res.plurals.books_bulk_set_series_title, books, books),
        onDismiss = onDismiss,
        actionLabel = stringResource(StringRes.books_bulk_set_series_save),
        onAction = apply,
        cancelLabel = stringResource(StringRes.general_cancel),
        actionEnabled = name.isNotBlank(),
        body = stringResource(StringRes.books_bulk_set_series_body),
    ) {
        EmberTextField(name, { name = it }, stringResource(StringRes.edit_details_series_label),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { apply() }))
        SeriesSuggestionChips(knownSeries, name, { name = it })
    }
}

/** The undo bar after a bulk action: 5 s, then it goes. Centred, at most 560 wide. */
@Composable
fun BulkUndoBar(notice: BulkNotice?, intentDispatcher: IntentDispatcher<BooksListIntent>, modifier: Modifier = Modifier) {
    notice ?: return
    LaunchedEffect(notice) {
        delay(5_000)
        intentDispatcher(BooksListIntent.OnBulkNoticeDismissed)
    }
    val nothingToUndo = notice is BulkNotice.Deleted || notice is BulkNotice.SeriesSet || (notice is BulkNotice.Queued && notice.books == 0)
    val message = when (notice) {
        is BulkNotice.AddedToShelves -> if (notice.shelfNames.size == 1) {
            pluralStringResource(Res.plurals.books_bulk_added_one, notice.books, notice.books, notice.shelfNames.single())
        } else {
            pluralStringResource(Res.plurals.books_bulk_added_many, notice.books, notice.books, notice.shelfNames.size)
        }
        is BulkNotice.Queued -> when {
            notice.notOnDevice > 0 -> stringResource(StringRes.queue_notice_bulk_skipped, notice.books, notice.notOnDevice)
            notice.books == 0 -> stringResource(StringRes.queue_notice_none)
            else -> pluralStringResource(Res.plurals.queue_notice_bulk, notice.books, notice.books)
        }
        is BulkNotice.TagsSaved -> pluralStringResource(Res.plurals.books_bulk_tags_saved, notice.books, notice.books)
        is BulkNotice.RemovedFromShelf ->
            pluralStringResource(Res.plurals.books_bulk_removed, notice.books, notice.books, notice.shelfName)
        is BulkNotice.Marked -> pluralStringResource(
            if (notice.finished) Res.plurals.books_bulk_marked_finished else Res.plurals.books_bulk_marked_unread,
            notice.books,
            notice.books,
        )
        is BulkNotice.SeriesSet -> listOfNotNull(
            notice.books.takeIf { it > 0 }?.let { pluralStringResource(Res.plurals.books_bulk_series_set, it, it, notice.seriesName) },
            notice.failed.takeIf { it > 0 }?.let { pluralStringResource(Res.plurals.books_bulk_series_failed, it, it) },
            notice.notAllowed.takeIf { it > 0 }?.let { pluralStringResource(Res.plurals.books_bulk_series_not_allowed, it, it) },
            notice.deviceEdits.takeIf { it > 0 }?.let { pluralStringResource(Res.plurals.books_bulk_series_device_edits, it, it) },
        ).joinToString(" ")
        is BulkNotice.Deleted -> if (notice.failedTitles.isEmpty()) {
            pluralStringResource(Res.plurals.books_bulk_deleted, notice.books, notice.books)
        } else if (notice.books > 0) {
            pluralStringResource(
                Res.plurals.books_bulk_deleted_some_failed,
                notice.books,
                notice.books,
                notice.failedTitles.size,
                quotedTitles(notice.failedTitles),
            )
        } else {
            pluralStringResource(Res.plurals.books_bulk_delete_failed, notice.failedTitles.size, notice.failedTitles.size, quotedTitles(notice.failedTitles))
        }
    }
    Box(modifier.widthIn(max = 560.dp)) {
        EmberUndoBar(
            message = message,
            undoLabel = if (nothingToUndo) null else stringResource(StringRes.saved_bar_undo),
            onUndo = { intentDispatcher(BooksListIntent.OnBulkUndo) },
        )
    }
}

/**
 * The phone's bottom action bar while books are selected: Add to shelf, Tag, Remove from shelf
 * (inside a shelf), More (Delete, Set series…, Mark as finished, Mark as unread, Upload to Parrot Cloud).
 * Delete shows only while a picked book can be deleted or removed from Parrot Cloud.
 */
@Composable
internal fun PhoneBulkActions(
    viewState: BooksListViewState,
    intentDispatcher: IntentDispatcher<BooksListIntent>,
    modifier: Modifier = Modifier,
) {
    val books = viewState.shownPicks()
    val shelfRemoval = viewState.shelfRemoval(books)
    var pendingShelfRemoval by remember { mutableStateOf<BulkShelfRemoval?>(null) }
    var sheet by remember { mutableStateOf<BulkSheet?>(null) }
    var more by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val removable = viewState.filteredBooks.filter { it.uuid in books }.removable()
    Box(modifier) {
        val colors = Ember.colors
        val enabled = books.isNotEmpty() && !viewState.bulkDeleting
        if (LocalWindowWidthClass.current != WindowWidthClass.Compact || LocalInListPane.current) {
            val actions = buildList {
                add(EmberSelectionAction(stringResource(StringRes.books_bulk_add_to_shelf), Icons.Outlined.BookmarkAdd) { sheet = BulkSheet.Shelf })
                add(EmberSelectionAction(stringResource(StringRes.books_bulk_tag), Icons.AutoMirrored.Outlined.Label) { sheet = BulkSheet.Tag })
                if (shelfRemoval != null) {
                    add(
                        EmberSelectionAction(
                            stringResource(StringRes.books_bulk_remove_from_named_shelf, shelfRemoval.shelfName),
                            Icons.Outlined.BookmarkRemove,
                        ) {
                            pendingShelfRemoval = shelfRemoval
                        },
                    )
                }
                add(EmberSelectionAction(stringResource(StringRes.books_bulk_more), Icons.Outlined.MoreVert) { more = true })
            }
            EmberSelectionActions(actions, enabled = enabled)
        } else {
        // One filled action; Tag and the menu sit beside it (QA-BUG-2414).
            Column(Modifier.fillMaxWidth().background(colors.nav).navigationBarsPadding()) {
                HorizontalDivider(thickness = Ember.style.border, color = colors.line)
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EmberButton(
                        text = stringResource(StringRes.books_bulk_add_to_shelf),
                        onClick = { sheet = BulkSheet.Shelf },
                        enabled = enabled,
                        modifier = Modifier.weight(1f).height(52.dp),
                    )
                    EmberButton(
                        text = stringResource(StringRes.books_bulk_tag),
                        onClick = { sheet = BulkSheet.Tag },
                        enabled = enabled,
                        style = EmberButtonStyle.Outline,
                        modifier = Modifier.height(52.dp),
                    )
                    IconButton(onClick = { more = true }, enabled = enabled, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(StringRes.books_bulk_more), tint = colors.ink)
                    }
                }
            }
        }
        val uploadIds = viewState.cloudBackupBooks.map { it.id }.filter { it in books }
        Box(Modifier.align(androidx.compose.ui.Alignment.TopEnd)) {
            DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                if (shelfRemoval != null && LocalWindowWidthClass.current == WindowWidthClass.Compact) DropdownMenuItem(
                    text = { Text(stringResource(StringRes.books_bulk_remove_from_named_shelf, shelfRemoval.shelfName), color = colors.ink) },
                    onClick = { more = false; pendingShelfRemoval = shelfRemoval },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(StringRes.queue_play_next), color = colors.ink) },
                    onClick = { more = false; intentDispatcher(BooksListIntent.OnBulkQueue(books, playNext = true)) },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(StringRes.queue_add), color = colors.ink) },
                    onClick = { more = false; intentDispatcher(BooksListIntent.OnBulkQueue(books, playNext = false)) },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(StringRes.books_bulk_set_series), color = colors.ink) },
                    onClick = { more = false; sheet = BulkSheet.Series },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(StringRes.books_bulk_mark_finished), color = colors.ink) },
                    onClick = { more = false; intentDispatcher(BooksListIntent.OnBulkMarkFinished(books, finished = true)) },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(StringRes.books_bulk_mark_unread), color = colors.ink) },
                    onClick = { more = false; intentDispatcher(BooksListIntent.OnBulkMarkFinished(books, finished = false)) },
                )
                if (viewState.supportsCloudBackup && uploadIds.isNotEmpty()) {
                    DropdownMenuItem(
                        text = { Text(stringResource(StringRes.web_library_upload_selected), color = colors.ink) },
                        onClick = {
                            more = false
                            intentDispatcher(BooksListIntent.OnCloudBackupClicked)
                            intentDispatcher(BooksListIntent.OnCloudBackupSelectNone)
                            uploadIds.forEach { intentDispatcher(BooksListIntent.OnCloudBackupBookToggled(it, selected = true)) }
                        },
                    )
                }
                if (removable.isNotEmpty()) {
                    // Destructive last, after a divider, in err (QA-BUG-2264); "…" because it asks first.
                    HorizontalDivider(color = colors.line)
                    DropdownMenuItem(
                        text = { Text(stringResource(StringRes.books_bulk_remove_menu), color = colors.destructive) },
                        onClick = { more = false; confirmDelete = true },
                    )
                }
            }
        }
    }
    BulkSheets(sheet, books, viewState, intentDispatcher, onClose = { sheet = null })
    pendingShelfRemoval?.let { request ->
        BulkShelfRemovalDialog(request, intentDispatcher, onDismiss = { pendingShelfRemoval = null })
    }
    if (confirmDelete) {
        BulkDeleteDialog(
            removable,
            kept = books.size - removable.size,
            onDismiss = { confirmDelete = false },
            onConfirm = { confirmDelete = false; intentDispatcher(BooksListIntent.OnBulkDelete(removable)) },
        )
    }
}

data class BulkShelfRemoval(val shelfId: String, val shelfName: String, val bookUuids: Set<String>)

fun BooksListViewState.shelfRemoval(picks: Set<String>): BulkShelfRemoval? {
    val shelf = selectedShelf ?: return null
    val members = picks.intersect(shelf.bookUuids)
    return if (members.isEmpty()) null else BulkShelfRemoval(shelf.id, shelf.name, members)
}

@Composable
fun BulkShelfRemovalDialog(
    request: BulkShelfRemoval,
    intentDispatcher: IntentDispatcher<BooksListIntent>,
    onDismiss: () -> Unit,
) {
    val count = request.bookUuids.size
    EmberDialog(
        onDismissRequest = onDismiss,
        title = pluralStringResource(Res.plurals.books_bulk_remove_from_shelf_title, count, count, request.shelfName),
        actions = listOf(
            EmberDialogAction(stringResource(StringRes.general_cancel), initialFocus = true, onClick = onDismiss),
            EmberDialogAction(stringResource(StringRes.books_bulk_delete), EmberDialogActionStyle.Main) {
                onDismiss()
                intentDispatcher(BooksListIntent.OnBulkRemoveFromShelf(request.shelfId, request.bookUuids))
            },
        ),
    )
}

/** [uuids] become the selection; selection mode lasts while any book is picked. */
fun BooksListViewState.withSelection(uuids: Set<String>): BooksListViewState =
    copy(isSelecting = uuids.isNotEmpty(), selectedBookUuids = uuids)

/** The Select control: selection mode with nothing picked yet. */
fun BooksListViewState.enteringSelection(): BooksListViewState = copy(isSelecting = true, selectedBookUuids = emptySet())

/** A tap in selection mode: [uuid] on or off; unticking the last book keeps the mode. */
fun BooksListViewState.toggling(uuid: String): BooksListViewState {
    val picks = foldedSelection()
    return copy(selectedBookUuids = if (uuid in picks) picks - uuid else picks + uuid)
}

/** Every shown book is picked, so Select all reads Deselect all. */
val BooksListViewState.allShownPicked: Boolean
    get() = filteredBooks.isNotEmpty() && filteredBooks.all { it.isPickedIn(selectedBookUuids) }

/** Select all adds the shown books (hidden picks stay); Deselect all takes them off and keeps the mode. */
fun BooksListViewState.withAllShownToggled(): BooksListViewState {
    val shown = filteredBooks.map { it.uuid }
    return copy(selectedBookUuids = if (allShownPicked) foldedSelection() - shown.toSet() else foldedSelection() + shown)
}

/**
 * After a bulk Delete: its notice, and the picks as they are now minus the books [removed] (with their
 * linked copies), so failed books, picks a filter hides and picks that could not go stay picked.
 * Selection mode ends when nothing is left.
 */
fun BooksListViewState.afterBulkDelete(removed: List<BookUiModel>, failed: List<BookUiModel>): BooksListViewState {
    val gone = removed.flatMapTo(HashSet()) { book -> listOf(book.uuid) + book.linkedCopies.map { it.uuid } }
    val picks = selectedBookUuids - gone
    return copy(
        isSelecting = picks.isNotEmpty(),
        selectedBookUuids = picks,
        bulkNotice = BulkNotice.Deleted(removed.size, failed.map { it.title }),
    )
}

/** Picked when the entry's uuid or any of its linked copies' uuids is in [picks], so a primary-copy switch keeps the pick. */
fun BookUiModel.isPickedIn(picks: Set<String>): Boolean =
    uuid in picks || linkedCopies.any { copy -> copy.uuid in picks }

/**
 * The entries of the filtered result that [picks] holds, as the entries' uuids in list order: what
 * every count and bulk action uses. Picks a search, filter or shelf hides, or whose book left the
 * library, stay in the selection but are never counted or acted on.
 */
fun BooksListViewState.shownPicks(picks: Set<String> = selectedBookUuids): Set<String> =
    filteredBooks.filter { it.isPickedIn(picks) }.mapTo(LinkedHashSet()) { it.uuid }

/** The selection with a shown entry's picked copies folded into the entry's uuid; hidden picks kept as they are. */
// shortcut: assumes a copy is never also shown as its own entry (groupLinkedCopies gives one entry per
// linked book); if that changes, such a row could not be unticked, so skip copies that are shown entries.
fun BooksListViewState.foldedSelection(): Set<String> {
    val shown = filteredBooks.filter { it.isPickedIn(selectedBookUuids) }
    val copies = shown.flatMapTo(HashSet()) { book -> book.linkedCopies.map { it.uuid } }
    return selectedBookUuids.filterTo(LinkedHashSet()) { it !in copies } + shown.map { it.uuid }
}

/** The table's header box: every row on, or off when all are on; picks not in [rows] stay. */
fun Set<String>.withHeaderToggled(rows: List<String>): Set<String> =
    if (rows.isNotEmpty() && containsAll(rows)) this - rows.toSet() else this + rows

/** A table tick: [book] on or off, or with [range] every row from [anchor] to [book] on. */
fun Set<String>.picking(rows: List<String>, anchor: String?, book: String, range: Boolean): Set<String> {
    val from = anchor?.let(rows::indexOf) ?: -1
    val to = rows.indexOf(book)
    return when {
        range && from >= 0 && to >= 0 -> this + rows.subList(minOf(from, to), maxOf(from, to) + 1)
        book in this -> this - book
        else -> this + book
    }
}
