package com.retro99.books.data.transfer

import com.retro99.analytics.api.ProductAnalyticsEvent
import com.retro99.analytics.api.ProductOutcome
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.books.data.CONTENT_HASH_ALGORITHM
import com.retro99.books.data.InMemoryCloudFilesDatabase
import com.retro99.books.data.sha256
import com.retro99.books.data.toHexString
import com.retro99.books.domain.BackupAllResult
import com.retro99.books.domain.BookFileTransferRejectedException
import com.retro99.database.api.cloudfiles.CloudFileTransferEntity
import com.retro99.database.api.cloudfiles.CloudFilesDatabase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * LA3s (docs/library-audiobooks-replace-plan.md, S1-S6): the user's stop is a durable marker that
 * every enqueue of a track checks, atomically with writing it. One test per problem 1-6 of
 * "Open before the import screen" in docs/library-audiobooks-replace-report.txt, then the extras.
 */
class LibraryAudiobookStopRuleTest {

    private val ACTIVE = setOf("pending", "transferring", "verifying", "finalizing")

    private fun twelveOldRows() = (0 until 12).map { cloudTrack(it, of = 12) }

    private fun stopped(fixture: AudiobookCloudFixture) = fixture.transfers().any { it.transferId == "stopped-$AB_BOOK" }

