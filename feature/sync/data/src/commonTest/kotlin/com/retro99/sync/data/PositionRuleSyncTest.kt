package com.retro99.sync.data

import com.retro99.database.api.books.PositionEntity
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.sync.domain.ProgressKind
import com.retro99.sync.domain.ProgressLocator
import com.retro99.sync.domain.ProgressSnapshot
import com.retro99.sync.domain.ProgressSourceDevice
import com.retro99.sync.domain.RemoteProgressSnapshot
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Downloads follow docs/position-ask-backward-spec.md: a position further behind never replaces this
 * device's position; both are kept so the check at open asks. Shapes are Parrot Cloud's unless named.
 */
class PositionRuleSyncTest {
    private companion object {
        const val BOOK = "book-1"
        const val ACCOUNT = "account-1"
        const val EARLIER = "2026-10-14T09:00:00Z"
        const val LATER = "2026-10-14T10:00:00Z"
        const val T_EARLIER = 1_791_968_400_000L
        const val T_LATER = 1_791_972_000_000L
        const val LATEST = "2026-10-14T11:00:00Z"
        const val T_LATEST = 1_791_975_600_000L
    }

    /** A long ebook: 4,000 Readium positions. */
    private data class Place(
        override val position: Int?,
        override val observedAt: String?,
        override val timestamp: Long?,
        override val remoteRevision: Long? = 10L,
        override val origin: String = PositionEntity.ORIGIN_USER,
        override val sourceDeviceId: String? = "phone-a",
        override val localGeneration: Long = 3L,
        override val bookTimeMs: Long? = null,
        override val locatorHref: String? = "c40.xhtml",
        override val totalProgression: Double? = position?.let { it / 4000.0 } ?: bookTimeMs?.let { it / 36_000_000.0 },
        override val audioTimestampMs: Long? = null,
        override val chapterIndex: Int? = null,
    ) : PositionEntity {
        override val bookUuid = BOOK
        override val libraryBookId = BOOK
        override val createdAt: String? = observedAt
        override val updatedAt: String? = observedAt
        override val locatorType: String? = null
        override val locatorTitle: String? = null
        override val locatorTarget: Int? = null
        override val progression: Double? = null
        override val totalChapters: Int? = null
        override val totalDurationMs: Long? = null
    }

    private fun cloud(
        page: Int?,
        observedAt: String?,
        timestamp: Long?,
        revision: String? = "11",
        device: String? = "phone-b",
        bookTimeMs: Long? = null,
        kind: ProgressKind = ProgressKind.EBOOK,
        href: String = "c40.xhtml",
        offsetMs: Long? = null,
        track: Int? = null,
    ) = RemoteProgressSnapshot(
        entityId = BOOK,
        remoteBookId = BOOK,
        libraryBookId = BOOK,
        kind = kind,
        snapshot = ProgressSnapshot(
            timestamp = timestamp,
            createdAt = observedAt,
            updatedAt = observedAt,
            locator = ProgressLocator(href, null, null, null, null),
            audioTimestampMs = offsetMs,
            chapterIndex = track,
            progression = null,
            totalChapters = null,
            totalDurationMs = null,
            totalProgression = page?.let { it / 4000.0 } ?: bookTimeMs?.let { it / 36_000_000.0 },
            position = page,
            bookTimeMs = bookTimeMs,
        ),
        version = revision,
        observedAt = observedAt,
        marker = revision,
        sourceDevice = device?.let { ProgressSourceDevice(it, "Phone") },
    )

    private val requeue = LocalProgressRequeue { local, _, base ->
        SyncOutboxEntry(
            "requeued", null, SyncOutboxEntry.ENTITY_TYPE_READING_POSITION, local.bookUuid, "upsert", "{}", base,
            LATER, 0, null, null,
        )
    }

    private class Device(local: PositionEntity?, rows: List<SyncOutboxEntry> = emptyList()) {
        val outbox = RecordingOutboxDatabase(rows)
        val positions = RecordingPositionDatabase().apply { local?.let { localPositions += it } }
        val engine = ProgressSyncEngine(outbox, positions, RecordingWrites(), RecordingSyncedReading())
        val local get() = positions.localPositions.last()
        val cloudCopy get() = positions.remotePositions.lastOrNull()
    }

