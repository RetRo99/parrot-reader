package com.retro99.reader.ui.tts

import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.books.domain.PreparedChapterClaim
import com.retro99.books.domain.PreparedChapterClaimResult
import com.retro99.books.domain.PreparedChapterClaims
import com.retro99.database.api.tts.TtsPreparationJobDatabase
import com.retro99.database.api.tts.TtsPreparationJobEntity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import com.retro99.reader.ui.navigator.HEADLESS_EXTRACTION_VERSION
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The queue runner: one chapter at a time, in the queue's order, surviving a restart and an
 * app kill, and dropping a job that can never succeed instead of retrying it for ever.
 *
 * The ordering, the limit, the de-duplication and the drop reasons themselves are
 * [TtsPreparationQueuePolicyTest]'s; what is under test here is the runner that obeys them.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TtsPreparationQueueRunnerTest {

    private val jobs = FakeJobs()
    private val executor = FakeExecutor()
    private var world = TtsPreparationJobWorld(
        hasBook = true,
        hasVoice = true,
        hasAcceptedTerms = true,
        hasChapterText = true,
    )
    private var texts: (TtsPreparationJob) -> List<String> = { listOf("One.", "Two.") }
    private val dropped = mutableListOf<Pair<String, TtsPreparationDropReason>>()

    // --- adding -----------------------------------------------------------------------------

    @Test fun `a request is queued and starts at once when nothing is running`() = runTest {
        val runner = runner(this)
        assertEquals(TtsPreparationQueueAdmission.QUEUED, runner.request(request("c1.xhtml")))
        advanceUntilIdle()
        assertEquals(listOf("c1.xhtml"), executor.started.map { it.id.chapterHref })
    }

    @Test fun `asking again retries the queued chapter refused for storage`() = runTest {
        val runner = runner(this)
        executor.refuseForStorage = true
        assertEquals(TtsPreparationQueueAdmission.QUEUED, runner.request(request("next.xhtml")))
        advanceUntilIdle()
        assertEquals("next.xhtml", jobs.rows.single().chapterHref)
        assertEquals(listOf("next.xhtml"), executor.storageRefused)
        val blocked = checkNotNull(runner.storageBlockedJob.first())
        assertEquals("next.xhtml", blocked.identity.chapterHref)
        repeat(3) {
            runner.start()
            advanceUntilIdle()
        }
        assertEquals(0, jobs.rows.single().attemptCount)

        executor.refuseForStorage = false
        assertTrue(runner.retryStorageBlockedJob(blocked.jobId, blocked.identity))
        advanceUntilIdle()
        assertEquals(listOf("next.xhtml"), executor.started.map { it.id.chapterHref })
        assertTrue(jobs.rows.isEmpty())
        assertEquals(null, runner.storageBlockedJob.first())
        assertFalse(runner.retryStorageBlockedJob(blocked.jobId, blocked.identity))
        advanceUntilIdle()
        assertTrue(jobs.rows.isEmpty())
    }

    @Test fun `an exact cloud copy installed by the runner skips local generation`() = runTest {
        val runner = runner(this, prepareFromCloud = { job, chapterTexts ->
            assertEquals("c1.xhtml", job.identity.chapterHref)
            assertEquals(listOf("One.", "Two."), chapterTexts)
            true
        })
        runner.request(request("c1.xhtml"))
        advanceUntilIdle()

        assertEquals(emptyList(), executor.started)
        assertEquals(emptyList(), jobs.rows)
    }

    @Test fun `removing a cloud download cancels its wait before local generation`() = runTest {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var cancelled = false
        val runner = runner(this, prepareFromCloud = { _, _ ->
            entered.complete(Unit)
            try {
                release.await()
                false
            } finally {
                cancelled = true
            }
        })
        runner.request(request("c1.xhtml"))
        runCurrent()
        entered.await()
        val active = jobs.rows.single()

        runner.remove(active.jobId)
        runCurrent()
        val cancelledOnRemove = cancelled
        release.complete(Unit)
        advanceUntilIdle()

        assertTrue(cancelledOnRemove, "removing a running cloud download cancels its wait")
        assertEquals(emptyList(), executor.started)
        assertEquals(emptyList(), jobs.rows)
    }

    @Test fun `a second chapter waits for the first and then runs`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)
        runner.request(request("c1.xhtml"))
        advanceUntilIdle()
        assertEquals(TtsPreparationQueueAdmission.QUEUED, runner.request(request("c2.xhtml")))
        advanceUntilIdle()
        assertEquals(listOf("c1.xhtml"), executor.started.map { it.id.chapterHref })

        executor.finish()
        advanceUntilIdle()
        assertEquals(listOf("c1.xhtml", "c2.xhtml"), executor.started.map { it.id.chapterHref })
        // The finished chapter leaves the queue; the one now preparing is in it, and marked
        // as the active job, which is what survives a kill as the job to resume.
        assertEquals(listOf("c2.xhtml"), jobs.rows.map { it.chapterHref })
        assertEquals("running", jobs.rows.single().status)
    }

    @Test fun `the same chapter asked for twice is already queued and starts once`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)
        runner.request(request("c1.xhtml"))
        advanceUntilIdle()
        assertEquals(TtsPreparationQueueAdmission.ALREADY_QUEUED, runner.request(request("c1.xhtml")))
        advanceUntilIdle()
        assertEquals(1, executor.started.size)
    }

    @Test fun `a chapter asked for by hand lifts the book's hold at the tap and not when it finishes`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)

        runner.request(request("c1.xhtml"))
        assertEquals(listOf("c1.xhtml"), asked, "at the tap, before any work")
        advanceUntilIdle()
        executor.finish()
        advanceUntilIdle()

        assertEquals(listOf("c1.xhtml"), asked, "finishing the job lifts nothing")
    }

    @Test fun `automatic work does not lift the book's hold`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)

        runner.request(request("c1.xhtml", origin = TtsPreparationJobOrigin.AUTOMATIC))
        advanceUntilIdle()
        executor.finish()
        advanceUntilIdle()

        assertTrue(asked.isEmpty())
    }

    @Test fun `a chapter refused for a full queue does not lift the book's hold`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)
        repeat(10) { number -> runner.request(request("c$number.xhtml")) }
        advanceUntilIdle()
        asked.clear()

        assertEquals(TtsPreparationQueueAdmission.QUEUE_FULL, runner.request(request("c99.xhtml")))

        assertTrue(asked.isEmpty())
    }

    @Test fun `a manual job restored after a restart does not lift the book's hold`() = runTest {
        jobs.rows += entity("c1.xhtml", sequence = 1, status = "running")
        jobs.rows += entity("c2.xhtml", sequence = 2)
        executor.holdAtRunning = true

        val runner = runner(this)
        runner.start()
        advanceUntilIdle()
        executor.finish()
        advanceUntilIdle()
        executor.finish()
        advanceUntilIdle()

        assertEquals(2, executor.started.size)
        assertTrue(asked.isEmpty(), "only a tap lifts: $asked")
    }

    @Test fun `QA-BUG-1197 a chapter of a deleted book is answered BOOK_DELETED and nothing is queued`() = runTest {
        jobs.bookGone = true
        val runner = runner(this)
        assertEquals(TtsPreparationQueueAdmission.BOOK_DELETED, runner.request(request("c1.xhtml")))
        assertEquals(0, jobs.rows.size)
    }

    @Test fun `QA-BUG-1197 a manual ask for a deleted book lifts no hold`() = runTest {
        jobs.bookGone = true
        val runner = runner(this)
        runner.request(request("c1.xhtml"))
        assertTrue(asked.isEmpty(), "a gone book has no hold to lift: $asked")
    }

    @Test fun `QA-BUG-1203 a deleted book with a leftover row is answered BOOK_DELETED and the row goes`() = runTest {
        executor.holdAtRunning = true
        var onDevice = true
        val runner = runner(this, bookExists = { _, _ -> onDevice })
        runner.request(request("c1.xhtml"))
        advanceUntilIdle()
        asked.clear()
        onDevice = false
        assertEquals(TtsPreparationQueueAdmission.BOOK_DELETED, runner.request(request("c1.xhtml")))
        assertEquals(0, jobs.rows.size)
        assertTrue(asked.isEmpty(), "a gone book has no hold to lift: $asked")
        assertEquals(1, executor.cancels, "the running row's run is cancelled")
        assertEquals(listOf<PreparedChapterId?>(PreparedChapterId("book-1", "parrot-cloud", "c1.xhtml")), executor.cancelledIds, "QA-BUG-1220: the cancel names the run it stops")
    }

    @Test fun `QA-BUG-1203 a request for a gone copy leaves the other copys rows`() = runTest {
        executor.holdAtRunning = true
        var aOnDevice = true
        val runner = runner(this, bookExists = { _, server -> server != "server-a" || aOnDevice })
        runner.request(request("c1.xhtml", serverId = "server-a", bookId = "same-uuid"))
        runner.request(request("c1.xhtml", serverId = "server-b", bookId = "same-uuid"))
        advanceUntilIdle()
        aOnDevice = false
        assertEquals(
            TtsPreparationQueueAdmission.BOOK_DELETED,
            runner.request(request("c2.xhtml", serverId = "server-a", bookId = "same-uuid")),
        )
        assertEquals(listOf("server-b"), jobs.rows.map { row -> row.serverId }, "the live copy's rows stay")
        assertEquals(1, executor.cancels, "the gone copy's running row is cancelled")
    }

    @Test fun `QA-BUG-1203 a gone copys request does not cancel the live copys running row`() = runTest {
        executor.holdAtRunning = true
        var aOnDevice = true
        val runner = runner(this, bookExists = { _, server -> server != "server-a" || aOnDevice })
        runner.request(request("c1.xhtml", serverId = "server-b", bookId = "same-uuid"))
        runner.request(request("c2.xhtml", serverId = "server-a", bookId = "same-uuid"))
        advanceUntilIdle()
        aOnDevice = false
        assertEquals(
            TtsPreparationQueueAdmission.BOOK_DELETED,
            runner.request(request("c3.xhtml", serverId = "server-a", bookId = "same-uuid")),
        )
        assertEquals(listOf("server-b"), jobs.rows.map { row -> row.serverId })
        assertEquals("running", jobs.rows.single().status)
        assertEquals(0, executor.cancels, "the live copy's run goes on")
    }

    @Test fun `QA-BUG-1203 a presence check that throws counts as present`() = runTest {
        executor.holdAtRunning = true
        var throwing = false
        val runner = runner(this, bookExists = { _, _ -> if (throwing) error("no profile") else true })
        runner.request(request("c1.xhtml"))
        advanceUntilIdle()
        throwing = true
        val answer = runner.request(request("c1.xhtml"))
        assertEquals(TtsPreparationQueueAdmission.ALREADY_QUEUED, answer)
        assertEquals(1, jobs.rows.size)
        assertEquals(0, executor.cancels)
    }

    @Test fun `QA-BUG-1203 a row with no server stays while any copy is present`() = runTest {
        jobs.rows += entity("c1.xhtml", 1).copy(bookId = "same-uuid", serverId = null)
        val runner = runner(this, bookExists = { _, server -> server == null })
        assertEquals(
            TtsPreparationQueueAdmission.BOOK_DELETED,
            runner.request(request("c2.xhtml", serverId = "server-a", bookId = "same-uuid")),
        )
        assertEquals(listOf(null), jobs.rows.map { row -> row.serverId }, "the no-server row stays")
    }

    @Test fun `QA-BUG-1203 round 4 removing a job that once ran does not cancel another run`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)
        runner.request(request("c1.xhtml", bookId = "book-a"))
        advanceUntilIdle()
        runner.holdBook("book-a") // A's run stops; its row stays, queued
        advanceUntilIdle()
        // Another run of the one preparation, not the queue's (the reader's own).
        val own = executor.started.single()
        executor.start(own.copy(id = own.id.copy(bookId = "book-b")))
        val cancelsBefore = executor.cancels
        runner.removeBook("book-a")
        advanceUntilIdle()
        assertEquals(cancelsBefore, executor.cancels, "book-b's run goes on")
    }

    @Test fun `QA-BUG-1203 round 5 a run that starts between the removal's read and its delete is cancelled`() = runTest {
        val pumpGate = CompletableDeferred<Unit>()
        val removeGate = CompletableDeferred<Unit>()
        var cloudCancelled = false
        var cloudStarted = false
        val runner = runner(this, prepareFromCloud = { _, _ ->
            cloudStarted = true
            try { awaitCancellation() } catch (c: kotlinx.coroutines.CancellationException) { cloudCancelled = true; throw c }
        })
        runner.request(request("c1.xhtml"))
        var reads = 0
        jobs.afterQueue = { if (++reads == 1) pumpGate.await() }
        runCurrent() // pump has read the queue and waits
        jobs.beforeRemoveForBook = { removeGate.await() }
        val removal = async { runner.removeBook("book-1") }
        runCurrent() // the removal read the row as queued and waits to delete
        pumpGate.complete(Unit)
        runCurrent() // pump marks the row running and starts the cloud step
        assertTrue(cloudStarted)
        removeGate.complete(Unit)
        advanceUntilIdle()
        removal.await()
        assertTrue(cloudCancelled, "the run that began after the read is cancelled")
    }

    @Test fun `QA-BUG-1203 round 5 automatic work on a removed book is cancelled`() = runTest {
        val sliceGate = CompletableDeferred<Unit>()
        val removeGate = CompletableDeferred<Unit>()
        var cloudCancelled = false
        var cloudStarted = false
        val runner = runner(this, prepareFromCloud = { _, _ ->
            cloudStarted = true
            try { awaitCancellation() } catch (c: kotlinx.coroutines.CancellationException) { cloudCancelled = true; throw c }
        })
        runner.request(request("c1.xhtml", origin = TtsPreparationJobOrigin.AUTOMATIC))
        runCurrent()
        var reads = 0
        jobs.afterQueue = { if (++reads == 1) sliceGate.await() }
        val slice = async { runner.runAutomaticSlice(deadlineMillis = Long.MAX_VALUE) }
        runCurrent() // the slice has read the queue and waits
        jobs.beforeRemoveForBook = { removeGate.await() }
        val removal = async { runner.removeBook("book-1") }
        runCurrent() // the removal read the row as queued and waits to delete
        sliceGate.complete(Unit)
        runCurrent() // the slice marks the row running and starts the cloud step
        assertTrue(cloudStarted)
        removeGate.complete(Unit)
        runCurrent() // not advanceUntilIdle: the cloud step's own timeout would cancel it
        removal.await()
        assertTrue(cloudCancelled, "the automatic run on the removed book is cancelled")
        assertEquals(TtsAutomaticSliceResult.INTERRUPTED, slice.await())
    }

    @Test fun `QA-BUG-1203 round 6 a row removed after pump read it never starts a preparation`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val runner = runner(this)
        runner.request(request("c1.xhtml"))
        var gets = 0
        jobs.afterGet = { if (++gets == 2) gate.await() }
        runCurrent() // pump has read the row for the last time before it starts, and waits
        runner.removeBook("book-1")
        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(executor.started.isEmpty(), "nothing is prepared for the removed book: ${executor.started}")
    }

    @Test fun `QA-BUG-1203 round 6 an automatic slice does not start the cloud step for a row removed after its read`() = runTest {
        val gate = CompletableDeferred<Unit>()
        var cloudStarted = false
        val runner = runner(this, prepareFromCloud = { _, _ -> cloudStarted = true; false })
        runner.request(request("c1.xhtml", origin = TtsPreparationJobOrigin.AUTOMATIC))
        runCurrent()
        var reads = 0
        jobs.afterQueue = { if (++reads == 1) gate.await() }
        val slice = async { runner.runAutomaticSlice(deadlineMillis = Long.MAX_VALUE) }
        runCurrent() // the slice has read the queue and waits
        runner.removeBook("book-1")
        gate.complete(Unit)
        runCurrent()
        assertFalse(cloudStarted, "no cloud step for the removed book")
        slice.cancel()
    }

    @Test fun `QA-BUG-1203 round 6 a gone copys removal lets the live copys waiting rows run`() = runTest {
        jobs.rows += entity("c1.xhtml", 1, serverId = "server-a").copy(bookId = "same-uuid")
        jobs.rows += entity("c2.xhtml", 2, serverId = "server-b").copy(bookId = "same-uuid")
        val runner = runner(this, bookExists = { _, server -> server != "server-a" })
        assertEquals(
            TtsPreparationQueueAdmission.BOOK_DELETED,
            runner.request(request("c3.xhtml", serverId = "server-a", bookId = "same-uuid")),
        )
        advanceUntilIdle()
        assertEquals(listOf("c2.xhtml"), executor.started.map { input -> input.id.chapterHref })
    }

    @Test fun `QA-BUG-1203 round 6 a cancelled presence check cancels the request`() = runTest {
        val runner = runner(this, bookExists = { _, _ -> throw kotlinx.coroutines.CancellationException("cancelled") })
        assertFailsWith<kotlinx.coroutines.CancellationException> { runner.request(request("c1.xhtml")) }
        assertTrue(jobs.rows.isEmpty(), "a cancelled request adds nothing")
    }

    @Test fun `QA-BUG-1203 round 6 a cancelled presence check cancels the sweep`() = runTest {
        jobs.rows += entity("c1.xhtml", 1)
        val runner = runner(this)
        assertFailsWith<kotlinx.coroutines.CancellationException> {
            runner.removeBooksNotOnDevice { _, _ -> throw kotlinx.coroutines.CancellationException("cancelled") }
        }
        assertEquals(1, jobs.rows.size)
    }

    private suspend fun TestScope.removalAfterRunStarted(removal: suspend (TtsPreparationQueueRunner) -> Unit): Boolean {
        val pumpGate = CompletableDeferred<Unit>()
        val removeGate = CompletableDeferred<Unit>()
        var cloudCancelled = false
        var cloudStarted = false
        val runner = runner(this, prepareFromCloud = { _, _ ->
            cloudStarted = true
            try { awaitCancellation() } catch (c: kotlinx.coroutines.CancellationException) { cloudCancelled = true; throw c }
        })
        runner.request(request("c1.xhtml"))
        var reads = 0
        jobs.afterQueue = { if (++reads == 1) pumpGate.await() }
        runCurrent()
        jobs.beforeRemove = { removeGate.await() }
        val removing = async { removal(runner) }
        runCurrent() // the removal read the row as queued and waits to delete
        pumpGate.complete(Unit)
        runCurrent()
        assertTrue(cloudStarted)
        removeGate.complete(Unit)
        advanceUntilIdle()
        removing.await()
        return cloudCancelled
    }

    @Test fun `QA-BUG-1203 round 6 removeVoice cancels a run that began after its read`() = runTest {
        assertTrue(removalAfterRunStarted { runner -> runner.removeVoice("kokoro:heart") }, "the run is cancelled")
    }

    @Test fun `QA-BUG-1203 round 6 clear cancels a run that began after its read`() = runTest {
        assertTrue(removalAfterRunStarted { runner -> runner.clear() }, "the run is cancelled")
    }

    /**
     * Round 7: c1 is running and a removal has read it as running and waits at the hook [arm] installs;
     * c1 then finishes and pump starts c2 (another book and voice), which stays running; then the
     * removal goes on. It must leave c2's run alone.
     */
    private suspend fun TestScope.secondRunStartedDuringRemoval(
        arm: (block: suspend () -> Unit) -> Unit,
        voiceOfFirst: String = "kokoro:heart",
        removal: suspend (TtsPreparationQueueRunner) -> Unit,
    ) {
        executor.holdAtRunning = true
        val gate = CompletableDeferred<Unit>()
        val runner = runner(this)
        runner.request(request("c1.xhtml", voiceId = voiceOfFirst))
        runner.request(request("c2.xhtml", voiceId = "ownvoice:other", bookId = "book-2"))
        runCurrent() // c1 runs, c2 waits
        var blocked = true
        arm { if (blocked) { blocked = false; gate.await() } }
        val removing = async { removal(runner) }
        runCurrent() // the removal has read c1 as running and waits
        executor.finish() // c1 ends and its row goes
        runCurrent() // pump starts c2
        assertEquals(listOf("c1.xhtml", "c2.xhtml"), executor.started.map { input -> input.id.chapterHref })
        gate.complete(Unit)
        runCurrent()
        removing.await()
    }

    @Test fun `QA-BUG-1203 round 7 removeVoice with a stale running snapshot does not cancel another voice's run`() = runTest {
        secondRunStartedDuringRemoval(
            arm = { block -> jobs.beforeRemove = block },
            voiceOfFirst = "ownvoice:me",
        ) { runner -> runner.removeVoice("ownvoice:me") }
        assertEquals(0, executor.cancels, "c2's run is not touched")
        assertTrue(executor.state.value is TtsChapterPreparationState.Running, "c2 is still preparing")
        assertEquals(listOf("running"), jobs.rows.map { row -> row.status })
    }

    @Test fun `QA-BUG-1203 round 7 remove of a job with a stale running snapshot does not cancel another run`() = runTest {
        secondRunStartedDuringRemoval(arm = { block -> jobs.beforeRemove = block }) { runner ->
            runner.remove("job-1")
        }
        assertEquals(0, executor.cancels, "c2's run is not touched")
        assertTrue(executor.state.value is TtsChapterPreparationState.Running, "c2 is still preparing")
    }

    @Test fun `QA-BUG-1203 round 7 holdBook with a stale running snapshot does not cancel another book's run`() = runTest {
        secondRunStartedDuringRemoval(arm = { block -> jobs.afterQueue = block }) { runner ->
            runner.holdBook("book-1")
        }
        assertEquals(0, executor.cancels, "book-2's run is not touched")
        assertTrue(executor.state.value is TtsChapterPreparationState.Running, "book-2 is still preparing")
    }

    @Test fun `QA-BUG-1203 round 7 a removal that lands between pump's last row check and the start stops the run`() = runTest {
        executor.holdAtRunning = true
        val gate = CompletableDeferred<Unit>()
        var armed = false
        var blocked = false
        // The last row check before the start is the first get after the language lookup.
        val runner = runner(this, language = { armed = true; null })
        jobs.afterGet = { if (armed && !blocked) { blocked = true; gate.await() } }
        runner.request(request("c1.xhtml"))
        runCurrent() // pump has read the row for the last time before it starts, and waits
        runner.removeBook("book-1") // the executor is idle: cancel is a no-op
        gate.complete(Unit)
        advanceUntilIdle()
        assertFalse(
            executor.state.value is TtsChapterPreparationState.Running,
            "a run of a removed book is stopped: ${executor.state.value}",
        )
    }

    @Test fun `QA-BUG-1203 round 7 a removal that lands before the cloud step is published cancels the cloud step`() = runTest {
        val gate = CompletableDeferred<Unit>()
        var armed = false
        var blocked = false
        var cloudStarted = false
        texts = { armed = true; listOf("One.") }
        val runner = runner(this, prepareFromCloud = { _, _ -> cloudStarted = true; awaitCancellation() })
        jobs.afterGet = { if (armed && !blocked) { blocked = true; gate.await() } }
        runner.request(request("c1.xhtml"))
        runCurrent() // pump's row check before the cloud step has read the row and waits
        runner.removeBook("book-1")
        gate.complete(Unit)
        advanceUntilIdle()
        assertFalse(cloudStarted, "no cloud step for the removed book")
    }

    @Test fun `QA-BUG-1203 round 3 a request for the live copy during a gone copys removal keeps its row`() = runTest {
        executor.holdAtRunning = true
        var gone = false
        var aChecks = 0
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val runner = runner(this, bookExists = { _, server ->
            if (server != "server-a" || !gone) {
                true
            } else {
                if (++aChecks == 2) { entered.complete(Unit); gate.await() }
                false
            }
        })
        runner.request(request("c1.xhtml", serverId = "server-a", bookId = "same-uuid"))
        advanceUntilIdle()
        gone = true
        val first = async { runner.request(request("c2.xhtml", serverId = "server-a", bookId = "same-uuid")) }
        runCurrent()
        entered.await()
        val second = async { runner.request(request("c1.xhtml", serverId = "server-b", bookId = "same-uuid")) }
        runCurrent()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(TtsPreparationQueueAdmission.BOOK_DELETED, first.await())
        assertEquals(TtsPreparationQueueAdmission.QUEUED, second.await())
        assertEquals(listOf("server-b"), jobs.rows.map { row -> row.serverId }, "the live copy's new row stays")
    }

    @Test fun `QA-BUG-1203 round 3 a gone copys row that starts running during its removal is cancelled`() = runTest {
        executor.holdAtRunning = true
        var gone = false
        var aChecks = 0
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val runner = runner(this, bookExists = { _, server ->
            if (server != "server-a" || !gone) {
                true
            } else {
                if (++aChecks == 2) { entered.complete(Unit); gate.await() }
                false
            }
        })
        runner.request(request("c1.xhtml", serverId = "server-b", bookId = "same-uuid"))
        runner.request(request("c2.xhtml", serverId = "server-a", bookId = "same-uuid"))
        advanceUntilIdle()
        gone = true
        val first = async { runner.request(request("c3.xhtml", serverId = "server-a", bookId = "same-uuid")) }
        runCurrent()
        entered.await()
        // The queued row of the gone copy is read as queued; now the live copy's chapter ends and it starts.
        executor.finish()
        advanceUntilIdle()
        assertEquals(listOf("c1.xhtml", "c2.xhtml"), executor.started.map { it.id.chapterHref })
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(TtsPreparationQueueAdmission.BOOK_DELETED, first.await())
        assertEquals(emptyList(), jobs.rows.map { row -> row.serverId }, "the gone copy's row is gone")
        assertEquals(1, executor.cancels, "its run, started meanwhile, is cancelled")
    }

    @Test fun `QA-BUG-1203 a deleted book with no row is answered BOOK_DELETED`() = runTest {
        jobs.bookGone = true
        val runner = runner(this, bookExists = { _, _ -> false })
        assertEquals(TtsPreparationQueueAdmission.BOOK_DELETED, runner.request(request("c1.xhtml")))
        assertEquals(0, jobs.rows.size)
    }

    @Test fun `QA-BUG-1203 a live book with a row is still answered ALREADY_QUEUED`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this, bookExists = { _, _ -> true })
        assertEquals(TtsPreparationQueueAdmission.QUEUED, runner.request(request("c1.xhtml")))
        advanceUntilIdle()
        assertEquals(TtsPreparationQueueAdmission.ALREADY_QUEUED, runner.request(request("c1.xhtml")))
        assertEquals(1, jobs.rows.size)
    }

    @Test fun `an eleventh chapter is refused and the queue is untouched`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)
        repeat(10) { number -> runner.request(request("c$number.xhtml")) }
        advanceUntilIdle()
        assertEquals(TtsPreparationQueueAdmission.QUEUE_FULL, runner.request(request("c99.xhtml")))
        advanceUntilIdle()
        assertEquals(10, jobs.rows.size)
    }

    @Test fun `the running job carries how many wait behind it - for the notification`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)
        runner.request(request("c1.xhtml"))
        runner.request(request("c2.xhtml"))
        runner.request(request("c3.xhtml"))
        advanceUntilIdle()
        assertEquals(2, executor.started.single().queuedAhead)
    }

    @Test fun `RA-62 the book's language is carried into manual and automatic work`() = runTest {
        val asked = mutableListOf<String>()
        val runner = runner(this, language = { job -> asked += job.identity.bookId; "fr-FR" })
        runner.request(request("c1.xhtml"))
        advanceUntilIdle()
        executor.automaticResult = TtsAutomaticSliceResult.COMPLETE
        jobs.rows += entity("a1.xhtml", sequence = 9, origin = "automatic")
        runner.runAutomaticSlice(deadlineMillis = Long.MAX_VALUE)
        assertEquals(listOf("c1.xhtml", "a1.xhtml"), executor.started.map { it.id.chapterHref })
        assertEquals(listOf<String?>("fr-FR", "fr-FR"), executor.started.map { it.language })
        assertTrue(asked.isNotEmpty())
    }

    @Test fun `the start sentence is carried into the work - so a resume keeps the same order`() = runTest {
        val runner = runner(this)
        runner.request(request("c1.xhtml", startSentenceIndex = 136))
        advanceUntilIdle()
        assertEquals(136, executor.started.single().startSentenceIndex)
    }

    // --- removing and stopping --------------------------------------------------------------

    @Test fun `removing a waiting job takes it out and leaves the running one alone`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)
        runner.request(request("c1.xhtml"))
        runner.request(request("c2.xhtml"))
        advanceUntilIdle()
        val waiting = jobs.rows.single { row -> row.chapterHref == "c2.xhtml" }

        runner.remove(waiting.jobId)
        advanceUntilIdle()

        assertEquals(listOf("c1.xhtml"), jobs.rows.map { it.chapterHref })
        assertEquals(0, executor.cancels)
    }

    @Test fun `QA-BUG-1220 removing the active copy stops its run and removing the other server's copy of the same chapter does not`() = runTest {
        executor.holdAtRunning = true
        executor.appliesIdRule = true
        val runner = runner(this)
        runner.request(request("c1.xhtml", serverId = "server-a", bookId = "same-uuid"))
        runner.request(request("c1.xhtml", serverId = "server-b", bookId = "same-uuid"))
        advanceUntilIdle()
        val waiting = jobs.rows.single { row -> row.serverId == "server-b" }
        runner.remove(waiting.jobId)
        advanceUntilIdle()
        assertTrue(executor.state.value is TtsChapterPreparationState.Running, "server-a's run goes on")

        val active = jobs.rows.single { row -> row.serverId == "server-a" }
        runner.remove(active.jobId)
        advanceUntilIdle()
        assertEquals(TtsChapterPreparationState.Cancelled("c1.xhtml"), executor.state.value)
        assertEquals(listOf<PreparedChapterId?>(PreparedChapterId("same-uuid", "server-a", "c1.xhtml")), executor.cancelledIds)
    }

    @Test fun `QA-BUG-1220 round 3 a removal of other rows never cancels with no id and stopping names the run`() = runTest {
        executor.holdAtRunning = true
        executor.appliesIdRule = true
        val runner = runner(this)
        runner.request(request("c1.xhtml", bookId = "book-1"))
        runner.request(request("c2.xhtml", bookId = "book-1"))
        runner.request(request("c1.xhtml", bookId = "book-2"))
        advanceUntilIdle()

        runner.remove(jobs.rows.single { row -> row.bookId == "book-1" && row.chapterHref == "c2.xhtml" }.jobId)
        runner.holdBook("book-2")
        runner.removeBook("book-2")
        advanceUntilIdle()
        assertEquals(emptyList<PreparedChapterId?>(), executor.cancelledIds, "book-1's run is not touched, no cancel(null)")

        runner.removeBook("book-1")
        advanceUntilIdle()
        assertEquals(listOf<PreparedChapterId?>(PreparedChapterId("book-1", "parrot-cloud", "c1.xhtml")), executor.cancelledIds)
    }

    @Test fun `stopping the active job cancels it and takes it out of the queue`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)
        runner.request(request("c1.xhtml"))
        advanceUntilIdle()
        val running = jobs.rows.single()

        runner.remove(running.jobId)
        advanceUntilIdle()

        assertEquals(1, executor.cancels)
        assertEquals(emptyList(), jobs.rows.map { it.chapterHref })
    }

    @Test fun `clearing the queue empties it and stops the one preparing now`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)
        runner.request(request("c1.xhtml"))
        runner.request(request("c2.xhtml"))
        runner.request(request("c3.xhtml"))
        advanceUntilIdle()

        runner.clear()
        advanceUntilIdle()

        // The design's confirmation: "Chapters already prepared stay. The one preparing now
        // stops." So the table is empty and the active job was cancelled; nothing here
        // deletes any audio.
        assertEquals(emptyList(), jobs.rows)
        assertEquals(1, executor.cancels)
    }

    @Test fun `RA-42 rows of a book gone from the device go and its run stops`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)
        runner.request(request("c1.xhtml", bookId = "book-1"))
        runner.request(request("c2.xhtml", bookId = "book-1"))
        runner.request(request("c1.xhtml", bookId = "book-2"))
        advanceUntilIdle()

        runner.removeBooksNotOnDevice { bookId, _ -> bookId != "book-1" }
        advanceUntilIdle()

        assertEquals(listOf("book-2"), jobs.rows.map { row -> row.bookId }, "the gone book's rows")
        assertEquals(1, executor.cancels, "the gone book's run")
    }

    @Test fun `RA-42 a book whose presence cannot be read keeps its rows`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)
        runner.request(request("c1.xhtml", bookId = "book-1"))
        advanceUntilIdle()

        runner.removeBooksNotOnDevice { _, _ -> error("no profile yet") }
        advanceUntilIdle()

        assertEquals(listOf("book-1"), jobs.rows.map { row -> row.bookId })
        assertEquals(0, executor.cancels)
    }

    @Test fun `RA-42 the sweep runs at app start only and never on the start a prepare or a reader makes`() = runTest {
        executor.holdAtRunning = true
        // A server book: a presence check that misreads it (round 1 asked library_books only).
        var gone = false // the book leaves after its chapters were asked (a request checks the book too)
        val runner = runner(this, bookExists = { bookId, _ -> !(gone && bookId == "server-book") })
        runner.request(request("c1.xhtml", serverId = "storyteller-1", bookId = "server-book"))
        runner.request(request("c2.xhtml", serverId = "storyteller-1", bookId = "server-book"))
        advanceUntilIdle()
        gone = true

        runner.start() // resume(): a reader opening, a prepare request
        advanceUntilIdle()

        assertEquals(listOf("server-book", "server-book"), jobs.rows.map { row -> row.bookId }, "rows after resume")
        assertEquals(0, executor.cancels, "the run after resume")

        runner.start(sweep = true) // the app start
        advanceUntilIdle()
        assertEquals(emptyList(), jobs.rows.map { row -> row.bookId }, "the sweep at app start removes")
    }

    @Test fun `RA-42 holding a book stops its run and keeps its rows until the delete is known`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)
        runner.request(request("c1.xhtml", bookId = "book-1"))
        runner.request(request("c2.xhtml", bookId = "book-1"))
        advanceUntilIdle()

        runner.holdBook("book-1")
        advanceUntilIdle()

        assertEquals(1, executor.cancels, "the run stops")
        assertEquals(listOf("c1.xhtml", "c2.xhtml"), jobs.rows.map { row -> row.chapterHref }, "rows kept while held")
        assertEquals(1, executor.started.size, "nothing of the held book starts")

        runner.releaseBook("book-1") // the delete failed
        advanceUntilIdle()
        assertEquals(listOf("c1.xhtml", "c1.xhtml"), executor.started.map { it.id.chapterHref }, "it carries on")

        runner.removeBook("book-1") // or it went
        advanceUntilIdle()
        assertEquals(emptyList(), jobs.rows)
    }

    @Test fun `RA-42 round 4 a delete between the last held check and the start writes nothing`() = runTest {
        // holdBook + the delete land after the runner's last check, before the run begins.
        executor.onStart = { input -> executor.writes.replaceBook(input.id.bookId) {} }
        val runner = runner(this)
        runner.request(request("c1.xhtml", bookId = "book-1"))
        advanceUntilIdle()

        assertEquals(1, executor.started.size, "the run started")
        assertEquals(emptyList(), executor.written, "nothing of the deleted book written")
    }

    @Test fun `RA-42 round 5 a delete landing between the last row check and the start writes nothing`() = runTest {
        lateinit var runner: TtsPreparationQueueRunner
        var armed = false
        // After the cloud wait the runner's next look at the row is its last; the whole delete lands in it.
        jobs.afterGet = { if (armed) { armed = false; delete(runner, "book-1") } }
        runner = runner(this, prepareFromCloud = { _, _ -> armed = true; false })
        runner.request(request("c1.xhtml", bookId = "book-1"))
        advanceUntilIdle()

        assertEquals(emptyList(), executor.written, "nothing of the deleted book written")
    }

    @Test fun `RA-42 round 5 a delete landing between the automatic slice's row check and its start writes nothing`() = runTest {
        // Passes before round 5 too: the delete's hold also cancels the slice. Kept for the reordered capture.
        lateinit var runner: TtsPreparationQueueRunner
        var armed = false
        jobs.afterGet = { if (armed) { armed = false; delete(runner, "book-1") } }
        executor.automaticResult = TtsAutomaticSliceResult.COMPLETE
        runner = runner(this, prepareFromCloud = { _, _ -> armed = true; false })
        jobs.rows += entity("a1.xhtml", sequence = 1, origin = "automatic")
        runner.runAutomaticSlice(deadlineMillis = Long.MAX_VALUE)

        assertEquals(emptyList(), executor.written, "nothing of the deleted book written")
    }

    @Test fun `RA-42 round 5 the app-start sweep leaves a delete's hold in place`() = runTest {
        val runner = runner(this)
        runner.holdBook("book-1") // a delete has begun
        runner.request(request("c1.xhtml", bookId = "book-1"))
        advanceUntilIdle()

        runner.removeBooksNotOnDevice { bookId, _ -> bookId != "book-1" } // the sweep overlaps it
        runner.request(request("c2.xhtml", bookId = "book-1"))
        advanceUntilIdle()

        assertEquals(0, executor.started.size, "still held by the delete")
    }

    @Test fun `deleting the own voice removes its queued chapters and keeps other voices`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)
        runner.request(request("c1.xhtml", voiceId = "kokoro:heart"))
        runner.request(request("c2.xhtml", voiceId = "ownvoice:me"))
        runner.request(request("c3.xhtml", voiceId = "ownvoice:me"))
        advanceUntilIdle()

        runner.removeVoice("ownvoice:me")
        advanceUntilIdle()

        assertEquals(listOf("c1.xhtml"), jobs.rows.map { row -> row.chapterHref }, "only the other voice's chapter is left")
    }

    @Test fun `deleting the own voice cancels the chapter that is preparing in it`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)
        runner.request(request("c1.xhtml", voiceId = "ownvoice:me"))
        runner.request(request("c2.xhtml", voiceId = "kokoro:heart"))
        advanceUntilIdle()
        assertEquals(1, executor.started.size, "the own voice chapter runs")

        runner.removeVoice("ownvoice:me")
        advanceUntilIdle()

        assertEquals(1, executor.cancels, "its run is cancelled")
        assertEquals(listOf("c2.xhtml"), executor.started.drop(1).map { it.id.chapterHref }, "the next chapter of another voice goes on")
    }

    @Test fun `deleting the own voice while a different voice runs cancels nothing`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)
        runner.request(request("c1.xhtml", voiceId = "kokoro:heart"))
        runner.request(request("c2.xhtml", voiceId = "ownvoice:me"))
        advanceUntilIdle()

        runner.removeVoice("ownvoice:me")
        advanceUntilIdle()

        assertEquals(0, executor.cancels)
        assertEquals(listOf("c1.xhtml"), jobs.rows.map { row -> row.chapterHref })
    }

    /** A delete as the app runs it: hold, rows removed with the hold ended, then the generation bumped. */
    private suspend fun delete(runner: TtsPreparationQueueRunner, bookId: String) {
        runner.holdBook(bookId)
        runner.removeBook(bookId)
        executor.writes.replaceBook(bookId) {}
    }

    @Test fun `RA-42 round 4 two holds of one book need two releases`() = runTest {
        val runner = runner(this)
        runner.holdBook("book-1")
        runner.holdBook("book-1") // a second delete of the same book
        runner.request(request("c1.xhtml", bookId = "book-1"))
        advanceUntilIdle()

        runner.releaseBook("book-1") // the first delete failed
        advanceUntilIdle()
        assertEquals(0, executor.started.size, "still held by the second delete")

        runner.releaseBook("book-1")
        advanceUntilIdle()
        assertEquals(listOf("c1.xhtml"), executor.started.map { it.id.chapterHref }, "it runs once no hold is left")
    }

    @Test fun `a job cancelled by the user does not come back`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)
        runner.request(request("c1.xhtml"))
        runner.request(request("c2.xhtml"))
        advanceUntilIdle()
        executor.cancelActive()
        advanceUntilIdle()
        assertEquals(listOf("c2.xhtml"), executor.started.drop(1).map { it.id.chapterHref })
        assertTrue(jobs.rows.none { row -> row.chapterHref == "c1.xhtml" })
    }

    // --- iPhone: iOS takes the app's time back (R16 / design D2) ------------------------------

    @Test fun `iOS taking the time back cancels the running chapter and the queue keeps the job`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)
        runner.request(request("c1.xhtml"))
        advanceUntilIdle()

        runner.pause()
        advanceUntilIdle()

        assertEquals(1, executor.cancels)
        assertEquals(listOf("c1.xhtml" to "queued"), jobs.rows.map { it.chapterHref to it.status })
        assertEquals(1, executor.started.size, "nothing starts again while paused")
    }

    @Test fun `a job paused by iOS resumes after a relaunch`() = runTest {
        executor.holdAtRunning = true
        val before = runner(this)
        before.request(request("c1.xhtml", startSentenceIndex = 0))
        advanceUntilIdle()
        before.pause()
        advanceUntilIdle()

        // The app is killed in the background; a new process builds a new runner on the same table.
        val after = runner(this)
        after.start()
        advanceUntilIdle()

        assertEquals(listOf("c1.xhtml", "c1.xhtml"), executor.started.map { it.id.chapterHref })
    }

    @Test fun `unpausing in the same process carries on with the kept job`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)
        runner.request(request("c1.xhtml"))
        advanceUntilIdle()
        runner.pause()
        advanceUntilIdle()

        runner.unpause()
        advanceUntilIdle()

        assertEquals(2, executor.started.size)
        assertEquals("c1.xhtml", executor.started.last().id.chapterHref)
    }

    // --- surviving a kill -------------------------------------------------------------------

    @Test fun `a claim left behind by a dead process goes back to the queue and resumes`() = runTest {
        // Given: the table as an app kill left it — one job marked running, two waiting.
        jobs.rows += entity("c1.xhtml", sequence = 1, status = "running")
        jobs.rows += entity("c2.xhtml", sequence = 2)
        jobs.rows += entity("c3.xhtml", sequence = 3)
        executor.holdAtRunning = true

        // When: the app starts again.
        val runner = runner(this)
        runner.start()
        advanceUntilIdle()

        // Then: the one that was running is the one that resumes, and in its own order.
        assertEquals(listOf("c1.xhtml"), executor.started.map { it.id.chapterHref })
        assertEquals(
            listOf("c1.xhtml", "c2.xhtml", "c3.xhtml"),
            jobs.rows.sortedBy { it.sequence }.map { it.chapterHref },
        )
    }

    @Test fun `the waiting jobs keep their order across a restart`() = runTest {
        jobs.rows += entity("manual-2", sequence = 5)
        jobs.rows += entity("auto-1", sequence = 2, origin = "automatic")
        jobs.rows += entity("manual-1", sequence = 3)
        executor.holdAtRunning = true

        val runner = runner(this)
        runner.start()
        advanceUntilIdle()

        // Manual before automatic, FIFO within each, whatever order the rows come back in.
        assertEquals(listOf("manual-1"), executor.started.map { it.id.chapterHref })
        executor.finish()
        advanceUntilIdle()
        assertEquals(listOf("manual-1", "manual-2"), executor.started.map { it.id.chapterHref })
    }

    @Test fun `a book the reader has open counts as present - cache or no cache`() {
        // Found on the Samsung: the book's presence was judged by the ebook cache alone, so
        // pressing Prepare on a chapter of an open book whose file the cache does not know
        // about dropped the job as "book_deleted" at once. The reader has it open; that is
        // the book being present.
        assertEquals(
            TtsPreparationJobWorld(
                hasBook = true,
                hasVoice = true,
                hasAcceptedTerms = true,
                hasChapterText = true,
            ),
            preparationJobWorld(
                hasCachedBook = false,
                canReaderServeChapter = true,
                hasVoice = true,
                hasAcceptedTerms = true,
            ),
        )
    }

    @Test fun `a book with neither a cached file nor an open reader is gone`() {
        assertEquals(
            false,
            preparationJobWorld(
                hasCachedBook = false,
                canReaderServeChapter = false,
                hasVoice = true,
                hasAcceptedTerms = true,
            ).hasBook,
        )
    }

    @Test fun `a cached book counts as present with no reader open at all`() {
        assertEquals(
            true,
            preparationJobWorld(
                hasCachedBook = true,
                canReaderServeChapter = false,
                hasVoice = true,
                hasAcceptedTerms = true,
            ).hasBook,
        )
    }

    @Test fun `a book a reader session has open is present - whatever chapter is on screen`() {
        // The Samsung, on "Prepare next 3": all three chapters were queued and dropped as
        // book_deleted within a tenth of a second. The book was open in front of the user.
        // canReaderServeChapter answers "can the reader hand me THIS chapter's sentences",
        // which is false for a chapter nobody has opened — and those are exactly the
        // chapters "Prepare next 3" queues. Whether the book is there is a different
        // question, and a session holding it open answers it.
        assertEquals(
            true,
            preparationJobWorld(
                hasCachedBook = false,
                canReaderServeChapter = false,
                readerHasBookOpen = true,
                hasVoice = true,
                hasAcceptedTerms = true,
            ).hasBook,
        )
    }

    @Test fun `a book with no cached file - no open session and no served chapter is gone`() {
        assertEquals(
            false,
            preparationJobWorld(
                hasCachedBook = false,
                canReaderServeChapter = false,
                readerHasBookOpen = false,
                hasVoice = true,
                hasAcceptedTerms = true,
            ).hasBook,
        )
    }

    // --- drops ------------------------------------------------------------------------------

    @Test fun `a job whose book has gone is dropped with its reason and the next one runs`() = runTest {
        val runner = runner(this)
        runner.request(request("c1.xhtml"))
        runner.request(request("c2.xhtml"))
        advanceUntilIdle()
        executor.started.clear()
        jobs.rows.clear()

        jobs.rows += entity("gone.xhtml", sequence = 1)
        jobs.rows += entity("fine.xhtml", sequence = 2)
        world = world.copy(hasBook = false)
        dropWorldFor = { job -> if (job.identity.chapterHref == "gone.xhtml") world else healthy }
        runner.start()
        advanceUntilIdle()

        assertEquals(
            listOf("gone.xhtml" to TtsPreparationDropReason.BOOK_DELETED),
            dropped,
        )
        assertEquals(listOf("fine.xhtml"), executor.started.map { it.id.chapterHref })
        assertTrue(jobs.rows.none { row -> row.chapterHref == "gone.xhtml" })
    }

    @Test fun `a chapter with no sentences is dropped rather than retried for ever`() = runTest {
        texts = { emptyList() }
        val runner = runner(this)
        runner.request(request("c1.xhtml"))
        advanceUntilIdle()
        assertEquals(
            listOf("c1.xhtml" to TtsPreparationDropReason.CHAPTER_TEXT_UNAVAILABLE),
            dropped,
        )
        assertEquals(emptyList(), jobs.rows)
        assertEquals(emptyList(), executor.started)
    }

    @Test fun `a failing job is counted and then dropped on its fourth turn`() = runTest {
        executor.failWith = TtsChapterPreparationFailure.SENTENCE_FAILED
        val runner = runner(this)
        runner.request(request("c1.xhtml"))
        advanceUntilIdle()

        // Three attempts, then the policy drops it: a broken chapter cannot hold the queue.
        assertEquals(3, executor.started.size)
        assertEquals(
            listOf("c1.xhtml" to TtsPreparationDropReason.TOO_MANY_ATTEMPTS),
            dropped,
        )
        assertEquals(emptyList(), jobs.rows)
    }

    @Test fun `a job for a voice that is no longer installed is dropped`() = runTest {
        dropWorldFor = { healthy.copy(hasVoice = false) }
        val runner = runner(this)
        runner.request(request("c1.xhtml"))
        advanceUntilIdle()
        assertEquals(listOf("c1.xhtml" to TtsPreparationDropReason.VOICE_PACK_MISSING), dropped)
    }

    @Test fun `a job whose voice terms are no longer accepted is dropped`() = runTest {
        dropWorldFor = { healthy.copy(hasAcceptedTerms = false) }
        val runner = runner(this)
        runner.request(request("c1.xhtml"))
        advanceUntilIdle()
        assertEquals(listOf("c1.xhtml" to TtsPreparationDropReason.TERMS_NOT_ACCEPTED), dropped)
    }

    @Test fun `changed or unresolvable System voice skips with a reason and no audio`() = runTest {
        listOf("changed.xhtml", "unresolved.xhtml").forEachIndexed { index, href ->
            jobs.rows += entity(href, sequence = index.toLong() + 1, origin = "automatic").copy(
                voiceKind = "system", voiceId = null,
                systemVoiceEngine = "engine.pkg", systemVoiceName = "voice", systemVoiceLocale = "en-US",
            )
        }
        dropWorldFor = { healthy.copy(systemVoiceMatches = false) }
        val runner = runner(this)

        repeat(2) { runner.runAutomaticSlice(deadlineMillis = 100L) }

        assertEquals(
            listOf(
                "changed.xhtml" to TtsPreparationDropReason.SYSTEM_VOICE_CHANGED,
                "unresolved.xhtml" to TtsPreparationDropReason.SYSTEM_VOICE_CHANGED,
            ),
            dropped,
        )
        assertEquals(emptyList(), executor.started)
    }

    @Test fun `automatic work yields to a manual request and manual runs first`() = runTest {
        val runner = runner(this)
        runner.request(request("automatic.xhtml", origin = TtsPreparationJobOrigin.AUTOMATIC))
        runCurrent()
        val automaticWorker = async { runner.runAutomaticSlice(deadlineMillis = 10_000L) }
        runCurrent()

        runner.request(request("manual.xhtml", origin = TtsPreparationJobOrigin.MANUAL))
        runCurrent()

        // The slice is stopped; the Worker that ran it is not cancelled and returns normally.
        assertEquals(TtsAutomaticSliceResult.INTERRUPTED, automaticWorker.await())
        assertEquals(listOf("automatic.xhtml", "manual.xhtml"), executor.started.map { it.id.chapterHref })
        assertEquals(listOf("automatic.xhtml"), jobs.rows.map { it.chapterHref })
        assertEquals("queued", jobs.rows.single().status)
    }

    @Test fun `switching off cancels automatic jobs and keeps manual requests`() = runTest {
        jobs.rows += entity("manual.xhtml", sequence = 1, origin = "manual")
        jobs.rows += entity("automatic.xhtml", sequence = 2, origin = "automatic")
        val runner = runner(this)

        runner.disableAutomatic()

        assertEquals(listOf("manual.xhtml"), jobs.rows.map { it.chapterHref })
    }

    @Test fun `manual request promotes the same automatic chapter to manual priority`() = runTest {
        val runner = runner(this)
        runner.request(request("same.xhtml", origin = TtsPreparationJobOrigin.AUTOMATIC))

        assertEquals(TtsPreparationQueueAdmission.QUEUED, runner.request(request("same.xhtml")))
        advanceUntilIdle()

        assertEquals(listOf("same.xhtml"), executor.started.map { it.id.chapterHref })
        assertEquals(emptyList(), jobs.rows)
    }

    @Test fun `automatic preparation never overwrites a user's other-settings chapter audio`() = runTest {
        jobs.rows += entity("other-settings.xhtml", sequence = 1, origin = "automatic")
        dropWorldFor = { healthy.copy(protectsUserAudio = true) }
        val runner = runner(this)

        runner.runAutomaticSlice(deadlineMillis = 100L)

        assertEquals(listOf("other-settings.xhtml" to TtsPreparationDropReason.USER_AUDIO_PROTECTED), dropped)
        assertEquals(emptyList(), executor.started)
    }

    // --- the next slice ---------------------------------------------------------------------

    @Test fun `a slice that runs out of time with work left is followed at once`() = runTest {
        jobs.rows += entity("long.xhtml", sequence = 1, origin = "automatic")
        executor.automaticResult = TtsAutomaticSliceResult.OUT_OF_TIME
        val runner = runner(this)
        var scheduled = 0

        val result = runAutomaticSliceAndFollow(
            slice = { runner.runAutomaticSlice(deadlineMillis = 100L) },
            workWaits = runner::automaticWorkWaits,
            scheduleNext = { scheduled++ },
        )

        assertEquals(TtsAutomaticSliceResult.OUT_OF_TIME, result)
        assertEquals(1, scheduled)
        assertEquals("queued", jobs.rows.single().status)
    }

    @Test fun `a finished chapter is followed at once only while another automatic one waits`() = runTest {
        jobs.rows += entity("one.xhtml", sequence = 1, origin = "automatic")
        jobs.rows += entity("two.xhtml", sequence = 2, origin = "automatic")
        executor.automaticResult = TtsAutomaticSliceResult.COMPLETE
        val runner = runner(this)
        var scheduled = 0

        repeat(2) {
            runAutomaticSliceAndFollow(
                slice = { runner.runAutomaticSlice(deadlineMillis = 100L) },
                workWaits = runner::automaticWorkWaits,
                scheduleNext = { scheduled++ },
            )
        }

        assertEquals(emptyList(), jobs.rows)
        assertEquals(1, scheduled)
    }

    @Test fun `no slice follows when nothing is queued - a manual job is ahead - a chapter was skipped or the budget is full`() = runTest {
        val runner = runner(this)
        var scheduled = 0
        suspend fun turn() = runAutomaticSliceAndFollow(
            slice = { runner.runAutomaticSlice(deadlineMillis = 100L) },
            workWaits = runner::automaticWorkWaits,
            scheduleNext = { scheduled++ },
        )

        assertEquals(TtsAutomaticSliceResult.YIELDED, turn()) // nothing to do

        jobs.rows += entity("manual.xhtml", sequence = 1, origin = "manual")
        jobs.rows += entity("skipped.xhtml", sequence = 2, origin = "automatic")
        jobs.rows += entity("waiting.xhtml", sequence = 3, origin = "automatic")
        assertEquals(TtsAutomaticSliceResult.BUSY, turn()) // a manual job is ahead

        jobs.rows.removeAt(0)
        dropWorldFor = { job ->
            if (job.identity.chapterHref == "skipped.xhtml") healthy.copy(hasVoice = false) else healthy
        }
        assertEquals(TtsAutomaticSliceResult.YIELDED, turn()) // a skip, although another waits
        assertEquals(listOf("waiting.xhtml"), jobs.rows.map { it.chapterHref })

        executor.automaticResult = TtsAutomaticSliceResult.YIELDED
        assertEquals(TtsAutomaticSliceResult.YIELDED, turn()) // the storage budget

        executor.automaticResult = TtsAutomaticSliceResult.FAILED
        assertEquals(TtsAutomaticSliceResult.FAILED, turn()) // WorkManager's own backoff retries this

        assertEquals(0, scheduled)
    }

    @Test fun `removing the chapter a slice is preparing ends the slice - not the Worker and the next chapter follows`() = runTest {
        jobs.rows += entity("removed.xhtml", sequence = 1, origin = "automatic")
        jobs.rows += entity("next.xhtml", sequence = 2, origin = "automatic")
        val runner = runner(this)
        var scheduled = 0
        val worker = async {
            runAutomaticSliceAndFollow(
                slice = { runner.runAutomaticSlice(deadlineMillis = 10_000L) },
                workWaits = runner::automaticWorkWaits,
                scheduleNext = { scheduled++ },
            )
        }
        runCurrent()

        runner.remove("job-removed.xhtml")
        runCurrent()

        assertEquals(TtsAutomaticSliceResult.INTERRUPTED, worker.await())
        assertEquals(1, scheduled)
        assertEquals(listOf("next.xhtml"), jobs.rows.map { it.chapterHref })
    }

    @Test fun `automatic work waits only when some is queued and nothing asked for by hand is ahead`() {
        val manual = entity("manual.xhtml", sequence = 1).toJob()
        val automatic = entity("automatic.xhtml", sequence = 2, origin = "automatic").toJob()

        assertEquals(false, automaticPreparationWaits(emptyList()))
        assertEquals(false, automaticPreparationWaits(listOf(manual)))
        assertEquals(false, automaticPreparationWaits(listOf(manual, automatic)))
        assertEquals(true, automaticPreparationWaits(listOf(automatic)))
    }

    @Test fun `no slice follows when the Worker is cancelled because constraints were lost`() = runTest {
        jobs.rows += entity("long.xhtml", sequence = 1, origin = "automatic")
        val runner = runner(this)
        var scheduled = 0

        val worker = launch {
            runAutomaticSliceAndFollow(
                slice = { runner.runAutomaticSlice(deadlineMillis = 10_000L) },
                workWaits = runner::automaticWorkWaits,
                scheduleNext = { scheduled++ },
            )
        }
        runCurrent()
        worker.cancel()
        runCurrent()

        assertTrue(worker.isCancelled)
        assertEquals(0, scheduled)
        assertEquals("queued", jobs.rows.single().status)
    }

    // --- claims across phones (prepare-smart Part 4a) ----------------------------------------

    @Test fun `a granted claim comes before generating and carries this device`() = runTest {
        jobs.rows += auto("one.xhtml", sequence = 1)
        executor.automaticResult = TtsAutomaticSliceResult.OUT_OF_TIME

        val result = runner(this, claims = claims()).runAutomaticSlice(deadlineMillis = 10_000L)

        assertEquals(TtsAutomaticSliceResult.OUT_OF_TIME, result)
        assertEquals(listOf("claim book-1 path-one.xhtml device-1 phone"), port.calls)
        assertEquals(listOf("one.xhtml"), executor.started.map { it.id.chapterHref })
    }

    @Test fun `a chapter another phone holds is skipped for now and the next one is tried`() = runTest {
        jobs.rows += auto("one.xhtml", sequence = 1)
        jobs.rows += auto("two.xhtml", sequence = 2)
        executor.automaticResult = TtsAutomaticSliceResult.OUT_OF_TIME
        port.answer = { path ->
            if (path == "path-one.xhtml") PreparedChapterClaimResult.Held("tablet", 600)
            else PreparedChapterClaimResult.Granted(1800)
        }
        val claims = claims()

        runner(this, claims = claims).runAutomaticSlice(deadlineMillis = 10_000L)

        assertEquals(listOf("two.xhtml"), executor.started.map { it.id.chapterHref })
        assertEquals("queued", jobs.rows.first { it.chapterHref == "one.xhtml" }.status)
        assertEquals(mapOf("job-one.xhtml" to "tablet"), claims.held.value)
    }

    @Test fun `when every waiting chapter is held the slice ends HELD and asks for no follow-up`() = runTest {
        jobs.rows += auto("one.xhtml", sequence = 1)
        jobs.rows += auto("two.xhtml", sequence = 2)
        port.answer = { PreparedChapterClaimResult.Held(null, 600) }
        val runner = runner(this, claims = claims())
        var scheduled = 0

        val result = runAutomaticSliceAndFollow(
            slice = { runner.runAutomaticSlice(deadlineMillis = 10_000L) },
            workWaits = runner::automaticWorkWaits,
            scheduleNext = { scheduled++ },
        )

        assertEquals(TtsAutomaticSliceResult.HELD, result)
        assertEquals(0, scheduled)
        assertEquals(emptyList(), executor.started)
        assertEquals(listOf("queued", "queued"), jobs.rows.map { it.status })
    }

    @Test fun `the next slice on the same chapter renews the claim`() = runTest {
        jobs.rows += auto("one.xhtml", sequence = 1)
        executor.automaticResult = TtsAutomaticSliceResult.OUT_OF_TIME
        val runner = runner(this, claims = claims())

        runner.runAutomaticSlice(deadlineMillis = 10_000L)
        runner.runAutomaticSlice(deadlineMillis = 10_000L)

        assertEquals(List(2) { "claim book-1 path-one.xhtml device-1 phone" }, port.calls)
    }

    @Test fun `removing - clearing - switching off and a manual takeover each give the claim back`() = runTest {
        val triggers = listOf<suspend (TtsPreparationQueueRunner) -> Unit>(
            { runner -> runner.remove("job-one.xhtml") },
            { runner -> runner.clear() },
            { runner -> runner.disableAutomatic() },
            { runner -> runner.request(request("one.xhtml", serverId = LOCAL_SERVER_ID)) },
        )
        for ((index, trigger) in triggers.withIndex()) {
            jobs.rows.clear()
            port.calls.clear()
            jobs.rows += auto("one.xhtml", sequence = 1)
            executor.automaticResult = TtsAutomaticSliceResult.OUT_OF_TIME
            val runner = runner(this, claims = claims())
            runner.runAutomaticSlice(deadlineMillis = 10_000L)

            trigger(runner)
            runCurrent()

            assertEquals("release book-1 path-one.xhtml device-1", port.calls.last(), "trigger $index")
        }
    }

    @Test fun `a slice cancelled because the Worker stopped gives the claim back`() = runTest {
        jobs.rows += auto("one.xhtml", sequence = 1)
        val runner = runner(this, claims = claims())
        val worker = launch { runner.runAutomaticSlice(deadlineMillis = 10_000L) }
        runCurrent()

        worker.cancel()
        runCurrent()

        assertEquals(
            listOf("claim book-1 path-one.xhtml device-1 phone", "release book-1 path-one.xhtml device-1"),
            port.calls,
        )
    }

    @Test fun `a claimed chapter dropped because its text is gone gives the claim back`() = runTest {
        jobs.rows += auto("one.xhtml", sequence = 1)
        executor.automaticResult = TtsAutomaticSliceResult.OUT_OF_TIME
        val runner = runner(this, claims = claims())
        runner.runAutomaticSlice(deadlineMillis = 10_000L)

        texts = { emptyList() }
        runner.runAutomaticSlice(deadlineMillis = 10_000L)
        runCurrent()

        assertEquals(emptyList(), jobs.rows)
        assertEquals("release book-1 path-one.xhtml device-1", port.calls.last())
    }

    @Test fun `a finished chapter keeps its claim until its backup has ended`() = runTest {
        jobs.rows += auto("one.xhtml", sequence = 1)
        executor.automaticResult = TtsAutomaticSliceResult.COMPLETE
        val claims = claims()

        runner(this, claims = claims).runAutomaticSlice(deadlineMillis = 10_000L)
        assertEquals(listOf("claim book-1 path-one.xhtml device-1 phone"), port.calls)

        claims.releaseAfterBackup("book-1", "path-other.xhtml")
        claims.releaseAfterBackup("book-1", "path-one.xhtml")
        claims.releaseAfterBackup("book-1", "path-one.xhtml")

        assertEquals(
            listOf("claim book-1 path-one.xhtml device-1 phone", "release book-1 path-one.xhtml device-1"),
            port.calls,
            "only this phone's own claim, and only once",
        )
    }

    @Test fun `a phone that cannot back up never claims but still skips what others hold`() = runTest {
        jobs.rows += auto("one.xhtml", sequence = 1)
        jobs.rows += auto("two.xhtml", sequence = 2)
        executor.automaticResult = TtsAutomaticSliceResult.OUT_OF_TIME
        canBackUp = false
        port.others = listOf(PreparedChapterClaim("path-one.xhtml", "device-2", "phone", 900))
        val claims = claims()

        runner(this, claims = claims).runAutomaticSlice(deadlineMillis = 10_000L)

        assertEquals(listOf("list book-1 device-1"), port.calls, "one look per book per slice, no claim")
        assertEquals(listOf("two.xhtml"), executor.started.map { it.id.chapterHref })
        assertEquals(mapOf("job-one.xhtml" to "phone"), claims.held.value)
    }

    @Test fun `offline generates unclaimed and makes no more claim calls in that slice`() = runTest {
        jobs.rows += auto("one.xhtml", sequence = 1)
        executor.automaticResult = TtsAutomaticSliceResult.OUT_OF_TIME
        port.answer = { PreparedChapterClaimResult.Unreachable }
        port.others = null

        runner(this, claims = claims()).runAutomaticSlice(deadlineMillis = 10_000L)
        assertEquals(listOf("one.xhtml"), executor.started.map { it.id.chapterHref })

        port.calls.clear()
        val two = auto("two.xhtml", sequence = 2).toJob()
        val three = auto("three.xhtml", sequence = 3).toJob()
        val slice = claims().slice(listOf(two, three))
        assertTrue(slice.mayGenerate(two))
        assertTrue(slice.mayGenerate(three))
        canBackUp = false
        assertTrue(slice.mayGenerate(two))
        assertEquals(listOf("claim book-1 path-two.xhtml device-1 phone"), port.calls)
    }

    @Test fun `a chapter asked for by hand never claims and never waits`() = runTest {
        port.answer = { PreparedChapterClaimResult.Held("phone", 600) }
        port.others = listOf(PreparedChapterClaim("path-one.xhtml", "device-2", "phone", 900))
        val runner = runner(this, claims = claims())

        runner.request(request("one.xhtml", serverId = LOCAL_SERVER_ID))
        advanceUntilIdle()

        assertEquals(listOf("one.xhtml"), executor.started.map { it.id.chapterHref })
        assertEquals(emptyList(), port.calls)
    }

    @Test fun `cloud first still comes before the claim and an installed copy is never claimed`() = runTest {
        jobs.rows += auto("one.xhtml", sequence = 1)
        executor.automaticResult = TtsAutomaticSliceResult.OUT_OF_TIME
        runner(this, prepareFromCloud = { job, _ -> port.calls += "cloud ${job.identity.chapterHref}"; false }, claims = claims())
            .runAutomaticSlice(deadlineMillis = 10_000L)
        assertEquals(listOf("cloud one.xhtml", "claim book-1 path-one.xhtml device-1 phone"), port.calls)

        port.calls.clear()
        val installed = runner(this, prepareFromCloud = { _, _ -> true }, claims = claims())
            .runAutomaticSlice(deadlineMillis = 10_000L)
        assertEquals(TtsAutomaticSliceResult.COMPLETE, installed)
        assertEquals(emptyList(), port.calls)
    }

    @Test fun `a chapter installed by cloud first is reported as from the cloud - a generated one is not`() = runTest {
        jobs.rows += auto("one.xhtml", sequence = 1)
        runner(this, prepareFromCloud = { _, _ -> true }).runAutomaticSlice(deadlineMillis = 10_000L)
        jobs.rows += auto("two.xhtml", sequence = 2)
        executor.automaticResult = TtsAutomaticSliceResult.COMPLETE
        runner(this).runAutomaticSlice(deadlineMillis = 10_000L)

        assertEquals(listOf("one.xhtml" to true, "two.xhtml" to false), completed)
    }

    @Test fun `a held chapter that arrives by cloud first leaves the queue as a cloud install`() = runTest {
        jobs.rows += auto("one.xhtml", sequence = 1)
        port.answer = { PreparedChapterClaimResult.Held("phone", 600) }
        val claims = claims()
        assertEquals(TtsAutomaticSliceResult.HELD, runner(this, claims = claims).runAutomaticSlice(deadlineMillis = 10_000L))
        assertEquals(mapOf("job-one.xhtml" to "phone"), claims.held.value)

        val arrived = runner(this, prepareFromCloud = { _, _ -> true }, claims = claims)
            .runAutomaticSlice(deadlineMillis = 10_000L)

        assertEquals(TtsAutomaticSliceResult.COMPLETE, arrived)
        assertEquals(emptyList(), jobs.rows.map { it.jobId })
        assertEquals(listOf("one.xhtml" to true), completed)
    }

    @Test fun `a catalogue book is never claimed`() = runTest {
        jobs.rows += entity("one.xhtml", sequence = 1, origin = "automatic")
        executor.automaticResult = TtsAutomaticSliceResult.OUT_OF_TIME

        runner(this, claims = claims()).runAutomaticSlice(deadlineMillis = 10_000L)

        assertEquals(listOf("one.xhtml"), executor.started.map { it.id.chapterHref })
        assertEquals(emptyList(), port.calls)
    }

    private val port = FakeClaimsPort()
    private var canBackUp = true

    private fun TestScope.claims() = TtsAutomaticChapterClaims(
        port = port,
        expiryScope = backgroundScope,
        deviceId = { "device-1" },
        deviceKind = { "phone" },
        canBackUp = { canBackUp },
        relativePath = { job -> "path-${job.identity.chapterHref}" },
    )

    private fun auto(href: String, sequence: Long) =
        entity(href, sequence = sequence, origin = "automatic", serverId = LOCAL_SERVER_ID)

    /** Parrot Cloud's claim RPCs, answered by the test and recorded in call order. */
    private class FakeClaimsPort : PreparedChapterClaims {
        val calls = mutableListOf<String>()
        var answer: (String) -> PreparedChapterClaimResult = { PreparedChapterClaimResult.Granted(1800) }
        var others: List<PreparedChapterClaim>? = emptyList()

        override suspend fun claim(
            libraryBookId: String,
            relativePath: String,
            deviceId: String,
            deviceKind: String?,
        ): PreparedChapterClaimResult {
            calls += "claim $libraryBookId $relativePath $deviceId $deviceKind"
            return answer(relativePath)
        }

        override suspend fun release(libraryBookId: String, relativePath: String, deviceId: String): Boolean {
            calls += "release $libraryBookId $relativePath $deviceId"
            return true
        }

        override suspend fun heldByOthers(libraryBookId: String, deviceId: String): List<PreparedChapterClaim>? {
            calls += "list $libraryBookId $deviceId"
            return others
        }
    }

    // --- helpers ----------------------------------------------------------------------------

    private val healthy = TtsPreparationJobWorld(
        hasBook = true,
        hasVoice = true,
        hasAcceptedTerms = true,
        hasChapterText = true,
    )

    private var dropWorldFor: (TtsPreparationJob) -> TtsPreparationJobWorld = { healthy }

    /**
     * The runner gets the test's dispatcher, so `advanceUntilIdle` drives its pump, but a
     * Job of its own rather than the test's: a pump left waiting on a chapter that the test
     * never finishes would otherwise keep `runTest` waiting for it until it timed out.
     */
    // --- RA-26: Stop and Clear hold automatic preparation; × never does ---------------------

    private val stopHold = TtsAutomaticStopHold(file = null, chargeMark = { null }, nowMs = { 0L })

    @Test fun `x on a row never holds - Stop and Clear do - and a manual request releases the hold`() = runTest {
        jobs.rows += entity("waiting.xhtml", sequence = 1, origin = "automatic")
        // The row turned running in the instant the × was tapped.
        jobs.rows += entity("just-running.xhtml", sequence = 2, status = "running", origin = "automatic")
        val runner = runner(this, stopHold = stopHold)

        runner.remove("job-waiting.xhtml")
        runner.remove("job-just-running.xhtml")
        advanceUntilIdle()
        assertFalse(stopHold.holds(), "× never holds")

        jobs.rows += entity("running.xhtml", sequence = 3, status = "running", origin = "automatic")
        runner.stop("job-running.xhtml")
        advanceUntilIdle()
        assertTrue(stopHold.holds(), "Stop holds")
        assertEquals(emptyList(), jobs.rows.map { it.chapterHref })

        runner.request(request("manual.xhtml"))
        advanceUntilIdle()
        assertFalse(stopHold.holds(), "a manual request releases the hold")

        runner.clear()
        advanceUntilIdle()
        assertTrue(stopHold.holds(), "Clear holds")
    }

    @Test fun `a held slice starts nothing automatic`() = runTest {
        jobs.rows += entity("automatic.xhtml", sequence = 1, origin = "automatic")
        val runner = runner(this, stopHold = stopHold)
        stopHold.stop()

        assertEquals(TtsAutomaticSliceResult.HELD, runner.runAutomaticSlice(deadlineMillis = 10_000L))
        assertFalse(runner.automaticWorkWaits(), "nothing waits while held")
        assertEquals(emptyList(), executor.started)
        assertEquals("queued", jobs.rows.single().status)
    }

    // --- RA-26 review: the notification's Cancel, through the real runner and hold ----------

    @Test fun `the notification's Cancel on an automatic chapter stops it and holds`() = runTest {
        jobs.rows += entity("running.xhtml", sequence = 1, status = "running", origin = "automatic")
        val runner = runner(this, stopHold = stopHold)
        var cancelled = 0

        cancelPreparationFromNotification(jobs, runner, suppress = {}, cancelPreparation = { cancelled++ })
        advanceUntilIdle()

        assertTrue(stopHold.holds(), "Cancel holds charging-time preparation")
        assertEquals(emptyList(), jobs.rows.map { it.chapterHref })
        assertEquals(0, cancelled)
    }

    @Test fun `the notification's Cancel on a chapter asked for by hand stops it without the hold`() = runTest {
        // Round 7: a run is cancelled by the runner's own active job, so the chapter really runs in it.
        executor.holdAtRunning = true
        val runner = runner(this, stopHold = stopHold)
        runner.request(request("running.xhtml"))
        advanceUntilIdle()
        var cancelled = 0

        cancelPreparationFromNotification(jobs, runner, suppress = {}, cancelPreparation = { cancelled++ })
        advanceUntilIdle()

        assertFalse(stopHold.holds(), "a manual preparation is cancelled without the hold")
        assertEquals(emptyList(), jobs.rows.map { it.chapterHref })
        assertEquals(0, cancelled)
        assertEquals(1, executor.cancels, "the running work was cancelled, not only the row")
    }

    @Test fun `the notification's Cancel stops only the row it read and not a manual chapter that started after`() = runTest {
        jobs.rows += entity("auto.xhtml", sequence = 1, status = "running", origin = "automatic")
        val runner = runner(this, stopHold = stopHold)
        var reads = 0
        // The automatic row finishes and a manual one starts between the two reads.
        val racing = object : TtsPreparationJobDatabase by jobs {
            override suspend fun queue(): List<TtsPreparationJobEntity> {
                if (++reads == 2) {
                    jobs.rows.clear()
                    jobs.rows += entity("manual.xhtml", sequence = 2, status = "running", origin = "manual")
                }
                return jobs.queue()
            }
        }

        cancelPreparationFromNotification(racing, runner, suppress = {}, cancelPreparation = {})
        advanceUntilIdle()

        assertEquals(listOf("manual.xhtml"), jobs.rows.map { it.chapterHref }, "the manual chapter stays")
        assertEquals(0, executor.cancels)
        assertFalse(stopHold.holds())
    }

    @Test fun `the notification's Cancel with no queue row running cancels the preparation itself`() = runTest {
        val runner = runner(this, stopHold = stopHold)
        var cancelled = 0

        cancelPreparationFromNotification(jobs, runner, suppress = {}, cancelPreparation = { cancelled++ })
        advanceUntilIdle()

        assertEquals(1, cancelled)
        assertFalse(stopHold.holds())
    }

    // --- RA-3 (b) review: heat pauses the real runner's slice -------------------------------

    @Test fun `heat puts the real runner's chapter back with its claim and lock released and it resumes when cool`() = runTest {
        jobs.rows += auto("one.xhtml", sequence = 1)
        val runner = runner(this, claims = claims())
        val hot = MutableStateFlow(false)
        var result: TtsAutomaticSliceResult? = null
        launch {
            result = runAutomaticSliceWhileCool(hot, deadlineMillis = 10_000L, nowMs = { 0L }) {
                runner.runAutomaticSlice(deadlineMillis = 10_000L)
            }
        }
        runCurrent()
        assertEquals("running", jobs.rows.single().status)

        hot.value = true
        runCurrent()

        assertEquals("queued", jobs.rows.single().status, "the chapter goes back to the queue")
        assertEquals(
            listOf("claim book-1 path-one.xhtml device-1 phone", "release book-1 path-one.xhtml device-1"),
            port.calls,
            "the claim is given back",
        )
        assertEquals(null, result, "still waiting for the phone to cool")

        executor.automaticResult = TtsAutomaticSliceResult.COMPLETE
        hot.value = false
        runCurrent()

        // A second slice ran at all, so the runner's one-at-a-time lock was released too.
        assertEquals(TtsAutomaticSliceResult.COMPLETE, result)
        assertEquals(listOf("one.xhtml", "one.xhtml"), executor.started.map { it.id.chapterHref })
    }

    // --- RA-35 round 1: "Prepare in <voice> instead" is scoped to this book ----------------

    @Test fun `a reader session resuming the queue keeps the running row so removing it stops the run`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)
        runner.request(request("c1.xhtml"))
        advanceUntilIdle()

        // What a reader session opening does (registerWithQueue -> resume): the run is in this process.
        runner.start()
        advanceUntilIdle()
        assertEquals("running", jobs.rows.single().status, "the live run's row stays running")

        runner.remove(jobs.rows.single().jobId)
        advanceUntilIdle()
        assertEquals(1, executor.cancels, "removing the running row stops its run")
    }

    @Test fun `Prepare in the chosen voice stops this book's running other-voice run and goes on from the same sentence`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)
        runner.request(request("c1.xhtml", startSentenceIndex = 40))
        advanceUntilIdle()
        runner.start()
        advanceUntilIdle()

        moveToVoice(runner, "c1.xhtml")
        advanceUntilIdle()

        assertEquals(1, executor.cancels, "the old voice's run is stopped")
        assertEquals(
            listOf(Triple("c1.xhtml", "kokoro:heart", 40), Triple("c1.xhtml", "supertonic:2", 40)),
            executor.started.map { Triple(it.id.chapterHref, it.settings.voiceId, it.startSentenceIndex) },
        )
        assertEquals(listOf("supertonic:2"), jobs.rows.map { it.voiceId })
    }

    @Test fun `Prepare in the chosen voice leaves another book's run in another voice going`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)
        runner.request(request("c9.xhtml").let { it.copy(identity = it.identity.copy(bookId = "book-2")) })
        advanceUntilIdle()
        runner.request(request("c2.xhtml"))
        advanceUntilIdle()

        moveToVoice(runner, "c2.xhtml")
        advanceUntilIdle()

        assertEquals(0, executor.cancels, "the other book's run is not cancelled")
        assertEquals(listOf("c9.xhtml"), executor.started.map { it.id.chapterHref })
        assertEquals(
            listOf("book-2" to "running", "book-1" to "queued"),
            jobs.rows.map { it.bookId to it.status },
        )
        assertEquals("supertonic:2", jobs.rows.last().voiceId)
    }

    @Test fun `Prepare in the chosen voice does not cancel another book's automatic run`() = runTest {
        jobs.rows += entity("auto.xhtml", sequence = 1, origin = "automatic").copy(bookId = "book-2")
        val runner = runner(this)
        val slice = backgroundScope.async { runner.runAutomaticSlice(deadlineMillis = Long.MAX_VALUE) }
        runCurrent()
        assertEquals("running", jobs.rows.single().status)
        // This book's hand-asked job in the other voice, as the reader sees it queued.
        jobs.rows += entity("c2.xhtml", sequence = 2)

        moveToVoice(runner, "c2.xhtml")
        runCurrent()

        assertEquals(0, executor.cancels, "the other book's automatic run is not cancelled by the move")
        assertTrue(jobs.rows.any { it.bookId == "book-2" }, "the other book's automatic chapter stays queued")
        slice.cancel()
    }

    @Test fun `Prepare in the chosen voice takes over this book's automatic run of the same chapter`() = runTest {
        jobs.rows += entity("c1.xhtml", sequence = 1, origin = "automatic").copy(startSentenceIndex = 12)
        executor.holdAtRunning = true
        val runner = runner(this)
        val slice = backgroundScope.async { runner.runAutomaticSlice(deadlineMillis = Long.MAX_VALUE) }
        runCurrent()
        assertEquals("running", jobs.rows.single().status)

        moveToVoice(runner, "c1.xhtml")
        advanceUntilIdle()

        assertEquals(
            Triple("c1.xhtml", "supertonic:2", 12),
            executor.started.last().let { Triple(it.id.chapterHref, it.settings.voiceId, it.startSentenceIndex) },
        )
        assertEquals(listOf("supertonic:2" to "manual"), jobs.rows.map { it.voiceId to it.origin })
        slice.cancel()
    }

    @Test fun `Prepare in the chosen voice leaves this book's automatic job of another chapter alone`() = runTest {
        jobs.rows += entity("c5.xhtml", sequence = 1, origin = "automatic")
        val runner = runner(this)

        assertEquals(emptyList(), moveToVoice(runner, "c1.xhtml"))
        assertEquals(listOf("kokoro:heart"), jobs.rows.map { it.voiceId })
    }

    // --- QA-BUG-2495: preparation follows the voice in use ------------------------------------

    @Test fun `a voice change while a chapter prepares cancels that run and starts the same chapter in the new voice`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)
        runner.request(request("c1.xhtml", startSentenceIndex = 40))
        advanceUntilIdle()
        runner.start()
        advanceUntilIdle()

        followVoice(runner, "supertonic:9")
        advanceUntilIdle()

        assertEquals(1, executor.cancels, "the old voice's run is cancelled")
        assertEquals(
            listOf(Triple("c1.xhtml", "kokoro:heart", 40), Triple("c1.xhtml", "supertonic:9", 40)),
            executor.started.map { Triple(it.id.chapterHref, it.settings.voiceId, it.startSentenceIndex) },
        )
        assertEquals(listOf("supertonic:9"), jobs.rows.map { it.voiceId })
    }

    @Test fun `choosing the voice already preparing changes nothing`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)
        runner.request(request("c1.xhtml"))
        advanceUntilIdle()
        runner.start()
        advanceUntilIdle()

        assertEquals(emptyList(), followVoice(runner, "kokoro:heart", model = "v1"))
        advanceUntilIdle()

        assertEquals(0, executor.cancels)
        assertEquals(1, executor.started.size)
    }

    @Test fun `a speed change restarts the run because the speed is in the prepared audio`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)
        runner.request(request("c1.xhtml"))
        advanceUntilIdle()
        runner.start()
        advanceUntilIdle()

        followVoice(runner, "kokoro:heart", model = "v1", rate = 125)
        advanceUntilIdle()

        assertEquals(1, executor.cancels)
        assertEquals(listOf(1.0f, 1.25f), executor.started.map { it.settings.rate })
    }

    @Test fun `switching back to the first voice asks for the first voice again`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)
        runner.request(request("c1.xhtml"))
        advanceUntilIdle()
        runner.start()
        advanceUntilIdle()

        followVoice(runner, "supertonic:9")
        advanceUntilIdle()
        followVoice(runner, "kokoro:heart", model = "v1")
        advanceUntilIdle()

        assertEquals(listOf("kokoro:heart", "supertonic:9", "kokoro:heart"), executor.started.map { it.settings.voiceId })
        assertEquals(listOf("kokoro:heart"), jobs.rows.map { it.voiceId })
    }

    @Test fun `a voice change leaves the night's automatic job and another book's job alone`() = runTest {
        jobs.rows += entity("auto.xhtml", sequence = 1, origin = "automatic")
        jobs.rows += entity("c9.xhtml", sequence = 2).copy(bookId = "book-2")
        val runner = runner(this)

        assertEquals(emptyList(), followVoice(runner, "supertonic:9"))
        assertEquals(listOf("kokoro:heart", "kokoro:heart"), jobs.rows.map { it.voiceId })
    }

    @Test fun `a job that finished after the queue was read is not asked again`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)
        runner.request(request("c1.xhtml"))
        advanceUntilIdle()
        val snapshot = jobs.queue().map { row -> row.toJob() }
        jobs.rows.clear() // it finished between the read and the remove

        val moved = followChosenVoice(
            queue = snapshot,
            bookId = "book-1",
            chosen = TtsPreparationJobIdentity("book-1", "parrot-cloud", "", "supertonic:9", "s1", 100, 100),
            voiceKind = TtsPreparationVoiceKind.NEURAL,
            remove = runner::remove,
            request = runner::request,
        )
        advanceUntilIdle()

        assertEquals(emptyList(), moved)
        assertTrue(jobs.rows.isEmpty(), "a finished chapter is not queued again")
    }

    @Test fun `a second voice change during a migration ends with one job per chapter in the newest voice`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)
        runner.request(request("c1.xhtml"))
        runner.request(request("c2.xhtml"))
        advanceUntilIdle()
        var voice = "supertonic:9"
        val follower = PreparationVoiceFollower(backgroundScope, 700) {
            followChosenVoice(
                queue = jobs.queue().map { row -> row.toJob() },
                bookId = "book-1",
                chosen = TtsPreparationJobIdentity("book-1", "parrot-cloud", "", voice, "s1", 100, 100),
                voiceKind = TtsPreparationVoiceKind.NEURAL,
                remove = { id -> delay(100); runner.remove(id) },
                request = runner::request,
            )
        }

        follower.changed()
        advanceTimeBy(850) // the second chapter is out of the queue, the first not yet, nothing asked again
        voice = "kokoro:af"
        follower.changed()
        advanceTimeBy(10_000)
        runCurrent()

        assertEquals(listOf("c1.xhtml", "c2.xhtml"), jobs.rows.sortedBy { it.sequence }.map { it.chapterHref })
        assertEquals(listOf("kokoro:af", "kokoro:af"), jobs.rows.map { it.voiceId })
    }

    private suspend fun followVoice(
        runner: TtsPreparationQueueRunner,
        voiceId: String,
        model: String? = "s1",
        rate: Int = 100,
    ) = followChosenVoice(
        queue = jobs.queue().map { row -> row.toJob() },
        bookId = "book-1",
        chosen = TtsPreparationJobIdentity("book-1", "parrot-cloud", "", voiceId, model, rate, 100),
        voiceKind = TtsPreparationVoiceKind.NEURAL,
        remove = runner::remove,
        request = runner::request,
    )

    // --- round 2 -------------------------------------------------------------------------------

    @Test fun `a dead process's running row still runs when the slice held the lock at start`() = runTest {
        jobs.rows += entity("auto.xhtml", sequence = 1, origin = "automatic").copy(bookId = "book-2")
        val runner = runner(this)
        val slice = backgroundScope.async { runner.runAutomaticSlice(deadlineMillis = Long.MAX_VALUE) }
        runCurrent()
        // The row a killed process left marked running; start() runs while the slice holds the lock.
        jobs.rows += entity("c1.xhtml", sequence = 2, status = "running")
        runner.start()
        runCurrent()

        slice.cancel()
        runCurrent()
        advanceUntilIdle()

        assertEquals("c1.xhtml", executor.started.last().id.chapterHref, "the stale row runs once the lock frees")
        assertTrue(jobs.rows.none { it.chapterHref == "c1.xhtml" }, "and runs to the end")
    }

    @Test fun `Prepare in the chosen voice keeps the chapter's place ahead of another book's queued chapter`() = runTest {
        executor.holdAtRunning = true
        val runner = runner(this)
        runner.request(request("c1.xhtml"))
        advanceUntilIdle()
        runner.request(request("c9.xhtml").let { it.copy(identity = it.identity.copy(bookId = "book-2")) })
        advanceUntilIdle()

        moveToVoice(runner, "c1.xhtml")
        advanceUntilIdle()

        assertEquals(
            "c1.xhtml" to "supertonic:2",
            executor.started.last().let { it.id.chapterHref to it.settings.voiceId },
            "the moved chapter runs before the other book's",
        )
        assertEquals(listOf("book-1", "book-2"), jobs.rows.sortedBy { it.sequence }.map { it.bookId })
    }

    private suspend fun moveToVoice(
        runner: TtsPreparationQueueRunner,
        chapterHref: String,
    ) = moveBookPreparationToVoice(
        queue = jobs.queue().map { row -> row.toJob() },
        bookId = "book-1",
        chapterHref = chapterHref,
        chosen = TtsPreparationJobIdentity("book-1", "parrot-cloud", chapterHref, "supertonic:2", "s1", 100, 100),
        voiceKind = TtsPreparationVoiceKind.NEURAL,
        remove = runner::remove,
        request = runner::request,
    )

    private fun runner(
        test: TestScope,
        prepareFromCloud: suspend (TtsPreparationJob, List<String>) -> Boolean = { _, _ -> false },
        claims: TtsAutomaticChapterClaims? = null,
        stopHold: TtsAutomaticStopHold? = null,
        bookExists: (suspend (String, String?) -> Boolean)? = null,
        language: suspend (TtsPreparationJob) -> String? = { null },
    ) = TtsPreparationQueueRunner(
        language = language,
        stopHold = stopHold,
        bookExists = bookExists,
        jobs = jobs,
        executor = executor,
        scope = CoroutineScope(test.coroutineContext + Job()),
        world = { job -> dropWorldFor(job) },
        texts = { job -> texts(job) },
        onDropped = { job, reason -> dropped += job.identity.chapterHref to reason },
        newJobId = { "job-${jobs.nextId++}" },
        prepareFromCloud = prepareFromCloud,
        onAutomaticComplete = { job, fromCloud -> completed += job.identity.chapterHref to fromCloud },
        claims = claims,
        onManualAsked = { request -> asked += request.identity.chapterHref },
    )

    /** Chapters whose request lifted their book's backup hold (TtsChapterAudioQueue passes liftHoldWhenAsked). */
    private val asked = mutableListOf<String>()

    private val completed = mutableListOf<Pair<String, Boolean>>()

    private fun request(
        href: String,
        startSentenceIndex: Int = 0,
        origin: TtsPreparationJobOrigin = TtsPreparationJobOrigin.MANUAL,
        serverId: String = "parrot-cloud",
        bookId: String = "book-1",
        voiceId: String = "kokoro:heart",
    ) = TtsPreparationRequest(
        identity = TtsPreparationJobIdentity(
            bookId = bookId,
            serverId = serverId,
            chapterHref = href,
            voiceId = voiceId,
            modelVersion = "v1",
            rateHundredths = 100,
            pitchHundredths = 100,
        ),
        chapterTitle = "Chapter",
        voiceKind = TtsPreparationVoiceKind.NEURAL,
        startSentenceIndex = startSentenceIndex,
        origin = origin,
    )

    @Test
    fun `a job queued under an older sentence split resumes its chapter from the start`() {
        val old = entity("ch1.xhtml", 1).copy(startSentenceIndex = 7, extractionVersion = HEADLESS_EXTRACTION_VERSION - 1)
        assertEquals(0, old.toJob().startSentenceIndex)
        assertEquals(HEADLESS_EXTRACTION_VERSION, old.toJob().extractionVersion)
        val current = old.copy(extractionVersion = HEADLESS_EXTRACTION_VERSION)
        assertEquals(7, current.toJob().startSentenceIndex)
    }

    private fun entity(
        href: String,
        sequence: Long,
        status: String = "queued",
        origin: String = "manual",
        serverId: String = "parrot-cloud",
    ) = TtsPreparationJobEntity(
        jobId = "job-$href",
        bookId = "book-1",
        serverId = serverId,
        chapterHref = href,
        chapterTitle = "Chapter",
        voiceId = "kokoro:heart",
        modelVersion = "v1",
        rateHundredths = 100,
        pitchHundredths = 100,
        voiceKind = "neural",
        startSentenceIndex = 0,
        origin = origin,
        sequence = sequence,
        status = status,
        attemptCount = 0,
        extractionVersion = HEADLESS_EXTRACTION_VERSION,
        createdAtMs = sequence,
        updatedAtMs = sequence,
    )

    /** The table, in memory, ordered as the real query orders it. */
    internal class FakeJobs : TtsPreparationJobDatabase {
        val rows = mutableListOf<TtsPreparationJobEntity>()
        var nextId = 1
        var bookGone = false

        override fun observeQueue(): Flow<List<TtsPreparationJobEntity>> = flowOf(ordered())
        /** Runs after each queue read has taken its rows, before the caller sees them. */
        var afterQueue: suspend () -> Unit = {}
        /** Runs as removeForBook is called, before it deletes. */
        var beforeRemoveForBook: suspend () -> Unit = {}
        override suspend fun queue(): List<TtsPreparationJobEntity> = ordered().also { afterQueue() }
        /** Runs after each get has read its row, before the caller sees it. */
        var afterGet: suspend () -> Unit = {}
        override suspend fun get(jobId: String) = rows.firstOrNull { row -> row.jobId == jobId }.also { afterGet() }

        override suspend fun add(job: TtsPreparationJobEntity, limit: Int): Long? {
            val already = rows.any { row ->
                row.bookId == job.bookId && row.serverId == job.serverId &&
                    row.chapterHref == job.chapterHref && row.voiceId == job.voiceId &&
                    row.modelVersion == job.modelVersion &&
                    row.rateHundredths == job.rateHundredths && row.pitchHundredths == job.pitchHundredths
            }
            if (bookGone) return TtsPreparationJobDatabase.ADD_BOOK_GONE
            if (already || rows.size >= limit) return null
            val sequence = job.sequence.takeIf { it > 0 } ?: ((rows.maxOfOrNull { row -> row.sequence } ?: 0) + 1)
            rows += job.copy(sequence = sequence)
            return sequence
        }

        override suspend fun setStatus(jobId: String, status: String) {
            replace(jobId) { row -> row.copy(status = status) }
        }

        override suspend fun countAttempt(jobId: String) {
            replace(jobId) { row -> row.copy(attemptCount = row.attemptCount + 1) }
        }

        override suspend fun releaseRunningClaims() {
            for (index in rows.indices) {
                if (rows[index].status == "running") rows[index] = rows[index].copy(status = "queued")
            }
        }

        /** Runs as remove or removeAll is called, before it deletes. */
        var beforeRemove: suspend () -> Unit = {}

        override suspend fun remove(jobId: String) {
            beforeRemove()
            rows.removeAll { row -> row.jobId == jobId }
        }

        override suspend fun removeAll() {
            beforeRemove()
            rows.clear()
        }

        override suspend fun removeForBook(bookId: String) {
            beforeRemoveForBook()
            rows.removeAll { row -> row.bookId == bookId }
        }

        private fun replace(jobId: String, change: (TtsPreparationJobEntity) -> TtsPreparationJobEntity) {
            val at = rows.indexOfFirst { row -> row.jobId == jobId }
            if (at >= 0) rows[at] = change(rows[at])
        }

        private fun ordered() = rows.sortedWith(
            compareBy(
                { row -> if (row.status == "running") 0 else 1 },
                { row -> if (row.origin == "manual") 0 else 1 },
                { row -> row.sequence },
            ),
        )
    }

    /** The one preparation, faked: it runs when told to and stops when told to. */
    private class FakeExecutor : TtsPreparationQueueExecutor {
        val started = mutableListOf<TtsChapterPreparationInput>()
        var cancels = 0
        var holdAtRunning = false
        var failWith: TtsChapterPreparationFailure? = null
        var refuseForStorage = false
        val storageRefused = mutableListOf<String>()
        /** How an automatic slice ends; null holds it running until it is cancelled. */
        var automaticResult: TtsAutomaticSliceResult? = null
        private val mutable = MutableStateFlow<TtsChapterPreparationState>(TtsChapterPreparationState.Idle)
        override val state: StateFlow<TtsChapterPreparationState> = mutable.asStateFlow()
        private var active: TtsChapterPreparationInput? = null
        /** RA-42 round 4: the app's write fence; each run writes one file through it as it starts. */
        val writes = TtsPreparedChapterWriteCoordinator()
        val written = mutableListOf<String>()
        /** Runs as start is called, before the run's first write. */
        var onStart: (TtsChapterPreparationInput) -> Unit = {}

        override fun bookGeneration(bookId: String): Long = writes.bookGeneration(bookId)

        override fun start(input: TtsChapterPreparationInput): TtsChapterPreparationRequest {
            if (refuseForStorage) {
                storageRefused += input.id.chapterHref
                return TtsChapterPreparationRequest.NOT_ENOUGH_SPACE
            }
            onStart(input)
            writes.replace(input.id, input.sinceBook) { written += input.id.chapterHref }
            started += input
            active = input
            mutable.value = TtsChapterPreparationState.Running(
                chapterHref = input.id.chapterHref,
                done = 0,
                total = input.texts.size,
                startSentenceIndex = input.startSentenceIndex,
                queuedAhead = input.queuedAhead,
            )
            val failure = failWith
            if (failure != null) {
                mutable.value = TtsChapterPreparationState.Failed(input.id.chapterHref, failure)
            } else if (!holdAtRunning) {
                mutable.value = TtsChapterPreparationState.Completed(input.id.chapterHref)
            }
            return TtsChapterPreparationRequest.STARTED
        }

        val cancelledIds = mutableListOf<PreparedChapterId?>()

        /** The core's rule (QA-BUG-1220): a cancel naming another run's id changes nothing. */
        var appliesIdRule = false

        override fun cancel(id: PreparedChapterId?) {
            cancels++
            cancelledIds += id
            if (appliesIdRule && id != null && id != active?.id) return
            cancelActive()
        }

        override suspend fun runAutomaticSlice(
            input: TtsChapterPreparationInput,
            deadlineMillis: Long,
            checkpointHref: String,
        ): TtsAutomaticSliceResult {
            writes.replace(input.id, input.sinceBook) { written += input.id.chapterHref }
            started += input
            active = input
            mutable.value = TtsChapterPreparationState.Running(
                chapterHref = input.id.chapterHref,
                done = 0,
                total = input.texts.size,
            )
            automaticResult?.let { result ->
                mutable.value = TtsChapterPreparationState.Idle
                return result
            }
            try {
                awaitCancellation()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                mutable.value = TtsChapterPreparationState.Cancelled(input.id.chapterHref)
                throw cancelled
            }
        }

        fun cancelActive() {
            val href = active?.id?.chapterHref ?: return
            mutable.value = TtsChapterPreparationState.Cancelled(href)
        }

        fun finish() {
            val href = active?.id?.chapterHref ?: return
            mutable.value = TtsChapterPreparationState.Completed(href)
        }
    }
}
