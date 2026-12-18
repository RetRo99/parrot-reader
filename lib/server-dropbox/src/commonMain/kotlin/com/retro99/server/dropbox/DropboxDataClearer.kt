package com.retro99.server.dropbox

import com.retro99.base.server.ServerType
import com.retro99.database.api.DataClearable
import com.retro99.database.api.dropbox.DropboxFilesDatabase
import kotlinx.coroutines.CancellationException
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** Sign-out: a Dropbox server's rows, shelf, downloads and scan state go; the server stays registered, signed out. */
@Single(binds = [DataClearable::class])
class DropboxDataClearer(
    @Provided private val files: DropboxFilesDatabase,
    @Provided private val cache: DropboxBookCache,
    @Provided private val states: DropboxStateStore,
    @Provided private val device: DropboxDevice,
    @Provided private val sync: DropboxSync,
) : DataClearable {
    override suspend fun clearAllData() {
        // A cover pass in flight would write its ledger back after the clear: end it first, as Disconnect does.
        states.serverIds().forEach { guarded { sync.stop(it) }; removeCopies(it); cache.clear(it) }
        files.clearAllData()
        states.clearAll()
    }

    override suspend fun clearDataForServer(serverId: String) {
        // Sign-out runs every clearer for every server, and the books cache is shared: a Storyteller
        // or Audiobookshelf server's books and downloads are not Dropbox's to remove (QA-BUG-0187).
        if (!isDropbox(serverId)) return
        guarded { sync.stop(serverId) }
        removeCopies(serverId)
        files.clearDataForServer(serverId)
        cache.clear(serverId)
        states.clear(serverId)
    }

    private suspend fun isDropbox(serverId: String): Boolean =
        serverId in states.serverIds() ||
            guarded { files.getAll(serverId) }.orEmpty().isNotEmpty() ||
            guarded { cache.all(serverId) }.orEmpty().any { book -> book.serverType == ServerType.Dropbox }

    // While the ids are still known: the shelf's books (including ones left outside a changed folder) and the scan's rows.
    private suspend fun removeCopies(serverId: String) {
        val ids = (guarded { cache.all(serverId).map { it.uuid } }.orEmpty()) +
            (guarded { files.getAll(serverId).map { it.bookUuid } }.orEmpty())
        ids.distinct().forEach { guarded { device.removeCopy(it) } }
    }

    // A failed step must not stop the clear, but cancellation must.
    private suspend fun <T> guarded(block: suspend () -> T): T? =
        try { block() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
}