    @Test
    fun `example 1 - an uploaded 90 percent is kept beside a later 3 percent from another device`() = runTest {
        val a = Device(Place(3600, EARLIER, T_EARLIER))

        val outcome = a.engine.applyRemote(cloud(120, LATER, T_LATER), ACCOUNT)

        assertEquals(ProgressPullOutcome.PreservedLocalProgress, outcome)
        assertEquals(3600, a.local.position)
        assertEquals(120, a.cloudCopy?.position)
        assertTrue(a.outbox.enqueuedIds.isEmpty(), "nothing is sent: ${a.outbox.enqueuedIds}")
        assertTrue(a.outbox.conflictIds.isEmpty())
    }

    @Test
    fun `the same download twice gives the same result`() = runTest {
        val a = Device(Place(3600, EARLIER, T_EARLIER))

        a.engine.applyRemote(cloud(120, LATER, T_LATER), ACCOUNT)
        a.engine.applyRemote(cloud(120, LATER, T_LATER), ACCOUNT)

        assertEquals(3600, a.local.position)
        assertEquals(120, a.cloudCopy?.position)
        assertTrue(a.positions.deletedRemoteBookIds.isEmpty(), "the cloud copy stays: ${a.positions.deletedRemoteBookIds}")
    }

    @Test
    fun `the sign-in download keeps an older but further position beside the cloud one`() = runTest {
        val a = Device(Place(3600, EARLIER, T_EARLIER))

        a.engine.applyRemote(cloud(120, LATER, T_LATER), ACCOUNT, requeueLocal = requeue)

        assertEquals(3600, a.local.position)
        assertEquals(120, a.cloudCopy?.position)
        assertTrue(a.outbox.enqueuedIds.isEmpty(), "rule 4 sends nothing: ${a.outbox.enqueuedIds}")
    }

    @Test
    fun `example 2 - an unsent 90 percent is kept beside the cloud one`() = runTest {
        val pending = SyncOutboxEntry("p", ACCOUNT, SyncOutboxEntry.ENTITY_TYPE_READING_POSITION, BOOK, "upsert", "{}", 10L, EARLIER, 0, null, null, localGeneration = 3L)
        val a = Device(Place(3600, EARLIER, T_EARLIER), listOf(pending))

        a.engine.applyRemote(cloud(120, LATER, T_LATER), ACCOUNT)

        assertEquals(3600, a.local.position)
        assertEquals(120, a.cloudCopy?.position)
    }

    @Test
    fun `example 3 - a newer position further ahead is applied`() = runTest {
        val a = Device(Place(3600, EARLIER, T_EARLIER))

        val outcome = a.engine.applyRemote(cloud(3800, LATER, T_LATER), ACCOUNT)

        assertEquals(ProgressPullOutcome.AppliedToLocal, outcome)
        assertEquals(3800, a.local.position)
    }

    @Test
    fun `example 13 - a cloud position without a reading time is kept beside - not applied`() = runTest {
        val a = Device(Place(3600, EARLIER, T_EARLIER))

        a.engine.applyRemote(cloud(120, observedAt = null, timestamp = null), ACCOUNT)

        assertEquals(3600, a.local.position)
        assertEquals(120, a.cloudCopy?.position)
    }

    @Test
    fun `example 13 - a local position without a reading time is kept beside - not replaced`() = runTest {
        val a = Device(Place(3600, observedAt = null, timestamp = null))

        a.engine.applyRemote(cloud(120, LATER, T_LATER), ACCOUNT)

        assertEquals(3600, a.local.position)
    }

    @Test
    fun `rule 3 - this device newer and further is sent again without a question`() = runTest {
        val a = Device(Place(3600, LATER, T_LATER))

        a.engine.applyRemote(cloud(120, EARLIER, T_EARLIER), ACCOUNT, requeueLocal = requeue)

        assertEquals(3600, a.local.position)
        assertEquals(listOf("requeued"), a.outbox.enqueuedIds)
        assertTrue(a.outbox.conflictIds.isEmpty(), "rule 3 asks nothing: ${a.outbox.conflictIds}")
    }

    @Test
    fun `rule 3 - the place sent again keeps its reading time - not the time it was sent again`() = runTest {
        val a = Device(Place(3600, EARLIER, T_EARLIER))
        val stampedNow = LocalProgressRequeue { local, accountId, base -> requeue.entry(local, accountId, base)?.copy(createdAt = "2026-10-14T12:00:00Z") }

        a.engine.applyRemote(cloud(120, "2026-10-14T08:00:00Z", T_EARLIER - 3_600_000L), ACCOUNT, requeueLocal = stampedNow)

        assertEquals(listOf(EARLIER), a.outbox.getPending(ACCOUNT).filter { it.mutationId == "requeued" }.map { it.createdAt })
    }

