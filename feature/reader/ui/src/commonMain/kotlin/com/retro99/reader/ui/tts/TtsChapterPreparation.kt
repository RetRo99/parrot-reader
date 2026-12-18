package com.retro99.reader.ui.tts

import co.touchlab.kermit.Logger
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/** One chapter's worth of work, frozen at the moment the button was pressed. */
internal data class TtsChapterPreparationInput(
    val id: PreparedChapterId,
    val settings: PreparedVoiceSettings,
    val voiceKind: TtsPreparationVoiceKind,
    val texts: List<String>,
    /**
     * The chapter's title, for the notification's private version alone. It is carried in
     * memory with the rest of the frozen input and never stored, hashed into a path or
     * logged; analytics still carries no title (see [TtsChapterPreparationAnalyticsEvent]).
     */
    val chapterTitle: String? = null,
    /**
     * The sentence the user was on when Prepare was pressed, zero-based. The job prepares
     * from there to the end of the chapter and then wraps round to fill in the beginning;
     * see [preparationWorkOrder]. 0 is the whole chapter front to back.
     */
    val startSentenceIndex: Int = 0,
    /** How many chapters wait behind this one, for the notification's queue line. */
    val queuedAhead: Int = 0,
    val distanceFromCheckpoint: Int = 0,
    val systemVoiceIdentity: TtsSystemVoiceIdentity? = null,
    /**
     * RA-42 round 4: the book's generation (TtsPreparedChapterWriteCoordinator.bookGeneration),
     * taken before the runner's last held-book check. Every write of the run carries it, so a
     * delete of the book after that check leaves the run writing nothing. Null: unfenced.
     */
    val sinceBook: Long? = null,
    /** RA-62: the book's BCP 47 language (EpubPublication.language), null when unknown. */
    val language: String? = null,
)

/** The generator, behind a seam a host test can fake. */
internal interface TtsPreparationSentenceSource {
    /** The same source, its writes fenced by the book generation [sinceBook] (see [TtsChapterPreparationInput.sinceBook]). */
    fun since(sinceBook: Long?): TtsPreparationSentenceSource = this

    /** The same source, its keys and audio made for a book in [language] (RA-62, see [TtsChapterPreparationInput.language]). */
    fun forBookLanguage(language: String?): TtsPreparationSentenceSource = this

    fun key(text: String, settings: PreparedVoiceSettings): String
    suspend fun prepare(id: PreparedChapterId, text: String, settings: PreparedVoiceSettings): PreparedAudioEncoding

    /** As [prepare], saying how long generating and encoding took when this call did both. */
    suspend fun prepareMeasured(
        id: PreparedChapterId,
        text: String,
        settings: PreparedVoiceSettings,
    ): PreparedSentenceWork = PreparedSentenceWork(prepare(id, text, settings))

    suspend fun prepareAutomaticMeasured(
        id: PreparedChapterId,
        text: String,
        settings: PreparedVoiceSettings,
        checkpointHref: String,
        systemVoiceIdentity: TtsSystemVoiceIdentity?,
    ): PreparedSentenceWork = prepareMeasured(id, text, settings)
}

/** The prepared store, behind a seam a host test can fake. */
internal interface TtsPreparationChapterStore {
    /** The same store, its writes fenced by the book generation [sinceBook] (see [TtsChapterPreparationInput.sinceBook]). */
    fun since(sinceBook: Long?): TtsPreparationChapterStore = this

    fun begin(id: PreparedChapterId, settings: PreparedVoiceSettings, keys: List<String>)
    fun beginAutomatic(
        id: PreparedChapterId,
        settings: PreparedVoiceSettings,
        keys: List<String>,
        distanceFromCheckpoint: Int,
    ) = begin(id, settings, keys)
    fun markAutomaticComplete(id: PreparedChapterId, distanceFromCheckpoint: Int) = Unit
    fun isPrepared(id: PreparedChapterId, key: String): Boolean

    /** Which of [keys] already have audio, asked once for the whole chapter. */
    fun preparedKeys(id: PreparedChapterId, keys: List<String>): Set<String> =
        keys.filterTo(hashSetOf()) { key -> isPrepared(id, key) }
    fun markComplete(id: PreparedChapterId)
    fun enforceLimit(active: PreparedChapterId)

    /**
     * The chapter is finished and settled on disk. Where backup is offered it,
     * and nothing else happens here, so a host test needs no backup at all.
     */
    fun prepared(id: PreparedChapterId, settings: PreparedVoiceSettings) = Unit
}

