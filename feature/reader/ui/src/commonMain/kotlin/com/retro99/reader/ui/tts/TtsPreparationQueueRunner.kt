package com.retro99.reader.ui.tts

import co.touchlab.kermit.Logger
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import com.retro99.database.api.tts.TtsPreparationJobDatabase
import com.retro99.database.api.tts.TtsPreparationJobEntity
import com.retro99.reader.domain.tts.queuedBooksGone
import com.retro99.reader.ui.navigator.HEADLESS_EXTRACTION_VERSION
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/** One chapter somebody has asked for, before it has a job id or a place in the queue. */
internal data class TtsPreparationRequest(
    val identity: TtsPreparationJobIdentity,
    val chapterTitle: String?,
    val voiceKind: TtsPreparationVoiceKind,
    val startSentenceIndex: Int,
    val origin: TtsPreparationJobOrigin,
    val systemVoiceIdentity: TtsSystemVoiceIdentity? = null,
    /** 0 takes the next place; a job asked again in another voice keeps the old one's (RA-35). */
    val sequence: Long = 0,
)

/**
 * The one preparation, behind a seam a host test can fake. In the app this is
 * `TtsChapterPreparationJob`, which owns the coroutine, the generator and the store.
 */
@Suppress("UndocumentedPublicClass")
internal interface TtsPreparationQueueExecutor {
    val state: StateFlow<TtsChapterPreparationState>
    fun start(input: TtsChapterPreparationInput): TtsChapterPreparationRequest
    /** Stops the run of [id] (QA-BUG-1220); a run of another chapter goes on. A null [id] stops whatever runs. */
    fun cancel(id: PreparedChapterId? = null)

    /** RA-42 round 4: the book's write generation, carried by a run as `sinceBook`; null leaves runs unfenced. */
    fun bookGeneration(bookId: String): Long? = null
    suspend fun runAutomaticSlice(
        input: TtsChapterPreparationInput,
        deadlineMillis: Long,
        checkpointHref: String,
    ): TtsAutomaticSliceResult
}

/**
 * The runner: it takes the queue in [preparationQueueOrder], prepares one chapter at a
 * time, and keeps going until the queue is empty.
 *
 * Nothing here keeps the process alive by itself. The queue is on disk, so an app kill
 * leaves it intact and [start] picks it up again when the app is next opened — which is all
 * phase B promises. A claim marked running belongs to a process that is gone, so [start]
 * releases it rather than letting it block the queue for ever.
 *
 * Live listening still comes first, exactly as before: preparation and playback share the
 * one synthesizer and preparation takes its turn behind playback. The runner never looks at
 * playback and never asks it for anything.
 */
