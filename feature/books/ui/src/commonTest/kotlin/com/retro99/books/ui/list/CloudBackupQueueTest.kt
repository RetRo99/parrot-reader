package com.retro99.books.ui.list

import com.retro99.books.domain.model.BookHome
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.CloudBackupBook
import com.retro99.sync.domain.SyncResult
import com.retro99.translations.StringRes
import resources.translations.cloud_account_reauthentication_required
import resources.translations.cloud_backup_reason_generic
import resources.translations.cloud_backup_reason_profile_not_linked
import resources.translations.cloud_backup_reason_sync_off
import resources.translations.parrot_cloud_account_suspended
import resources.translations.parrot_cloud_offline_sign_in
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** "Add to Parrot Cloud": the sheet closes only once the upload is queued, and says when it fails. */
class CloudBackupQueueTest {

    private fun book(id: String) = CloudBackupBook(
        book = BookUiModel.LibraryBook(
            uuid = id,
            serverId = "local",
            serverType = null,
            title = id,
            description = null,
            coverUrl = null,
            author = null,
            publicationDate = null,
            addedAt = "2026-10-14T00:00:00Z",
            lastOpenedAt = null,
            home = BookHome.ThisDevice,
            mediaResources = emptyList(),
        ),
        mediaTypes = listOf("ebook"),
        sizeBytes = 10,
    )

    @Test
    fun aBookWithNoServerRowIsSyncedThenQueued() = runTest {
        val serverRows = mutableSetOf("a")
        val calls = mutableListOf<String>()
        val result = queueCloudBackup(
            books = listOf(book("a"), book("b")),
            enqueue = { id, _ ->
                calls += "enqueue $id"
                check(id in serverRows) { "Book metadata must sync before its file can be backed up" }
            },
            sync = { calls += "sync"; serverRows += "b"; null },
        )
        assertEquals(listOf("enqueue a", "enqueue b", "sync", "enqueue b"), calls)
        assertEquals(2, result.queuedFiles)
        assertTrue(result.failedBookIds.isEmpty())
    }

    @Test
    fun noSyncWhenEverythingQueues() = runTest {
        var synced = false
        val result = queueCloudBackup(listOf(book("a")), enqueue = { _, _ -> }, sync = { synced = true; null })
        assertFalse(synced)
        assertEquals(1, result.queuedFiles)
    }

    @Test
    fun aBookStillRefusedAfterTheSyncIsAFailure() = runTest {
        val result = queueCloudBackup(
            books = listOf(book("a"), book("b")),
            enqueue = { id, _ -> check(id == "a") },
            sync = { null },
        )
        assertEquals(1, result.queuedFiles)
        assertEquals(setOf("b"), result.failedBookIds)
    }

    @Test
    fun aSyncThatNeverAnswersStillEndsInAFailure() = runTest {
        // Seen in a browser: a sync started while offline never answered and the sheet stayed busy.
        val result = queueCloudBackup(
            books = listOf(book("a")),
            enqueue = { _, _ -> error("Book metadata must sync before its file can be backed up") },
            sync = { awaitCancellation() },
        )
        assertEquals(setOf("a"), result.failedBookIds)
    }

    @Test
    fun theSheetClosesOnlyAfterEverythingIsQueued() {
        val adding = BooksListViewState(
            showCloudBackupSelection = true,
            selectedCloudBackupBookIds = setOf("a", "b"),
            cloudBackupRightsAttested = true,
            isAddingBooksToCloud = true,
        )
        val done = adding.cloudBackupQueued(CloudBackupQueueResult(queuedFiles = 2, failedBookIds = emptySet()), bookCount = 2)
        assertFalse(done.showCloudBackupSelection)
        assertFalse(done.isAddingBooksToCloud)
        assertFalse(done.cloudBackupFailed)
        assertEquals(2, done.cloudBackupSnackbarBookCount)
    }

