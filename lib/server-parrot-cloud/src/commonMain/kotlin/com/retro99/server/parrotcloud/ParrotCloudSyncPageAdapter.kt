package com.retro99.server.parrotcloud

import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.sync.data.SyncPullPage
import com.retro99.sync.domain.LibraryMutationSyncTransport
import com.retro99.sync.domain.RemoteProgressSnapshot
import com.retro99.sync.domain.SyncChange
import co.touchlab.kermit.Logger
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

private val pageLog = Logger.withTag("ParrotCloudSyncPageAdapter")

/**
 * Splits Parrot Cloud's one change feed into library mutations and reading progress for the
 * shared page contract. Local reconciliation stays with the caller.
 */
@Single
class ParrotCloudSyncPageAdapter(
    @Provided private val libraryMutationTransport: LibraryMutationSyncTransport,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    suspend fun fetchPage(
        cursor: String,
        limit: Int,
        reportApplying: () -> Unit,
        onLibraryMutationChange: suspend (SyncChange) -> Unit,
        onProgressChange: suspend (RemoteProgressSnapshot) -> Unit,
    ): SyncPullPage {
        // One pull_sync_changes call holds both kinds; a second call for the progress rows
        // fetched the same page again (cloud-sync-stuck).
        val response = libraryMutationTransport.pull(
            cursor = cursor,
            limit = limit,
        )
        val (progressChanges, libraryMutationChanges) = response.changes.partition { change ->
            change.entityType == SyncOutboxEntry.ENTITY_TYPE_READING_POSITION ||
                change.entityType == ParrotCloudProgressTransport.ENTITY_TYPE_DROPBOX_READING_POSITION
        }
        if (libraryMutationChanges.isNotEmpty()) reportApplying()
        for (change in libraryMutationChanges) {
            onLibraryMutationChange(change)
        }

        if (progressChanges.isNotEmpty()) reportApplying()
        for (change in progressChanges) {
            if (change.entityType == ParrotCloudProgressTransport.ENTITY_TYPE_DROPBOX_READING_POSITION) {
                // One unreadable place must not stop the cursor and with it all of a person's sync.
                val remote = try {
                    json.decodeFromString<ParrotCloudDropboxPositionPayload>(change.payload)
                        .toRemoteProgressSnapshot(change.revision)
                } catch (_: SerializationException) {
                    pageLog.w { "Skipped an unreadable Dropbox reading place (revision ${change.revision})" }
                    continue
                }
                onProgressChange(remote)
                continue
            }
            onProgressChange(
                json.decodeFromString<ParrotCloudReadingPositionPayload>(change.payload)
                    .toRemoteProgressSnapshot(change.revision),
            )
        }

        return SyncPullPage(
            changeCount = response.changes.size,
            nextCursor = response.nextCursor ?: cursor,
            hasMore = response.hasMore,
        )
    }
}