    @Test
    fun `same place - this device's position stays and takes the cloud revision`() = runTest {
        val a = Device(Place(3600, EARLIER, T_EARLIER))

        a.engine.applyRemote(cloud(3599, LATER, T_LATER, revision = "12"), ACCOUNT)

        assertEquals(3600, a.local.position)
        assertEquals(listOf(RevisionUpdate(BOOK, 12L, 3L)), a.positions.revisionUpdates)
        assertEquals(listOf(BOOK), a.positions.deletedRemoteBookIds)
    }

    @Test
    fun `a repeated same-place download does not rewrite the row or raise its generation`() = runTest {
        val a = Device(Place(3600, EARLIER, T_EARLIER))

        repeat(3) { a.engine.applyRemote(cloud(3598, LATER, T_LATER, revision = "12"), ACCOUNT) }

        assertEquals(1, a.positions.localPositions.size, "the row is never rewritten")
        assertEquals(3L, a.local.localGeneration)
        assertEquals(1, a.positions.revisionUpdates.size, "the revision is taken once: ${a.positions.revisionUpdates}")
    }

    @Test
    fun `storyteller - a repeated same-place download does not rewrite the row`() = runTest {
        val a = Device(Place(3600, EARLIER, T_EARLIER, remoteRevision = null))

        repeat(2) { a.engine.applyRemote(cloud(3598, LATER, T_LATER, revision = null, device = null), ACCOUNT) }

        assertEquals(1, a.positions.localPositions.size)
        assertTrue(a.positions.revisionUpdates.isEmpty())
    }

    @Test
    fun `an automatic linked-copy write still gives way to the cloud`() = runTest {
        val a = Device(Place(3600, EARLIER, T_EARLIER, origin = PositionEntity.ORIGIN_LINKED_COPY))

        val outcome = a.engine.applyRemote(cloud(120, LATER, T_LATER), ACCOUNT)

        assertEquals(ProgressPullOutcome.AppliedToLocal, outcome)
        assertEquals(120, a.local.position)
    }

    @Test
    fun `a position this device downloaded earlier is not replaced by one further behind`() = runTest {
        val a = Device(Place(3600, EARLIER, T_EARLIER, origin = PositionEntity.ORIGIN_REMOTE, sourceDeviceId = "phone-c"))

        a.engine.applyRemote(cloud(120, LATER, T_LATER), ACCOUNT, requeueLocal = requeue)

        assertEquals(3600, a.local.position)
        assertEquals(120, a.cloudCopy?.position)
    }

    @Test
    fun `a newer cloud revision two PDF pages on replaces a place this device only downloaded`() = runTest {
        // Given: web pulled Android's page 40 (revision 5); Android then read on to page 42 (revision 6)
        val web = Device(Place(40, EARLIER, T_EARLIER, remoteRevision = 5L, origin = PositionEntity.ORIGIN_REMOTE, sourceDeviceId = "phone-b"))

        // When
        val outcome = web.engine.applyRemote(cloud(42, LATER, T_LATER, revision = "6"), ACCOUNT, requeueLocal = requeue)

        // Then
        assertEquals(ProgressPullOutcome.AppliedToLocal, outcome)
        assertEquals(42, web.local.position)
        assertEquals(6L, web.local.remoteRevision)
        assertTrue(web.outbox.enqueuedIds.isEmpty(), "nothing is sent: ${web.outbox.enqueuedIds}")
    }

    @Test
    fun `a newer cloud revision two PDF pages back replaces a place this device only downloaded`() = runTest {
        // Given: one pull applies Android's revisions in order; revision 3 (page 44) is in, revision 4 went back to 42
        val web = Device(Place(44, EARLIER, T_EARLIER, remoteRevision = 3L, origin = PositionEntity.ORIGIN_REMOTE, sourceDeviceId = "phone-b"))

        // When
        val outcome = web.engine.applyRemote(cloud(42, LATER, T_LATER, revision = "4"), ACCOUNT, requeueLocal = requeue)

        // Then
        assertEquals(ProgressPullOutcome.AppliedToLocal, outcome)
        assertEquals(42, web.local.position)
        assertEquals(4L, web.local.remoteRevision)
    }

