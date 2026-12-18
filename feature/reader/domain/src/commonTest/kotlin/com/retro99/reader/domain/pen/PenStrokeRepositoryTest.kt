package com.retro99.reader.domain.pen

import com.retro99.database.api.pen.PenStrokeEntity
import com.retro99.database.api.pen.PenStrokesDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class PenStrokeRepositoryTest {

    private class FakeDatabase : PenStrokesDatabase {
        override fun observeChangesForBook(bookUuid: String) = emptyFlow<Unit>()
        val rows = mutableListOf<PenStrokeEntity>()
        override suspend fun forBook(bookUuid: String) = rows.filter { it.bookUuid == bookUuid }.sortedBy { it.createdAt }
        override suspend fun insert(stroke: PenStrokeEntity) {
            rows.removeAll { it.id == stroke.id }
            rows += stroke
        }
        override suspend fun delete(ids: List<String>) { rows.removeAll { it.id in ids } }
        override suspend fun deleteForBook(bookUuid: String) { rows.removeAll { it.bookUuid == bookUuid } }
        val removedBooks = mutableSetOf<String>()
        override suspend fun bookExists(bookUuid: String) = bookUuid !in removedBooks
    }

    private fun stroke(id: String, page: Int = 3, createdAt: Long = 1) =
        PenStroke(id, page, 0xFFE53935, 0.005f, floatArrayOf(0.25f, 0.5f, 0.75f, 0.125f), createdAt)

    @Test
    fun `a stroke written and loaded again is the same stroke`() = runTest {
        val repository = PenStrokeRepository(FakeDatabase())
        repository.apply("book", listOf(PenOp.Insert(stroke("a"))))
        val loaded = repository.load("book").single()
        assertEquals(stroke("a"), loaded)
        assertEquals(3, loaded.page)
        assertEquals(0xFFE53935, loaded.color)
        assertContentEquals(floatArrayOf(0.25f, 0.5f, 0.75f, 0.125f), loaded.points)
    }

    @Test
    fun `deletes and inserts reach the store in order`() = runTest {
        val database = FakeDatabase()
        val repository = PenStrokeRepository(database)
        repository.apply("book", listOf(PenOp.Insert(stroke("a")), PenOp.Insert(stroke("b", createdAt = 2))))
        repository.apply("book", listOf(PenOp.Delete(listOf("a")), PenOp.Insert(stroke("c", createdAt = 3))))
        assertEquals(listOf("b", "c"), repository.load("book").map { it.id })
    }

    @Test
    fun `strokes of another book are not loaded`() = runTest {
        val repository = PenStrokeRepository(FakeDatabase())
        repository.apply("one", listOf(PenOp.Insert(stroke("a"))))
        repository.apply("two", listOf(PenOp.Insert(stroke("b"))))
        assertEquals(listOf("a"), repository.load("one").map { it.id })
    }

    @Test
    fun `a stroke whose bytes were damaged to nothing is dropped on load`() = runTest {
        val database = FakeDatabase()
        database.insert(PenStrokeEntity("bad", "book", 1, 0xFF000000, 0.005, ByteArray(3), 1))
        assertEquals(emptyList(), PenStrokeRepository(database).load("book"))
    }

    @Test
    fun `a book opened again reads what the earlier screen was still writing`() = runTest {
        // Real time: the write runs on another thread, and virtual time would end the flush's wait at once.
        withContext(Dispatchers.Default) {
            val database = object : PenStrokesDatabase by FakeDatabase() {
                val rows = mutableListOf<PenStrokeEntity>()
                override suspend fun forBook(bookUuid: String) = rows.toList()
                override suspend fun insert(stroke: PenStrokeEntity) {
                    withContext(Dispatchers.Default) { delay(80) }
                    rows += stroke
                }
        }
        val repository = PenStrokeRepository(database)
        repository.writer("book").enqueue(listOf(PenOp.Insert(stroke("slow"))))
        // The reader is reopened: a new screen asks for the same book's writer and then loads.
        repository.writer("book")
        assertEquals(listOf("slow"), repository.load("book").map { it.id })
        }
    }

    @Test
    fun `the same book gets the same writer and another book another`() = runTest {
        val repository = PenStrokeRepository(FakeDatabase())
        assertEquals(true, repository.writer("a") === repository.writer("a"))
        assertEquals(false, repository.writer("a") === repository.writer("b"))
    }

    @Test
    fun `a write for a book that was removed stores nothing and drops its queue`() = runTest {
        val database = FakeDatabase()
        val repository = PenStrokeRepository(database)
        val before = repository.writer("gone")
        database.removedBooks += "gone"
        repository.apply("gone", listOf(PenOp.Insert(stroke("a"))))
        assertEquals(emptyList(), database.rows)
        assertEquals(false, before === repository.writer("gone"))
    }

    @Test
    fun `load returns strokes still waiting in the queue when the store failed`() = runTest {
        val database = object : PenStrokesDatabase by FakeDatabase() {
            override suspend fun insert(stroke: PenStrokeEntity) = throw IllegalStateException("locked")
            override suspend fun forBook(bookUuid: String) = emptyList<PenStrokeEntity>()
        }
        val repository = PenStrokeRepository(database)
        repository.writer("book").enqueue(listOf(PenOp.Insert(stroke("a")), PenOp.Insert(stroke("b", createdAt = 2)), PenOp.Delete(listOf("a"))))
        assertEquals(listOf("b"), repository.load("book").map { it.id })
    }

    @Test
    fun `a stroke stored between load reading the queue and the store is not lost`() = runTest {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val stored = mutableListOf<PenStrokeEntity>()
        lateinit var writer: PenWriteQueue
        val database = object : PenStrokesDatabase by FakeDatabase() {
            override suspend fun insert(stroke: PenStrokeEntity) {
                gate.await()
                stored += stroke
            }
            override suspend fun forBook(bookUuid: String): List<PenStrokeEntity> {
                val snapshot = stored.toList()
                // The worker stores the stroke after this read, as the queue lets go of it.
                gate.complete(Unit)
                withContext(Dispatchers.Default) { while (writer.pending().isNotEmpty()) delay(5) }
                return snapshot
            }
        }
        val repository = PenStrokeRepository(database)
        writer = repository.writer("book")
        writer.enqueue(listOf(PenOp.Insert(stroke("a"))))
        assertEquals(listOf("a"), repository.load("book").map { it.id })
    }

    @Test
    fun `a stroke of local-only ink loads as local-only and is written back as local-only`() = runTest {
        val database = FakeDatabase()
        database.rows += PenStrokeEntity("a", "book", 1, 0xFFE53935, 0.005, PenCodec.encode(floatArrayOf(0.25f, 0.5f)), 1, remoteRevision = -1)
        database.rows += PenStrokeEntity("b", "book", 1, 0xFFE53935, 0.005, PenCodec.encode(floatArrayOf(0.25f, 0.5f)), 2, remoteRevision = 3)
        val repository = PenStrokeRepository(database)

        val loaded = repository.load("book").associateBy { it.id }
        assertEquals(true, loaded.getValue("a").localOnly)
        assertEquals(false, loaded.getValue("b").localOnly)

        repository.apply("book", listOf(PenOp.Insert(PenStroke("c", 1, 0xFFE53935, 0.005f, floatArrayOf(0.25f, 0.5f), 3, localOnly = true))))
        assertEquals(-1L, database.rows.single { it.id == "c" }.remoteRevision)
    }
}
