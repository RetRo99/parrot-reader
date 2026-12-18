package com.retro99.reader.ui.tts

import co.touchlab.kermit.Logger
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * The chapter-audio queue's rules, with nothing in them that needs a database or a phone.
 *
 * At most ten chapters, one preparing at a time, what the user asked for before what was
 * picked automatically, no duplicates, and a job that can never succeed dropped with a
 * reason rather than retried for ever. The table enforces the same de-duplication with a
 * unique index; this says it in words, early enough to answer a press.
 */

/**
 * What makes two requests the same job: the book, the server, the chapter and the frozen
 * voice settings — never the href alone, which the investigation's section 8 found the old
 * code comparing.
 *
 * Rate and pitch are integer hundredths because that is exactly the comparison
 * `TtsPreparedStore.sameSettings` makes, so two jobs are the same job precisely when they
 * would share one folder and one manifest.
 */
internal data class TtsPreparationJobIdentity(
    val bookId: String,
    val serverId: String?,
    val chapterHref: String,
    val voiceId: String?,
    val modelVersion: String?,
    val rateHundredths: Int,
    val pitchHundredths: Int,
)

/** Who asked. Manual sorts ahead of automatic, always. */
internal enum class TtsPreparationJobOrigin(val storedValue: String) {
    MANUAL("manual"),
    AUTOMATIC("automatic"),
}

internal enum class TtsPreparationJobStatus(val storedValue: String) {
    QUEUED("queued"),
    RUNNING("running"),
}

internal data class TtsPreparationJob(
    val jobId: String,
    val identity: TtsPreparationJobIdentity,
    /** The queue sheet's row title. Never hashed into a path, logged or sent to analytics. */
    val chapterTitle: String?,
    val voiceKind: TtsPreparationVoiceKind,
    val startSentenceIndex: Int,
    val origin: TtsPreparationJobOrigin,
    val sequence: Long,
    val status: TtsPreparationJobStatus,
    val attemptCount: Int,
    val extractionVersion: Int,
    val systemVoiceIdentity: TtsSystemVoiceIdentity? = null,
)

/** The answer to one request to queue a chapter. */
internal enum class TtsPreparationQueueAdmission { QUEUED, ALREADY_QUEUED, QUEUE_FULL, BOOK_DELETED }

/** Why a job will never succeed, so it goes rather than waiting for ever. */
internal enum class TtsPreparationDropReason(val analyticsValue: String) {
    /** The book is not in the library any more, or its file has gone. */
    BOOK_DELETED("book_deleted"),

    /** The job's neural voice is not installed on this phone any more. */
    VOICE_PACK_MISSING("voice_pack_missing"),

    /** The job's voice needs terms, and they are no longer accepted. */
    TERMS_NOT_ACCEPTED("terms_not_accepted"),

    /** A System voice changed or could not be resolved at the time automatic work started. */
    SYSTEM_VOICE_CHANGED("system_voice_changed"),

    /** Automatic work never replaces prepared audio the user already has on this phone. */
    USER_AUDIO_PROTECTED("user_audio_protected"),

    /** Another path completed the exact chapter after automatic queue admission. */
    ALREADY_PREPARED("already_prepared"),

    /** The chapter yields no sentences: a protected resource, or an empty one. */
    CHAPTER_TEXT_UNAVAILABLE("chapter_text_unavailable"),

    /** It has failed [MAX_PREPARATION_ATTEMPTS] times; a broken chapter may not block the queue. */
    TOO_MANY_ATTEMPTS("too_many_attempts"),
}

/**
 * What the world says about one job, from the four facts the caller can cheaply establish.
 *
 * A book counts as present when any of three things is true: its file is cached, a reader
 * session has the book open, or the reader can hand over this very chapter's sentences.
 *
 * All three are needed, and each was found the hard way on the Samsung. Judging the book by
 * the cache alone dropped a job as "book deleted" the instant it was queued, for a chapter
 * of the book on screen. Adding only [canReaderServeChapter] fixed that one case and not the
 * next: it asks whether the reader can serve **this chapter**, which is false for a chapter
 * nobody has opened — and those are exactly the chapters "Prepare next 3" queues, so all
 * three of them were dropped while the book sat open in front of the user.
 * [readerHasBookOpen] is the question actually being asked: is the book there.
 */