    @Test
    fun `storyteller - a later position further behind is kept beside`() = runTest {
        // Storyteller: no revision; the marker is the writing client's timestamp.
        val a = Device(Place(3600, EARLIER, T_EARLIER, remoteRevision = null))

        a.engine.applyRemote(cloud(120, LATER, T_LATER, revision = null, device = null).copy(marker = T_LATER.toString()), ACCOUNT)

        assertEquals(3600, a.local.position)
        assertEquals(120, a.cloudCopy?.position)
    }

    @Test
    fun `audiobookshelf - a later position 5 minutes behind is kept beside`() = runTest {
        // Audiobookshelf: lastUpdate (epoch millis) is both the timestamp and the observation time.
        val a = Device(Place(null, EARLIER, T_EARLIER, remoteRevision = null, bookTimeMs = 20_000_000, locatorHref = "track-5.mp3"))

        a.engine.applyRemote(
            cloud(null, T_LATER.toString(), T_LATER, revision = null, device = null, bookTimeMs = 19_700_000, kind = ProgressKind.AUDIO),
            ACCOUNT,
        )

        assertEquals(20_000_000L, a.local.bookTimeMs)
        assertEquals(19_700_000L, a.cloudCopy?.bookTimeMs)
    }

    @Test
    fun `audiobookshelf - a later position 30 seconds behind is the same place`() = runTest {
        val a = Device(Place(null, EARLIER, T_EARLIER, remoteRevision = null, bookTimeMs = 20_000_000, locatorHref = "track-5.mp3"))

        a.engine.applyRemote(
            cloud(null, T_LATER.toString(), T_LATER, revision = null, device = null, bookTimeMs = 19_970_000, kind = ProgressKind.AUDIO),
            ACCOUNT,
        )

        assertEquals(20_000_000L, a.local.bookTimeMs)
        assertEquals(listOf(BOOK), a.positions.deletedRemoteBookIds)
    }

    // --- rejected uploads ---------------------------------------------------------------------

    private fun row(id: String, generation: Long = 3L, state: String = SyncOutboxEntry.STATE_PENDING) = SyncOutboxEntry(
        id, ACCOUNT, SyncOutboxEntry.ENTITY_TYPE_READING_POSITION, BOOK, "upsert", "{}", 10L, LATER, 0, null, null,
        localGeneration = generation, state = state,
    )

    /** The outbox row as the upload it is: this device's [page] read at [observedAt]. */
    private fun upload(page: Int?, observedAt: String, timestamp: Long, device: String = "phone-a") = ProgressOutboxCodec { entry ->
        com.retro99.sync.domain.ProgressMutation(
            mutationId = entry.mutationId,
            entityId = entry.entityId,
            remoteBookId = BOOK,
            libraryBookId = BOOK,
            kind = ProgressKind.EBOOK,
            snapshot = cloud(page, observedAt, timestamp).snapshot,
            baseVersion = entry.baseRevision?.toString(),
            observedAt = observedAt,
            sourceDevice = ProgressSourceDevice(device, "Phone"),
        )
    }

    @Test
    fun `a rejected upload newer and further than the server's is sent again on its revision - asking nothing`() = runTest {
        val a = Device(Place(3600, LATER, T_LATER), listOf(row("mine")))
        val transport = RecordingTransport(
            pushResults = listOf(com.retro99.sync.domain.ProgressPushResult.Conflict("mine", cloud(120, EARLIER, T_EARLIER))),
            acceptRebase = true,
        )

        val summary = a.engine.push(listOf(row("mine")), transport, upload(3600, LATER, T_LATER))

        assertEquals(1, summary.acknowledgedCount)
        assertEquals(listOf<String?>("10", "11"), transport.pushedBaseVersions)
        assertTrue(a.outbox.conflictIds.isEmpty(), "rule 3 asks nothing: ${a.outbox.conflictIds}")
    }

    @Test
    fun `a rejected upload kept by rule 3 stores the server's place - so an open book shows the bar`() = runTest {
        // Spec rule 3: "keep it and send it again. The Kept your place bar offers the other one." An open
        // screen learns of the other place only from the stored cloud copy (ObserveArrivedPositionUseCase).
        val a = Device(Place(3600, LATER, T_LATER), listOf(row("mine")))
        val copyAtResend = mutableListOf<Int?>()
        val transport = RecordingTransport(
            pushResults = listOf(com.retro99.sync.domain.ProgressPushResult.Conflict("mine", cloud(120, EARLIER, T_EARLIER))),
            onPush = { copyAtResend += a.cloudCopy?.position },
            acceptRebase = true,
        )

        a.engine.push(listOf(row("mine")), transport, upload(3600, LATER, T_LATER))

        assertEquals(listOf(null, 120), copyAtResend)
        assertEquals(3600, a.local.position)
    }