    @Test
    fun aFailureKeepsTheSheetOpenAndSaysSo() {
        val adding = BooksListViewState(
            showCloudBackupSelection = true,
            selectedCloudBackupBookIds = setOf("a", "b"),
            cloudBackupRightsAttested = true,
            isAddingBooksToCloud = true,
        )
        val failed = adding.cloudBackupQueued(CloudBackupQueueResult(queuedFiles = 1, failedBookIds = setOf("b")), bookCount = 2)
        assertTrue(failed.showCloudBackupSelection)
        assertFalse(failed.isAddingBooksToCloud)
        assertTrue(failed.cloudBackupFailed)
        assertEquals(setOf("b"), failed.selectedCloudBackupBookIds)
        assertNull(failed.cloudBackupSnackbarBookCount)
    }

    private val adding = BooksListViewState(
        showCloudBackupSelection = true,
        selectedCloudBackupBookIds = setOf("a"),
        cloudBackupRightsAttested = true,
        isAddingBooksToCloud = true,
    )

    private suspend fun addWithSyncAnswer(answer: SyncResult): BooksListViewState {
        val result = queueCloudBackup(
            books = listOf(book("a")),
            enqueue = { _, _ -> error("Book metadata must sync before its file can be backed up") },
            sync = { answer },
        )
        return adding.cloudBackupQueued(result, bookCount = 1)
    }

    @Test
    fun syncOffKeepsTheSheetOpenAndSaysHowToTurnItOn() = runTest {
        // A newly connected account has sync off until its first "Sync now"; retrying cannot help.
        val state = addWithSyncAnswer(SyncResult.SyncDisabled)
        assertTrue(state.showCloudBackupSelection)
        assertTrue(state.cloudBackupFailed)
        assertEquals(setOf("a"), state.selectedCloudBackupBookIds)
        assertEquals(StringRes.cloud_backup_reason_sync_off.key, state.cloudBackupFailureReason.key)
    }

    @Test
    fun eachSyncAnswerThatExplainsTheRefusalIsShown() = runTest {
        assertEquals(StringRes.cloud_backup_reason_profile_not_linked.key, addWithSyncAnswer(SyncResult.ProfileNotLinked).cloudBackupFailureReason.key)
        assertEquals(StringRes.cloud_account_reauthentication_required.key, addWithSyncAnswer(SyncResult.NotAuthenticated).cloudBackupFailureReason.key)
        assertEquals(StringRes.parrot_cloud_offline_sign_in.key, addWithSyncAnswer(SyncResult.Offline(0)).cloudBackupFailureReason.key)
    }

    @Test
    fun otherFailuresKeepTheGenericReason() = runTest {
        assertEquals(StringRes.cloud_backup_reason_generic.key, addWithSyncAnswer(SyncResult.Failed("boom")).cloudBackupFailureReason.key)
        assertEquals(StringRes.parrot_cloud_account_suspended.key, addWithSyncAnswer(SyncResult.Failed("cloud_account_suspended\nCode: P0001")).cloudBackupFailureReason.key)
        assertEquals(StringRes.cloud_backup_reason_generic.key, addWithSyncAnswer(SyncResult.Completed(0, 0, 0)).cloudBackupFailureReason.key)
        assertEquals(StringRes.cloud_backup_reason_generic.key, addWithSyncAnswer(SyncResult.NotConfigured).cloudBackupFailureReason.key)
    }

    @Test
    fun aCompletedSyncWhoseRetrySucceedsClosesTheSheet() = runTest {
        val serverRows = mutableSetOf<String>()
        val result = queueCloudBackup(
            books = listOf(book("a")),
            enqueue = { id, _ -> check(id in serverRows) },
            sync = { serverRows += "a"; SyncResult.Completed(1, 0, 0) },
        )
        val state = adding.cloudBackupQueued(result, bookCount = 1)
        assertFalse(state.showCloudBackupSelection)
        assertFalse(state.cloudBackupFailed)
        assertEquals(1, state.cloudBackupSnackbarBookCount)
    }
}
