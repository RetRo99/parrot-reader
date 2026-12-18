package com.retro99.reader.domain.pen

import com.retro99.database.api.pen.PenStrokeEntity
import com.retro99.database.api.pen.PenStrokesDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** Pen strokes in and out of the local database. */
@Single
class PenStrokeRepository(
    @Provided private val database: PenStrokesDatabase,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val writers = HashMap<String, PenWriteQueue>()
    private val lock = Mutex()

    /** Told about every failed write (the queue keeps the change and tries again); the platform logs it. */
    var onWriteError: (Throwable) -> Unit = {}

    /** Waits for what an earlier screen of this book was still writing, so a book opened again never reads stale strokes. */
    suspend fun load(bookUuid: String): List<PenStroke> {
        val pending = lock.withLock { writers[bookUuid] }
        pending?.flush(LOAD_WAIT_MS)
        // Read before the store: a stroke the worker stores between the two reads is then in one of them.
        val waiting = pending?.pending().orEmpty()
        val stored = database.forBook(bookUuid).mapNotNull { row ->
            val points = PenCodec.decode(row.points)
            if (points.isEmpty()) return@mapNotNull null
            PenStroke(row.id, row.page, row.color, row.width.toFloat(), points, row.createdAt, localOnly = row.remoteRevision == -1L)
        }
        // A write that still failed or hung: its strokes are the user's, so they stay on the board.
        if (waiting.isEmpty()) return stored
        val byId = LinkedHashMap<String, PenStroke>()
        stored.forEach { byId[it.id] = it }
        waiting.forEach { op ->
            when (op) {
                is PenOp.Insert -> byId[op.stroke.id] = op.stroke
                is PenOp.Delete -> op.ids.forEach { byId.remove(it) }
            }
        }
        return byId.values.sortedWith(compareBy({ it.createdAt }, { it.id }))
    }

    fun observeChangesForBook(bookUuid: String) = database.observeChangesForBook(bookUuid)

    /** The book's write queue, the same one for every screen that opens the book. */
    suspend fun writer(bookUuid: String): PenWriteQueue = lock.withLock {
        writers.getOrPut(bookUuid) { PenWriteQueue(scope, { ops -> apply(bookUuid, ops) }, onError = { e -> onWriteError(e) }) }
    }

    suspend fun apply(bookUuid: String, ops: List<PenOp>) {
        if (!database.bookExists(bookUuid)) {
            // The book is gone and its strokes with it: writing now would leave orphans, and the queue has no more use.
            lock.withLock { writers.remove(bookUuid) }?.close()
            return
        }
        ops.forEach { op ->
            when (op) {
                is PenOp.Insert -> database.insert(
                    PenStrokeEntity(
                        op.stroke.id, bookUuid, op.stroke.page, op.stroke.color, op.stroke.width.toDouble(),
                        PenCodec.encode(op.stroke.points), op.stroke.createdAt,
                        remoteRevision = if (op.stroke.localOnly) -1L else null,
                    ),
                )
                is PenOp.Delete -> database.delete(op.ids)
            }
        }
    }

    private companion object {
        const val LOAD_WAIT_MS = 3_000L
    }
}