    @Test
    fun `a rejected upload against this device's own earlier upload stores no cloud copy`() = runTest {
        val a = Device(Place(3600, LATER, T_LATER), listOf(row("mine")))
        val copyAtResend = mutableListOf<Int?>()
        val transport = RecordingTransport(
            pushResults = listOf(
                com.retro99.sync.domain.ProgressPushResult.Conflict("mine", cloud(3500, EARLIER, T_EARLIER, device = "phone-a")),
            ),
            onPush = { copyAtResend += a.cloudCopy?.position },
            acceptRebase = true,
        )

        a.engine.push(listOf(row("mine")), transport, upload(3600, LATER, T_LATER))

        assertEquals(listOf<Int?>(null, null), copyAtResend)
    }

    @Test
    fun `web tab-closing send - the replayed rejection follows the same rule`() = runTest {
        // The closing send went out with this id and its answer was never read; the next pass sends the
        // same id and the server answers from its record of the first delivery.
        val closingId = "33333333-3333-4333-8333-333333333333"
        val a = Device(Place(3600, LATER, T_LATER), listOf(row(closingId)))
        val transport = RecordingTransport(
            pushResults = listOf(com.retro99.sync.domain.ProgressPushResult.Conflict(closingId, cloud(120, EARLIER, T_EARLIER))),
            acceptRebase = true,
        )

        a.engine.push(listOf(row(closingId)), transport, upload(3600, LATER, T_LATER))

        assertEquals(closingId, transport.pushedMutationIds.first())
        assertTrue(transport.pushedMutationIds.last() != closingId, "sent again under a new id: ${transport.pushedMutationIds}")
        assertTrue(a.outbox.conflictIds.isEmpty())
    }

    @Test
    fun `a rejected upload where the other device went back later keeps both for the question`() = runTest {
        val a = Device(Place(3600, EARLIER, T_EARLIER), listOf(row("mine")))
        val transport = RecordingTransport(
            pushResults = listOf(com.retro99.sync.domain.ProgressPushResult.Conflict("mine", cloud(120, LATER, T_LATER))),
        )

        a.engine.push(listOf(row("mine")), transport, upload(3600, EARLIER, T_EARLIER))

        assertEquals(listOf("mine"), a.outbox.conflictIds)
        assertEquals(3600, a.local.position)
        assertEquals(120, a.cloudCopy?.position)
        assertEquals(1, transport.pushedMutationIds.size)
    }

    @Test
    fun `example 4 - an old unsent 20 percent rejected by a newer 90 percent keeps both - nothing is sent over it`() = runTest {
        val b = Device(Place(800, "2026-10-13T09:00:00Z", T_EARLIER - 86_400_000L, sourceDeviceId = "phone-b"), listOf(row("old")))
        val transport = RecordingTransport(
            pushResults = listOf(com.retro99.sync.domain.ProgressPushResult.Conflict("old", cloud(3600, LATER, T_LATER, device = "phone-a"))),
        )

        b.engine.push(listOf(row("old")), transport, upload(800, "2026-10-13T09:00:00Z", T_EARLIER - 86_400_000L, device = "phone-b"))

        assertEquals(1, transport.pushedMutationIds.size, "A's 90% is untouched")
        assertEquals(3600, b.cloudCopy?.position)
        assertEquals(listOf("old"), b.outbox.conflictIds)
    }

    @Test
    fun `storyteller - a rejected upload newer and further is queued again - nothing left waiting`() = runTest {
        // No revision to rebase on: the destination's requeue builds a fresh write of this device's place.
        val a = Device(Place(3600, LATER, T_LATER, remoteRevision = null), listOf(row("mine")))
        val transport = RecordingTransport(
            pushResults = listOf(com.retro99.sync.domain.ProgressPushResult.Conflict("mine", cloud(120, EARLIER, T_EARLIER, revision = null, device = null))),
        )

        a.engine.push(listOf(row("mine")), transport, upload(3600, LATER, T_LATER), requeueLocal = requeue)

        assertEquals(listOf("requeued"), a.outbox.enqueuedIds)
        assertEquals(listOf("requeued"), a.outbox.getPending(ACCOUNT).map { it.mutationId })
        assertEquals(3600, a.local.position)
        assertEquals(120, a.cloudCopy?.position, "the bar at open still has the other place")
    }

