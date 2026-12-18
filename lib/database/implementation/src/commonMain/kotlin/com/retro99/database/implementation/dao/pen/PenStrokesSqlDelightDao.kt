package com.retro99.database.implementation.dao.pen

import app.cash.sqldelight.coroutines.asFlow
import com.retro99.database.implementation.dao.library.writeForBook
import com.retro99.database.api.library.LibraryBookRedirects
import com.retro99.database.api.pen.PenStrokeEntity
import com.retro99.database.api.pen.PenStrokeOutbox
import com.retro99.database.api.pen.PenStrokeSyncDatabase
import com.retro99.database.api.pen.PenStrokesDatabase
import com.retro99.database.implementation.DatabaseAccess
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.base.book.BookFingerprintId
import com.retro99.database.implementation.AppDatabase
import com.retro99.database.implementation.Pen_strokes
import com.retro99.database.implementation.dao.sync.enqueue
import kotlinx.coroutines.flow.map
import okio.ByteString
import kotlin.time.Clock

/** The checkpoint destination that records whose ink this phone holds (one row: the account that syncs it). */
private const val PEN_OWNER_DESTINATION = "pen_strokes_owner" // also used in the checkpoint and outbox queries

private const val LOCAL_ONLY = -1L

internal class PenStrokesSqlDelightDao(
    private val databaseManager: DatabaseAccess,
) : PenStrokesDatabase, PenStrokeSyncDatabase {
    override fun observeChangesForBook(bookUuid: String) = databaseManager.observe {
        penStrokeQueries.selectForBook(bookUuid).asFlow().map { Unit }
    }

    override suspend fun forBook(bookUuid: String): List<PenStrokeEntity> = databaseManager.read {
        penStrokeQueries.selectForBook(bookUuid).executeAsList().map(Pen_strokes::toEntity)
    }

    override suspend fun insert(stroke: PenStrokeEntity) {
        databaseManager.write {
            writeForBook(stroke.bookUuid) {
                penStrokeQueries.insertStroke(
                    stroke.id, stroke.bookUuid, stroke.page.toLong(), stroke.color, stroke.width, stroke.points, stroke.createdAt,
                )
                // Another account's ink restored by an undo is still not this account's: it stays local-only.
                if (stroke.remoteRevision == LOCAL_ONLY) penStrokeQueries.setRemoteRevision(LOCAL_ONLY, stroke.id)
            }
        }
    }

    override suspend fun delete(ids: List<String>) {
        if (ids.isEmpty()) return
        databaseManager.write {
            transaction {
                ids.forEach { id ->
                    val stroke = penStrokeQueries.selectById(id).executeAsOneOrNull() ?: return@forEach
                    penStrokeQueries.deleteStroke(id)
                    // A stroke Parrot Cloud has, or may get from a queued or lost upload, needs its delete told; a server book's never syncs.
                    val cloudMayHaveIt = (stroke.remote_revision ?: 0L) > 0L ||
                        (stroke.remote_revision == null && penStrokeQueries.hasOutboxEntry(id).executeAsOne())
                    if (cloudMayHaveIt && !penStrokeQueries.isServerBook(stroke.book_uuid).executeAsOne()) {
                        queueDelete(id, stroke.book_uuid)
                    }
                }
            }
        }
    }

    override suspend fun deleteForBook(bookUuid: String) {
        databaseManager.write { penStrokeQueries.deleteForBook(bookUuid) }
    }

    override suspend fun unsyncedIds(limit: Int): List<String> = databaseManager.read {
        penStrokeQueries.selectUnsyncedIds(limit.toLong()).executeAsList()
    }

    override suspend fun refusedCount(): Int = databaseManager.read { penStrokeQueries.countRefused().executeAsOne().toInt() }

    override suspend fun adoptAccount(cloudUserId: String) {
        databaseManager.write {
            transaction {
                val owners = syncCheckpointQueries.getCheckpointAccounts(PEN_OWNER_DESTINATION).executeAsList()
                if (owners == listOf(cloudUserId)) return@transaction
                if (owners.isNotEmpty()) {
                    // Another account takes over. Keep erases for their original owner and leave existing ink local.
                    owners.singleOrNull()?.let { penStrokeQueries.bindUnownedErases(it) }
                    penStrokeQueries.keepAllLocal()
                    penStrokeQueries.discardQueuedUploads()
                }
                syncCheckpointQueries.deleteCheckpointsForDestination(PEN_OWNER_DESTINATION)
                syncCheckpointQueries.upsertCheckpoint(
                    PEN_OWNER_DESTINATION, cloudUserId, null, Clock.System.now().toString(), null, 0, null, null,
                )
            }
        }
    }

    override suspend fun releaseInk() {
        databaseManager.write {
            transaction {
                syncCheckpointQueries.deleteCheckpointsForDestination(PEN_OWNER_DESTINATION)
                penStrokeQueries.releaseAllInk()
                penStrokeQueries.discardQueuedPenEntries()
            }
        }
    }

    override suspend fun requeueCapRefused() {
        databaseManager.write { penStrokeQueries.requeueCapRefused() }
    }

    override suspend fun get(id: String): PenStrokeEntity? = databaseManager.read {
        penStrokeQueries.selectById(id).executeAsOneOrNull()?.toEntity()
    }

    override suspend fun markSynced(id: String, revision: Long) {
        databaseManager.write { penStrokeQueries.setRemoteRevision(revision, id) }
    }

    override suspend fun applyRemote(stroke: PenStrokeEntity, revision: Long) {
        databaseManager.write {
            transaction {
                when {
                    penStrokeQueries.selectById(stroke.id).executeAsOneOrNull() != null ->
                        penStrokeQueries.setRemoteRevision(revision, stroke.id)
                    // This phone erased it and has the delete queued: a delete beats every upload.
                    penStrokeQueries.hasQueuedErase(stroke.id).executeAsOne() -> Unit
                    penStrokeQueries.bookDeletedAccountWide(stroke.bookUuid).executeAsOne() -> Unit
                    // Merged away on this phone: the other phone's re-keyed copy arrives under the survivor's key.
                    LibraryBookRedirects.target(stroke.bookUuid) != null -> Unit
                    else -> {
                        penStrokeQueries.insertStroke(
                            stroke.id, stroke.bookUuid, stroke.page.toLong(), stroke.color, stroke.width, stroke.points, stroke.createdAt,
                        )
                        penStrokeQueries.setRemoteRevision(revision, stroke.id)
                    }
                }
            }
        }
    }

    override suspend fun applyRemoteDelete(id: String) {
        databaseManager.write {
            transaction {
                penStrokeQueries.deleteCloudStroke(id)
                penStrokeQueries.deletePendingOutboxEntries(id)
            }
        }
    }

    override suspend fun bookExists(bookUuid: String): Boolean = databaseManager.read {
        penStrokeQueries.bookExists(bookUuid).executeAsOne()
    }
}

