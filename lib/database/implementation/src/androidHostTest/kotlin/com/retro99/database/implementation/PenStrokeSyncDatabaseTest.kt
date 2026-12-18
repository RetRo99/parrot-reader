package com.retro99.database.implementation

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.library.LibraryBookRedirects
import com.retro99.database.api.pen.PEN_STROKE_CAP_REFUSED
import com.retro99.database.api.pen.PenStrokeEntity
import com.retro99.database.api.pen.PenStrokeOutbox
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.implementation.dao.library.deleteBookFromDeviceRows
import com.retro99.database.implementation.dao.library.mergeLibraryBookRows
import com.retro99.database.implementation.dao.library.upsertLibraryBookRow
import com.retro99.database.implementation.dao.pen.PenStrokesSqlDelightDao
import com.retro99.database.implementation.dao.sync.enqueue
import com.retro99.database.implementation.dao.sync.toEntry
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pen strokes and Parrot Cloud (migration 65): what a stroke queues, and what a pulled stroke may change. */
class PenStrokeSyncDatabaseTest {

    private fun stroke(id: String, book: String = "b1", createdAt: Long = 1) =
        PenStrokeEntity(id, book, 1, 0xFFE53935, 0.004, ByteArray(8) { it.toByte() }, createdAt)

    private fun libraryBook(id: String, remoteRevision: Long? = 1, deletedAt: String? = null) = LibraryBookEntity(
        libraryBookId = id,
        title = "Book $id",
        addedAt = "2026-11-18T00:00:00Z",
        remoteRevision = remoteRevision,
        deletedAt = deletedAt,
    )