    @Test
    fun `a rejected upload at the same place leaves nothing waiting`() = runTest {
        val a = Device(Place(3600, EARLIER, T_EARLIER), listOf(row("mine")))
        val transport = RecordingTransport(
            pushResults = listOf(com.retro99.sync.domain.ProgressPushResult.Conflict("mine", cloud(3598, LATER, T_LATER, revision = "12"))),
        )

        a.engine.push(listOf(row("mine")), transport, upload(3600, EARLIER, T_EARLIER))

        assertTrue(a.outbox.getPending(ACCOUNT).isEmpty(), "left: ${a.outbox.getPending(ACCOUNT).map { it.mutationId }}")
        assertEquals(3600, a.local.position)
        assertEquals(listOf(RevisionUpdate(BOOK, 12L, 3L)), a.positions.revisionUpdates)
    }

    @Test
    fun `a settled preserved row does not block a later forward download`() = runTest {
        val a = Device(Place(3600, EARLIER, T_EARLIER), listOf(row("mine", state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED)))

        a.engine.applyRemote(cloud(3598, LATER, T_LATER, revision = "12"), ACCOUNT)
        val outcome = a.engine.applyRemote(cloud(3800, LATEST, T_LATEST, revision = "13"), ACCOUNT)

        assertEquals(ProgressPullOutcome.AppliedToLocal, outcome)
        assertEquals(3800, a.local.position)
    }

    @Test
    fun `example 18 - a place kept with the bar is sent - then this device follows a later read-ahead`() = runTest {
        // Storyteller: the row kept after a 409, settled by the rule (this device newer and further).
        val a = Device(Place(3600, LATER, T_LATER, remoteRevision = null), listOf(row("mine", state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED)))
        val storyteller = RecordingTransport(
            fetchResults = mapOf(BOOK to cloud(120, EARLIER, T_EARLIER, revision = null, device = null)),
            pushResults = listOf(com.retro99.sync.domain.ProgressPushResult.Accepted("requeued", null)),
        )

        // The next sync (Storyteller refreshes at open) sends this device's place again ...
        a.engine.refreshRemoteBookIds(setOf(BOOK), ACCOUNT, storyteller, requeueLocal = requeue)
        a.engine.push(a.outbox.getPending(ACCOUNT), storyteller, upload(3600, LATER, T_LATER))
        assertEquals(listOf("requeued"), storyteller.pushedMutationIds)
        assertTrue(a.outbox.getPending(ACCOUNT).isEmpty(), "left: ${a.outbox.getPending(ACCOUNT).map { it.mutationId }}")

        // ... and B's later reading further ahead moves it forward.
        val outcome = a.engine.applyRemote(cloud(3800, LATEST, T_LATEST, revision = null, device = null), ACCOUNT)
        assertEquals(ProgressPullOutcome.AppliedToLocal, outcome)
        assertEquals(3800, a.local.position)
    }

    @Test
    fun `an accepted newer write settles the older preserved conflicts of its book`() = runTest {
        val older = row("older", generation = 2L, state = SyncOutboxEntry.STATE_CONFLICT_PRESERVED)
        val newer = row("newer", generation = 3L)
        val a = Device(Place(3600, LATER, T_LATER), listOf(older, newer))
        val transport = RecordingTransport(pushResults = listOf(com.retro99.sync.domain.ProgressPushResult.Accepted("newer", "12")))

        a.engine.push(listOf(newer), transport, upload(3600, LATER, T_LATER))

        assertTrue(a.outbox.getPending(ACCOUNT).isEmpty(), "left: ${a.outbox.getPending(ACCOUNT).map { it.mutationId }}")
    }

    // --- Android Auto (example 12) ------------------------------------------------------------

    /** What HeadlessPlaybackSession saves: the file and an offset in it, no percent, no book time. */
    private fun car(observedAt: String, timestamp: Long) =
        Place(null, observedAt, timestamp, locatorHref = "track-40.mp3")

