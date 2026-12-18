package com.retro99.books.ui.list

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.AnnotatedString
import com.retro99.base.result.CompletableResult
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.books.ui.detail.bookActions
import com.retro99.books.ui.model.BookUiModel
import com.retro99.reader.domain.tts.PreparedAudioStorage
import com.retro99.reader.domain.tts.deleteWithPreparationStopped
import com.retro99.reader.domain.tts.preparedAudioGoesWithDeletedBook
import com.retro99.translations.StringRes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.Res
import resources.translations.books_bulk_delete
import resources.translations.books_bulk_delete_and
import resources.translations.books_bulk_delete_cloud
import resources.translations.books_bulk_delete_cloud_web
import resources.translations.books_bulk_delete_kept
import resources.translations.books_bulk_delete_local
import resources.translations.books_bulk_delete_local_web
import resources.translations.books_bulk_delete_more
import resources.translations.books_bulk_delete_title
import resources.translations.general_cancel

/** The books that have a Delete or a Remove from Parrot Cloud on their book page: what a bulk Delete acts on. */
fun List<BookUiModel>.removable(): List<BookUiModel.LibraryBook> =
    filterIsInstance<BookUiModel.LibraryBook>().filter { book ->
        book.bookActions().let { it.deleteFromDevice || it.removeFromParrot }
    }

/** For each book, what its page's Delete or Remove from Parrot Cloud does; returns the uuids that failed. */
suspend fun removeBooks(
    books: List<BookUiModel.LibraryBook>,
    deleteFromDevice: suspend (BookUiModel.LibraryBook) -> CompletableResult,
    removeFromParrotCloud: suspend (libraryBookId: String, mediaTypes: List<String>) -> Unit,
    preparedAudio: PreparedAudioStorage,
): Set<String> {
    val failed = mutableSetOf<String>()
    for (book in books) {
        val actions = book.bookActions()
        if (actions.deleteFromDevice) {
            // RA-42: as the book page does it, so a failed delete lets its preparation carry on.
            try {
                val deleted = preparedAudio.deleteWithPreparationStopped(
                    book.libraryBookId,
                    gone = { it.isOk && preparedAudioGoesWithDeletedBook() },
                ) { deleteFromDevice(book) }
                if (deleted.isErr) failed += book.uuid
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                // A throw counts as that book failing, so the rest still go and the notice still comes.
                failed += book.uuid
            }
        } else if (actions.removeFromParrot) {
            val mediaTypes = book.mediaResources.filter { it.cloudBookFileId != null }.map { it.mediaType }
            try {
                removeFromParrotCloud(book.libraryBookId, mediaTypes)
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                failed += book.uuid
            }
        }
    }
    return failed
}

/** “A”, “A” and “B”, “A”, “B” and “C”, then “A”, “B”, “C” and N more. */
fun quotedTitles(titles: List<String>, and: String, more: (Int) -> String): String {
    val shown = titles.take(3).map { "“$it”" }
    val parts = if (titles.size > 3) shown + more(titles.size - 3) else shown
    return if (parts.size == 1) parts.single() else parts.dropLast(1).joinToString(", ") + " $and " + parts.last()
}

/** [titles] named as the confirm and the notice name them. */
@Composable
internal fun quotedTitles(titles: List<String>): String {
    val and = stringResource(StringRes.books_bulk_delete_and)
    val more = stringResource(StringRes.books_bulk_delete_more, titles.size - 3)
    return quotedTitles(titles, and) { more }
}

/**
 * Runs a confirmed bulk Delete in this scope, the view model's: the header X, Back or a bar that goes
 * away (the web swaps it on a width change) never stop it part-way, and it always ends with the notice.
 */
fun CoroutineScope.launchBulkDelete(
    books: List<BookUiModel.LibraryBook>,
    deleteFromDevice: suspend (BookUiModel.LibraryBook) -> CompletableResult,
    removeFromParrotCloud: suspend (libraryBookId: String, mediaTypes: List<String>) -> Unit,
    preparedAudio: PreparedAudioStorage,
    update: ((BooksListViewState) -> BooksListViewState) -> Unit,
    /** Books that are gone leave this Up next queue. */
    queue: com.retro99.reader.domain.queue.AudiobookQueue? = null,
): Job {
    update { it.copy(bulkDeleting = true) }
    return launch {
        try {
            val failed = removeBooks(books, deleteFromDevice, removeFromParrotCloud, preparedAudio)
            val (lost, removed) = books.partition { it.uuid in failed }
            update { it.afterBulkDelete(removed, lost) }
            // A book that is gone cannot play: it leaves Up next.
            removed.forEach { queue?.remove(com.retro99.reader.domain.queue.QueuedAudiobook(it.serverId, it.uuid)) }
        } finally {
            update { it.copy(bulkDeleting = false) }
        }
    }
}

/**
 * The bulk Delete's confirm: names the books, books deleted from this device in one sentence, books
 * taken out of Parrot Cloud in another, and [kept] picks that neither applies to in a third.
 */
@Composable
fun BulkDeleteDialog(books: List<BookUiModel.LibraryBook>, kept: Int, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val (local, cloud) = books.partition { it.bookActions().deleteFromDevice }
    val web = isWebPlatform()
    val body = listOfNotNull(
        local.takeIf { it.isNotEmpty() }?.let {
            val res = if (web) Res.plurals.books_bulk_delete_local_web else Res.plurals.books_bulk_delete_local
            pluralStringResource(res, it.size, quotedTitles(it.map { book -> book.title }))
        },
        cloud.takeIf { it.isNotEmpty() }?.let {
            val res = if (web) StringRes.books_bulk_delete_cloud_web else StringRes.books_bulk_delete_cloud
            stringResource(res, quotedTitles(it.map { book -> book.title }))
        },
        kept.takeIf { it > 0 }?.let { pluralStringResource(Res.plurals.books_bulk_delete_kept, it, it) },
    ).joinToString("\n\n")
    EmberDialog(
        onDismissRequest = onDismiss,
        title = pluralStringResource(Res.plurals.books_bulk_delete_title, books.size, books.size),
        body = AnnotatedString(body),
        actions = listOf(
            EmberDialogAction(stringResource(StringRes.general_cancel), EmberDialogActionStyle.Neutral, onClick = onDismiss),
            EmberDialogAction(stringResource(StringRes.books_bulk_delete), EmberDialogActionStyle.Destructive, onClick = onConfirm),
        ),
    )
}
