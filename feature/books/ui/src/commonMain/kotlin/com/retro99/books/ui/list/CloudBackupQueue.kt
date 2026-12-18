package com.retro99.books.ui.list

import com.retro99.books.ui.model.CloudBackupBook
import com.retro99.sync.domain.SyncResult
import com.retro99.translations.StringRes
import resources.translations.cloud_account_reauthentication_required
import resources.translations.cloud_backup_reason_generic
import resources.translations.cloud_backup_reason_profile_not_linked
import resources.translations.cloud_backup_reason_sync_off
import resources.translations.parrot_cloud_account_suspended
import resources.translations.parrot_cloud_offline_sign_in
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/** How long "Add" waits for the sync before it says what is still refused. */
private val SYNC_BEFORE_RETRY_TIMEOUT = 20.seconds

internal data class CloudBackupQueueResult(
    val queuedFiles: Int,
    /** Books with a file that could not be queued, even after a sync. */
    val failedBookIds: Set<String>,
    val failedFiles: Int = 0,
    /** What the sync answered, when files were still refused after it. */
    val syncResult: SyncResult? = null,
)

/**
 * Queues every file of [books]. The server takes a file only for a book it already has a row
 * for (BookFileTransferEngine refuses it until the book has synced), so when a file is refused
 * one [sync] runs (at most [SYNC_BEFORE_RETRY_TIMEOUT]) and the refused files are tried once more.
 */
internal suspend fun queueCloudBackup(
    books: List<CloudBackupBook>,
    enqueue: suspend (bookId: String, mediaType: String) -> Unit,
    sync: suspend () -> SyncResult?,
): CloudBackupQueueResult {
    suspend fun refused(files: List<Pair<String, String>>) = files.filterNot { (bookId, mediaType) ->
        try {
            enqueue(bookId, mediaType)
            true
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            false
        }
    }

    val files = books.flatMap { book -> book.mediaTypes.map { mediaType -> book.id to mediaType } }
    var failed = refused(files)
    var syncResult: SyncResult? = null
    if (failed.isNotEmpty()) {
        try {
            // A sync that never answers (seen offline in a browser) must not keep the sheet busy.
            syncResult = withTimeoutOrNull(SYNC_BEFORE_RETRY_TIMEOUT) { sync() }
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            // The retry below reports what is still refused.
        }
        failed = refused(failed)
    }
    return CloudBackupQueueResult(
        queuedFiles = files.size - failed.size,
        failedBookIds = failed.map { (bookId, _) -> bookId }.toSet(),
        failedFiles = failed.size,
        syncResult = syncResult.takeIf { failed.isNotEmpty() },
    )
}

/** The sheet closes once everything is queued; otherwise it stays open on the books that failed. */
internal fun BooksListViewState.cloudBackupQueued(result: CloudBackupQueueResult, bookCount: Int): BooksListViewState =
    if (result.failedBookIds.isEmpty()) {
        copy(
            showCloudBackupSelection = false,
            selectedCloudBackupBookIds = emptySet(),
            cloudBackupRightsAttested = false,
            isAddingBooksToCloud = false,
            cloudBackupFailed = false,
            cloudBackupSnackbarBookCount = bookCount,
        )
    } else {
        copy(
            selectedCloudBackupBookIds = result.failedBookIds,
            isAddingBooksToCloud = false,
            cloudBackupFailed = true,
            cloudBackupFailureReason = cloudBackupFailureReason(result.syncResult),
        )
    }

/** Retrying cannot help when the sync itself says why it sent nothing, so the sheet says that instead. */
private fun cloudBackupFailureReason(syncResult: SyncResult?) = when (syncResult) {
    SyncResult.SyncDisabled -> StringRes.cloud_backup_reason_sync_off
    SyncResult.ProfileNotLinked -> StringRes.cloud_backup_reason_profile_not_linked
    SyncResult.NotAuthenticated -> StringRes.cloud_account_reauthentication_required
    is SyncResult.Offline -> StringRes.parrot_cloud_offline_sign_in
    is SyncResult.Failed -> if ("cloud_account_suspended" in syncResult.message) StringRes.parrot_cloud_account_suspended else StringRes.cloud_backup_reason_generic
    else -> StringRes.cloud_backup_reason_generic
}