    @Test
    fun `example 12 - a 3 percent arriving while Android Auto plays does not replace its place`() = runTest {
        val a = Device(car(EARLIER, T_EARLIER))

        a.engine.applyRemote(cloud(null, LATER, T_LATER, bookTimeMs = 1_080_000), ACCOUNT)

        assertEquals("track-40.mp3", a.local.locatorHref)
        assertEquals(1_080_000L, a.cloudCopy?.bookTimeMs)
    }

    @Test
    fun `example 12 - Android Auto's later saves never settle the question by themselves`() = runTest {
        // The car keeps saving after B's 3% arrived: newer reading, but no place in the whole book,
        // so the rule cannot call it further ahead. The upload is kept for the question on a screen.
        val a = Device(car(LATER, T_LATER), listOf(row("car")))
        val transport = RecordingTransport(
            pushResults = listOf(
                com.retro99.sync.domain.ProgressPushResult.Conflict("car", cloud(null, EARLIER, T_EARLIER, bookTimeMs = 1_080_000)),
            ),
            acceptRebase = true,
        )

        a.engine.push(listOf(row("car")), transport, upload(null, LATER, T_LATER))

        assertEquals(1, transport.pushedMutationIds.size, "not sent again: ${transport.pushedMutationIds}")
        assertEquals(listOf("car"), a.outbox.conflictIds)
        assertEquals("track-40.mp3", a.local.locatorHref)
    }

    // --- Android Auto saves on the other device (examples 16 and 17) ------------------------------

    /** HeadlessPlaybackSession's save: the chapter, its place in the reading order, the offset in its audio. */
    private fun carSave(chapter: Int, offsetMs: Long, observedAt: String, timestamp: Long) =
        cloud(null, observedAt, timestamp, device = "phone-a", href = "c$chapter.xhtml", offsetMs = offsetMs, track = chapter)

    /** B's own place: the same kind of row (B followed A's car listening before, or chose it). */
    private fun followed(chapter: Int, offsetMs: Long, origin: String = PositionEntity.ORIGIN_REMOTE) = Place(
        null, EARLIER, T_EARLIER, origin = origin, sourceDeviceId = "phone-a", locatorHref = "c$chapter.xhtml",
        totalProgression = null, audioTimestampMs = offsetMs, chapterIndex = chapter,
    )

    @Test
    fun `example 16 - a car save further on arrives and is followed silently`() = runTest {
        val b = Device(followed(40, 600_000))

        val outcome = b.engine.applyRemote(carSave(41, 120_000, LATER, T_LATER), ACCOUNT)

        assertEquals(ProgressPullOutcome.AppliedToLocal, outcome)
        assertEquals("c41.xhtml", b.local.locatorHref)
        assertEquals(120_000L, b.local.audioTimestampMs)
    }

    @Test
    fun `example 16 - a car save later in the same chapter is followed silently`() = runTest {
        val b = Device(followed(40, 600_000))

        val outcome = b.engine.applyRemote(carSave(40, 1_500_000, LATER, T_LATER), ACCOUNT)

        assertEquals(ProgressPullOutcome.AppliedToLocal, outcome)
        assertEquals(1_500_000L, b.local.audioTimestampMs)
    }

    @Test
    fun `example 17 - a car save 5 minutes back asks`() = runTest {
        val b = Device(followed(40, 600_000))

        val outcome = b.engine.applyRemote(carSave(40, 300_000, LATER, T_LATER), ACCOUNT)

        assertEquals(ProgressPullOutcome.PreservedLocalProgress, outcome)
        assertEquals(600_000L, b.local.audioTimestampMs)
        assertEquals(300_000L, b.cloudCopy?.audioTimestampMs)
    }

    @Test
    fun `a car save 30 seconds back in the same chapter changes nothing`() = runTest {
        val b = Device(followed(40, 600_000))

        b.engine.applyRemote(carSave(40, 570_000, LATER, T_LATER), ACCOUNT)

        assertEquals(600_000L, b.local.audioTimestampMs)
        assertEquals(listOf(BOOK), b.positions.deletedRemoteBookIds)
    }

    @Test
    fun `after the person chose a car position the next car save asks nothing`() = runTest {
        // B chose A's car position (ResolvePositionConflictUseCase keeps its reading time and origin remote).
        val b = Device(followed(40, 300_000))

        val outcome = b.engine.applyRemote(carSave(40, 900_000, LATER, T_LATER), ACCOUNT)

        assertEquals(ProgressPullOutcome.AppliedToLocal, outcome)
        assertEquals(900_000L, b.local.audioTimestampMs)
    }
}