/**
 * How one Worker slice ended. [OUT_OF_TIME] is the slice's own deadline with the chapter
 * unfinished, which is the one yield another slice should follow at once; [YIELDED] is every
 * other quiet stop (nothing to do, a skipped chapter, the storage budget, storage that went
 * away), where starting again at once would only spin. [INTERRUPTED] is a slice the app
 * itself stopped: a chapter asked for by hand goes first, or the chapter was removed.
 */
/** [HELD]: every waiting automatic chapter is claimed by another phone; no follow-up is asked. */
enum class TtsAutomaticSliceResult { COMPLETE, OUT_OF_TIME, INTERRUPTED, YIELDED, FAILED, BUSY, HELD }

internal class TtsChapterPreparationCore(
    private val sentences: TtsPreparationSentenceSource,
    private val chapters: TtsPreparationChapterStore,
    private val scope: CoroutineScope,
    private val analytics: TtsChapterPreparationAnalytics,
    private val usableBytes: () -> Long,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val speed: TtsPreparationSpeedLog = TtsPreparationSpeedLog { _, _ -> },
    liveReading: Flow<Boolean>? = null,
) {
    private val mutableState = MutableStateFlow<TtsChapterPreparationState>(TtsChapterPreparationState.Idle)
    val state: StateFlow<TtsChapterPreparationState> = mutableState.asStateFlow()

    /** Guards the claim, the launch and the cancel, so a cancel can never miss a starting job. */
    private val lock = SynchronizedObject()

    @Volatile
    private var cancelRequested = false
    private var running: Job? = null
    private var workerRunning: Job? = null

    /** The whole id of the run going (server copy included), which the Running state does not carry; QA-BUG-1220. */
    private var runningId: PreparedChapterId? = null

    /** RA-54 round 3: a new identity for every run started, so a write fence on one run never holds the next. */
    @Volatile
    private var runId: Any? = null

    /** The identity of the run going now, or null; read twice around the state so it is never another run's. */
    fun runningRun(): Any? {
        while (true) {
            val run = runId
            val running = mutableState.value is TtsChapterPreparationState.Running
            if (runId === run) return if (running) run else null
        }
    }

    /** Where the last automatic slice had got to, so the next one of that chapter starts its count there. */
    @Volatile
    private var lastAutomatic: TtsChapterPreparationState.Running? = null

    /** RA-37: live reading went first within the last [SLOWED_HOLD_MS]; the screens say why it is slower. */
    @Volatile
    private var slowedByReading = false

    init {
        liveReading?.let { flow ->
            scope.launch {
                flow.distinctUntilChanged().collectLatest { active ->
                    if (!active) delay(SLOWED_HOLD_MS)
                    slowedByReading = active
                    mutableState.update { current ->
                        if (current is TtsChapterPreparationState.Running) current.copy(isSlowedByReading = active) else current
                    }
                }
            }
        }
    }

    /**
     * Claims the job and starts the work, or says why it did not. The claim is made before
     * this returns, so a second press cannot start a second chapter.
     */
    fun start(input: TtsChapterPreparationInput): TtsChapterPreparationRequest =
        synchronized(lock) { claim(input) }

    private fun claim(input: TtsChapterPreparationInput): TtsChapterPreparationRequest {
        if (input.texts.isEmpty()) return TtsChapterPreparationRequest.UNAVAILABLE
        while (true) {
            val current = mutableState.value
            if (current is TtsChapterPreparationState.Running) {
                return TtsChapterPreparationRequest.ALREADY_PREPARING
            }
            runId = Any()
            val required = requiredBytes(input.texts.size)
            val usable = usableBytes()
            if (usable < required) {
                // The design's copy says "Free up about <size>", so the shortfall the
                // preflight just worked out is kept instead of thrown away.
                mutableState.value = TtsChapterPreparationState.Failed(
                    chapterHref = input.id.chapterHref,
                    bookId = input.id.bookId,
                    reason = TtsChapterPreparationFailure.NOT_ENOUGH_SPACE,
                    done = 0,
                    shortfallBytes = required - usable,
                )
                return TtsChapterPreparationRequest.NOT_ENOUGH_SPACE
            }
            val claimed = mutableState.compareAndSet(
                current,
                TtsChapterPreparationState.Running(
                    chapterHref = input.id.chapterHref,
                    bookId = input.id.bookId,
                    done = 0,
                    total = input.texts.size,
                    chapterTitle = input.chapterTitle,
                    startSentenceIndex = preparationStartSentence(input.texts.size, input.startSentenceIndex),
                    queuedAhead = input.queuedAhead,
                    voiceId = input.settings.voiceId,
                    isSlowedByReading = slowedByReading,
                ),
            )
            if (!claimed) continue
            cancelRequested = false
            runningId = input.id
            running = scope.launch { run(input) }
            return TtsChapterPreparationRequest.STARTED
        }
    }

    fun key(text: String, settings: PreparedVoiceSettings, language: String?): String =
        sentences.forBookLanguage(language).key(text, settings)

    /**
     * Says so at once and abandons the sentence in flight. The state turns to cancelling
     * before this returns; cancelling the job's coroutine is what stops a neural generation
     * in progress (its callback sees the cancelled job) and takes a waiting sentence out of
     * the synthesis queue. A voice that cannot be interrupted finishes its sentence first,
     * and the state stays cancelling until it has. Harmless when nothing runs, or twice.
     */
    fun cancel(id: PreparedChapterId? = null) = synchronized(lock) {
        val current = mutableState.value as? TtsChapterPreparationState.Running ?: return@synchronized
        // QA-BUG-1220: a cancel meant for another chapter's run, or another server's copy of it, is a no-op.
        if (id != null && id != runningId) return@synchronized
        cancelRequested = true
        mutableState.update { current ->
            (current as? TtsChapterPreparationState.Running)?.copy(isCancelling = true) ?: current
        }
        running?.cancel()
        workerRunning?.cancel()
    }

    /** Runs inside Worker's coroutine; cancellation cannot leave preparation detached. */
    suspend fun runAutomaticSlice(
        input: TtsChapterPreparationInput,
        deadlineMillis: Long,
        checkpointHref: String = input.id.chapterHref,
    ): TtsAutomaticSliceResult {
        val worker = currentCoroutineContext()[Job]
        synchronized(lock) {
            if (mutableState.value is TtsChapterPreparationState.Running) return TtsAutomaticSliceResult.BUSY
            workerRunning = worker
            cancelRequested = false
            runningId = input.id
            runId = Any()
            val resumed = lastAutomatic?.takeIf { last ->
                last.isFor(input.id.bookId, input.id.chapterHref) && last.total == input.texts.size
            }
            mutableState.value = TtsChapterPreparationState.Running(
                chapterHref = input.id.chapterHref,
                bookId = input.id.bookId,
                done = resumed?.done ?: 0,
                total = input.texts.size,
                remainingMs = resumed?.remainingMs,
                chapterTitle = input.chapterTitle,
                startSentenceIndex = preparationStartSentence(input.texts.size, input.startSentenceIndex),
                isAutomatic = true,
                voiceId = input.settings.voiceId,
                readyToIndex = resumed?.readyToIndex
                    ?: preparationStartSentence(input.texts.size, input.startSentenceIndex),
            )
        }
        return try {
            run(input, automatic = true, deadlineMillis = deadlineMillis, checkpointHref = checkpointHref)
        } finally {
            synchronized(lock) {
                workerRunning = null
                if (mutableState.value is TtsChapterPreparationState.Running) {
                    mutableState.value = TtsChapterPreparationState.Idle
                }
            }
        }
    }

    /** Progress never takes back a cancel that has been pressed in the meantime. */
    private fun progress(
        input: TtsChapterPreparationInput,
        done: Int,
        total: Int,
        remainingMs: Long?,
        automatic: Boolean,
        readyToIndex: Int,
    ) {
        mutableState.update { current ->
            // A slice walks again over the sentences earlier slices finished before it reaches
            // new ones; the count shown stays where it was until the walk has passed it.
            val shown = (current as? TtsChapterPreparationState.Running)
                ?.takeIf { running -> automatic && running.isFor(input.id.bookId, input.id.chapterHref) }
            TtsChapterPreparationState.Running(
                chapterHref = input.id.chapterHref,
                bookId = input.id.bookId,
                done = maxOf(done, shown?.done ?: 0),
                total = total,
                remainingMs = remainingMs ?: shown?.remainingMs,
                isCancelling = (current as? TtsChapterPreparationState.Running)?.isCancelling == true,
                chapterTitle = input.chapterTitle,
                startSentenceIndex = preparationStartSentence(total, input.startSentenceIndex),
                queuedAhead = input.queuedAhead,
                isAutomatic = automatic,
                voiceId = input.settings.voiceId,
                readyToIndex = maxOf(readyToIndex, shown?.readyToIndex ?: 0),
                isSlowedByReading = slowedByReading,
            ).also { running -> if (automatic) lastAutomatic = running }
        }
        (mutableState.value as? TtsChapterPreparationState.Running)?.let { shown ->
            TtsTrace.log("prepare.progress", "ch" to shown.chapterHref, "done" to shown.done, "of" to shown.total, "remainingMs" to shown.remainingMs)
        }
    }

    private suspend fun run(
        input: TtsChapterPreparationInput,
        automatic: Boolean = false,
        deadlineMillis: Long = Long.MAX_VALUE,
        checkpointHref: String = input.id.chapterHref,
    ): TtsAutomaticSliceResult {
        // RA-42 round 4: every write of this run is fenced by the book generation it started with.
        // Unfenced input keeps the seams as given (a delegating test fake would lose its overrides).
        val sentences = (input.sinceBook?.let(sentences::since) ?: sentences).forBookLanguage(input.language)
        val chapters = input.sinceBook?.let(chapters::since) ?: chapters
        val startedAt = now()
        // Outside the try, so an unexpected failure can still say how many were kept.
        var doneSoFar = 0
        analytics.log(TtsChapterPreparationAnalyticsEvent.Started(input.voiceKind, input.texts.size))
        logInfo("Preparation started: ${input.texts.size} sentences, voice ${input.settings.voiceId}, automatic $automatic")
        var outcome = OUTCOME_FAILED
        try {
            val keys = input.texts.map { text -> sentences.key(text, input.settings) }
            if (automatic) chapters.beginAutomatic(
                input.id, input.settings, keys, input.distanceFromCheckpoint,
            )
            else chapters.begin(input.id, input.settings, keys)
            // Only what this run still has to generate counts towards the time left.
            // A slice starts again every few minutes, so it asks once for the whole chapter:
            // asking per sentence reads the chapter's manifest each time, which took a
            // quarter of a minute of every slice in a long chapter.
            // Manual runs ask once too: a lookup per sentence read the manifest n times (E2).
            val preparedBefore = chapters.preparedKeys(input.id, keys)
            val writtenNow = hashSetOf<String>()
            val pending = keys.map { key -> key !in preparedBefore }
            // RA-36: what is ready, whoever made it, so "Ready to sentence M" and the count
            // say what will play without pauses, not how far this walk has gone.
            val readyKeys = HashSet(preparedBefore)
            val start = preparationStartSentence(keys.size, input.startSentenceIndex)
            fun readyTo(): Int = preparationReadyTo(keys.size, start) { index -> keys[index] in readyKeys }
            fun readyCount(): Int = keys.count { key -> key in readyKeys }
            var remainingCharacters = input.texts.indices.sumOf { index ->
                if (pending[index]) input.texts[index].length else 0
            }
            val runSamples = mutableListOf<TtsPreparationSample>()
            var timeLeft: TtsPreparationTimeLeft? = null
            var done = readyCount()
            // RA-17: the sentences already on the phone count at once, before the first new one.
            progress(input, done, input.texts.size, null, automatic, readyTo())
            // "Start from here": the sentence being read to the end of the chapter, then
            // round to the beginning. The keys above, and so the manifest, stay in
            // canonical order; only this walk changes.
            for (index in preparationWorkOrder(input.texts.size, input.startSentenceIndex)) {
                val text = input.texts[index]
                // Unplugged while still walking over what is done: stop here, not a walk later.
                if (automatic) currentCoroutineContext().ensureActive()
                if (automatic && now() >= deadlineMillis) {
                    outcome = OUTCOME_YIELDED
                    mutableState.value = TtsChapterPreparationState.Idle
                    logInfo("Automatic preparation slice deadline reached after $done sentences")
                    return TtsAutomaticSliceResult.OUT_OF_TIME
                }
                if (cancelRequested) {
                    outcome = OUTCOME_CANCELLED
                    mutableState.value = TtsChapterPreparationState.Cancelled(input.id.chapterHref)
                    return TtsAutomaticSliceResult.FAILED
                }
                val needsWrite = if (automatic) pending[index] && keys[index] !in writtenNow
                else !chapters.isPrepared(input.id, keys[index])
                if (needsWrite) {
                    // One retry: a slow voice occasionally fails a single sentence.
                    var storageBudgetReached = false
                    suspend fun prepare(): PreparedSentenceWork? = if (automatic) {
                        // The deadline is checked before a sentence starts; one already in flight
                        // finishes and is kept, so the next slice does not make it again.
                        val remaining = (deadlineMillis - now()).coerceAtLeast(0L) + IN_FLIGHT_SENTENCE_GRACE_MS
                        try {
                            withTimeoutOrNull(remaining) {
                                sentences.prepareAutomaticMeasured(
                                    input.id, text, input.settings, checkpointHref, input.systemVoiceIdentity,
                                )
                            }
                        } catch (_: TtsAutomaticStorageBudgetReached) {
                            storageBudgetReached = true
                            null
                        }
                    } else sentences.prepareMeasured(input.id, text, input.settings)
                    var work = prepare()
                    if (work == null) {
                        outcome = OUTCOME_YIELDED
                        mutableState.value = TtsChapterPreparationState.Idle
                        logInfo(
                            if (storageBudgetReached) "Automatic preparation yielded at the storage budget"
                            else "Automatic preparation sentence ran past the slice deadline and its grace",
                        )
                        return if (storageBudgetReached) TtsAutomaticSliceResult.YIELDED
                        else TtsAutomaticSliceResult.OUT_OF_TIME
                    }
                    if (work.encoding is PreparedAudioEncoding.Failure && !cancelRequested) {
                        work = prepare()
                        if (work == null) {
                            outcome = OUTCOME_YIELDED
                            mutableState.value = TtsChapterPreparationState.Idle
                            logInfo(
                                if (storageBudgetReached) "Automatic preparation yielded at the storage budget"
                                else "Automatic preparation sentence ran past the slice deadline and its grace",
                            )
                            return if (storageBudgetReached) TtsAutomaticSliceResult.YIELDED
                            else TtsAutomaticSliceResult.OUT_OF_TIME
                        }
                    }
                    val encoded = work.encoding
                    if (encoded is PreparedAudioEncoding.Failure && cancelRequested) {
                        // An interrupted sentence may report a failure; it is the cancel.
                        outcome = OUTCOME_CANCELLED
                        mutableState.value = TtsChapterPreparationState.Cancelled(input.id.chapterHref)
                        return TtsAutomaticSliceResult.FAILED
                    }
                    if (encoded is PreparedAudioEncoding.Failure) {
                        // "The <n> sentences already done are kept" has to be able to say n.
                        mutableState.value = TtsChapterPreparationState.Failed(
                            chapterHref = input.id.chapterHref,
                            bookId = input.id.bookId,
                            reason = TtsChapterPreparationFailure.SENTENCE_FAILED,
                            done = done,
                            speechFailure = work.speechFailure,
                        )
                        return TtsAutomaticSliceResult.FAILED
                    }
                    measured(input, text, work)?.let { sample -> runSamples += sample }
                    writtenNow += keys[index]
                    readyKeys += keys[index]
                    if (automatic) logInfo("Automatic sentence committed index=${index + 1}")
                }
                if (pending[index]) remainingCharacters -= text.length
                readyKeys += keys[index]
                done = readyCount()
                doneSoFar = done
                TtsTrace.log("prepare.sentence", "ch" to input.id.chapterHref, "idx" to index, "done" to done, "of" to input.texts.size, "made" to needsWrite, "auto" to automatic)
                // Worked out only when a sentence finishes: while preparation waits for the
                // synthesis turn nothing finishes, so the time left stands still.
                timeLeft = nextPreparationTimeLeft(
                    shown = timeLeft,
                    estimateMs = preparationRemainingMs(runSamples, remainingCharacters),
                    nowMs = now(),
                )
                progress(
                    input = input,
                    done = done,
                    total = input.texts.size,
                    remainingMs = timeLeft?.remainingMs,
                    automatic = automatic,
                    readyToIndex = readyTo(),
                )
            }
            chapters.markComplete(input.id)
            if (automatic) chapters.markAutomaticComplete(input.id, input.distanceFromCheckpoint)
            chapters.enforceLimit(input.id)
            chapters.prepared(input.id, input.settings)
            outcome = OUTCOME_COMPLETED
            mutableState.value = TtsChapterPreparationState.Completed(input.id.chapterHref, isAutomatic = automatic)
            return TtsAutomaticSliceResult.COMPLETE
        } catch (cancelled: CancellationException) {
            outcome = OUTCOME_CANCELLED
            mutableState.value = TtsChapterPreparationState.Cancelled(input.id.chapterHref)
            if (automatic) logInfo("Automatic preparation cancelled; completed sentence checkpoints are kept")
            throw cancelled
        } catch (_: TtsPreparedBookDeleted) {
            // RA-42 round 5: the book was deleted under the run; not a failure, no attempt, no budget.
            outcome = OUTCOME_CANCELLED
            mutableState.value = TtsChapterPreparationState.Cancelled(input.id.chapterHref)
            logInfo("Preparation cancelled: its book was deleted")
            return TtsAutomaticSliceResult.INTERRUPTED
        } catch (error: Exception) {
            if (automatic && error is okio.IOException) {
                // Android trims caches when the disk is nearly full, under a running slice
                // too. Nobody asked for this chapter, so it is not a failure: what is done
                // is kept and a later slice carries on.
                outcome = OUTCOME_YIELDED
                mutableState.value = TtsChapterPreparationState.Idle
                logInfo("Automatic preparation yielded: storage was not available (${error::class.simpleName})")
                return TtsAutomaticSliceResult.YIELDED
            }
            logError("Chapter preparation failed", error)
            mutableState.value = TtsChapterPreparationState.Failed(
                chapterHref = input.id.chapterHref,
                bookId = input.id.bookId,
                reason = TtsChapterPreparationFailure.UNEXPECTED_ERROR,
                done = doneSoFar,
            )
            return TtsAutomaticSliceResult.FAILED
        } finally {
            logInfo("Preparation ended: $outcome, $doneSoFar ready, ${now() - startedAt} ms")
            analytics.log(
                TtsChapterPreparationAnalyticsEvent.Ended(
                    voiceKind = input.voiceKind,
                    sentenceCount = input.texts.size,
                    outcome = outcome,
                    durationMs = now() - startedAt,
                ),
            )
        }
    }

    private fun logInfo(message: String) {
        runCatching { Logger.withTag(TAG).i { message } }
    }

    private fun logError(message: String, error: Throwable) {
        runCatching { Logger.withTag(TAG).e(error) { message } }
    }

    /** Only a sentence this run generated is a measurement; a failed record is never fatal. */
    private fun measured(
        input: TtsChapterPreparationInput,
        text: String,
        work: PreparedSentenceWork,
    ): TtsPreparationSample? {
        val workMs = work.workMs?.takeIf { it > 0 } ?: return null
        if (text.isEmpty()) return null
        // Audio made at 1.5x is two thirds as long as the same sentence at normal speed.
        val audioMs = (work.encoding as? PreparedAudioEncoding.Success)?.durationMs ?: 0L
        val sample = TtsPreparationSample(
            workMs = workMs,
            characters = text.length,
            audioMs = (audioMs * input.settings.rate).toLong().coerceAtLeast(0L),
        )
        runCatching { speed.record(input.settings.voiceId, sample) }
            .onFailure { error -> logError("Could not record preparation speed", error) }
        return sample
    }

    /** Enough room for the chapter's compressed audio and the manifest, with headroom. */
    private fun requiredBytes(sentenceCount: Int): Long =
        FREE_SPACE_HEADROOM_BYTES + sentenceCount * ESTIMATED_SENTENCE_BYTES

    private companion object {
        const val TAG = "TtsChapterPreparation"
        const val SLOWED_HOLD_MS = 20_000L
        const val OUTCOME_COMPLETED = "completed"
        const val OUTCOME_FAILED = "failed"
        const val OUTCOME_CANCELLED = "cancelled"
        const val OUTCOME_YIELDED = "yielded"
        /** A sentence takes seconds; this only stops a voice that hangs. Slice plus grace stays far under WorkManager's 10 minutes. */
        const val IN_FLIGHT_SENTENCE_GRACE_MS = 60_000L
        const val FREE_SPACE_HEADROOM_BYTES = 32L * 1_024 * 1_024
        /** Measured AAC sentences were 11 to 20 kB; 64 kB per sentence is a safe over-estimate. */
        const val ESTIMATED_SENTENCE_BYTES = 64L * 1_024
    }
}

/** One start event and one end event; nothing per sentence and no text, title or id. */
internal fun interface TtsChapterPreparationAnalytics {
    fun log(event: TtsChapterPreparationAnalyticsEvent)
}

internal sealed interface TtsChapterPreparationAnalyticsEvent {
    data class Started(val voiceKind: TtsPreparationVoiceKind, val sentenceCount: Int) : TtsChapterPreparationAnalyticsEvent
    data class Ended(
        val voiceKind: TtsPreparationVoiceKind,
        val sentenceCount: Int,
        val outcome: String,
        val durationMs: Long,
    ) : TtsChapterPreparationAnalyticsEvent
}