internal fun preparationJobWorld(
    hasCachedBook: Boolean,
    canReaderServeChapter: Boolean,
    hasVoice: Boolean,
    hasAcceptedTerms: Boolean,
    readerHasBookOpen: Boolean = false,
): TtsPreparationJobWorld = TtsPreparationJobWorld(
    hasBook = hasCachedBook || canReaderServeChapter || readerHasBookOpen,
    hasVoice = hasVoice,
    hasAcceptedTerms = hasAcceptedTerms,
    // Asked separately: reading the chapter costs a file read, and the cheaper questions can
    // already have answered this one.
    hasChapterText = true,
)

/** What the world says about one job, at the moment the runner is about to take it. */
internal data class TtsPreparationJobWorld(
    val hasBook: Boolean,
    val hasVoice: Boolean,
    val hasAcceptedTerms: Boolean,
    val hasChapterText: Boolean,
    val systemVoiceMatches: Boolean = true,
    val protectsUserAudio: Boolean = false,
    val chapterAlreadyReady: Boolean = false,
)

/** The design's bound. Nine waiting plus one preparing is full. */
internal const val MAX_PREPARATION_JOBS = 10

/**
 * Three goes at a chapter. Enough for a voice that fails one sentence now and then, short
 * enough that a chapter which can never be made cannot hold the queue up for a day. The
 * design gives no number; this is this run's choice.
 */
internal const val MAX_PREPARATION_ATTEMPTS = 3

/**
 * The queue in the order it runs: the one preparing now, then what the user asked for in
 * the order they asked for it, then what was picked automatically.
 */
internal fun preparationQueueOrder(jobs: List<TtsPreparationJob>): List<TtsPreparationJob> =
    jobs.sortedWith(
        compareBy(
            { job -> if (job.status == TtsPreparationJobStatus.RUNNING) 0 else 1 },
            { job -> if (job.origin == TtsPreparationJobOrigin.MANUAL) 0 else 1 },
            { job -> job.sequence },
        ),
    )

/** What the runner should be working on: the claim it already has, or the first in line. */
internal fun nextPreparationJob(jobs: List<TtsPreparationJob>): TtsPreparationJob? =
    preparationQueueOrder(jobs).firstOrNull()

/**
 * How many chapters have to finish before this one starts — the design's "In the queue ·
 * <n> chapter(s) ahead". The one preparing now is counted, because it has to finish too.
 */
internal fun preparationJobsAhead(jobs: List<TtsPreparationJob>, jobId: String): Int {
    val order = preparationQueueOrder(jobs)
    val at = order.indexOfFirst { job -> job.jobId == jobId }
    return if (at < 0) 0 else at
}

/**
 * Whether a chapter can join the queue. A chapter already in it — the one running
 * included — is `ALREADY_QUEUED` rather than full, even when the queue is full, because the
 * row should then offer Remove and not a refusal.
 */
internal fun admitPreparationJob(
    existing: List<TtsPreparationJob>,
    identity: TtsPreparationJobIdentity,
    limit: Int = MAX_PREPARATION_JOBS,
): TtsPreparationQueueAdmission = when {
    existing.any { job -> job.identity == identity } -> TtsPreparationQueueAdmission.ALREADY_QUEUED
    existing.size >= limit -> TtsPreparationQueueAdmission.QUEUE_FULL
    else -> TtsPreparationQueueAdmission.QUEUED
}

/**
 * Why this job should go, or null to run it. The order is the order a person would say it
 * in: the book first, because a missing book makes every other question moot.
 */
internal fun preparationJobDrop(
    job: TtsPreparationJob,
    world: TtsPreparationJobWorld,
): TtsPreparationDropReason? = when {
    !world.hasBook -> TtsPreparationDropReason.BOOK_DELETED
    !world.systemVoiceMatches -> TtsPreparationDropReason.SYSTEM_VOICE_CHANGED
    job.origin == TtsPreparationJobOrigin.AUTOMATIC && world.chapterAlreadyReady -> TtsPreparationDropReason.ALREADY_PREPARED
    job.origin == TtsPreparationJobOrigin.AUTOMATIC && world.protectsUserAudio -> TtsPreparationDropReason.USER_AUDIO_PROTECTED
    !world.hasVoice -> TtsPreparationDropReason.VOICE_PACK_MISSING
    !world.hasAcceptedTerms -> TtsPreparationDropReason.TERMS_NOT_ACCEPTED
    !world.hasChapterText -> TtsPreparationDropReason.CHAPTER_TEXT_UNAVAILABLE
    job.attemptCount >= MAX_PREPARATION_ATTEMPTS -> TtsPreparationDropReason.TOO_MANY_ATTEMPTS
    else -> null
}

