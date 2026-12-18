package com.retro99.server.kosync

import com.retro99.database.api.books.PositionEntity
import com.retro99.database.api.books.PositionRecord
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.server.api.LocalReadingPositionMutation
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerType
import com.retro99.server.api.SyncJson
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private fun record(
    uuid: String = "book-1",
    href: String? = "ch2.xhtml",
    page: Int? = null,
    audioMs: Long? = null,
    origin: String = PositionEntity.ORIGIN_USER,
    generation: Long = 3L,
) = PositionRecord(
    bookUuid = uuid, libraryBookId = null, localGeneration = generation, remoteRevision = null, timestamp = 1_000L,
    createdAt = null, updatedAt = null, locatorHref = href, locatorType = null, locatorTitle = null, locatorTarget = null,
    audioTimestampMs = audioMs, chapterIndex = null, progression = 0.5, totalChapters = null, totalDurationMs = null,
    totalProgression = 0.4, position = page, origin = origin, observedAt = "2026-11-12T10:00:00Z", sourceDeviceId = "parrot-a",
)

private fun server(id: String, type: ServerType = ServerType.Kosync, enabled: Boolean = true) =
    ServerConfig(id = id, name = id, type = type, baseUrl = "http://$id.home", addedAt = 0L, enabled = enabled)

private class MirrorRig(servers: List<ServerConfig>, signedIn: Set<String> = servers.map { it.id }.toSet()) {
    val outbox = InMemoryOutbox()
    val positions = InMemoryPositions(outbox)
    val issues = KosyncIssues()
    val mirror = KosyncPositionOutboxMirror(
        serverRegistry = FixedServerRegistry(servers, signedIn.associateWith { KosyncInstall.credentials().copy(serverId = it) }),
        positionDatabase = positions,
        syncOutboxDatabase = outbox,
        issues = issues,
    )
}

class KosyncPositionOutboxMirrorTest {

    @Test
    fun `a saved ebook place is queued for the kosync account`() = runTest {
        val rig = MirrorRig(listOf(server("kosync-1")))
        rig.positions.local["book-1"] = record()

        rig.mirror.positionSaved("book-1")

        val row = rig.outbox.rows.single()
        assertEquals("kosync-1", row.cloudUserId)
        assertEquals(SyncOutboxEntry.ENTITY_TYPE_READING_POSITION, row.entityType)
        assertEquals("book-1", row.entityId)
        assertEquals(3L, row.localGeneration)
        val payload = SyncJson.decodeFromString<LocalReadingPositionMutation>(row.payload)
        assertEquals("ch2.xhtml", payload.position.locatorHref)
        assertEquals("parrot-a", payload.sourceDevice?.id)
    }

    @Test
    fun `a save with no KOReader account reads no place and costs the page turn nothing`() = runTest {
        val none = MirrorRig(listOf(server("kosync-1")), signedIn = emptySet())
        val other = MirrorRig(listOf(server("abs-1", ServerType.Audiobookshelf)))
        none.positions.local["book-1"] = record()
        other.positions.local["book-1"] = record()

        none.mirror.positionSaved("book-1")
        other.mirror.positionSaved("book-1")

        assertEquals(0, none.positions.positionReads)
        assertEquals(0, other.positions.positionReads)
        assertTrue(none.outbox.rows.isEmpty())
    }

    @Test
    fun `a place that could not be queued is reported and the next save queues it`() = runTest {
        val rig = MirrorRig(listOf(server("kosync-1")))
        rig.positions.local["book-1"] = record()
        val reported = mutableListOf<String?>()
        rig.issues.listen { reported += it }
        rig.outbox.failCoalesceWith = IllegalStateException("database is locked")

        rig.mirror.positionSaved("book-1")

        assertEquals(1, reported.size, reported.toString())
        assertTrue(reported.single().orEmpty().contains("database is locked"), reported.toString())
        assertTrue(rig.outbox.rows.isEmpty())

        rig.outbox.failCoalesceWith = null
        rig.mirror.positionSaved("book-1")

        assertEquals(1, rig.outbox.rows.size, "the next save retried")
    }

    @Test
    fun `each kosync account gets its own row`() = runTest {
        val rig = MirrorRig(listOf(server("kosync-1"), server("kosync-2")))
        rig.positions.local["book-1"] = record()

        rig.mirror.positionSaved("book-1")

        assertEquals(setOf("kosync-1", "kosync-2"), rig.outbox.rows.map { it.cloudUserId }.toSet())
    }

    @Test
    fun `a new save replaces the unsent one for the same account`() = runTest {
        val rig = MirrorRig(listOf(server("kosync-1")))
        rig.positions.local["book-1"] = record(generation = 3L)
        rig.mirror.positionSaved("book-1")
        rig.positions.local["book-1"] = record(generation = 4L)

        rig.mirror.positionSaved("book-1")

        assertEquals(listOf(4L), rig.outbox.rows.map { it.localGeneration })
    }

    @Test
    fun `a pdf page is queued`() = runTest {
        val rig = MirrorRig(listOf(server("kosync-1")))
        rig.positions.local["book-2"] = record(uuid = "book-2", href = "pdf", page = 3)

        rig.mirror.positionSaved("book-2")

        assertEquals(1, rig.outbox.rows.size)
    }

    @Test
    fun `an audiobook place is not queued`() = runTest {
        val rig = MirrorRig(listOf(server("kosync-1")))
        rig.positions.local["book-3"] = record(uuid = "book-3", href = null, audioMs = 40_000L)

        rig.mirror.positionSaved("book-3")

        assertTrue(rig.outbox.rows.isEmpty())
    }

    @Test
    fun `a place that came from a server or a restore is not queued`() = runTest {
        val rig = MirrorRig(listOf(server("kosync-1")))
        for (origin in listOf(PositionEntity.ORIGIN_REMOTE, PositionEntity.ORIGIN_LINKED_COPY, PositionEntity.ORIGIN_RESTORE)) {
            rig.positions.local["book-1"] = record(origin = origin)
            rig.mirror.positionSaved("book-1")
        }

        assertTrue(rig.outbox.rows.isEmpty())
    }

    @Test
    fun `other server types and signed out or disabled accounts get nothing`() = runTest {
        val rig = MirrorRig(
            servers = listOf(server("abs-1", ServerType.Audiobookshelf), server("kosync-1"), server("kosync-2", enabled = false)),
            signedIn = setOf("abs-1", "kosync-2"),
        )
        rig.positions.local["book-1"] = record()

        rig.mirror.positionSaved("book-1")

        assertTrue(rig.outbox.rows.isEmpty())
    }

    @Test
    fun `a book without a stored place queues nothing`() = runTest {
        val rig = MirrorRig(listOf(server("kosync-1")))

        rig.mirror.positionSaved("missing")

        assertTrue(rig.outbox.rows.isEmpty())
    }

    @Test
    fun `a new account gets the place of the book read last and no other`() = runTest {
        val rig = MirrorRig(listOf(server("kosync-1")))
        rig.positions.local["old"] = record(uuid = "old").copy(observedAt = "2026-11-01T10:00:00Z")
        rig.positions.local["new"] = record(uuid = "new").copy(observedAt = "2026-11-12T10:00:00Z")
        rig.positions.local["listening"] = record(uuid = "listening", href = null, audioMs = 5L).copy(observedAt = "2026-11-12T11:00:00Z")

        rig.mirror.accountAdded("kosync-1")

        assertEquals(listOf("new"), rig.outbox.rows.map { it.entityId })
        assertEquals("kosync-1", rig.outbox.rows.single().cloudUserId)
    }
}
