package com.retro99.reader.ui.tts

import com.retro99.reader.domain.tts.endpoint.SpeechFailure
import kotlinx.coroutines.flow.first

/**
 * What the one chapter-preparation job is doing. One chapter at a time, app-wide: the job
 * outlives the reader screen, so this is not reader-scoped state. iPhone has no preparation
 * and stays [Idle].
 */
sealed interface TtsChapterPreparationState {

    data object Idle : TtsChapterPreparationState

    /**
     * [done] of [total] sentences are prepared for [chapterHref]. [remainingMs] is the work
     * still to do as this run measures it; null until it has measured enough to say.
     */
    data class Running(
        val chapterHref: String,
        val done: Int,
        val total: Int,
        val remainingMs: Long? = null,
        /** Cancel was pressed and the job has not stopped yet. Still running: nothing else may start. */
        val isCancelling: Boolean = false,
        /**
         * The chapter's title, which only the notification's **private** version uses: the
         * design titles it "Preparing <chapter title>". Carried in memory and never
         * written to a manifest, a file name or analytics.
         */
        val chapterTitle: String? = null,
        /**
         * Where the work started, zero-based. 0 means the chapter is being prepared front to
         * back, which is every job before "start from here" existed and every job the user
         * did not start in the middle of.
         */
        val startSentenceIndex: Int = 0,
        /** How many chapters wait behind this one; the notification's "<n> more in the queue". */
        val queuedAhead: Int = 0,
        /** Automatic Worker work must never be kept alive or surfaced by the manual service. */
        val isAutomatic: Boolean = false,
        /**
         * The voice the audio is being made in (RA-35). The sheet shows this run's progress
         * only while the same voice is selected; null where nothing said (old tests).
         */
        val voiceId: String? = null,
        /**
         * RA-36: the last sentence, as a sentence number, of the unbroken ready stretch from
         * where preparing started, counting sentences that were ready before this run too.
         * The sheet and the notification both say "Ready to sentence <this> of <total>".
         * It stands at [total] once the stretch reaches the end of the chapter.
         */
        val readyToIndex: Int = preparationForwardFrontier(total, startSentenceIndex, done),
        /** Preparation is giving way to live reading aloud, so it goes slower (RA-37). */
        val isSlowedByReading: Boolean = false,
        /** RA-45: the book this run is for; two books can have a chapter file of the same name. */
        val bookId: String? = null,
    ) : TtsChapterPreparationState {

        /** True once the run to the end is over and the beginning is being filled in. */
        val isFillingBeginning: Boolean get() = startSentenceIndex > 0 && readyToIndex >= total
    }

    data class Completed(val chapterHref: String, val isAutomatic: Boolean = false) : TtsChapterPreparationState

    /**
     * [done] sentences were stored before it stopped, which the design's failure copy
     * promises are kept, and [shortfallBytes] is how much more room the chapter needed —
     * the number "Free up about <size>" says. Both were already worked out by the
     * preflight and then thrown away; neither changes what the job does.
     */
    data class Failed(
        val chapterHref: String,
        val reason: TtsChapterPreparationFailure,
        val done: Int = 0,
        val shortfallBytes: Long = 0,
        /** RA-45: the book whose chapter failed. */
        val bookId: String? = null,
        val speechFailure: SpeechFailure? = null,
    ) : TtsChapterPreparationState

    /** Stopped by the user after the sentence in flight; what was prepared is kept. */
    data class Cancelled(val chapterHref: String) : TtsChapterPreparationState
}

/**
 * RA-45: this run is [bookId]'s [chapterHref]. A run or a caller that names no book (older
 * tests, a platform with no book) is matched by the chapter alone.
 */
internal fun TtsChapterPreparationState.Running.isFor(bookId: String?, chapterHref: String?): Boolean =
    this.chapterHref == chapterHref && sameBook(this.bookId, bookId)

/** RA-45: this failure is [bookId]'s [chapterHref]. */
internal fun TtsChapterPreparationState.Failed.isFor(bookId: String?, chapterHref: String?): Boolean =
    this.chapterHref == chapterHref && sameBook(this.bookId, bookId)

/** RA-45: a card's Cancel stops only its own book's run. */
internal fun preparationCancelReaches(preparation: TtsChapterPreparationState, bookId: String): Boolean =
    preparation !is TtsChapterPreparationState.Running || sameBook(preparation.bookId, bookId)

internal fun sameBook(runBookId: String?, bookId: String?): Boolean =
    runBookId == null || bookId == null || runBookId == bookId

enum class TtsChapterPreparationFailure(val analyticsValue: String) {
    /** A sentence could not be synthesized or encoded, even on the one retry. */
    SENTENCE_FAILED("sentence_failed"),
    NOT_ENOUGH_SPACE("not_enough_space"),
    VOICE_UNUSABLE("voice_unusable"),
    NOTIFICATIONS_DENIED("notifications_denied"),
    UNEXPECTED_ERROR("unexpected_error"),
}

/**
 * The answer to one press of "Prepare this chapter" or "Add to queue".
 *
 * A second request while one runs is no longer refused: it joins the queue. [STARTED] means
 * this chapter is the one being prepared now, [QUEUED] that it is waiting its turn, and
 * [ALREADY_PREPARING] is kept for the one case it still describes — this exact chapter is
 * the active job already.
 */
enum class TtsChapterPreparationRequest {
    STARTED,

    /** Added to the queue; it starts when the chapters before it are done. */
    QUEUED,

    /** This chapter, with these settings, is already in the queue. */
    ALREADY_QUEUED,

    /** Ten chapters are already queued, so this one cannot join them. */
    QUEUE_FULL,

    /** This exact chapter is the one being prepared now. */
    ALREADY_PREPARING,
    NOT_ENOUGH_SPACE,
    VOICE_UNUSABLE,
    NOTIFICATIONS_DENIED,

    /** Nothing to prepare, or this platform has no preparation at all. */
    UNAVAILABLE,
}

/** Which kind of voice a preparation used; the only voice dimension analytics may carry. */
enum class TtsPreparationVoiceKind(val analyticsValue: String) {
    NEURAL("neural"),
    SYSTEM("system"),
}

/**
 * RA-42: waits until [state] is no longer running [bookId]'s chapter, or [timeoutMillis]
 * passes; true when it ended in time.
 */
internal suspend fun awaitBookRunEnded(
    state: kotlinx.coroutines.flow.StateFlow<TtsChapterPreparationState>,
    bookId: String,
    timeoutMillis: Long = 10_000,
): Boolean = kotlinx.coroutines.withTimeoutOrNull(timeoutMillis) {
    state.first { current -> !(current is TtsChapterPreparationState.Running && current.bookId == bookId) }
} != null
