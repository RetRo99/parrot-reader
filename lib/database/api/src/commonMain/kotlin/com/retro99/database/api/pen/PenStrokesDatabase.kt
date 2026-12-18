package com.retro99.database.api.pen

import kotlinx.coroutines.flow.Flow

/**
 * One pen stroke on a PDF page. [page] is 1-based; [points] is float32 x,y pairs, big endian,
 * page-normalised; [width] is a fraction of the page width (feature/reader PenCodec).
 */
class PenStrokeEntity(
    val id: String,
    val bookUuid: String,
    val page: Int,
    val color: Long,
    val width: Double,
    val points: ByteArray,
    val createdAt: Long,
    /** Parrot Cloud's revision of this stroke: null = it does not have it, 0 = it refused it for good, -1 = ink of another account (stays on this phone), above 0 = it has it. */
    val remoteRevision: Long? = null,
)

/**
 * Pen strokes on this device. Not cleared on sign-out: they are ink on a file that stays on the device.
 * Strokes of library books also sync through Parrot Cloud ([PenStrokeSyncDatabase]); an erase here queues
 * the delete, in the same transaction.
 */
interface PenStrokesDatabase {
    /** The book's strokes, oldest first. */
    suspend fun forBook(bookUuid: String): List<PenStrokeEntity>

    /** Emits on subscription and when the stored strokes could have changed. */
    fun observeChangesForBook(bookUuid: String): Flow<Unit>

    suspend fun insert(stroke: PenStrokeEntity)

    suspend fun delete(ids: List<String>)

    suspend fun deleteForBook(bookUuid: String)

    /** True while some book row of this device (server copy or library copy) has this id. */
    suspend fun bookExists(bookUuid: String): Boolean
}