internal class TtsPreparationQueueRunner(
    private val jobs: TtsPreparationJobDatabase,
    private val executor: TtsPreparationQueueExecutor,
    private val scope: CoroutineScope,
    /** What the world says about a job, asked afresh each time it comes up. */
    private val world: suspend (TtsPreparationJob) -> TtsPreparationJobWorld,
    /** The chapter's sentences, in order. Empty means there is nothing to prepare. */
    private val texts: suspend (TtsPreparationJob) -> List<String>,
    /** RA-62: the job's book language (EpubPublication.language), null when unknown. */
    private val language: suspend (TtsPreparationJob) -> String? = { null },
    /** Installs an exact cloud copy and returns true, or lets local preparation proceed. */
    private val prepareFromCloud: suspend (TtsPreparationJob, List<String>) -> Boolean = { _, _ -> false },
    private val onDropped: (TtsPreparationJob, TtsPreparationDropReason) -> Unit = { _, _ -> },
    /** A finished automatic chapter; true when cloud first installed it rather than this phone. */
    private val onAutomaticComplete: suspend (TtsPreparationJob, Boolean) -> Unit = { _, _ -> },
    private val automaticCheckpoint: suspend (TtsPreparationJob) -> Pair<String, Int> = { job ->
        job.identity.chapterHref to 0
    },
    private val newJobId: () -> String,
    /** Claims across phones for automatic work; null runs as before, unclaimed. */
    private val claims: TtsAutomaticChapterClaims? = null,
    /** RA-26: Stop and Clear keep automatic preparation out; every automatic start asks it. */
    private val stopHold: TtsAutomaticStopHold? = null,
    /** RA-42: whether a book is still on this device; rows of a book that is not go at app start. */
    private val bookExists: (suspend (bookId: String, serverId: String?) -> Boolean)? = null,
    /**
     * The user asked for this chapter by hand and the queue took it (or had it): its book's
     * Parrot Cloud backup is on again. Only here, at the tap: never for automatic work, a full
     * queue, a job restored after a restart, or a job finishing, so a job queued before a
     * delete never undoes the delete.
     */
    private val onManualAsked: (TtsPreparationRequest) -> Unit = {},
) {
    private val storageBlocked = MutableStateFlow<TtsPreparationJob?>(null)

    /** One pump at a time, so two requests cannot both decide they are the next chapter. */
    private val pumping = Mutex()
    // QA-BUG-1203: one admission at a time, so a gone-book removal never meets another request's new row.
    private val admitting = Mutex()
    /** The job pump() last marked running; a removal cancels by it, not by an earlier row snapshot. */
    private class ActiveRun(val jobId: String, val chapter: PreparedChapterId)
    /** Job id and chapter in one field, so a removal never reads one without the other (the executor is told which run to stop, QA-BUG-1220). */
    @Volatile private var activeRun: ActiveRun? = null
    @Volatile private var activeCloudPreparation: Job? = null
    @Volatile private var activeAutomaticWorker: Job? = null
    /** The automatic row the slice is working on, set before its row turns running; cleared when the slice ends. */
    @Volatile private var activeAutomaticRun: ActiveRun? = null
    /** Held while a removal reads the active ids and cancels, and while pump starts a run: a cancel never lands on a run that began after the read. */
    private val runLock = SynchronizedObject()

    /** iPhone: iOS has stopped the app's work for now (design D2). Android never sets it. */
    @Volatile private var paused = false

    /**
     * Books about to leave the device: no run of them starts and a stopped one keeps its row.
     * Counted, one per [holdBook], so two deletes of one book each need their own release.
     */
    private val holdsLock = SynchronizedObject()
    private val heldBooks = mutableMapOf<String, Int>()

    private fun held(bookId: String): Boolean = synchronized(holdsLock) { bookId in heldBooks }

    private fun changeHold(bookId: String, by: Int) = synchronized(holdsLock) {
        val count = (heldBooks[bookId] ?: 0) + by
        if (count > 0) heldBooks[bookId] = count else heldBooks.remove(bookId)
    }

    /**
     * iOS took the app's time away. The running chapter is stopped where it is and goes back
     * to the queue with its sentences kept; nothing starts again until [unpause].
     */
    fun pause() {
        paused = true
        executor.cancel()
    }

    /** Back in the foreground, or a BG task started: the queue carries on from disk. */
    fun unpause() {
        paused = false
        start()
    }

    /**
     * Cold on purpose. Building this eagerly asked the profile's database for a query at
     * construction, and an app-wide single is built before a profile is active — which
     * threw and took every other app initializer down with it.
     */
    val queue: Flow<List<TtsPreparationJob>> = flow {
        emitAll(jobs.observeQueue().map { rows -> preparationQueueOrder(rows.map { row -> row.toJob() }) })
    }

    val storageBlockedJob: Flow<TtsPreparationJob?> = combine(queue, storageBlocked) { jobs, blocked ->
        blocked?.takeIf { refused -> jobs.any { it.jobId == refused.jobId } }
    }.distinctUntilChanged()

    suspend fun retryStorageBlockedJob(jobId: String, identity: TtsPreparationJobIdentity): Boolean =
        admitting.withLock {
            val blocked = storageBlocked.value ?: return@withLock false
            if (blocked.jobId != jobId || blocked.identity != identity || jobs.get(jobId) == null) return@withLock false
            start()
            true
        }

    /**
     * Called when the app starts, and again when a reader opens. Releases the claims of the
     * process that is gone and then carries on with whatever is in the queue. Only the app
     * start passes [sweep] (RA-42): rows of books that left the device go then, never on a
     * later start, which a prepare request makes.
     */
    fun start(sweep: Boolean = false) {
        scope.launch {
            // Harmless before a profile is active, and harmless twice: releasing claims and
            // pumping are both idempotent, so the app start and a reader session opening can
            // both ask without arranging between themselves.
            runCatching {
                // A check at app start: a hold made before an unplug the dead process missed ends here.
                stopHold?.holds()
                if (sweep) bookExists?.let { exists -> removeBooksNotOnDevice(exists) }
                // pump() releases a gone process's claims once it holds the lock (RA-35).
                pump()
            }.onFailure { error ->
                Logger.withTag(TAG).i { "The queue is not ready to resume yet: ${error::class.simpleName}" }
            }
        }
    }

    /** Adds a chapter to the queue, or says why not, and then gets on with it. */
    suspend fun request(request: TtsPreparationRequest): TtsPreparationQueueAdmission =
        admitting.withLock { admit(request) }.also { admission ->
            if (request.origin == TtsPreparationJobOrigin.MANUAL &&
                admission != TtsPreparationQueueAdmission.QUEUE_FULL &&
                admission != TtsPreparationQueueAdmission.BOOK_DELETED
            ) {
                onManualAsked(request)
            }
        }

    private suspend fun admit(request: TtsPreparationRequest): TtsPreparationQueueAdmission {
        // QA-BUG-1203: a gone book is answered before any row is matched; its leftover rows go
        // as they do at the app-start sweep (a hold is left alone).
        val identity = request.identity
        if (bookExists?.let { exists -> answerGoneBook(exists, identity.bookId, identity.serverId) } == true) {
            return TtsPreparationQueueAdmission.BOOK_DELETED
        }
        var existing = jobs.queue().map { row -> row.toJob() }
        if (request.origin == TtsPreparationJobOrigin.MANUAL) {
            stopHold?.release()
            val automaticMatch = existing.firstOrNull { job ->
                job.origin == TtsPreparationJobOrigin.AUTOMATIC && job.identity == request.identity
            }
            if (automaticMatch != null) {
                jobs.remove(automaticMatch.jobId)
                releaseClaim(automaticMatch)
                existing = existing.filterNot { job -> job.jobId == automaticMatch.jobId }
                cancelRunOf(listOf(automaticMatch.jobId))
            }
        }
        val admission = admitPreparationJob(existing, request.identity)
        if (admission != TtsPreparationQueueAdmission.QUEUED) return admission
        // The table decides again inside its own transaction, so a race cannot put an
        // eleventh chapter in or the same chapter in twice.
        val sequence = jobs.add(request.toEntity(newJobId()), MAX_PREPARATION_JOBS)
        if (sequence == TtsPreparationJobDatabase.ADD_BOOK_GONE) return TtsPreparationQueueAdmission.BOOK_DELETED
        if (sequence == null) return admitPreparationJob(jobs.queue().map { row -> row.toJob() }, request.identity)
        if (request.origin == TtsPreparationJobOrigin.MANUAL) scope.launch {
            activeAutomaticWorker?.let { active ->
                active.cancel(CancellationException("Manual preparation requested"))
                active.join()
            }
            pump()
        }
        return TtsPreparationQueueAdmission.QUEUED
    }

    /** The running row's Stop (or the reader's): the row goes and automatic preparation holds. */
    suspend fun stop(jobId: String) {
        stopHold?.stop()
        remove(jobId)
    }

    /**
     * Takes one chapter out: the ×. A waiting job simply goes, and one that is running by
     * now is cancelled first. It never holds automatic preparation; only [stop] and [clear]
     * do. What it has already prepared is kept either way.
     */
    /** True when the row was there and is out now; false when it had already gone (finished or removed). */
    suspend fun remove(jobId: String): Boolean {
        val job = jobs.get(jobId)?.toJob() ?: return false
        jobs.remove(jobId)
        releaseClaim(job)
        cancelRunOf(listOf(jobId))
        scope.launch { pump() }
        return true
    }

    /**
     * The design's "Clear queue": the queue empties and the one preparing now stops.
     * "Chapters already prepared stay" — nothing here touches any audio.
     */
    suspend fun clear() {
        stopHold?.stop()
        val queued = jobs.queue()
        jobs.removeAll()
        queued.forEach { row -> releaseClaim(row.toJob()) }
        cancelRunOf(queued.map { row -> row.jobId })
    }

    /**
     * The own voice was deleted: every row prepared in [voiceId] goes (queued, waiting and running), and a run using it stops.
     * What other voices prepared stays.
     */
    suspend fun removeVoice(voiceId: String) {
        val ofVoice = jobs.queue().filter { row -> row.voiceId == voiceId }
        if (ofVoice.isEmpty()) return
        ofVoice.forEach { row ->
            jobs.remove(row.jobId)
            releaseClaim(row.toJob())
        }
        cancelRunOf(ofVoice.map { row -> row.jobId })
        scope.launch { pump() }
    }

    /**
     * The sweep's rule at request time: the asked copy is gone, and so is every queued row's
     * copy, for the book to be gone. A check that cannot be read counts as present. Rows of a
     * copy that is gone leave one by one (the DAO has no delete by uuid and server), so a live
     * copy of the same uuid keeps its rows; the answer is still BOOK_DELETED for the asked copy.
     */
    private suspend fun answerGoneBook(
        exists: suspend (String, String?) -> Boolean,
        bookId: String,
        serverId: String?,
    ): Boolean {
        suspend fun gone(server: String?) = try {
            !exists(bookId, server)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        if (!gone(serverId)) return false
        val ofBook = jobs.queue().filter { row -> row.bookId == bookId }
        val goneRows = ofBook.filter { row -> gone(row.serverId) }
        if (goneRows.size == ofBook.size) {
            removeBookRows(bookId, endsHold = false)
        } else {
            goneRows.forEach { row ->
                jobs.remove(row.jobId)
                releaseClaim(row.toJob())
            }
            cancelRunOf(goneRows.map { row -> row.jobId })
            scope.launch { pump() } // the live copy's waiting rows go on
        }
        return true
    }

    /** Everything queued for one book goes when the book does; it also ends one [holdBook] of it. */
    suspend fun removeBook(bookId: String) = removeBookRows(bookId, endsHold = true)

    // RA-42 round 5: only the delete's own forget ends its hold; the app-start sweep leaves holds alone.
    private suspend fun removeBookRows(bookId: String, endsHold: Boolean) {
        val ofBook = jobs.queue().filter { row -> row.bookId == bookId }
        jobs.removeForBook(bookId)
        if (endsHold) changeHold(bookId, -1)
        ofBook.forEach { row -> releaseClaim(row.toJob()) }
        cancelRunOf(ofBook.map { row -> row.jobId })
    }

    /**
     * The one rule for stopping a run because its rows were removed (or held): a run stops only when
     * its own job id is among [jobIds], read now from the ids the runner sets before a run's row turns
     * running, never from a status read earlier (that run may be over, and another one started).
     * Called after the rows are deleted, so nothing new can start on them: the run's own `jobs.get`
     * checks (and pump's after its start) cover the other order.
     */
    private fun TtsPreparationJob.chapterId() = PreparedChapterId(identity.bookId, identity.serverId, identity.chapterHref)

    private fun cancelRunOf(jobIds: Collection<String>) = synchronized(runLock) {
        // Never cancel(null): that stops whatever run is active, an unrelated one included.
        activeRun?.takeIf { run -> run.jobId in jobIds }?.let { run ->
            activeCloudPreparation?.cancel()
            executor.cancel(run.chapter)
        }
        activeAutomaticRun?.takeIf { run -> run.jobId in jobIds }?.let { run ->
            activeAutomaticWorker?.cancel()
            executor.cancel(run.chapter)
        }
    }

    /**
     * RA-42: the book is about to leave the device. Its run stops, as a cancel, and its rows
     * stay, so a delete that fails leaves the queue as it was: [removeBook] takes them once
     * the book has gone, [releaseBook] carries on if it has not.
     */
    suspend fun holdBook(bookId: String) {
        changeHold(bookId, +1)
        cancelRunOf(jobs.queue().filter { row -> row.bookId == bookId }.map { row -> row.jobId })
    }

    /** The book stayed (its delete failed): this hold ends, and its rows run again once no other holds it. */
    fun releaseBook(bookId: String) {
        changeHold(bookId, -1)
        scope.launch { pump() }
    }

    /**
     * RA-42: rows of books that have left the device go, as [removeBook] takes them. A book
     * whose presence cannot be read is kept: a row too many is better than a lost one.
     */
    suspend fun removeBooksNotOnDevice(exists: suspend (bookId: String, serverId: String?) -> Boolean) {
        val gone = queuedBooksGone(jobs, exists)
        Logger.withTag(TAG).i { "Queue sweep at app start: ${gone.size} gone book(s) removed, the rest kept" }
        gone.forEach { bookId -> removeBookRows(bookId, endsHold = false) }
    }

    /** Disabling opt-in removes only automatic rows and cancels the Worker's active slice. */
    suspend fun disableAutomatic() {
        // Turning the switch on again starts afresh, so a Stop no longer holds.
        stopHold?.release()
        val automatic = jobs.queue().filter { row -> row.origin == TtsPreparationJobOrigin.AUTOMATIC.storedValue }
        automatic.forEach { row ->
            jobs.remove(row.jobId)
            releaseClaim(row.toJob())
        }
        val active = activeAutomaticWorker
        cancelRunOf(automatic.map { row -> row.jobId })
        active?.join()
    }

    /**
     * One chapter after another until the queue is empty. Re-read from the table each time
     * round, because a removal, a new request or a dropped job can have changed it while the
     * last chapter was being prepared.
     */
    private suspend fun pump() {
        pumping.withLock {
        try {
            // Holding the lock means no run of this process is live, so any running row is a
            // dead process's (RA-35: never unmark a live run, or the × leaves it going).
            jobs.releaseRunningClaims()
            while (true) {
                activeRun = null // the previous run, however it ended, is over
                if (paused) return
                if (executor.state.value is TtsChapterPreparationState.Running) return
                val queue = jobs.queue().map { row -> row.toJob() }
                val job = nextPreparationJob(
                    queue.filter { row -> row.origin == TtsPreparationJobOrigin.MANUAL && !held(row.identity.bookId) },
                ) ?: return
                if (drop(job)) continue
                val sentences = texts(job)
                if (sentences.isEmpty()) {
                    // Asked for and answered with nothing: a protected or empty resource.
                    // Dropped rather than retried for ever.
                    jobs.remove(job.jobId)
                    onDropped(job, TtsPreparationDropReason.CHAPTER_TEXT_UNAVAILABLE)
                    continue
                }
                activeRun = ActiveRun(job.jobId, job.chapterId())
                jobs.setStatus(job.jobId, TtsPreparationJobStatus.RUNNING.storedValue)
                // Published before the row check, so a removal either finds it to cancel or has already deleted the row.
                val cloudJob = scope.async(start = CoroutineStart.LAZY) { prepareFromCloud(job, sentences) }
                activeCloudPreparation = cloudJob
                if (jobs.get(job.jobId) == null) {
                    cloudJob.cancel()
                    if (activeCloudPreparation === cloudJob) activeCloudPreparation = null
                    continue
                }
                cloudJob.start()
                val installedFromCloud = try {
                    cloudJob.await()
                } catch (cancelled: CancellationException) {
                    if (jobs.get(job.jobId) == null) continue
                    if (held(job.identity.bookId)) {
                        jobs.setStatus(job.jobId, TtsPreparationJobStatus.QUEUED.storedValue)
                        continue
                    }
                    throw cancelled
                } catch (_: Exception) {
                    false
                } finally {
                    if (activeCloudPreparation === cloudJob) activeCloudPreparation = null
                }
                if (installedFromCloud) {
                    jobs.remove(job.jobId)
                    continue
                }
                // RA-42 round 5: taken before the last row and held checks. A delete removes the rows
                // (and its hold) before it bumps the generation, so a capture that sees the bump
                // finds the row gone, and one that does not makes every write of the run a skip.
                val sinceBook = executor.bookGeneration(job.identity.bookId)
                if (jobs.get(job.jobId) == null) continue
                if (paused) {
                    jobs.setStatus(job.jobId, TtsPreparationJobStatus.QUEUED.storedValue)
                    return
                }
                if (held(job.identity.bookId)) {
                    jobs.setStatus(job.jobId, TtsPreparationJobStatus.QUEUED.storedValue)
                    continue
                }
                val bookLanguage = language(job)
                // A removal after the read above finds the executor idle, where cancel is a no-op.
                if (jobs.get(job.jobId) == null) continue
                val input = TtsChapterPreparationInput(
                    id = PreparedChapterId(
                        bookId = job.identity.bookId,
                        serverId = job.identity.serverId,
                        chapterHref = job.identity.chapterHref,
                    ),
                    settings = PreparedVoiceSettings(
                        voiceId = job.identity.voiceId,
                        modelVersion = job.identity.modelVersion,
                        rate = job.identity.rateHundredths / HUNDRED,
                        pitch = job.identity.pitchHundredths / HUNDRED,
                    ).forBook(bookLanguage),
                    voiceKind = job.voiceKind,
                    texts = sentences,
                    chapterTitle = job.chapterTitle,
                    startSentenceIndex = job.startSentenceIndex,
                    queuedAhead = (queue.size - 1).coerceAtLeast(0),
                    sinceBook = sinceBook,
                    language = bookLanguage,
                )
                val started = synchronized(runLock) { executor.start(input) }
                if (started != TtsChapterPreparationRequest.STARTED) {
                    // Something else owns the one preparation, or the request was refused.
                    // The job stays queued and is tried again next time round.
                    if (started == TtsChapterPreparationRequest.NOT_ENOUGH_SPACE) storageBlocked.value = job
                    jobs.setStatus(job.jobId, TtsPreparationJobStatus.QUEUED.storedValue)
                    return
                }
                jobs.countAttempt(job.jobId)
                if (storageBlocked.value?.jobId == job.jobId) storageBlocked.value = null
                // The row check after the start (activeJobId was set before it): a removal that deleted the
                // row and cancelled while the executor was idle left a no-op, and this cancel stops that run.
                if (jobs.get(job.jobId) == null) executor.cancel(job.chapterId())
                settle(job)
            }
        } finally {
            activeRun = null // only pump sets it, and only under this lock
        }
        }
    }

    /**
     * Executes one automatic job slice in the Worker's coroutine, never in [scope].
     *
     * The slice is a child of the Worker, and the child is what a manual request or a
     * removed chapter cancels. Cancelling the Worker's own job made `doWork` throw, which
     * WorkManager took for a stopped Worker: nothing ran again while charging. Now the
     * Worker returns normally with [TtsAutomaticSliceResult.INTERRUPTED]. When the Worker
     * itself is cancelled (unplugged, storage low, switched off) that still goes through.
     */
    suspend fun runAutomaticSlice(deadlineMillis: Long): TtsAutomaticSliceResult = try {
        coroutineScope { automaticSlice(deadlineMillis) }
    } catch (cancelled: CancellationException) {
        currentCoroutineContext().ensureActive()
        TtsAutomaticSliceResult.INTERRUPTED
    }

    private suspend fun automaticSlice(deadlineMillis: Long): TtsAutomaticSliceResult {
        if (stopHold?.holds() == true) return TtsAutomaticSliceResult.HELD
        if (!pumping.tryLock()) return TtsAutomaticSliceResult.BUSY
        activeAutomaticWorker = currentCoroutineContext()[Job]
        var claimedJob: TtsPreparationJob? = null
        try {
            jobs.releaseRunningClaims() // as in pump(): with the lock held, a running row is stale
            val queue = jobs.queue().map { row -> row.toJob() }
            if (queue.any { job -> job.origin == TtsPreparationJobOrigin.MANUAL }) return TtsAutomaticSliceResult.BUSY
            val waiting = queue.filter { row ->
                row.origin == TtsPreparationJobOrigin.AUTOMATIC && !held(row.identity.bookId)
            }
            val claimSlice = claims?.slice(waiting)
            var anyHeld = false
            for (job in waiting) {
                claimedJob = job
                activeAutomaticRun = null // the previous row of this slice is over
                if (drop(job)) return TtsAutomaticSliceResult.YIELDED
                val extractionTime = (deadlineMillis - Clock.System.now().toEpochMilliseconds()).coerceAtLeast(1L)
                val sentences = withTimeoutOrNull(extractionTime) { texts(job) }
                    ?: return TtsAutomaticSliceResult.YIELDED
                if (sentences.isEmpty()) {
                    jobs.remove(job.jobId)
                    releaseClaim(job)
                    onDropped(job, TtsPreparationDropReason.CHAPTER_TEXT_UNAVAILABLE)
                    return TtsAutomaticSliceResult.YIELDED
                }
                activeAutomaticRun = ActiveRun(job.jobId, job.chapterId())
                jobs.setStatus(job.jobId, TtsPreparationJobStatus.RUNNING.storedValue)
                // A removal after the queue read missed the id above: the row is the witness.
                if (jobs.get(job.jobId) == null) return TtsAutomaticSliceResult.YIELDED
                val cloudTime = (deadlineMillis - Clock.System.now().toEpochMilliseconds()).coerceAtLeast(1L)
                val installedFromCloud = withTimeoutOrNull(minOf(cloudTime, CLOUD_PREPARATION_TIMEOUT_MS)) {
                    prepareFromCloud(job, sentences)
                } ?: false
                if (installedFromCloud) {
                    withContext(NonCancellable) {
                        onAutomaticComplete(job, true)
                        jobs.remove(job.jobId)
                    }
                    return TtsAutomaticSliceResult.COMPLETE
                }
                val sinceBook = executor.bookGeneration(job.identity.bookId) // before the row check, as in pump()
                if (jobs.get(job.jobId) == null) return TtsAutomaticSliceResult.YIELDED
                // After cloud first, before generating: a chapter another phone holds waits.
                if (claimSlice != null && !claimSlice.mayGenerate(job)) {
                    jobs.setStatus(job.jobId, TtsPreparationJobStatus.QUEUED.storedValue)
                    claimedJob = null
                    anyHeld = true
                    continue
                }
                val checkpointTime = (deadlineMillis - Clock.System.now().toEpochMilliseconds()).coerceAtLeast(1L)
                val checkpoint = withTimeoutOrNull(checkpointTime) { automaticCheckpoint(job) }
                    ?: run {
                        jobs.setStatus(job.jobId, TtsPreparationJobStatus.QUEUED.storedValue)
                        return TtsAutomaticSliceResult.YIELDED
                    }
                val (checkpointHref, distanceFromCheckpoint) = checkpoint
                if (held(job.identity.bookId)) {
                    jobs.setStatus(job.jobId, TtsPreparationJobStatus.QUEUED.storedValue)
                    releaseClaim(job)
                    claimedJob = null
                    continue
                }
                val bookLanguage = language(job)
                val result = executor.runAutomaticSlice(
                    TtsChapterPreparationInput(
                        id = PreparedChapterId(job.identity.bookId, job.identity.serverId, job.identity.chapterHref),
                        settings = PreparedVoiceSettings(
                            job.identity.voiceId,
                            job.identity.modelVersion,
                            job.identity.rateHundredths / HUNDRED,
                            job.identity.pitchHundredths / HUNDRED,
                        ).forBook(bookLanguage),
                        voiceKind = job.voiceKind,
                        texts = sentences,
                        chapterTitle = job.chapterTitle,
                        startSentenceIndex = job.startSentenceIndex,
                        distanceFromCheckpoint = distanceFromCheckpoint,
                        systemVoiceIdentity = job.systemVoiceIdentity,
                        sinceBook = sinceBook,
                        language = bookLanguage,
                    ),
                    deadlineMillis,
                    checkpointHref,
                )
                when (result) {
                    TtsAutomaticSliceResult.COMPLETE -> withContext(NonCancellable) {
                        onAutomaticComplete(job, false)
                        jobs.remove(job.jobId)
                    }
                    TtsAutomaticSliceResult.FAILED -> {
                        if (drop(job)) return TtsAutomaticSliceResult.YIELDED
                        jobs.countAttempt(job.jobId)
                        jobs.setStatus(job.jobId, TtsPreparationJobStatus.QUEUED.storedValue)
                    }
                    TtsAutomaticSliceResult.OUT_OF_TIME,
                    TtsAutomaticSliceResult.INTERRUPTED,
                    TtsAutomaticSliceResult.YIELDED,
                    TtsAutomaticSliceResult.BUSY,
                    TtsAutomaticSliceResult.HELD,
                    ->
                        jobs.setStatus(job.jobId, TtsPreparationJobStatus.QUEUED.storedValue)
                }
                return result
            }
            return if (anyHeld) TtsAutomaticSliceResult.HELD else TtsAutomaticSliceResult.YIELDED
        } catch (cancelled: CancellationException) {
            claimedJob?.let { job ->
                withContext(NonCancellable) {
                    if (jobs.get(job.jobId) != null) jobs.setStatus(job.jobId, TtsPreparationJobStatus.QUEUED.storedValue)
                }
                releaseClaim(job)
            }
            throw cancelled
        } finally {
            activeAutomaticWorker = null
            activeAutomaticRun = null
            pumping.unlock()
        }
    }

    /** Whether a slice would find automatic work it may start: some waits and nothing manual is ahead. */
    suspend fun automaticWorkWaits(): Boolean =
        stopHold?.holds() != true && automaticPreparationWaits(jobs.queue().map { row -> row.toJob() })

    /**
     * Gives back this phone's claim on an automatic job that is removed, cleared, switched
     * off, taken over by hand, dropped or stopped. Not awaited: a release that cannot reach
     * Parrot Cloud is dropped and the claim expires there within 30 minutes.
     */
    private fun releaseClaim(job: TtsPreparationJob) {
        val claims = claims ?: return
        if (job.origin != TtsPreparationJobOrigin.AUTOMATIC) return
        scope.launch { runCatching { claims.release(job) } }
    }

    /** Whether this job can never succeed; it goes with its reason rather than waiting. */
    private suspend fun drop(job: TtsPreparationJob): Boolean {
        val reason = preparationJobDrop(job, world(job)) ?: return false
        jobs.remove(job.jobId)
        releaseClaim(job)
        onDropped(job, reason)
        return true
    }

    /**
     * Waits for the chapter to end and then settles its row. A chapter that finished, or
     * that the user stopped, is done with; one that failed goes back to the queue with its
     * attempt counted, and the policy drops it once it has had enough turns.
     */
    private suspend fun settle(job: TtsPreparationJob) {
        val ended = executor.state.first { state -> state !is TtsChapterPreparationState.Running }
        when {
            ended is TtsChapterPreparationState.Failed ->
                jobs.setStatus(job.jobId, TtsPreparationJobStatus.QUEUED.storedValue)
            // Stopped by iOS, not by the user, or for a book delete that may yet fail: kept,
            // to go on from its next sentence.
            ended is TtsChapterPreparationState.Cancelled && (paused || held(job.identity.bookId)) ->
                jobs.setStatus(job.jobId, TtsPreparationJobStatus.QUEUED.storedValue)
            else -> jobs.remove(job.jobId)
        }
    }

    private fun TtsPreparationRequest.toEntity(jobId: String) = TtsPreparationJobEntity(
        jobId = jobId,
        bookId = identity.bookId,
        serverId = identity.serverId,
        chapterHref = identity.chapterHref,
        chapterTitle = chapterTitle,
        voiceId = identity.voiceId,
        modelVersion = identity.modelVersion,
        rateHundredths = identity.rateHundredths,
        pitchHundredths = identity.pitchHundredths,
        voiceKind = voiceKind.analyticsValue,
        startSentenceIndex = startSentenceIndex,
        origin = origin.storedValue,
        sequence = sequence,
        status = TtsPreparationJobStatus.QUEUED.storedValue,
        attemptCount = 0,
        extractionVersion = HEADLESS_EXTRACTION_VERSION,
        createdAtMs = 0,
        updatedAtMs = 0,
        systemVoiceEngine = systemVoiceIdentity?.engine,
        systemVoiceName = systemVoiceIdentity?.voiceName,
        systemVoiceLocale = systemVoiceIdentity?.locale,
    )

    private companion object {
        const val HUNDRED = 100f
        const val CLOUD_PREPARATION_TIMEOUT_MS = 30_000L
        const val TAG = "TtsPreparationQueue"
    }
}

/**
 * One Worker turn: the slice, and then the ask for the next one, at once, when this one
 * ended with work it had made progress on and more of it waits. Three minutes of work in
 * every eighteen is what the 15-minute periodic request alone gave.
 *
 * It cannot spin. [TtsAutomaticSliceResult.OUT_OF_TIME] takes a whole slice to reach,
 * [TtsAutomaticSliceResult.COMPLETE] takes a chapter out of the queue and
 * [TtsAutomaticSliceResult.INTERRUPTED] takes something the user did; nothing to do, a
 * manual job ahead, a skip, the storage budget and a failure ask for nothing. A cancelled
 * Worker (unplugged, storage low, the switch turned off) throws straight through here.
 */
suspend fun runAutomaticSliceAndFollow(
    slice: suspend () -> TtsAutomaticSliceResult,
    workWaits: suspend () -> Boolean,
    scheduleNext: () -> Unit,
): TtsAutomaticSliceResult {
    val result = slice()
    val mayFollow = result == TtsAutomaticSliceResult.OUT_OF_TIME ||
        result == TtsAutomaticSliceResult.COMPLETE ||
        result == TtsAutomaticSliceResult.INTERRUPTED
    if (mayFollow && workWaits()) scheduleNext()
    return result
}

/**
 * RA-3 (b): one Worker turn of charging-time preparation that pauses while [hot] (thermal
 * status moderate or worse) and goes on once it is back to light or none, so a night of
 * preparing does not leave a hot phone. Heat stops the running slice at once (the runner
 * puts its chapter back in the queue, sentences made so far kept); still hot at the
 * deadline is [TtsAutomaticSliceResult.OUT_OF_TIME], so the next turn looks again.
 * Manual preparation never comes through here.
 */
suspend fun runAutomaticSliceWhileCool(
    hot: StateFlow<Boolean>,
    deadlineMillis: Long,
    nowMs: () -> Long,
    slice: suspend () -> TtsAutomaticSliceResult,
): TtsAutomaticSliceResult {
    while (true) {
        if (hot.value) {
            Logger.i(tag = THERMAL_TAG) { "Automatic preparation paused: phone is hot" }
            withTimeoutOrNull((deadlineMillis - nowMs()).coerceAtLeast(0L)) { hot.first { isHot -> !isHot } }
                ?: return TtsAutomaticSliceResult.OUT_OF_TIME
            Logger.i(tag = THERMAL_TAG) { "Automatic preparation resumed: phone is cool again" }
        }
        val result = coroutineScope {
            val work = async { slice() }
            val heat = launch {
                hot.first { isHot -> isHot }
                work.cancel()
            }
            try {
                work.await()
            } catch (cancelled: CancellationException) {
                currentCoroutineContext().ensureActive()
                null
            } finally {
                heat.cancel()
            }
        }
        if (result != null) return result
    }
}

private const val THERMAL_TAG = "TtsAutoPrepareThermal"

/** Automatic work may start: some is queued and nothing asked for by hand is ahead of it. */
internal fun automaticPreparationWaits(queue: List<TtsPreparationJob>): Boolean =
    queue.none { job -> job.origin == TtsPreparationJobOrigin.MANUAL } &&
        queue.any { job -> job.origin == TtsPreparationJobOrigin.AUTOMATIC }

internal fun TtsPreparationJobEntity.toJob() = TtsPreparationJob(
    jobId = jobId,
    identity = TtsPreparationJobIdentity(
        bookId = bookId,
        serverId = serverId,
        chapterHref = chapterHref,
        voiceId = voiceId,
        modelVersion = modelVersion,
        rateHundredths = rateHundredths,
        pitchHundredths = pitchHundredths,
    ),
    chapterTitle = chapterTitle,
    voiceKind = if (voiceKind == TtsPreparationVoiceKind.NEURAL.analyticsValue) {
        TtsPreparationVoiceKind.NEURAL
    } else {
        TtsPreparationVoiceKind.SYSTEM
    },
    // A job queued under another sentence split resumes from the chapter start: its index points elsewhere now.
    startSentenceIndex = if (extractionVersion == HEADLESS_EXTRACTION_VERSION) startSentenceIndex else 0,
    origin = if (origin == TtsPreparationJobOrigin.AUTOMATIC.storedValue) {
        TtsPreparationJobOrigin.AUTOMATIC
    } else {
        TtsPreparationJobOrigin.MANUAL
    },
    sequence = sequence,
    status = if (status == TtsPreparationJobStatus.RUNNING.storedValue) {
        TtsPreparationJobStatus.RUNNING
    } else {
        TtsPreparationJobStatus.QUEUED
    },
    attemptCount = attemptCount,
    extractionVersion = HEADLESS_EXTRACTION_VERSION,
    systemVoiceIdentity = TtsSystemVoiceIdentity(
        systemVoiceEngine.orEmpty(), systemVoiceName.orEmpty(), systemVoiceLocale.orEmpty(),
    ).takeIf(TtsSystemVoiceIdentity::isUsable),
)

/** True while the phone is [hot] or [other] holds (a pairing runs): the automatic preparation waits for both. */
fun pausedWhile(hot: StateFlow<Boolean>, other: StateFlow<Boolean>, scope: CoroutineScope): StateFlow<Boolean> =
    kotlinx.coroutines.flow.combine(hot, other) { a, b -> a || b }.stateIn(scope, kotlinx.coroutines.flow.SharingStarted.Eagerly, hot.value || other.value)