private fun Pen_strokes.toEntity() = PenStrokeEntity(
    id = id,
    bookUuid = book_uuid,
    page = page.toInt(),
    color = color,
    width = width,
    points = points,
    createdAt = created_at,
    remoteRevision = remote_revision,
)

/** Queues the delete of a stroke and replaces this account's pending upload. */
internal fun AppDatabase.queueDelete(strokeId: String, bookUuid: String) {
    penStrokeQueries.deletePendingOutboxEntries(strokeId)
    syncOutboxQueries.enqueue(
        SyncOutboxEntry.new(
            entityType = SyncOutboxEntry.ENTITY_TYPE_PEN_STROKE,
            entityId = strokeId,
            operation = SyncOutboxEntry.OPERATION_DELETE,
            payload = PenStrokeOutbox.deletePayload(strokeId, bookUuid),
            cloudUserId = syncCheckpointQueries.getCheckpointAccounts(PEN_OWNER_DESTINATION).executeAsOneOrNull(),
        ),
    )
}

/**
 * The id a stroke has in [bookId] once a library merge made it: it comes from the ink and the book, never from the old id,
 * so the same ink in the same book gets the same id on every phone whatever merges led there (A->B->C or A->C), and
 * different ink never shares one.
 */
internal fun mergedPenStrokeId(bookId: String, stroke: Pen_strokes): String {
    val points = ByteString.of(*stroke.points).sha1().hex()
    // The width goes in as its bits: Double.toString differs between the JVM and Kotlin/Native.
    return BookFingerprintId.uuidV5(
        BookFingerprintId.PARROT_BOOKS,
        "pen-stroke:$bookId:${stroke.page}:${stroke.color}:${stroke.width.toBits()}:$points:${stroke.created_at}",
    )
}

/**
 * Library merge: the ink of [fromId] goes to [intoId]. A stroke's id never changes on Parrot Cloud and the
 * server holds it under `library:<fromId>`, a key no phone will open, so a stroke Parrot Cloud has (or may have:
 * an upload queued) is deleted there under the old key and drawn again here under its [mergedPenStrokeId], which uploads
 * under the survivor's key. A stroke an earlier merge made and Parrot Cloud has not seen is re-made the same way, so a
 * chain of merges ends with the id a direct merge gives. Other strokes just move with their ids.
 */
internal fun AppDatabase.movePenStrokes(fromId: String, intoId: String) {
    if (!penStrokeQueries.isServerBook(fromId).executeAsOne()) {
        penStrokeQueries.selectForBook(fromId).executeAsList().forEach { stroke ->
            val cloudMayHaveIt = (stroke.remote_revision ?: 0L) > 0L ||
                (stroke.remote_revision == null && penStrokeQueries.hasOutboxEntry(stroke.id).executeAsOne())
            val madeByMerge = stroke.id == mergedPenStrokeId(fromId, stroke)
            if (!cloudMayHaveIt && !madeByMerge) return@forEach
            penStrokeQueries.deleteStroke(stroke.id)
            if (cloudMayHaveIt) queueDelete(stroke.id, fromId)
            // Identical ink already here (a pull brought it, or another stroke of this merge) is kept as it is.
            val newId = mergedPenStrokeId(intoId, stroke)
            if (penStrokeQueries.selectById(newId).executeAsOneOrNull() == null) {
                penStrokeQueries.insertStroke(newId, intoId, stroke.page, stroke.color, stroke.width, stroke.points, stroke.created_at)
                // Another account's ink stays local-only; a refusal belonged to the old book, so it is tried again.
                if (!cloudMayHaveIt && stroke.remote_revision == LOCAL_ONLY) penStrokeQueries.setRemoteRevision(LOCAL_ONLY, newId)
            }
        }
    }
    penStrokeQueries.moveStrokes(intoId, fromId)
}