/**
 * Where one chapter stands with the queue, for its row: its own waiting job, or whether
 * something else is preparing (which turns Prepare into Add to queue).
 */
internal fun preparedChapterQueueFor(
    queue: List<TtsPreparationJob>,
    preparation: TtsChapterPreparationState,
    bookId: String,
    chapterHref: String,
): com.retro99.reader.ui.reader.PreparedChapterQueue {
    val mine = queue.firstOrNull { job -> job.identity.bookId == bookId && job.identity.chapterHref == chapterHref }
    val running = preparation as? TtsChapterPreparationState.Running
    val starting = mine?.takeIf { job ->
        job.status == TtsPreparationJobStatus.RUNNING && running?.isFor(bookId, chapterHref) != true
    }
    return com.retro99.reader.ui.reader.PreparedChapterQueue(
        position = mine
            ?.takeIf { job -> job.status != TtsPreparationJobStatus.RUNNING }
            ?.let { job ->
                com.retro99.reader.ui.reader.PreparedChapterQueuePosition(
                    ahead = preparationJobsAhead(queue, job.jobId),
                    // The chapter ahead is named only where this session can name it.
                    aheadChapterNumber = null,
                    aheadBookTitle = null,
                    aheadRemainingMs = running?.remainingMs,
                    voiceId = job.identity.voiceId,
                )
            },
        isBusy = running != null && !running.isFor(bookId, chapterHref),
        isFull = queue.size >= MAX_PREPARATION_JOBS && mine == null,
        // RA-17: the runner took the job but the core has not begun it yet.
        isStarting = starting != null,
        startingVoiceId = starting?.identity?.voiceId,
    )
}

/**
 * RA-35: this book's jobs in a voice other than [voiceId], in queue order: every chapter asked
 * for by hand, and an automatic one only for [chapterHref], the chapter the button is on.
 */
internal fun preparationJobsInOtherVoice(
    queue: List<TtsPreparationJob>,
    bookId: String,
    chapterHref: String,
    voiceId: String?,
): List<TtsPreparationJob> = queue.filter { job ->
    job.identity.bookId == bookId &&
        (job.origin == TtsPreparationJobOrigin.MANUAL || job.identity.chapterHref == chapterHref) &&
        job.identity.voiceId != voiceId
}

/**
 * RA-35: "Prepare in <chosen voice> instead". This book's other-voice jobs are taken out and
 * asked again in the chosen voice, each from the sentence it started at. Removing the running
 * one stops its run ([TtsPreparationQueueRunner.remove]); nothing else is cancelled, so another
 * book's run, by hand or automatic, is never touched here. Queued ones go first, so taking the
 * running one out does not start the next old-voice job.
 */
internal suspend fun moveBookPreparationToVoice(
    queue: List<TtsPreparationJob>,
    bookId: String,
    chapterHref: String,
    chosen: TtsPreparationJobIdentity,
    voiceKind: TtsPreparationVoiceKind,
    remove: suspend (String) -> Unit,
    request: suspend (TtsPreparationRequest) -> TtsPreparationQueueAdmission,
): List<Pair<TtsPreparationJob, TtsPreparationQueueAdmission>> {
    return moveJobsToVoice(preparationJobsInOtherVoice(queue, bookId, chapterHref, chosen.voiceId), chosen, voiceKind, { id -> remove(id); true }, request)
}

/**
 * QA-BUG-2495: this book's chapters asked for by hand whose audio is being made in anything but
 * the voice, model, speed and pitch in force now. An automatic job is the night's own and stays.
 */
internal fun preparationJobsToFollowVoice(
    queue: List<TtsPreparationJob>,
    bookId: String,
    chosen: TtsPreparationJobIdentity,
): List<TtsPreparationJob> = queue.filter { job ->
    job.identity.bookId == bookId && job.origin == TtsPreparationJobOrigin.MANUAL &&
        (job.identity.voiceId != chosen.voiceId || job.identity.modelVersion != chosen.modelVersion ||
            job.identity.rateHundredths != chosen.rateHundredths || job.identity.pitchHundredths != chosen.pitchHundredths)
}

