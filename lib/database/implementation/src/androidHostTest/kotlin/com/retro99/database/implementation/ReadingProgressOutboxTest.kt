package com.retro99.database.implementation

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.implementation.dao.sync.eligible
import com.retro99.database.implementation.dao.sync.enqueue
import com.retro99.database.implementation.dao.sync.reopenPreserved
import com.retro99.database.implementation.dao.sync.toEntry
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class ReadingProgressOutboxTest {
    private val T0 = Instant.parse("2026-11-18T12:00:00Z")

    private lateinit var driver: JdbcSqliteDriver
    private lateinit var database: AppDatabase

    @BeforeTest
    fun setup() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AppDatabase.Schema.create(driver)
        database = AppDatabase(driver)
    }

    @AfterTest
    fun tearDown() {
        driver.close()
    }

    @Test
    fun newerSameBaseRevisionUpdatesPreserveTheDispatchedMutation() {
        val first = progressMutation("first", localGeneration = 1L)
        val second = progressMutation("second", localGeneration = 2L)
        val third = progressMutation("third", localGeneration = 3L)

        database.syncOutboxQueries.enqueue(first)
        database.syncOutboxQueries.markMutationDispatched(first.mutationId)
        database.syncOutboxQueries.enqueue(second)
        database.syncOutboxQueries.enqueue(third)

        val pending = database.syncOutboxQueries
            .getPendingMutations("cloud-user")
            .executeAsList()
            .map { it.toEntry() }

        assertEquals(
            listOf(first.mutationId, third.mutationId),
            pending.map { it.mutationId },
        )
        assertEquals(
            listOf(SyncOutboxEntry.STATE_DISPATCHED, SyncOutboxEntry.STATE_PENDING),
            pending.map { it.state },
        )
        assertEquals(listOf(1L, 3L), pending.map { it.localGeneration })
        assertEquals(listOf(7L, 7L), pending.map { it.baseRevision })
    }

    @Test
    fun conflictPreservedMutationSurvivesAStillNewerUpdate() {
        val first = progressMutation("first", localGeneration = 1L)
        val conflicted = progressMutation("conflicted", localGeneration = 2L)
        val newer = progressMutation("newer", localGeneration = 3L)

        database.syncOutboxQueries.enqueue(first)
        database.syncOutboxQueries.markMutationDispatched(first.mutationId)
        database.syncOutboxQueries.enqueue(conflicted)
        database.syncOutboxQueries.markMutationConflict(
            last_error = "remote revision changed",
            mutation_id = conflicted.mutationId,
        )
        database.syncOutboxQueries.enqueue(newer)

        val pending = database.syncOutboxQueries
            .getPendingMutations("cloud-user")
            .executeAsList()
            .map { it.toEntry() }

        assertEquals(
            listOf(first.mutationId, conflicted.mutationId, newer.mutationId),
            pending.map { it.mutationId },
        )
        assertEquals(
            listOf(
                SyncOutboxEntry.STATE_DISPATCHED,
                SyncOutboxEntry.STATE_CONFLICT_PRESERVED,
                SyncOutboxEntry.STATE_PENDING,
            ),
            pending.map { it.state },
        )
        assertEquals(
            listOf(first.mutationId, newer.mutationId),
            database.syncOutboxQueries
                .getEligibleMutations("cloud-user", "9999-01-01T00:00:00Z", "9999-01-01T00:10:00Z")
                .executeAsList()
                .map { it.mutation_id },
        )
    }

    @Test
    fun onlyNewestMutationForABookRemainsConflictPreserved() {
        val first = progressMutation("first", localGeneration = 1L)
        val second = progressMutation("second", localGeneration = 2L)

        database.syncOutboxQueries.enqueue(first)
        database.syncOutboxQueries.markMutationConflict("Remote progress conflict", first.mutationId)
        database.syncOutboxQueries.enqueue(second)
        database.syncOutboxQueries.markMutationConflict("Remote progress conflict", second.mutationId)
        database.syncOutboxQueries.collapsePreservedProgressConflicts()

        val preserved = database.syncOutboxQueries.getPendingMutations("cloud-user")
            .executeAsList().filter { it.state == SyncOutboxEntry.STATE_CONFLICT_PRESERVED }
        assertEquals(listOf(second.mutationId), preserved.map { it.mutation_id })
    }

    @Test
    fun acknowledgedRevisionAdvancesOnlyMatchingQueuedProgressAndNeverBackwards() {
        val pending = progressMutation("pending", 1L)
        val dispatched = progressMutation("dispatched", 2L).copy(
            baseRevision = null,
            state = SyncOutboxEntry.STATE_DISPATCHED,
        )
        val preserved = progressMutation("preserved", 3L).copy(
            state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED,
        )
        val anotherAccount = progressMutation("another-account", 4L).copy(cloudUserId = "other-user")
        val anotherBook = progressMutation("another-book", 5L).copy(entityId = "book-2")
        val anotherEntity = progressMutation("another-entity", 6L).copy(entityType = "reader_settings")
        val newerBase = progressMutation("newer-base", 7L).copy(baseRevision = 9L)
        listOf(pending, dispatched, preserved, anotherAccount, anotherBook, anotherEntity, newerBase).forEach { entry ->
            database.syncOutboxQueries.enqueueMutation(
                mutation_id = entry.mutationId,
                cloud_user_id = entry.cloudUserId,
                entity_type = entry.entityType,
                entity_id = entry.entityId,
                operation = entry.operation,
                payload = entry.payload,
                base_revision = entry.baseRevision,
                local_generation = entry.localGeneration,
                state = entry.state,
                created_at = entry.createdAt,
                attempt_count = entry.attemptCount.toLong(),
                next_attempt_at = entry.nextAttemptAt,
                last_error = entry.lastError,
            )
        }

        database.syncOutboxQueries.rebaseQueuedProgressBaseRevision(8L, "cloud-user", "book-1", 8L)

        val revisions = database.syncOutboxQueries.getAllMutations().executeAsList()
            .associate { it.mutation_id to it.base_revision }
        assertEquals(8L, revisions.getValue(pending.mutationId))
        assertEquals(8L, revisions.getValue(dispatched.mutationId))
        assertEquals(7L, revisions.getValue(preserved.mutationId))
        assertEquals(7L, revisions.getValue(anotherAccount.mutationId))
        assertEquals(7L, revisions.getValue(anotherBook.mutationId))
        assertEquals(7L, revisions.getValue(anotherEntity.mutationId))
        assertEquals(9L, revisions.getValue(newerBase.mutationId))
    }

    @Test
    fun preservedNonProgressRowsGoBackInTheQueueButProgressConflictsStay() {
        val kinds = listOf(
            SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK,
            SyncOutboxEntry.ENTITY_TYPE_READING_SESSION,
            SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK_DECISION,
        )
        val rows = kinds.map { kind ->
            SyncOutboxEntry.new(kind, "id-$kind", SyncOutboxEntry.OPERATION_UPSERT, "{}", cloudUserId = "cloud-user")
        }
        val progress = progressMutation("preserved", localGeneration = 1L)
        val otherAccount = rows.first().copy(mutationId = "other-account", cloudUserId = "someone-else")
        (rows + progress + otherAccount).forEach { row ->
            database.syncOutboxQueries.enqueue(row)
            database.syncOutboxQueries.markMutationConflict("conflict", row.mutationId)
        }

        database.syncOutboxQueries.reopenPreserved("cloud-user", T0)

        // A reopened row gets a new mutation id, so find rows by their entity (the account row shares the book's entity id).
        val all = database.syncOutboxQueries.getAllMutations().executeAsList()
        rows.forEach { row ->
            val now = all.single { it.entity_id == row.entityId && it.cloud_user_id == "cloud-user" }
            assertEquals(SyncOutboxEntry.STATE_PENDING, now.state, row.entityType)
        }
        assertEquals(SyncOutboxEntry.STATE_CONFLICT_PRESERVED, all.single { it.mutation_id == progress.mutationId }.state)
        assertEquals(SyncOutboxEntry.STATE_CONFLICT_PRESERVED, all.single { it.mutation_id == "other-account" }.state)
    }

    @Test
    fun `the reopen query and reopensOnNextPass agree for every kind and last error`() {
        val kinds = listOf(
            SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK, SyncOutboxEntry.ENTITY_TYPE_READING_SESSION,
            SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK_DECISION, SyncOutboxEntry.ENTITY_TYPE_READING_POSITION,
            SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM, SyncOutboxEntry.ENTITY_TYPE_PEN_STROKE,
            SyncOutboxEntry.ENTITY_TYPE_PARKED_READING_POSITION,
        )
        val errors = listOf(null, "library_book_hash_taken", "Revival kept failing", "id_mismatch", "id_mismatch (repair failed: boom)", "library_book_never_landed")
        val cases = kinds.flatMap { kind -> errors.map { error -> kind to error } }
        cases.forEach { (kind, error) ->
            val row = SyncOutboxEntry.new(kind, "id-$kind-$error", SyncOutboxEntry.OPERATION_UPSERT, "{}", cloudUserId = "cloud-user")
            database.syncOutboxQueries.enqueue(row)
            database.syncOutboxQueries.markMutationConflict(error ?: "", row.mutationId)
        }

        database.syncOutboxQueries.reopenPreserved("cloud-user", T0)

        val states = database.syncOutboxQueries.getAllMutations().executeAsList().associateBy { it.entity_id }
        cases.forEach { (kind, error) ->
            val reopened = states.getValue("id-$kind-$error").state == SyncOutboxEntry.STATE_PENDING
            val preserved = SyncOutboxEntry.new(kind, "x", SyncOutboxEntry.OPERATION_UPSERT, "{}")
                .copy(state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED, lastError = error)
            assertEquals(reopened, preserved.reopensOnNextPass(), "$kind '$error'")
        }
    }

    @Test
    fun `the reopen query leaves a row parked for a missing book alone however due it is`() {
        // QA-BUG-1175: a parked row is not waiting (the sign-out warning counts it lost), so the query must not retry it either.
        val markers = listOf("library_book_never_landed", "library_book_never_landed_after_resend")
        val kinds = listOf(SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK, SyncOutboxEntry.ENTITY_TYPE_READING_SESSION, SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK_DECISION)
        val cases = kinds.flatMap { kind -> markers.map { kind to it } }
        cases.forEach { (kind, marker) ->
            val row = SyncOutboxEntry.new(kind, "parked-$kind-$marker", SyncOutboxEntry.OPERATION_UPSERT, "{}", cloudUserId = "cloud-user")
            database.syncOutboxQueries.enqueue(row)
            database.syncOutboxQueries.markMutationConflict(marker, row.mutationId)
        }

        database.syncOutboxQueries.reopenPreserved("cloud-user", T0)

        cases.forEach { (kind, marker) ->
            val row = rowOf("parked-$kind-$marker")
            assertEquals(SyncOutboxEntry.STATE_CONFLICT_PRESERVED, row.state, "$kind '$marker'")
            assertEquals(0L, row.local_generation, "$kind '$marker' was counted as reopened")
            assertTrue(!row.toEntry().reopensOnNextPass(), "$kind '$marker'")
        }
    }

    private fun refusedBook(id: String, localGeneration: Long = 0L, nextAttemptAt: String? = null) =
        SyncOutboxEntry.new(
            SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK, id, SyncOutboxEntry.OPERATION_UPSERT, "{}",
            cloudUserId = "cloud-user", localGeneration = localGeneration,
        ).copy(nextAttemptAt = nextAttemptAt)
            .also { row ->
                database.syncOutboxQueries.enqueue(row)
                database.syncOutboxQueries.markMutationConflict("library_book_hash_taken", row.mutationId)
            }

    @Test
    fun `a reopen sets attempt_count back to zero for a row that had failed three times`() {
        val row = SyncOutboxEntry.new(
            SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK, "failed-book", SyncOutboxEntry.OPERATION_UPSERT, "{}", cloudUserId = "cloud-user",
        ).copy(attemptCount = 3)
        database.syncOutboxQueries.enqueue(row)
        database.syncOutboxQueries.markMutationConflict("library_book_hash_taken", row.mutationId)
        assertEquals(3L, rowOf("failed-book").attempt_count)

        database.syncOutboxQueries.reopenPreserved("cloud-user", T0)

        assertEquals(SyncOutboxEntry.STATE_PENDING, rowOf("failed-book").state)
        assertEquals(0L, rowOf("failed-book").attempt_count, "the reopen is a fresh attempt: the horizon rescue needs attempt_count = 0")
    }

    private fun rowOf(entityId: String) = database.syncOutboxQueries.getAllMutations().executeAsList().single { it.entity_id == entityId }

    @Test
    fun `the reopen query counts its reopens and never reopens a row after the limit`() {
        refusedBook("book")
        var now = T0
        repeat(SyncOutboxEntry.REOPEN_LIMIT) { n ->
            database.syncOutboxQueries.reopenPreserved("cloud-user", now)
            val row = rowOf("book")
            assertEquals(SyncOutboxEntry.STATE_PENDING, row.state, "reopen ${n + 1}")
            assertEquals(n + 1L, row.local_generation, "reopen ${n + 1} is counted")
            database.syncOutboxQueries.markMutationConflict("library_book_hash_taken", row.mutation_id)
            now += 11.minutes
        }

        database.syncOutboxQueries.reopenPreserved("cloud-user", now + 1.days)

        val row = rowOf("book")
        assertEquals(SyncOutboxEntry.STATE_CONFLICT_PRESERVED, row.state, "after the limit it stays preserved")
        assertTrue(row.toEntry().isFinalRefusal())
        assertTrue(!row.toEntry().reopensOnNextPass())
    }

    @Test
    fun `the reopen query leaves a row alone for ten minutes after its last reopen`() {
        refusedBook("book")
        database.syncOutboxQueries.reopenPreserved("cloud-user", T0)
        database.syncOutboxQueries.markMutationConflict("library_book_hash_taken", rowOf("book").mutation_id)

        database.syncOutboxQueries.reopenPreserved("cloud-user", T0 + 9.minutes)
        assertEquals(SyncOutboxEntry.STATE_CONFLICT_PRESERVED, rowOf("book").state, "nine minutes later")
        database.syncOutboxQueries.reopenPreserved("cloud-user", T0 + 11.minutes)
        assertEquals(SyncOutboxEntry.STATE_PENDING, rowOf("book").state, "eleven minutes later")
    }

    @Test
    fun `the reopen query and reopenDueAt agree for every count and every spacing`() {
        val gaps = listOf<Long?>(null, 1, 9, 10, 11, 600, -5, -10, -11, -600)
        val counts = (0L..SyncOutboxEntry.REOPEN_LIMIT + 1L).toList()
        val cases = counts.flatMap { count -> gaps.map { gap -> count to gap } }
        cases.forEach { (count, gap) ->
            refusedBook("book-$count-$gap", count, gap?.let { (T0 - it.minutes).toString() })
        }

        database.syncOutboxQueries.reopenPreserved("cloud-user", T0)

        cases.forEach { (count, gap) ->
            val row = rowOf("book-$count-$gap")
            val before = SyncOutboxEntry.new(
                SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK, "x", SyncOutboxEntry.OPERATION_UPSERT, "{}", localGeneration = count,
            ).copy(state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED, nextAttemptAt = gap?.let { (T0 - it.minutes).toString() })
            assertEquals(row.state == SyncOutboxEntry.STATE_PENDING, before.reopenDueAt(T0), "count $count, last reopen $gap minutes ago")
            if (row.state == SyncOutboxEntry.STATE_PENDING) {
                assertEquals(before.reopenedAt(T0, "id").nextAttemptAt, row.next_attempt_at, "count $count, gap $gap")
                assertEquals(before.reopenedAt(T0, "id").localGeneration, row.local_generation, "count $count, gap $gap")
            }
        }
    }

    @Test
    fun `a row reopened while the clock was far ahead is eligible again once the clock is corrected`() {
        refusedBook("book")
        val ahead = T0 + 365.days
        database.syncOutboxQueries.reopenPreserved("cloud-user", ahead)

        assertEquals(listOf("book"), database.syncOutboxQueries.eligible("cloud-user", T0 + 1.minutes).map { it.entity_id }, "clock back at T0")
        assertEquals(emptyList(), database.syncOutboxQueries.eligible("cloud-user", ahead - 1.minutes).map { it.entity_id }, "a reopen a minute ahead of the clock is not due yet")
    }

    @Test
    fun `a row refused again with a reopen time far in the future is reopened once the clock is corrected`() {
        refusedBook("book")
        val ahead = T0 + 365.days
        database.syncOutboxQueries.reopenPreserved("cloud-user", ahead)
        database.syncOutboxQueries.markMutationConflict("library_book_hash_taken", rowOf("book").mutation_id)

        database.syncOutboxQueries.reopenPreserved("cloud-user", T0 + 1.minutes)

        assertEquals(SyncOutboxEntry.STATE_PENDING, rowOf("book").state, "stranded behind a reopen time a year ahead")
        assertEquals(2L, rowOf("book").local_generation, "still counted: the limit holds")
    }

    @Test
    fun `a reopened row the server told to wait thirty minutes is not eligible at eleven minutes and is at thirty`() {
        refusedBook("book")
        database.syncOutboxQueries.reopenPreserved("cloud-user", T0)
        // The engine's scheduleRetry after a 429-style answer: attempt counted, due 30 minutes on.
        database.syncOutboxQueries.recordMutationFailure((T0 + 30.minutes).toString(), "rate_limited", rowOf("book").mutation_id)

        assertEquals(emptyList(), database.syncOutboxQueries.eligible("cloud-user", T0 + 11.minutes).map { it.entity_id }, "Retry-After is not shortened")
        assertEquals(listOf("book"), database.syncOutboxQueries.eligible("cloud-user", T0 + 30.minutes).map { it.entity_id })
    }

    @Test
    fun `a retry time a few minutes ahead is still waited for and a reading place is not reopened early`() {
        val retrying = SyncOutboxEntry.new(
            SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM, "item", SyncOutboxEntry.OPERATION_UPSERT, "{}", cloudUserId = "cloud-user",
        ).copy(nextAttemptAt = (T0 + 5.minutes).toString())
        val place = progressMutation("place", localGeneration = 7L).copy(nextAttemptAt = (T0 + 365.days).toString())
        database.syncOutboxQueries.enqueue(retrying)
        database.syncOutboxQueries.enqueue(place)

        assertEquals(emptyList(), database.syncOutboxQueries.eligible("cloud-user", T0).map { it.mutation_id })
    }

    @Test
    fun `a reopened row is a new attempt with a new mutation id and the others keep theirs`() {
        val kinds = listOf(
            SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK, SyncOutboxEntry.ENTITY_TYPE_READING_SESSION,
            SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK_DECISION, SyncOutboxEntry.ENTITY_TYPE_READING_POSITION,
            SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM, SyncOutboxEntry.ENTITY_TYPE_PEN_STROKE,
            SyncOutboxEntry.ENTITY_TYPE_PARKED_READING_POSITION,
        )
        val rows = kinds.map { kind ->
            SyncOutboxEntry.new(kind, "id-$kind", SyncOutboxEntry.OPERATION_UPSERT, "{}", cloudUserId = "cloud-user")
        }
        rows.forEach { row ->
            database.syncOutboxQueries.enqueue(row)
            database.syncOutboxQueries.markMutationConflict("library_book_hash_taken", row.mutationId)
        }

        database.syncOutboxQueries.reopenPreserved("cloud-user", T0)

        val after = database.syncOutboxQueries.getAllMutations().executeAsList().associateBy { it.entity_id }
        val ids = after.values.map { it.mutation_id }
        assertEquals(ids.size, ids.toSet().size, "ids stay unique")
        rows.forEach { old ->
            val now = after.getValue(old.entityId)
            val reopened = now.state == SyncOutboxEntry.STATE_PENDING
            assertEquals(reopened, now.mutation_id != old.mutationId, "${old.entityType}: new id exactly when reopened")
            if (reopened) {
                assertEquals(
                    true,
                    Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}").matches(now.mutation_id),
                    "${old.entityType}: the server wants a uuid, got ${now.mutation_id}",
                )
            }
        }
        assertEquals(
            setOf(SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK, SyncOutboxEntry.ENTITY_TYPE_READING_SESSION, SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK_DECISION),
            after.values.filter { it.state == SyncOutboxEntry.STATE_PENDING }.map { it.entity_type }.toSet(),
        )
    }

    private fun progressMutation(
        value: String,
        localGeneration: Long,
    ): SyncOutboxEntry {
        return SyncOutboxEntry.new(
            cloudUserId = "cloud-user",
            entityType = SyncOutboxEntry.ENTITY_TYPE_READING_POSITION,
            entityId = "book-1",
            operation = SyncOutboxEntry.OPERATION_UPSERT,
            payload = "{\"position\":\"$value\"}",
            baseRevision = 7L,
        ).copy(localGeneration = localGeneration)
    }
}