    // Problem 1: a cancel of a stale track that waits on its network cancel while the replacement runs.
    @Test
    fun problem1ACancelOfAStaleTrackWaitingOnItsNetworkCancelStopsTheReplacement() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 10, cloudFiles = twelveOldRows())
        // Track 11 of the old version was still going up: its path is stale.
        fixture.files.insertTransfer(upload(10, "pending"))
        fixture.usage.heldCall = 1
        val transport = AudiobookTransport(fixture.store).apply { holdCancel = CompletableDeferred() }
        val engine = fixture.engine(transport)

        // The user's Back up after the replace waits in its space check...
        launch { runCatching { engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) } }
        advanceUntilIdle()
        // ...when the user stops track 11, whose cancel then waits on the network.
        launch { engine.cancelTransfer("pending-10") }
        advanceUntilIdle()
        fixture.usage.release.complete(Unit)
        advanceUntilIdle()
        transport.holdCancel!!.complete(Unit)
        advanceUntilIdle()

        assertEquals(emptyList(), transport.reserved, "reserved")
        assertTrue(stopped(fixture), "the stop marker stays")
    }

    // Problem 2: a cancel of track 1 between backUp's first enqueue and the sequence's own, on real threads.
    @Test
    fun problem2ACancelOfTrack1BeforeTheSequencesFirstEnqueueQueuesNoOtherTrack() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 3)
        val database = OnReplacementEnded(fixture.files)
        // Track 1's first reserve waits until it is cancelled, so the cancel finds it in flight.
        val transport = AudiobookTransport(fixture.store, holdFirstReserveAt = setOf(trackPath(0)))
        val app = Job()
        val engine = fixture.engine(transport, cloudFiles = database, job = app, queueContext = Dispatchers.Default)
        // backUp ends the replacement right after its first enqueue returned and before it starts the
        // sequence: the user stops track 1 there.
        database.onReplacementEnded = {
            database.onReplacementEnded = null
            engine.cancelTransfer(fixture.transfers().single { it.relativePath == trackPath(0) }.transferId)
        }

        withContext(Dispatchers.Default) {
            runCatching { engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) }
            // Without the rule the whole book goes up within moments.
            withTimeoutOrNull(2_000) { while (transport.finalized.size < 3) delay(20) }
        }
        app.cancel()

        assertEquals(emptyList(), transport.reserved.filter { it != trackPath(0) }, "reserved after track 1")
        assertEquals(emptyList(), transport.uploaded, "uploaded")
        assertTrue(stopped(fixture), "the stop marker stays")
    }

    // Problem 3: the import's auto-backup after the replace no longer clears the user's stop.
    @Test
    fun problem3AStoppedBookStaysStoppedThroughTheReplaceAndTheImportsAutoBackup() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 10, cloudFiles = twelveOldRows())
        (0 until 3).forEach { fixture.files.insertTransfer(upload(it, "completed")) }
        fixture.files.insertTransfer(upload(3, "pending"))
        val transport = AudiobookTransport(fixture.store)
        val engine = fixture.engine(transport)
        // The user stopped the old version at track 4.
        engine.cancelTransfer("pending-3")
        advanceUntilIdle()

        // The import replaced the tracks, then asked auto-backup.
        engine.backUpReplacedAudiobook(AB_BOOK)
        advanceUntilIdle()
        runCatching { engine.enqueueAutoUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) }
        advanceUntilIdle()

        assertEquals(emptyList(), transport.reserved, "reserved")
        assertTrue(stopped(fixture), "the stop marker stays")
    }

    // Problem 4, and the extra "Remove while a backUp is held in a stale delete".
    @Test
    fun problem4RemoveReturnsWhileABackUpHangsInAStaleDeleteAndTheBackUpThenQueuesNothing() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 10, cloudFiles = twelveOldRows())
        fixture.deletions.holdOnceAt += "file-${trackPath(0)}"
        val transport = AudiobookTransport(fixture.store)
        val engine = fixture.engine(transport)
        launch { runCatching { engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) } }
        advanceUntilIdle()

        var removed = false
        launch { engine.deleteRemoteBackup(AB_SERVER, AB_BOOK, "audiobook"); removed = true }
        advanceUntilIdle()
        assertTrue(removed, "Remove returned while the backUp's delete still hangs")

        fixture.deletions.release.complete(Unit)
        advanceUntilIdle()
        assertEquals(emptyList(), transport.reserved, "reserved")
        assertEquals(emptyList(), fixture.audiobookRows(), "rows")
        assertTrue(stopped(fixture), "the stop marker stays")
    }

    @Test
    fun problem4AutoBackupOfABookAnotherBackUpHoldsAnswersAtOnce() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 10, cloudFiles = twelveOldRows())
        fixture.deletions.holdAt += "file-${trackPath(0)}"
        val transport = AudiobookTransport(fixture.store)
        val engine = fixture.engine(transport)
        launch { runCatching { engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) } }
        advanceUntilIdle()

        var answered = false
        launch { runCatching { engine.enqueueAutoUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) }; answered = true }
        advanceUntilIdle()
        assertTrue(answered, "auto-backup answered while another backUp of the book runs")

        fixture.deletions.release.complete(Unit)
        advanceUntilIdle()
        assertEquals((0 until 10).map { trackPath(it) }, transport.reserved, "each track reserved once")
    }

    // Problem 5: an auto-backup during Remove, and the restart after it, upload nothing.
    @Test
    fun problem5AnAutoBackupDuringRemoveAndTheRestartAfterItUploadNothing() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 3, cloudFiles = (0 until 3).map { cloudTrack(it, of = 3) })
        (0 until 3).forEach { fixture.files.insertTransfer(upload(it, "completed")) }
        fixture.deletions.holdAt += "file-${trackPath(0)}"
        val transport = AudiobookTransport(fixture.store)
        val engine = fixture.engine(transport)

        launch { runCatching { engine.deleteRemoteBackup(AB_SERVER, AB_BOOK, "audiobook") } }
        advanceUntilIdle()
        launch { runCatching { engine.enqueueAutoUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) } }
        advanceUntilIdle()
        fixture.deletions.release.complete(Unit)
        advanceUntilIdle()
        val restarted = AudiobookTransport(fixture.store)
        fixture.engine(restarted).recoverPendingTransfers()
        advanceUntilIdle()

        assertEquals(emptyList(), transport.reserved, "reserved by the auto-backup")
        assertEquals(emptyList(), restarted.reserved, "reserved after the restart")
        assertEquals(emptyList(), fixture.audiobookRows(), "rows")
    }

    // Problem 6: a book stopped while Back up all ran is not counted, nor reported, as queued.
    @Test
    fun problem6ABookStoppedDuringBackUpAllIsNotCountedOrReportedAsQueued() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 3)
        fixture.usage.heldCall = 1
        val analytics = RecordingAnalytics()
        val transport = AudiobookTransport(fixture.store)
        val engine = fixture.engine(transport, analytics = analytics)
        var result: BackupAllResult? = null
        launch { result = engine.backupAll(AB_SERVER, AB_ATTESTATION) }
        advanceUntilIdle()
        // The book's backUp waits in its space check; the user stops the track an earlier tap queued.
        fixture.files.insertTransfer(upload(0, "pending"))
        engine.cancelTransfer("pending-0")
        advanceUntilIdle()
        fixture.usage.release.complete(Unit)
        advanceUntilIdle()

        assertEquals(0, assertNotNull(result).queuedCount, "queued")
        assertEquals(emptyList(), transport.reserved, "reserved")
        val queue = analytics.events.filterIsInstance<ProductAnalyticsEvent.BookBackupOperation>().filter { it.stage == "queue" }
        assertTrue(queue.none { it.outcome == ProductOutcome.Queued && it.queuedCount > 0 }, "reported as queued: $queue")
    }

    // -----------------------------------------------------------------------
    // Extras
    // -----------------------------------------------------------------------

    @Test
    fun aRemoveDuringTheSpaceCheckQueuesNothingAndTheMarkerStays() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 3)
        fixture.usage.heldCall = 1
        val transport = AudiobookTransport(fixture.store)
        val engine = fixture.engine(transport)
        launch { runCatching { engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) } }
        advanceUntilIdle()
        launch { runCatching { engine.deleteRemoteBackup(AB_SERVER, AB_BOOK, "audiobook") } }
        advanceUntilIdle()
        fixture.usage.release.complete(Unit)
        advanceUntilIdle()
        val restarted = AudiobookTransport(fixture.store)
        fixture.engine(restarted).recoverPendingTransfers()
        advanceUntilIdle()

        assertEquals(emptyList(), transport.reserved, "reserved")
        assertEquals(emptyList(), restarted.reserved, "reserved after a restart")
        assertTrue(stopped(fixture), "the stop marker stays")
    }

    @Test
    fun afterAStopAutoBackupQueuesNothingAndTheUsersOwnBackUpSendsTheBookAndClearsTheStop() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 3)
        val transport = AudiobookTransport(fixture.store, holdFirstReserveAt = setOf(trackPath(0)))
        val engine = fixture.engine(transport)
        engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()
        engine.cancelTransfer(fixture.transfers().single { it.relativePath == trackPath(0) }.transferId)
        advanceUntilIdle()

        runCatching { engine.enqueueAutoUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) }
        advanceUntilIdle()
        assertEquals(listOf(trackPath(0)), transport.reserved, "reserved after the stop by auto-backup")

        engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()
        assertEquals((0 until 3).map { trackPath(it) }, transport.finalized, "finalized")
        assertFalse(stopped(fixture), "the stop marker is gone")
        assertEquals(emptyList(), fixture.transfers().filter { it.state == "cancelled" }, "cancelled rows")
    }

    @Test
    fun aBookNotReplacedBacksUpStopsAndBacksUpAgainAsBefore() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 3)
        val transport = AudiobookTransport(fixture.store, holdFirstReserveAt = setOf(trackPath(1)))
        val engine = fixture.engine(transport)
        engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()
        assertEquals(listOf(trackPath(0)), transport.finalized, "finalized before the stop")
        engine.cancelTransfer(fixture.transfers().single { it.relativePath == trackPath(1) }.transferId)
        advanceUntilIdle()
        assertEquals(listOf(trackPath(0)), transport.finalized, "finalized after the stop")

        engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()
        assertEquals((0 until 3).map { trackPath(it) }, transport.finalized, "finalized")
        assertEquals(
            (0 until 3).map { trackPath(it) to "completed" },
            fixture.transfers().filter { it.transferId != "stopped-$AB_BOOK" }.map { it.relativePath to it.state }.sortedBy { it.first },
        )
        assertFalse(stopped(fixture), "the stop marker is gone")
    }

    // -----------------------------------------------------------------------
    // LA3s fix round 1 (G1-G4)
    // -----------------------------------------------------------------------

    // G1: a retry of a stopped book's track says it queued nothing.
    @Test
    fun g1RetryOfAStoppedBooksFailedTrackThrowsTheStopAndQueuesNothing() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 3)
        fixture.files.insertTransfer(upload(0, "failed"))
        fixture.files.insertTransfer(upload(1, "pending"))
        val transport = AudiobookTransport(fixture.store)
        val engine = fixture.engine(transport)
        engine.cancelTransfer("pending-1")
        advanceUntilIdle()

        val rejected = assertFailsWith<BookFileTransferRejectedException> { engine.retry("failed-0") }
        advanceUntilIdle()

        assertEquals("upload_stopped", rejected.reason, "reason")
        assertEquals(emptyList(), transport.reserved, "reserved")
        assertEquals("failed", fixture.files.getTransfer("failed-0")?.state, "the failed track")
        assertTrue(stopped(fixture), "the stop marker stays")
    }

    // G2, H1: the user's Back up during Remove waits for it, then backs up the whole book.
    @Test
    fun g2TheUsersBackUpDuringRemoveWaitsForItThenBacksUpTheWholeBook() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 4, cloudFiles = (0 until 2).map { cloudTrack(it, of = 4) })
        (0 until 2).forEach { fixture.files.insertTransfer(upload(it, "completed")) }
        // The user stopped tracks 3 and 4 earlier: their rows put those paths in Remove's list.
        (2 until 4).forEach { fixture.files.insertTransfer(upload(it, "cancelled")) }
        fixture.deletions.holdOnceAt += "file-${trackPath(1)}"
        val transport = AudiobookTransport(fixture.store)
        val engine = fixture.engine(transport)

        var removed = false
        launch { runCatching { engine.deleteRemoteBackup(AB_SERVER, AB_BOOK, "audiobook") }; removed = true }
        advanceUntilIdle()
        assertEquals(listOf("file-${trackPath(0)}"), fixture.deletions.deleted, "deleted before the Back up")
        // Remove waits in its second track's delete; the user taps Back up.
        var backUp: Result<String>? = null
        launch { backUp = runCatching { engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) } }
        advanceUntilIdle()
        assertTrue(stopped(fixture), "the stop marker while Remove runs")
        assertEquals(emptyList(), transport.reserved, "reserved while Remove runs")
        assertEquals(emptyList(), fixture.transfers().filter { it.state in ACTIVE }.map { it.relativePath }, "queued while Remove runs")

        fixture.deletions.release.complete(Unit)
        advanceUntilIdle()

        assertTrue(removed, "Remove returned")
        assertEquals(listOf("file-${trackPath(0)}", "file-${trackPath(1)}"), fixture.deletions.deleted, "deleted")
        assertTrue(assertNotNull(backUp).isSuccess, "Back up")
        assertEquals((0 until 4).map { trackPath(it) }, transport.finalized, "finalized by the Back up")
        assertEquals(emptyList(), fixture.transfers().filter { it.state == "cancelled" }.map { it.relativePath }, "cancelled")
        assertFalse(stopped(fixture), "the stop marker is gone")
    }

    // H1 on real threads: a Back up started just before Remove's first cancel loses no track to it.
    @Test
    fun h1ABackUpStartedJustBeforeRemovesFirstCancelEndsFullyQueued() = runTest(timeout = REAL_THREAD_TEST_TIMEOUT) {
        val fixture = AudiobookCloudFixture(this, trackCount = 4)
        // The user stopped every track earlier: the rows are Remove's paths, the first cancel is track 1's.
        (0 until 4).forEach { fixture.files.insertTransfer(upload(it, "cancelled")) }
        val database = BeforeRemovesFirstCancel(fixture.files)
        val transport = AudiobookTransport(fixture.store)
        val app = Job()
        val engine = fixture.engine(transport, cloudFiles = database, job = app, queueContext = Dispatchers.Default)

        // Track 1's reserve stays in flight until Remove has returned.
        transport.holdReserve = CompletableDeferred()
        withContext(Dispatchers.Default) {
            database.beforeFirstCancel = {
                launch { runCatching { engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) } }
                // Without H1 the Back up reserves track 1 within moments, and the cancel then reads it.
                withTimeoutOrNull(1_000) { while (transport.reserved.isEmpty()) delay(5) }
            }
            runCatching { engine.deleteRemoteBackup(AB_SERVER, AB_BOOK, "audiobook") }
            transport.holdReserve?.complete(Unit)
            until { transport.finalized.size >= 4 }
        }
        app.cancel()

        assertEquals(emptyList(), fixture.transfers().filter { it.state == "cancelled" }.map { it.relativePath }, "cancelled")
        assertEquals((0 until 4).map { trackPath(it) }, transport.finalized, "finalized by the Back up")
        // Remove's deletes ran before the Back up queued anything: none of its tracks went from Parrot Cloud.
        assertEquals(emptyList(), fixture.deletions.deleted, "deleted")
        assertEquals((0 until 4).map { trackPath(it) }, fixture.audiobookRows().map { it.relativePath }.sorted(), "in Parrot Cloud")
    }

    // H2: Remove's cancel of a track in flight leaves no cancelled row; the marker alone keeps the book stopped.
    @Test
    fun h2RemoveOfATrackInFlightLeavesNoCancelledRowAndTheBookStaysStopped() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 3)
        val transport = AudiobookTransport(fixture.store, holdFirstReserveAt = setOf(trackPath(0)))
        val engine = fixture.engine(transport)
        launch { runCatching { engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) } }
        advanceUntilIdle()
        assertEquals(listOf(trackPath(0)), transport.reserved, "track 1 in flight")

        engine.deleteRemoteBackup(AB_SERVER, AB_BOOK, "audiobook")
        advanceUntilIdle()
        assertEquals(emptyList(), fixture.transfers().filter { it.state == "cancelled" }.map { it.relativePath }, "cancelled")
        assertTrue(stopped(fixture), "the stop marker stays")

        runCatching { engine.enqueueAutoUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) }
        advanceUntilIdle()
        assertEquals(listOf(trackPath(0)), transport.reserved, "reserved after the auto-backup")
        assertEquals(emptyList(), fixture.transfers().filter { it.direction == "upload" && it.state in ACTIVE }, "queued")
    }

    // H1: a Remove that fails on a delete still unregisters, so the user's later Back up does not wait for it.
    @Test
    fun h1ARemoveThatFailsOnADeleteDoesNotHoldALaterBackUp() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 3, cloudFiles = listOf(cloudTrack(0, of = 3)))
        fixture.deletions.failAt += "file-${trackPath(0)}"
        val transport = AudiobookTransport(fixture.store)
        val engine = fixture.engine(transport)
        assertTrue(runCatching { engine.deleteRemoteBackup(AB_SERVER, AB_BOOK, "audiobook") }.isFailure, "Remove failed")

        val queued = withTimeoutOrNull(10_000) { engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) }
        advanceUntilIdle()
        assertNotNull(queued, "the Back up after the failed Remove")
        assertFalse(stopped(fixture), "the stop marker is gone")
    }

    // J1: the user's Back up during their cancel of a track waits for the cancel, then backs up the whole book.
    @Test
    fun j1TheUsersBackUpDuringACancelWaitingOnTheNetworkWaitsForItThenBacksUpTheWholeBook() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 3)
        val transport = AudiobookTransport(fixture.store, holdFirstReserveAt = setOf(trackPath(0)))
        val engine = fixture.engine(transport)
        launch { runCatching { engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) } }
        advanceUntilIdle()
        assertEquals(listOf(trackPath(0)), transport.reserved, "track 1 in flight")

        // The user stops track 1; its network cancel takes its time.
        transport.holdCancel = CompletableDeferred()
        val track1 = fixture.transfers().single { it.relativePath == trackPath(0) }.transferId
        launch { engine.cancelTransfer(track1) }
        advanceUntilIdle()
        // The user taps Back up while the cancel waits.
        var backUp: Result<String>? = null
        launch { backUp = runCatching { engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) } }
        advanceUntilIdle()
        val markerDuring = stopped(fixture)
        val reservedDuring = transport.reserved.toList()
        val queuedDuring = fixture.transfers().filter { it.state in ACTIVE }.map { it.relativePath }
        // Released before any assertion: a failed one must not leave the cancel waiting forever.
        transport.holdCancel!!.complete(Unit)
        advanceUntilIdle()

        assertTrue(markerDuring, "the stop marker while the cancel runs")
        assertEquals(listOf(trackPath(0)), reservedDuring, "reserved while the cancel runs")
        assertEquals(emptyList(), queuedDuring, "queued while the cancel runs")

        assertTrue(assertNotNull(backUp).isSuccess, "Back up")
        assertEquals((0 until 3).map { trackPath(it) }, transport.finalized, "finalized by the Back up")
        assertEquals(emptyList(), fixture.transfers().filter { it.state == "cancelled" }.map { it.relativePath }, "cancelled")
        assertFalse(stopped(fixture), "the stop marker is gone")
    }

    // J1 on real threads: a Back up started while the cancel waits for the track's job to stop.
    @Test
    fun j1ABackUpStartedDuringTheCancelsJobStopEndsFullyQueued() = runTest(timeout = REAL_THREAD_TEST_TIMEOUT) {
        val fixture = AudiobookCloudFixture(this, trackCount = 3)
        val transport = AudiobookTransport(fixture.store, holdFirstReserveAt = setOf(trackPath(0)))
        transport.holdReserveCancel = CompletableDeferred()
        val app = Job()
        val engine = fixture.engine(transport, job = app, queueContext = Dispatchers.Default)

        val stoppedDuringTheCancel = withContext(Dispatchers.Default) {
            engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
            until { transport.reserved.isNotEmpty() }
            val track1 = fixture.transfers().single { it.relativePath == trackPath(0) }.transferId
            val cancel = launch { engine.cancelTransfer(track1) }
            // The marker is written; the cancel now waits in the job's cancelAndJoin.
            until { stopped(fixture) }
            launch { runCatching { engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) } }
            delay(300)
            val during = Triple(stopped(fixture), transport.reserved.toList(), cancel.isActive)
            transport.holdReserveCancel!!.complete(Unit)
            until { transport.finalized.size >= 3 }
            during
        }
        app.cancel()

        assertTrue(stoppedDuringTheCancel.third, "the cancel was still running")
        assertTrue(stoppedDuringTheCancel.first, "the stop marker while the cancel runs")
        assertEquals(listOf(trackPath(0)), stoppedDuringTheCancel.second, "reserved while the cancel runs")
        assertEquals(emptyList(), fixture.transfers().filter { it.state == "cancelled" }.map { it.relativePath }, "cancelled")
        assertEquals((0 until 3).map { trackPath(it) }, transport.finalized, "finalized by the Back up")
        assertFalse(stopped(fixture), "the stop marker is gone")
    }

    // L1: a track that completes while Remove's stop joins its job leaves no row, so a later Back up sends it again.
    @Test
    fun l1ATrackCompletedDuringRemovesJoinLeavesNoRowAndTheNextBackUpSendsItAgain() = runTest(timeout = 1.minutes) {
        val fixture = AudiobookCloudFixture(this, trackCount = 3)
        val transport = AudiobookTransport(fixture.store, holdFirstReserveAt = setOf(trackPath(0)))
        transport.holdReserveCancel = CompletableDeferred()
        val engine = fixture.engine(transport)
        launch { runCatching { engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) } }
        advanceUntilIdle()
        assertEquals(listOf(trackPath(0)), transport.reserved, "track 1 in flight")

        launch { engine.cancelUpload(AB_SERVER, AB_BOOK, "audiobook", trackPath(0), byRemove = true) }
        advanceUntilIdle()
        // The track completes while Remove's stop waits for its job.
        val row = fixture.transfers().single { it.relativePath == trackPath(0) }
        fixture.files.updateTransfer(row.copy(state = "completed"))
        // Released before any assertion: a failed one must not leave the join waiting forever.
        transport.holdReserveCancel!!.complete(Unit)
        advanceUntilIdle()
        val rowsAfterRemove = fixture.transfers().filter { it.relativePath == trackPath(0) }.map { it.state }

        engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()

        assertEquals(emptyList(), rowsAfterRemove, "rows of the removed track after Remove")
        assertEquals(2, transport.reserved.count { it == trackPath(0) }, "upload requests for the track")
    }

    // G3: the stale drop never leaves a cancelled row, so a restart finishes the replacement it died in.
    @Test
    fun g3TheStaleDropNeverLeavesACancelledRowAndTheRestartFinishesTheReplacement() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 10, cloudFiles = twelveOldRows())
        // Track 11 of the old version was still going up: its path is stale.
        fixture.files.insertTransfer(upload(10, "pending"))
        val dying = DiesAtTheStaleRow(fixture.files, staleId = "pending-10")
        val app = Job()
        val engine = fixture.engine(AudiobookTransport(fixture.store), cloudFiles = dying, job = app)
        runCatching { engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) }
        advanceUntilIdle()
        app.cancel()

        val restarted = AudiobookTransport(fixture.store)
        fixture.engine(restarted).recoverPendingTransfers()
        advanceUntilIdle()

        assertEquals((0 until 10).map { trackPath(it) }, restarted.reserved, "reserved after the restart")
        assertEquals(emptyList(), dying.cancelled, "rows written cancelled")
    }

    // G4: a stop after backUp marked the replacement and before its first enqueue leaves no replacing marker.
    @Test
    fun g4ABackUpStoppedAfterItMarkedTheReplacementLeavesNoReplacingMarker() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 10, cloudFiles = twelveOldRows())
        fixture.deletions.holdAt += "file-${trackPath(0)}"
        val transport = AudiobookTransport(fixture.store)
        val engine = fixture.engine(transport)
        var result: Result<String>? = null
        launch { result = runCatching { engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) } }
        advanceUntilIdle()
        assertTrue(fixture.transfers().any { it.transferId == "replacing-$AB_BOOK" }, "replacing while the stale delete is held")
        // The user stops the track an earlier tap queued.
        fixture.files.insertTransfer(upload(0, "pending"))
        engine.cancelTransfer("pending-0")
        advanceUntilIdle()
        fixture.deletions.release.complete(Unit)
        advanceUntilIdle()

        val stoppedBy = assertNotNull(result).exceptionOrNull() as? BookFileTransferRejectedException
        assertEquals("upload_stopped", stoppedBy?.reason, "backUp")
        assertEquals(emptyList(), transport.reserved, "reserved")
        assertEquals(emptyList(), fixture.transfers().map { it.transferId }.filter { it == "replacing-$AB_BOOK" }, "replacing marker")
    }

    private class Died : Exception("the app died here")

    /**
     * The app dies when [staleId] is written cancelled (the write lands, then nothing more runs) or
     * when it is deleted: the end of the stale row's drop either way. [cancelled] records the former.
     */
    private class DiesAtTheStaleRow(
        private val inner: InMemoryCloudFilesDatabase,
        private val staleId: String,
    ) : CloudFilesDatabase by inner {
        val cancelled = mutableListOf<String>()
        override suspend fun updateTransfer(transfer: CloudFileTransferEntity) {
            inner.updateTransfer(transfer)
            if (transfer.transferId == staleId && transfer.state == "cancelled") {
                cancelled += staleId
                throw Died()
            }
        }
        override suspend fun deleteTransfer(transferId: String) {
            inner.deleteTransfer(transferId)
            if (transferId == staleId) throw Died()
        }
    }

    /** Runs [onReplacementEnded] right after backUp deleted the book's replacing marker; writes one at a time, as SQLite. */
    private class OnReplacementEnded(private val inner: InMemoryCloudFilesDatabase) : CloudFilesDatabase by inner {
        private val writes = Mutex()
        var onReplacementEnded: (suspend () -> Unit)? = null
        override suspend fun insertTransfer(transfer: CloudFileTransferEntity) = writes.withLock { inner.insertTransfer(transfer) }
        override suspend fun updateTransfer(transfer: CloudFileTransferEntity) = writes.withLock { inner.updateTransfer(transfer) }
        override suspend fun deleteTransfer(transferId: String) {
            writes.withLock { inner.deleteTransfer(transferId) }
            if (transferId == "replacing-$AB_BOOK") onReplacementEnded?.invoke()
        }
    }

    /**
     * Runs [beforeFirstCancel] once, just before Remove's first cancel reads the book's transfers:
     * Remove ends the replacement, reads the book's uploads, then its first cancel reads them again.
     * Writes one at a time, as SQLite.
     */
    private class BeforeRemovesFirstCancel(val inner: InMemoryCloudFilesDatabase) : CloudFilesDatabase by inner {
        private val writes = Mutex()
        var beforeFirstCancel: (suspend () -> Unit)? = null
        private var readsSinceReplacementEnded: Int? = null
        override suspend fun insertTransfer(transfer: CloudFileTransferEntity) = writes.withLock { inner.insertTransfer(transfer) }
        override suspend fun updateTransfer(transfer: CloudFileTransferEntity) = writes.withLock { inner.updateTransfer(transfer) }
        override suspend fun deleteTransfer(transferId: String) {
            writes.withLock { inner.deleteTransfer(transferId) }
            if (transferId == "replacing-$AB_BOOK" && beforeFirstCancel != null) readsSinceReplacementEnded = 0
        }
        override fun observeTransfers(serverId: String, libraryBookId: String): Flow<List<CloudFileTransferEntity>> = flow {
            val reads = readsSinceReplacementEnded?.plus(1)
            readsSinceReplacementEnded = reads
            if (reads == 2) {
                readsSinceReplacementEnded = null
                beforeFirstCancel?.also { beforeFirstCancel = null }?.invoke()
            }
            emitAll(inner.observeTransfers(serverId, libraryBookId))
        }
    }

    private fun upload(index: Int, state: String) = CloudFileTransferEntity(
        transferId = "$state-$index",
        serverId = AB_SERVER,
        direction = "upload",
        libraryBookId = AB_BOOK,
        cloudBookFileId = "file-${trackPath(index)}",
        mediaType = "audiobook",
        stagingPath = null,
        sizeBytes = trackBytes(index).size.toLong(),
        bytesTransferred = 0,
        contentHash = sha256(trackBytes(index)).toHexString(),
        contentHashAlgorithm = CONTENT_HASH_ALGORITHM,
        uploadId = "upload-${trackPath(index)}",
        storagePath = null,
        tusUploadUrl = null,
        tusExpiresAt = null,
        rightsAttestation = Json.encodeToString(AB_ATTESTATION),
        relativePath = trackPath(index),
        sourcePath = "$AB_FOLDER/${trackName(index)}",
        state = state,
        attemptCount = 0,
        nextAttemptAt = null,
        lastError = null,
        createdAt = "2026-10-18T00:00:00Z",
        updatedAt = "2026-10-18T00:00:00Z",
    )

    /**
     * Waits for work on real threads to reach a state. The bound is only a backstop for a hang: a pass leaves as soon as the
     * state is there, and 5 s was too short when the Mac ran other builds (QA-BUG-1131: one run saw 1 of 3 tracks finalized).
     * It must end before runTest's own timeout, or a lost race shows as "the test body did not run to completion"
     * (QA-BUG-2513: the 60 s backstop equalled runTest's default 1 minute).
     */
    private suspend fun until(condition: () -> Boolean) = withTimeout(90_000) { while (!condition()) delay(5) }

    private val REAL_THREAD_TEST_TIMEOUT = 3.minutes
}