/**
 * QA-BUG-2495: the voice (or speed or pitch) changed, so preparation follows it: each hand-asked job
 * of the book in the old settings is taken out (the running one is cancelled) and asked again for the
 * same chapter and sentence in the new ones. Audio already made stays in the store for a switch back.
 */
internal suspend fun followChosenVoice(
    queue: List<TtsPreparationJob>,
    bookId: String,
    chosen: TtsPreparationJobIdentity,
    voiceKind: TtsPreparationVoiceKind,
    remove: suspend (String) -> Boolean,
    request: suspend (TtsPreparationRequest) -> TtsPreparationQueueAdmission,
): List<Pair<TtsPreparationJob, TtsPreparationQueueAdmission>> =
    moveJobsToVoice(preparationJobsToFollowVoice(queue, bookId, chosen), chosen, voiceKind, remove, request)

private suspend fun moveJobsToVoice(
    moving: List<TtsPreparationJob>,
    chosen: TtsPreparationJobIdentity,
    voiceKind: TtsPreparationVoiceKind,
    remove: suspend (String) -> Boolean,
    request: suspend (TtsPreparationRequest) -> TtsPreparationQueueAdmission,
): List<Pair<TtsPreparationJob, TtsPreparationQueueAdmission>> {
    if (moving.isEmpty()) return emptyList()
    // Only a job that was really taken out is asked again: one that finished since the queue was read stays finished.
    val taken = mutableListOf<TtsPreparationJob>()
    val asked = LinkedHashMap<String, Pair<TtsPreparationJob, TtsPreparationQueueAdmission>>()
    fun requestFor(job: TtsPreparationJob) = TtsPreparationRequest(
        identity = job.identity.copy(
            voiceId = chosen.voiceId,
            modelVersion = chosen.modelVersion,
            rateHundredths = chosen.rateHundredths,
            pitchHundredths = chosen.pitchHundredths,
        ),
        chapterTitle = job.chapterTitle,
        voiceKind = voiceKind,
        startSentenceIndex = job.startSentenceIndex,
        origin = TtsPreparationJobOrigin.MANUAL,
        sequence = job.sequence,
    )
    try {
        for (job in moving.asReversed()) if (remove(job.jobId)) taken += job
        for (job in taken.asReversed()) asked[job.jobId] = job to request(requestFor(job))
    } finally {
        // A timeout or a failing request between remove and request must not lose a job that is already out of the queue.
        val lost = taken.filter { it.jobId !in asked }
        if (lost.isNotEmpty()) withContext(NonCancellable) {
            for (job in lost.asReversed()) {
                try {
                    asked[job.jobId] = job to request(requestFor(job))
                    Logger.withTag("TtsChapterPreparation").w { "Asked ${job.jobId} again after the voice change was cut short" }
                } catch (e: Exception) {
                    Logger.withTag("TtsChapterPreparation").e(e) { "Could not ask ${job.jobId} again after the voice change" }
                }
            }
        }
    }
    return taken.asReversed().mapNotNull { asked[it.jobId] }
}

/** The press's answer in "Prepare in chosen voice", from the admission of the asked chapter (null: it was not among those moved). */
internal fun chosenVoiceAnswer(asked: TtsPreparationQueueAdmission?): TtsChapterPreparationRequest =
    when (asked) {
        TtsPreparationQueueAdmission.QUEUE_FULL -> TtsChapterPreparationRequest.QUEUE_FULL
        TtsPreparationQueueAdmission.BOOK_DELETED -> TtsChapterPreparationRequest.UNAVAILABLE
        else -> TtsChapterPreparationRequest.QUEUED
    }

/** The answer of "Prepare in chosen voice" from the moved jobs: the asked chapter's admission, else a gone book's (it moved nothing, whichever chapter was asked). */
internal fun chosenVoiceAnswerForMoved(
    moved: List<Pair<TtsPreparationJob, TtsPreparationQueueAdmission>>,
    chapterHref: String,
): TtsChapterPreparationRequest = chosenVoiceAnswer(
    moved.firstOrNull { (job, _) -> job.identity.chapterHref == chapterHref }?.second
        ?: moved.map { (_, admission) -> admission }.firstOrNull { it == TtsPreparationQueueAdmission.BOOK_DELETED },
)
