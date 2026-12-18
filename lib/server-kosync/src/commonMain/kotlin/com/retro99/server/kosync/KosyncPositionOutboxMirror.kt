package com.retro99.server.kosync

import com.retro99.database.api.books.PositionDatabase
import com.retro99.database.api.books.PositionEntity
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.server.api.PositionOutboxMirror
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * After a place is saved, queues it for every signed-in KOReader sync account: one row per account and book, the unsent
 * one replaced. Only the person's own ebook or PDF reading goes: not an audiobook, not a place that came from a server.
 * Never fails the save it follows.
 */
@Single(binds = [PositionOutboxMirror::class])
class KosyncPositionOutboxMirror(
    @Provided private val serverRegistry: ServerRegistry,
    @Provided private val positionDatabase: PositionDatabase,
    @Provided private val syncOutboxDatabase: SyncOutboxDatabase,
    private val issues: KosyncIssues,
) : PositionOutboxMirror {

    override suspend fun positionSaved(bookUuid: String) {
        try {
            // The account check comes first and is an in-memory filter: a reader with no KOReader account pays nothing per page turn.
            val servers = serverRegistry.getAuthenticatedServers().filter { server -> server.type == ServerType.Kosync && server.enabled }
            if (servers.isEmpty()) return
            val position = positionDatabase.getPositionByBookUuid(bookUuid)?.takeIf { it.isOwnEbookPlace() } ?: return
            servers.forEach { server ->
                val row = position.toKosyncOutboxEntry(server.id).keepingHoldOf(syncOutboxDatabase.getPending(server.id))
                syncOutboxDatabase.coalesce(SyncOutboxEntry.ENTITY_TYPE_READING_POSITION, bookUuid, row)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // The place is saved and the next save queues again, but the person is told, not left with a silent gap.
            Logger.withTag("KosyncSync").w(error) { "Could not queue a place for KOReader sync" }
            issues.report("KOReader sync: could not queue the place (${error.message ?: error::class.simpleName})")
        }
    }

    /**
     * A KOReader sync account was just added: queue the place of the book read last, so the current book is on the server
     * without waiting for a page turn. Not every book: KOReader keeps the last writer, and the rest are pushed as they are read.
     */
    suspend fun accountAdded(serverId: String) {
        try {
            val latest = positionDatabase.getAllPositions().filter { it.isOwnEbookPlace() }
                .maxByOrNull { it.observedAt ?: it.updatedAt ?: "" } ?: return
            syncOutboxDatabase.coalesce(SyncOutboxEntry.ENTITY_TYPE_READING_POSITION, latest.bookUuid, latest.toKosyncOutboxEntry(serverId))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The next page turn queues it.
        }
    }
}