    private fun <T> withDatabase(block: suspend (SqlDriver, AppDatabase, PenStrokesSqlDelightDao) -> T): T {
        val file = File.createTempFile("pen-sync", ".db").apply { deleteOnExit() }
        val driver = JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}")
        AppDatabase.Schema.create(driver)
        val manager = DatabaseManager(
            userRegistry = NoProfiles,
            driverFactory = object : SqlDriverFactory {
                override fun createDriver(userId: String): SqlDriver = driver
                override fun deleteUserDatabase(userId: String): Boolean = true
            },
        )
        return try {
            runBlocking {
                manager.withProfile(UserRegistry.DEFAULT_USER_ID) { block(driver, AppDatabase(driver), PenStrokesSqlDelightDao(manager)) }
            }
        } finally {
            runBlocking { manager.close() }
            driver.close()
        }
    }

    private fun outbox(database: AppDatabase) =
        database.syncOutboxQueries.getAllMutations().executeAsList().map { it.toEntry() }
            .filter { it.entityType == SyncOutboxEntry.ENTITY_TYPE_PEN_STROKE }

    private fun queueUpsert(database: AppDatabase, id: String) {
        database.syncOutboxQueries.enqueue(
            SyncOutboxEntry.new(SyncOutboxEntry.ENTITY_TYPE_PEN_STROKE, id, SyncOutboxEntry.OPERATION_UPSERT, PenStrokeOutbox.upsertPayload(id)),
        )
    }

    private fun queueDelete(database: AppDatabase, id: String, book: String = "b1") {
        database.syncOutboxQueries.enqueue(
            SyncOutboxEntry.new(SyncOutboxEntry.ENTITY_TYPE_PEN_STROKE, id, SyncOutboxEntry.OPERATION_DELETE, PenStrokeOutbox.deletePayload(id, book)),
        )
    }

    @Test
    fun `a stroke on a library book is unsynced until Parrot Cloud acknowledges it`() {
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("b1", remoteRevision = null))
            dao.insert(stroke("s1"))
            dao.insert(stroke("s2"))

            assertEquals(listOf("s1", "s2"), dao.unsyncedIds(10).sorted())
            dao.markSynced("s1", 1)

            assertEquals(listOf("s2"), dao.unsyncedIds(10))
            assertEquals(1L, dao.get("s1")?.remoteRevision)
            assertNull(dao.get("s2")?.remoteRevision)
        }
    }

    @Test
    fun `unsynced strokes are limited and leave out server books deleted books and strokes already queued`() {
        withDatabase { driver, database, dao ->
            database.upsertLibraryBookRow(libraryBook("b1"))
            database.upsertLibraryBookRow(libraryBook("dead", deletedAt = "2026-11-18T01:00:00Z"))
            driver.execute(null, "INSERT INTO books(uuid, server_id, id, title) VALUES ('srv', 'server', 1, 'Book')", 0)
            dao.insert(stroke("a", "b1"))
            dao.insert(stroke("b", "b1"))
            dao.insert(stroke("queued", "b1"))
            dao.insert(stroke("on-dead", "dead"))
            dao.insert(stroke("on-server", "srv"))
            queueUpsert(database, "queued")

            assertEquals(listOf("a", "b"), dao.unsyncedIds(10).sorted())
            assertEquals(1, dao.unsyncedIds(1).size)
        }
    }

    @Test
    fun `erasing a stroke Parrot Cloud has queues a delete with the book key`() {
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("b1"))
            dao.insert(stroke("s1"))
            dao.markSynced("s1", 1)

            dao.delete(listOf("s1"))

            assertTrue(dao.forBook("b1").isEmpty())
            val queued = outbox(database).single()
            assertEquals("s1", queued.entityId)
            assertEquals(SyncOutboxEntry.OPERATION_DELETE, queued.operation)
            assertEquals(PenStrokeOutbox.deletePayload("s1", "b1"), queued.payload)
        }
    }

    @Test
    fun `erasing a stroke Parrot Cloud never saw queues nothing`() {
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("b1"))
            dao.insert(stroke("s1"))

            dao.delete(listOf("s1"))

            assertTrue(outbox(database).isEmpty())
        }
    }

    @Test
    fun `erasing a stroke whose upload is still queued replaces the upload with a delete`() {
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("b1"))
            dao.insert(stroke("s1"))
            queueUpsert(database, "s1")

            dao.delete(listOf("s1"))

            val queued = outbox(database).single()
            assertEquals(SyncOutboxEntry.OPERATION_DELETE, queued.operation)
        }
    }

    @Test
    fun `erasing a stroke the server refused for good queues nothing`() {
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("b1"))
            dao.insert(stroke("big"))
            dao.markSynced("big", 0)

            dao.delete(listOf("big"))

            assertTrue(outbox(database).isEmpty())
        }
    }

    @Test
    fun `erasing a stroke of a server book queues nothing`() {
        withDatabase { driver, database, dao ->
            driver.execute(null, "INSERT INTO books(uuid, server_id, id, title) VALUES ('srv', 'server', 1, 'Book')", 0)
            dao.insert(stroke("s1", "srv"))
            dao.markSynced("s1", 3)

            dao.delete(listOf("s1"))

            assertTrue(outbox(database).isEmpty())
        }
    }

    @Test
    fun `a book Parrot Cloud deletes account wide loses its strokes and queues a delete for those Parrot Cloud has`() {
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("b1"))
            dao.insert(stroke("synced"))
            dao.insert(stroke("local-only"))
            dao.insert(stroke("other-book", "b2"))
            dao.markSynced("synced", 4)

            database.upsertLibraryBookRow(libraryBook("b1", remoteRevision = 2, deletedAt = "2026-11-18T01:00:00Z"))

            assertTrue(dao.forBook("b1").isEmpty())
            assertEquals(listOf("other-book"), dao.forBook("b2").map { it.id })
            assertEquals(listOf("synced"), outbox(database).map { it.entityId })
        }
    }

    @Test
    fun `a book removed from the device while Parrot Cloud keeps it keeps its strokes and queues nothing`() {
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("b1"))
            dao.insert(stroke("s1"))
            dao.markSynced("s1", 1)

            database.deleteBookFromDeviceRows("b1")

            assertEquals(listOf("s1"), dao.forBook("b1").map { it.id })
            assertTrue(outbox(database).isEmpty())
        }
    }

    @Test
    fun `a pulled stroke is stored with its bytes and revision and is not unsynced`() {
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("b1"))

            dao.applyRemote(stroke("remote", createdAt = 9), revision = 1)

            val stored = dao.forBook("b1").single()
            assertEquals("remote", stored.id)
            assertContentEquals(ByteArray(8) { it.toByte() }, stored.points)
            assertEquals(1L, dao.get("remote")?.remoteRevision)
            assertTrue(dao.unsyncedIds(10).isEmpty())
            assertTrue(outbox(database).isEmpty())
        }
    }

    @Test
    fun `a pulled stroke this phone already has is not doubled and takes the revision`() {
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("b1"))
            dao.insert(stroke("s1"))

            dao.applyRemote(stroke("s1"), revision = 1)

            assertEquals(1, dao.forBook("b1").size)
            assertEquals(1L, dao.get("s1")?.remoteRevision)
        }
    }

    @Test
    fun `a pulled stroke for a book this phone has not downloaded yet is kept for it`() {
        withDatabase { _, _, dao ->
            dao.applyRemote(stroke("s1", "not-here"), revision = 1)

            assertEquals(listOf("s1"), dao.forBook("not-here").map { it.id })
        }
    }

    @Test
    fun `a pulled stroke this phone erased and has a delete queued for does not come back`() {
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("b1"))
            queueDelete(database, "gone")

            dao.applyRemote(stroke("gone"), revision = 1)

            assertTrue(dao.forBook("b1").isEmpty())
        }
    }

    @Test
    fun `a pulled stroke of a book Parrot Cloud deleted account wide is not stored`() {
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("b1", remoteRevision = 2, deletedAt = "2026-11-18T01:00:00Z"))

            dao.applyRemote(stroke("late"), revision = 1)

            assertTrue(dao.forBook("b1").isEmpty())
        }
    }

    @Test
    fun `a pulled stroke of a book merged away on this phone is not stored under the dead book id`() {
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("from", remoteRevision = null))
            database.upsertLibraryBookRow(libraryBook("into", remoteRevision = null))
            try {
                database.mergeLibraryBookRows(fromId = "from", intoId = "into")

                dao.applyRemote(stroke("late", "from"), revision = 1)

                assertTrue(dao.forBook("from").isEmpty())
            } finally {
                LibraryBookRedirects.clear()
            }
        }
    }

    @Test
    fun `a pulled delete removes the stroke and queues nothing`() {
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("b1"))
            dao.insert(stroke("s1"))
            dao.insert(stroke("s2"))
            dao.markSynced("s1", 1)

            dao.applyRemoteDelete("s1")
            dao.applyRemoteDelete("never-here")

            assertEquals(listOf("s2"), dao.forBook("b1").map { it.id })
            assertTrue(outbox(database).isEmpty())
        }
    }

    // --- Round 2, item 2: a library merge re-keys the strokes Parrot Cloud already has ---

    @Test
    fun `merging library books re-keys a stroke Parrot Cloud has by deleting its id under the old key and drawing it again under the survivor`() {
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("from", remoteRevision = null))
            database.upsertLibraryBookRow(libraryBook("into", remoteRevision = null))
            dao.insert(stroke("synced", "from", createdAt = 5))
            dao.markSynced("synced", 3)

            database.mergeLibraryBookRows(fromId = "from", intoId = "into")

            assertTrue(dao.forBook("from").isEmpty())
            val moved = dao.forBook("into").single()
            assertTrue(moved.id != "synced", "ids never change on the server, so the survivor's copy is a new stroke")
            assertNull(moved.remoteRevision, "unsynced: it uploads under library:into")
            assertEquals(5, moved.createdAt)
            assertContentEquals(ByteArray(8) { it.toByte() }, moved.points)
            val queued = outbox(database).single()
            assertEquals("synced", queued.entityId)
            assertEquals(SyncOutboxEntry.OPERATION_DELETE, queued.operation)
            assertEquals(PenStrokeOutbox.deletePayload("synced", "from"), queued.payload, "the delete names the key the server has it under")
        }
    }

    @Test
    fun `merging library books treats a stroke with a queued upload like one Parrot Cloud has`() {
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("from", remoteRevision = null))
            database.upsertLibraryBookRow(libraryBook("into", remoteRevision = null))
            dao.insert(stroke("queued", "from"))
            queueUpsert(database, "queued")

            database.mergeLibraryBookRows(fromId = "from", intoId = "into")

            assertEquals(listOf(SyncOutboxEntry.OPERATION_DELETE), outbox(database).map { it.operation })
            assertTrue(dao.forBook("into").single().id != "queued")
        }
    }

    @Test
    fun `merging library books keeps the id of a stroke Parrot Cloud never saw and retries one it refused`() {
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("from", remoteRevision = null))
            database.upsertLibraryBookRow(libraryBook("into", remoteRevision = null))
            dao.insert(stroke("local", "from", createdAt = 1))
            dao.insert(stroke("refused", "from", createdAt = 2))
            dao.markSynced("refused", 0)

            database.mergeLibraryBookRows(fromId = "from", intoId = "into")

            assertEquals(listOf("local", "refused"), dao.forBook("into").map { it.id })
            assertEquals(listOf<Long?>(null, null), dao.forBook("into").map { it.remoteRevision }, "a refusal belonged to the old book")
            assertTrue(outbox(database).isEmpty())
        }
    }

    @Test
    fun `two phones that added the same PDF independently end with the ink under one book after the merge`() {
        // Phone A's copy is "a-book", phone B's is "b-book"; each drew before the books synced, so Parrot Cloud holds
        // the strokes under both keys. The books then turn out to be one file and A's merges into B's.
        val cloud = MiniPenCloud()
        val dbA = phoneDatabase()
        val dbB = phoneDatabase()
        val daoA = PenStrokesSqlDelightDao(FixedDatabaseAccess { dbA })
        val daoB = PenStrokesSqlDelightDao(FixedDatabaseAccess { dbB })
        runBlocking {
            dbA.upsertLibraryBookRow(libraryBook("a-book", remoteRevision = null))
            dbB.upsertLibraryBookRow(libraryBook("b-book", remoteRevision = null))
            daoA.insert(stroke("a1", "a-book", createdAt = 1))
            daoB.insert(stroke("b1", "b-book", createdAt = 2))
            cloud.sync(dbA, daoA)
            cloud.sync(dbB, daoB)
            assertEquals(setOf("library:a-book", "library:b-book"), cloud.liveKeys())

            // The books reach Parrot Cloud, which calls A's a duplicate of B's: A merges.
            dbA.upsertLibraryBookRow(libraryBook("b-book", remoteRevision = 1))
            dbA.mergeLibraryBookRows(fromId = "a-book", intoId = "b-book")
            repeat(2) {
                cloud.sync(dbA, daoA)
                cloud.sync(dbB, daoB)
            }

            assertEquals(setOf("library:b-book"), cloud.liveKeys(), "nothing is left under the dead book's key")
            assertEquals(2, cloud.live.size)
            assertEquals(listOf(1L, 2L), daoA.forBook("b-book").map { it.createdAt })
            assertEquals(listOf(1L, 2L), daoB.forBook("b-book").map { it.createdAt }, "B sees both strokes on its book")
            assertTrue(daoB.forBook("a-book").isEmpty(), "and none under the dead book")
            assertTrue(daoA.forBook("a-book").isEmpty())
        }
    }

    /** A phone's own database, apart from every other (the profile session of [withDatabase] is shared by nested calls). */
    private fun phoneDatabase(): AppDatabase {
        val file = File.createTempFile("pen-phone", ".db").apply { deleteOnExit() }
        val driver = JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}")
        AppDatabase.Schema.create(driver)
        return AppDatabase(driver)
    }

    /** Parrot Cloud as push_pen_strokes keeps it (the SQL is tested by pen_strokes_test.sql): strokes by id, a delete is final. */
    private class MiniPenCloud {
        class Row(val key: String, val stroke: PenStrokeEntity)

        val live = linkedMapOf<String, Row>()
        val tombstones = linkedSetOf<String>()
        private val seen = HashMap<AppDatabase, MutableSet<String>>()

        fun liveKeys() = live.values.map { it.key }.toSet()

        /** One pass of a phone: queue unsynced strokes, push the outbox, pull what it has not seen. */
        suspend fun sync(database: AppDatabase, dao: PenStrokesSqlDelightDao) {
            dao.unsyncedIds(500).forEach { id ->
                database.syncOutboxQueries.enqueue(
                    SyncOutboxEntry.new(SyncOutboxEntry.ENTITY_TYPE_PEN_STROKE, id, SyncOutboxEntry.OPERATION_UPSERT, PenStrokeOutbox.upsertPayload(id)),
                )
            }
            database.syncOutboxQueries.getAllMutations().executeAsList().map { it.toEntry() }
                .filter { it.entityType == SyncOutboxEntry.ENTITY_TYPE_PEN_STROKE }
                .forEach { entry ->
                    val id = entry.entityId
                    if (entry.operation == SyncOutboxEntry.OPERATION_DELETE) {
                        live.remove(id)
                        tombstones += id
                    } else {
                        val stroke = dao.get(id)
                        when {
                            stroke == null -> Unit
                            id in tombstones -> dao.applyRemoteDelete(id)
                            else -> {
                                live.getOrPut(id) { Row(PenStrokeOutbox.bookKey(stroke.bookUuid), stroke) }
                                dao.markSynced(id, 1)
                            }
                        }
                    }
                    database.syncOutboxQueries.deleteMutation(entry.mutationId)
                }
            val known = seen.getOrPut(database) { mutableSetOf() }
            live.forEach { (id, row) ->
                if (known.add(id)) dao.applyRemote(row.stroke.onBook(row.key.removePrefix("library:")), 1)
            }
            tombstones.forEach { id -> dao.applyRemoteDelete(id) }
        }
    }


    // --- Round 2, item 3: one account's ink never uploads to another ---

    @Test
    fun `the first account to sync takes the ink already on the phone and uploads it once`() {
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("b1"))
            dao.insert(stroke("old"))

            dao.adoptAccount("account-a")
            dao.adoptAccount("account-a")

            assertEquals(listOf("old"), dao.unsyncedIds(10))
        }
    }

    @Test
    fun `after the synced account is deleted its ink stays on the phone and never uploads to the next account`() {
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("b1"))
            dao.insert(stroke("synced"))
            dao.insert(stroke("queued"))
            dao.adoptAccount("account-a")
            dao.markSynced("synced", 3)
            queueUpsert(database, "queued")
            queueDelete(database, "gone")

            dao.releaseInk()
            dao.adoptAccount("account-b")

            assertTrue(dao.unsyncedIds(10).isEmpty(), "none of A's ink is queued for B")
            assertTrue(outbox(database).isEmpty())
            assertEquals(listOf<Long?>(-1, -1), dao.forBook("b1").sortedBy { it.id }.map { it.remoteRevision }, "still drawn here, local only")
            assertEquals(2, dao.refusedCount(), "counted as kept on this phone only")
            dao.markSynced("synced", 9)
            assertEquals(-1L, dao.get("synced")?.remoteRevision, "a cloud answer cannot claim it either")
        }
    }

    @Test
    fun `a stroke refused at the storage cap is counted and queued again only by the launch requeue`() {
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("b1"))
            dao.insert(stroke("capped"))
            dao.insert(stroke("refused-for-good"))
            dao.insert(stroke("other-account"))
            dao.insert(stroke("synced"))
            dao.markSynced("capped", PEN_STROKE_CAP_REFUSED)
            dao.markSynced("refused-for-good", 0)
            dao.markSynced("other-account", -1)
            dao.markSynced("synced", 4)

            assertEquals(listOf("capped"), dao.forBook("b1").filter { it.remoteRevision == PEN_STROKE_CAP_REFUSED }.map { it.id })
            assertEquals(3, dao.refusedCount(), "kept on this phone only while refused")
            assertTrue(dao.unsyncedIds(10).isEmpty(), "passes do not retry it")

            dao.requeueCapRefused()

            assertEquals(listOf("capped"), dao.unsyncedIds(10))
            assertEquals(2, dao.refusedCount())
            assertEquals(0L, dao.get("refused-for-good")?.remoteRevision)
            assertEquals(-1L, dao.get("other-account")?.remoteRevision)
            assertEquals(4L, dao.get("synced")?.remoteRevision)
        }
    }

    @Test
    fun `another account taking over leaves the first account's ink on the phone only`() {
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("b1"))
            dao.insert(stroke("synced"))
            dao.insert(stroke("unsynced"))
            dao.insert(stroke("queued"))
            dao.markSynced("synced", 3)
            queueUpsert(database, "queued")
            queueDelete(database, "erased")
            dao.adoptAccount("account-a")

            dao.adoptAccount("account-b")

            assertTrue(dao.unsyncedIds(10).isEmpty(), "none of A's ink uploads under B")
            assertEquals(listOf<Long?>(-1, -1, -1), dao.forBook("b1").sortedBy { it.id }.map { it.remoteRevision }.let { listOf(it[0], it[1], it[2]) })
            assertEquals(listOf("erased"), outbox(database).map { it.entityId }, "only A's erase is retained")
            assertTrue(database.syncOutboxQueries.getPendingIncludingUnassigned("account-b").executeAsList().isEmpty())
            dao.delete(listOf("synced"))
            assertTrue(database.syncOutboxQueries.getPendingIncludingUnassigned("account-b").executeAsList().isEmpty(), "an erase of A's ink tells B nothing")
            assertEquals(listOf("queued", "unsynced"), dao.forBook("b1").map { it.id }.sorted())
        }
    }

    @Test
    fun `ink drawn after another account took over uploads under that account`() {
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("b1"))
            dao.insert(stroke("a-ink"))
            dao.adoptAccount("account-a")
            dao.adoptAccount("account-b")

            dao.insert(stroke("b-ink", createdAt = 9))
            dao.adoptAccount("account-b")

            assertEquals(listOf("b-ink"), dao.unsyncedIds(10))
        }
    }

    @Test
    fun `going back to the first account does not release the ink drawn for the second`() {
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("b1"))
            dao.adoptAccount("account-a")
            dao.adoptAccount("account-b")
            dao.insert(stroke("b-ink"))

            dao.adoptAccount("account-a")

            assertTrue(dao.unsyncedIds(10).isEmpty())
        }
    }

    // --- Round 2, item 4: ink Parrot Cloud refused for good is counted, so the user can be told ---

    @Test
    fun `ink left from another account is counted as staying only on this phone`() {
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("b1"))
            dao.insert(stroke("first-account"))
            dao.adoptAccount("account-a")
            dao.adoptAccount("account-b")
            dao.insert(stroke("second-account", createdAt = 9))

            assertEquals(1, dao.refusedCount())
        }
    }

    @Test
    fun `the strokes Parrot Cloud refused for good are counted and nothing else is`() {
        withDatabase { driver, database, dao ->
            database.upsertLibraryBookRow(libraryBook("b1"))
            driver.execute(null, "INSERT INTO books(uuid, server_id, id, title) VALUES ('srv', 'server', 1, 'Book')", 0)
            dao.insert(stroke("refused-1"))
            dao.insert(stroke("refused-2"))
            dao.insert(stroke("unsynced"))
            dao.insert(stroke("synced"))
            dao.insert(stroke("other-account"))
            dao.insert(stroke("server-book", "srv"))
            dao.markSynced("refused-1", 0)
            dao.markSynced("refused-2", 0)
            dao.markSynced("synced", 4)
            dao.markSynced("other-account", -1)

            assertEquals(3, dao.refusedCount(), "two refused and one of another account")

            dao.delete(listOf("refused-1"))
            assertEquals(2, dao.refusedCount(), "an erased stroke is no longer waiting for room")
        }
    }

    @Test
    fun `the migration adds the revision column and leaves existing strokes unsynced`() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            executeScript(driver, readResource("v28_schema.sql"))
            AppDatabase.Schema.migrate(driver, oldVersion = 28, newVersion = 64)
            driver.execute(
                null,
                "INSERT INTO pen_strokes(id, book_uuid, page, color, width, points, created_at) VALUES ('old', 'b1', 2, 1, 0.01, x'0102', 5)",
                0,
            )

            AppDatabase.Schema.migrate(driver, oldVersion = 64, AppDatabase.Schema.version)

            val revisions = driver.executeQuery(
                null,
                "SELECT remote_revision FROM pen_strokes WHERE id = 'old'",
                { cursor ->
                    val rows = mutableListOf<Long?>()
                    while (cursor.next().value) rows += cursor.getLong(0)
                    QueryResult.Value(rows)
                },
                0,
            ).value
            assertEquals(listOf<Long?>(null), revisions)
        } finally {
            driver.close()
        }
    }

    // --- Round 3, item A: signing out clears the sync checkpoints, and the ink's owner must outlive that ---

    @Test
    fun `signing out does not make the next account the first one so it takes none of the old ink`() {
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("b1"))
            dao.insert(stroke("synced"))
            dao.insert(stroke("unsynced"))
            dao.markSynced("synced", 3)
            dao.adoptAccount("account-a")

            // LogoutUseCase.logoutAll -> DatabaseCleaner -> SyncCheckpointDatabase.clearAllData -> deleteAllCheckpoints.
            database.syncCheckpointQueries.deleteAllCheckpoints()
            dao.adoptAccount("account-b")

            assertTrue(dao.unsyncedIds(10).isEmpty(), "none of account A's ink uploads under account B")
            assertEquals(listOf<Long?>(-1, -1), dao.forBook("b1").map { it.remoteRevision })
        }
    }

    // --- Round 3, item E: a profile that upgraded with ink and no marker ---

    @Test
    fun `a profile that upgraded with strokes and no owner marker gives them to the account that syncs first`() {
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("b1"))
            dao.insert(stroke("old-1", createdAt = 1))
            dao.insert(stroke("old-2", createdAt = 2))

            dao.adoptAccount("account-a")

            assertEquals(listOf("old-1", "old-2"), dao.unsyncedIds(10), "the user's own ink on their own phone uploads once")
            assertEquals(listOf<Long?>(null, null), dao.forBook("b1").map { it.remoteRevision })
        }
    }

    // --- Round 3, item C: a restored local-only stroke stays local-only ---

    @Test
    fun `a stroke written as local-only keeps that status and never uploads`() {
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("b1"))

            dao.insert(PenStrokeEntity("restored", "b1", 1, 0xFFE53935, 0.004, ByteArray(8), 1, remoteRevision = -1))

            assertEquals(-1L, dao.get("restored")?.remoteRevision)
            assertTrue(dao.unsyncedIds(10).isEmpty())
        }
    }

    // --- Round 3, item D: the merge re-key gives the same new id on every phone, and is all or nothing ---

    @Test
    fun `merging gives a stroke Parrot Cloud has the same new id on every phone`() {
        val ids = (1..2).map {
            val database = phoneDatabase()
            val dao = PenStrokesSqlDelightDao(FixedDatabaseAccess { database })
            runBlocking {
                database.upsertLibraryBookRow(libraryBook("from", remoteRevision = null))
                database.upsertLibraryBookRow(libraryBook("into", remoteRevision = null))
                dao.insert(stroke("synced", "from", createdAt = 5))
                dao.markSynced("synced", 3)
                database.mergeLibraryBookRows(fromId = "from", intoId = "into")
                dao.forBook("into").single().id
            }
        }

        assertEquals(ids[0], ids[1])
        assertTrue(ids[0] != "synced")
    }

    @Test
    fun `two phones that both hold the synced strokes and both merge end with one copy`() {
        val cloud = MiniPenCloud()
        val dbA = phoneDatabase()
        val dbB = phoneDatabase()
        val daoA = PenStrokesSqlDelightDao(FixedDatabaseAccess { dbA })
        val daoB = PenStrokesSqlDelightDao(FixedDatabaseAccess { dbB })
        runBlocking {
            listOf(dbA, dbB).forEach { db ->
                db.upsertLibraryBookRow(libraryBook("from"))
                db.upsertLibraryBookRow(libraryBook("into"))
            }
            daoA.insert(stroke("s1", "from", createdAt = 1))
            daoA.insert(stroke("s2", "from", createdAt = 2))
            cloud.sync(dbA, daoA)
            cloud.sync(dbB, daoB)
            assertEquals(2, daoB.forBook("from").size, "B has the synced strokes")

            dbA.mergeLibraryBookRows(fromId = "from", intoId = "into")
            dbB.mergeLibraryBookRows(fromId = "from", intoId = "into")
            repeat(2) {
                cloud.sync(dbA, daoA)
                cloud.sync(dbB, daoB)
            }

            assertEquals(2, cloud.live.size, "one copy of each stroke on the server")
            assertEquals(setOf("library:into"), cloud.liveKeys())
            assertEquals(listOf(1L, 2L), daoA.forBook("into").map { it.createdAt })
            assertEquals(listOf(1L, 2L), daoB.forBook("into").map { it.createdAt })
            assertEquals(daoA.forBook("into").map { it.id }, daoB.forBook("into").map { it.id })
            assertTrue(daoA.forBook("from").isEmpty() && daoB.forBook("from").isEmpty())
        }
    }

    @Test
    fun `a merge that fails half way changes nothing and the next merge finishes it`() {
        withDatabase { driver, database, dao ->
            database.upsertLibraryBookRow(libraryBook("from", remoteRevision = null))
            database.upsertLibraryBookRow(libraryBook("into", remoteRevision = null))
            dao.insert(stroke("synced", "from", createdAt = 5))
            dao.markSynced("synced", 3)
            // The crash: the re-keyed stroke cannot be written, after its old id was deleted and queued.
            driver.execute(null, "CREATE TRIGGER pen_crash BEFORE INSERT ON pen_strokes WHEN NEW.book_uuid = 'into' BEGIN SELECT RAISE(ABORT, 'crash'); END", 0)

            assertFailsWith<Exception> { database.mergeLibraryBookRows(fromId = "from", intoId = "into") }

            assertEquals(listOf("synced"), dao.forBook("from").map { it.id }, "the stroke is where it was")
            assertEquals(3L, dao.get("synced")?.remoteRevision)
            assertTrue(dao.forBook("into").isEmpty())
            assertTrue(outbox(database).isEmpty(), "no delete was left queued without its new stroke")

            driver.execute(null, "DROP TRIGGER pen_crash", 0)
            database.mergeLibraryBookRows(fromId = "from", intoId = "into")

            assertTrue(dao.forBook("from").isEmpty())
            assertEquals(1, dao.forBook("into").size)
            assertEquals(listOf(SyncOutboxEntry.OPERATION_DELETE), outbox(database).map { it.operation })
        }
    }

    // --- Round 4, item 1: the merge id comes from the ink and the surviving book, not from the merge path ---

    @Test
    fun `a chained merge on one phone and the direct merge on another end with one copy on the server`() {
        listOf(false, true).forEach { syncBetweenMerges ->
            val cloud = MiniPenCloud()
            val dbA = phoneDatabase()
            val dbB = phoneDatabase()
            val daoA = PenStrokesSqlDelightDao(FixedDatabaseAccess { dbA })
            val daoB = PenStrokesSqlDelightDao(FixedDatabaseAccess { dbB })
            runBlocking {
                listOf(dbA, dbB).forEach { db -> listOf("book-a", "book-b", "book-c").forEach { db.upsertLibraryBookRow(libraryBook(it)) } }
                daoA.insert(stroke("s1", "book-a", createdAt = 1))
                cloud.sync(dbA, daoA)
                cloud.sync(dbB, daoB)

                dbA.mergeLibraryBookRows(fromId = "book-a", intoId = "book-b")
                if (syncBetweenMerges) cloud.sync(dbA, daoA)
                dbA.mergeLibraryBookRows(fromId = "book-b", intoId = "book-c")
                dbB.mergeLibraryBookRows(fromId = "book-a", intoId = "book-c")
                repeat(3) {
                    cloud.sync(dbA, daoA)
                    cloud.sync(dbB, daoB)
                }

                assertEquals(1, cloud.live.size, "one copy on the server (synced between merges: $syncBetweenMerges)")
                assertEquals(setOf("library:book-c"), cloud.liveKeys())
                assertEquals(daoA.forBook("book-c").map { it.id }, daoB.forBook("book-c").map { it.id })
                assertEquals(1, daoA.forBook("book-c").size)
                assertEquals(1, daoB.forBook("book-c").size)
            }
        }
    }

    @Test
    fun `an existing row with the old scheme id but other data keeps both strokes through a merge`() {
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("from", remoteRevision = null))
            database.upsertLibraryBookRow(libraryBook("into", remoteRevision = null))
            dao.insert(stroke("synced", "from", createdAt = 5))
            dao.markSynced("synced", 3)
            val oldSchemeId = com.retro99.base.book.BookFingerprintId.uuidV5(
                com.retro99.base.book.BookFingerprintId.PARROT_BOOKS, "pen-stroke:synced:into",
            )
            dao.insert(PenStrokeEntity(oldSchemeId, "into", 2, 0xFF000000, 0.01, ByteArray(4) { 9 }, 77))

            database.mergeLibraryBookRows(fromId = "from", intoId = "into")

            val into = dao.forBook("into")
            assertEquals(2, into.size, "the moved stroke does not vanish behind a row with another stroke's data")
            val other = into.single { it.id == oldSchemeId }
            assertEquals(77, other.createdAt)
            assertContentEquals(ByteArray(4) { 9 }, other.points)
        }
    }

    @Test
    fun `two phones that drew the same ink on their own collapse to one stroke after both merge`() {
        val cloud = MiniPenCloud()
        val dbA = phoneDatabase()
        val dbB = phoneDatabase()
        val daoA = PenStrokesSqlDelightDao(FixedDatabaseAccess { dbA })
        val daoB = PenStrokesSqlDelightDao(FixedDatabaseAccess { dbB })
        runBlocking {
            listOf(dbA, dbB).forEach { db ->
                db.upsertLibraryBookRow(libraryBook("from"))
                db.upsertLibraryBookRow(libraryBook("into"))
            }
            daoA.insert(stroke("a-own", "from", createdAt = 4))
            daoB.insert(stroke("b-own", "from", createdAt = 4))
            cloud.sync(dbA, daoA)
            cloud.sync(dbB, daoB)

            dbA.mergeLibraryBookRows(fromId = "from", intoId = "into")
            dbB.mergeLibraryBookRows(fromId = "from", intoId = "into")
            repeat(3) {
                cloud.sync(dbA, daoA)
                cloud.sync(dbB, daoB)
            }

            assertEquals(1, cloud.live.size, "identical ink under the same book is one stroke")
            assertEquals(1, daoA.forBook("into").size)
            assertEquals(1, daoB.forBook("into").size)
        }
    }

    // --- Round 4, item 3: an erase queued offline survives sign-out for the same account only ---

    /** What LogoutUseCase.logoutAll does to the pen strokes' tables: the checkpoints and the whole outbox are cleared. */
    private fun signOut(database: AppDatabase) {
        database.syncCheckpointQueries.deleteAllCheckpoints()
        database.syncOutboxQueries.deleteAllMutations()
    }

    @Test
    fun `an erase queued offline still reaches the server after sign out and sign in as the same account`() {
        val cloud = MiniPenCloud()
        val dbA = phoneDatabase()
        val dbB = phoneDatabase()
        val daoA = PenStrokesSqlDelightDao(FixedDatabaseAccess { dbA })
        val daoB = PenStrokesSqlDelightDao(FixedDatabaseAccess { dbB })
        runBlocking {
            dbA.upsertLibraryBookRow(libraryBook("b1"))
            dbB.upsertLibraryBookRow(libraryBook("b1"))
            daoA.adoptAccount("account-a")
            daoB.adoptAccount("account-a")
            daoA.insert(stroke("kept", createdAt = 1))
            daoA.insert(stroke("erased", createdAt = 2))
            cloud.sync(dbA, daoA)
            cloud.sync(dbB, daoB)
            assertEquals(2, daoB.forBook("b1").size)

            // Offline: the erase is only in the outbox. Then the user signs out and in again as the same account.
            daoA.delete(listOf("erased"))
            signOut(dbA)
            daoA.adoptAccount("account-a")
            repeat(2) {
                cloud.sync(dbA, daoA)
                cloud.sync(dbB, daoB)
            }

            assertEquals(listOf("kept"), cloud.live.keys.toList(), "the erase went out")
            assertEquals(listOf("kept"), daoA.forBook("b1").map { it.id }, "the stroke does not come back on A")
            assertEquals(listOf("kept"), daoB.forBook("b1").map { it.id }, "and goes from B")
        }
    }

    @Test
    fun `an erase queued before sign out is never sent for another account`() {
        val dbA = phoneDatabase()
        val daoA = PenStrokesSqlDelightDao(FixedDatabaseAccess { dbA })
        runBlocking {
            dbA.upsertLibraryBookRow(libraryBook("b1"))
            daoA.adoptAccount("account-a")
            daoA.insert(stroke("erased", createdAt = 2))
            daoA.markSynced("erased", 1)
            daoA.delete(listOf("erased"))
            signOut(dbA)

            daoA.adoptAccount("account-b")

            assertTrue(dbA.syncOutboxQueries.getPendingIncludingUnassigned("account-b").executeAsList().isEmpty(), "account B's server must not hear account A's erase")
        }
    }

    @Test
    fun `an offline erase is sent when its owner returns after another account signs in`() {
        val cloud = MiniPenCloud()
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("b1"))
            dao.adoptAccount("account-a")
            dao.insert(stroke("erased"))
            cloud.sync(database, dao)
            assertEquals(setOf("erased"), cloud.live.keys)

            dao.delete(listOf("erased"))
            signOut(database)
            dao.adoptAccount("account-b")
            database.syncOutboxQueries.bindUnassignedMutations("account-b")
            assertTrue(database.syncOutboxQueries.getPendingMutations("account-b").executeAsList().isEmpty())
            assertTrue(dao.forBook("b1").isEmpty())

            // The same stroke ID under B must not be suppressed by A's erase or consume it.
            dao.applyRemote(stroke("erased"), revision = 1)
            assertEquals(listOf("erased"), dao.forBook("b1").map { it.id })
            dao.applyRemoteDelete("erased")

            signOut(database)
            dao.adoptAccount("account-a")
            database.syncOutboxQueries.bindUnassignedMutations("account-a")
            assertEquals(
                listOf("erased"),
                database.syncOutboxQueries.getPendingMutations("account-a").executeAsList().map { it.entity_id },
            )
            dao.applyRemote(stroke("erased"), revision = 1)
            assertTrue(dao.forBook("b1").isEmpty(), "A's pending erase still suppresses its own incoming stroke")
            cloud.sync(database, dao)
            assertEquals(setOf("erased"), cloud.tombstones)
            assertTrue(dao.forBook("b1").isEmpty())
        }
    }

    @Test
    fun `sending saved erases for A keeps the local ink from B with matching stroke ids`() {
        val cloudA = MiniPenCloud()
        withDatabase { _, database, dao ->
            database.upsertLibraryBookRow(libraryBook("b1"))
            dao.adoptAccount("account-a")
            dao.insert(stroke("pulled", createdAt = 1))
            dao.insert(stroke("tombstone-only", createdAt = 2))
            cloudA.sync(database, dao)
            assertEquals(setOf("pulled", "tombstone-only"), cloudA.live.keys)
            dao.delete(listOf("pulled", "tombstone-only"))
            signOut(database)

            dao.adoptAccount("account-b")
            dao.applyRemote(stroke("pulled", createdAt = 3), revision = 3)
            dao.applyRemote(stroke("tombstone-only", createdAt = 4), revision = 4)
            assertTrue(database.syncOutboxQueries.getPendingMutations("account-b").executeAsList().isEmpty())
            signOut(database)

            dao.adoptAccount("account-a")
            // A pulls before pushing. One ID comes in live, and both come back as tombstones after the push.
            dao.applyRemote(cloudA.live.getValue("pulled").stroke, revision = 1)
            cloudA.sync(database, dao)

            assertEquals(setOf("pulled", "tombstone-only"), cloudA.tombstones)
            assertTrue(outbox(database).isEmpty(), "A's erases are acknowledged")
            val retainedInk = dao.forBook("b1")
            assertEquals(listOf(3L, 4L), retainedInk.map { it.createdAt }, "B's local ink survives both routes")
            assertEquals(listOf(-1L, -1L), retainedInk.map { it.remoteRevision })
            assertTrue(dao.unsyncedIds(10).isEmpty())
        }
    }

    @Test
    fun `sync preflight binds a legacy unowned erase to the previous ink owner`() {
        withDatabase { _, database, dao ->
            dao.adoptAccount("account-a")
            queueDelete(database, "erased")
            assertNull(outbox(database).single().cloudUserId)
            assertTrue(database.syncOutboxQueries.getPendingIncludingUnassigned("account-b").executeAsList().isEmpty())
            assertEquals("erased", database.syncOutboxQueries.getPendingIncludingUnassigned("account-a").executeAsOne().entity_id)

            // Common sync preflight runs before the Parrot Cloud adapter adopts the new account.
            database.syncOutboxQueries.bindUnassignedMutations("account-b")
            assertTrue(database.syncOutboxQueries.getPendingIncludingUnassigned("account-b").executeAsList().isEmpty())
            dao.adoptAccount("account-b")
            assertEquals("account-a", outbox(database).single().cloudUserId)
        }
    }

    private fun readResource(name: String): String {
        val stream = javaClass.classLoader.getResourceAsStream(name)
        assertTrue(stream != null, "missing test resource $name")
        return stream.bufferedReader().use { reader -> reader.readText() }
    }

    private fun executeScript(driver: SqlDriver, script: String) {
        script.split(';').map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("CREATE TABLE sqlite_sequence") }
            .forEach { driver.execute(null, it, 0) }
    }

    private object NoProfiles : UserRegistry {
        override fun observeAllProfiles(): Flow<List<UserProfile>> = emptyFlow()
        override suspend fun getAllProfiles(): List<UserProfile> = emptyList()
        override suspend fun createProfile(id: String?, name: String, avatarId: Int?): UserProfile = error("Not used")
        override suspend fun updateProfile(profile: UserProfile) = Unit
        override suspend fun deleteProfile(profileId: String) = Unit
        override suspend fun getProfile(profileId: String): UserProfile? = null
        override fun observeActiveProfile(): Flow<UserProfile?> = emptyFlow()
        override suspend fun getActiveProfile(): UserProfile? = null
        override fun getActiveProfileId(): String? = null
        override suspend fun setActiveProfile(profileId: String) = Unit
        override suspend fun clearActiveProfile() = Unit
        override suspend fun hasProfiles(): Boolean = false
        override fun isProfileActive(): Boolean = false
    }
}

private fun PenStrokeEntity.onBook(book: String) =
    PenStrokeEntity(id, book, page, color, width, points, createdAt, null)
