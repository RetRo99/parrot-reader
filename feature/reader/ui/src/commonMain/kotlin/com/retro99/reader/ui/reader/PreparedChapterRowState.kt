package com.retro99.reader.ui.reader

import com.retro99.reader.domain.tts.endpoint.SpeechFailure
import com.retro99.reader.ui.tts.NeuralVoicePackage
import com.retro99.reader.ui.tts.PreparationPause
import com.retro99.reader.ui.tts.TtsChapterPreparationFailure
import com.retro99.reader.ui.tts.TtsChapterPreparationRequest
import com.retro99.reader.ui.tts.TtsChapterPreparationState
import com.retro99.reader.ui.tts.TtsPreparedChapterAudio
import com.retro99.reader.ui.tts.TtsVoice
import com.retro99.reader.ui.tts.isFor
import com.retro99.reader.ui.tts.preparationVoiceLabel

/**
 * What the chapter-audio row inside the voice card shows. Null means the row is not shown.
 */
internal sealed interface PreparedChapterRowState {

    /**
     * Nothing prepared. [isSlow] is design decision 3: loud only on a phone where this
     * voice really cannot keep up, quiet everywhere else.
     */
    data class NotPrepared(
        val isSlow: Boolean = false,
        /**
         * Another chapter is being prepared, so the button offers to queue this one rather
         * than to start it. This is what replaced the old lockout, which showed a row with
         * no actions at all.
         */
        val canAddToQueue: Boolean = false,
    ) : PreparedChapterRowState

    /** [deviceName] non-null ("iPhone"/"iPad") picks design D2's iPhone sub. */
    data class Preparing(
        val done: Int,
        val total: Int,
        val remainingMs: Long? = null,
        val deviceName: String? = null,
        /** RA-36: "Ready to sentence <n> of <total>", the same number the notification shows. */
        val readyToIndex: Int = done,
        /** RA-37: live reading goes first, so this is slower; the row says so. */
        val isSlowedByReading: Boolean = false,
    ) : PreparedChapterRowState

    /** D2: iOS stopped this chapter's run when Parrot left the screen; it goes on by itself later. */
    data class Paused(val done: Int, val total: Int, val deviceName: String) : PreparedChapterRowState

    /** D2: back in the foreground, until the first new sentence is saved. */
    data class Resuming(val done: Int, val total: Int, val deviceName: String) : PreparedChapterRowState

    /**
     * Being prepared from the sentence the reader is on (the `prep-fromHere` board). The
     * job runs to the end of the chapter first and then wraps round to the beginning, so
     * the row needs two numbers where [Preparing] needs one: [readyToIndex] is how far the
     * forward run has reached, which the first bar note counts, and [done] is how much of
     * the whole chapter is prepared, which the second one counts.
     */
    data class PreparingFromHere(
        val startSentenceIndex: Int,
        val readyToIndex: Int,
        val done: Int,
        val total: Int,
        val remainingMs: Long? = null,
        val isSlowedByReading: Boolean = false,
    ) : PreparedChapterRowState {
        /** True once the run to the end is over and the beginning is being filled in. */
        val isFillingBeginning: Boolean get() = readyToIndex >= total
    }

    /**
     * RA-35: this chapter is being prepared, or waits in the queue, in another voice than the
     * one selected. Its progress is not this voice's, so the row names that voice and offers
     * to prepare in the selected one instead.
     */
    data class PreparingInAnotherVoice(
        val voiceLabel: String,
        val chosenVoiceLabel: String,
        val isQueued: Boolean,
        /** Sentences the selected voice already has for this chapter, shown as today; 0 when none. */
        val chosenDone: Int = 0,
        val chosenTotal: Int = 0,
    ) : PreparedChapterRowState

    /** Cancel was pressed; shown until the job has really stopped. */
    data class Cancelling(val done: Int, val total: Int) : PreparedChapterRowState

    /**
     * Another chapter owns the one job. [chapterNumber] is its place in the book's
     * contents, or null when the contents cannot place it.
     */
    data class PreparingAnotherChapter(
        val chapterNumber: Int?,
        val done: Int,
        val total: Int,
        val remainingMs: Long? = null,
    ) : PreparedChapterRowState

    /**
     * Waiting its turn (the `prep-queued` board). [ahead] is how many chapters have to
     * finish first, the one preparing now included. The three `ahead…` facts describe that
     * chapter, and are null when the queue cannot name it — a book that is not open, or a
     * run that has not measured a time yet.
     */
    data class Queued(
        val ahead: Int,
        val aheadChapterNumber: Int? = null,
        val aheadBookTitle: String? = null,
        val aheadRemainingMs: Long? = null,
    ) : PreparedChapterRowState

    /** Ten chapters are queued, so this one cannot join them. */
    data object QueueFull : PreparedChapterRowState

    data class Ready(
        val bytes: Long,
        val preparedWhileCharging: Boolean = false,
        val preparedLastNight: Boolean = false,
    ) : PreparedChapterRowState

    data class ReadyAnotherVoice(
        val savedVoiceLabel: String,
        val deviceWord: String,
        val readLive: Boolean,
        val bytes: Long,
    ) : PreparedChapterRowState

    data class PartlyAnotherVoice(
        val done: Int,
        val total: Int,
        val savedVoiceLabel: String,
        val canContinue: Boolean,
        /** What Delete frees (RA-24). */
        val bytes: Long = 0,
    ) : PreparedChapterRowState

    /** [bytes] is what Delete frees (RA-24): the sentences on the phone, however they got there. */
    data class Partly(val done: Int, val total: Int, val bytes: Long = 0) : PreparedChapterRowState

    /**
     * @param done sentences already stored, which the design's copy promises are kept.
     * @param shortfallBytes how much more room the chapter needed, for the space failure.
     */
    data class Failed(
        val reason: TtsChapterPreparationFailure,
        val done: Int = 0,
        val shortfallBytes: Long = 0,
        val speechFailure: SpeechFailure? = null,
    ) : PreparedChapterRowState

    data class VoiceUnusable(val needsTerms: Boolean) : PreparedChapterRowState

    /** Preparing needs its foreground-service notification, and the user has refused it. */
    data object NotificationsBlocked : PreparedChapterRowState
}

/**
 * Where this chapter stands with the queue. Separate from the preparation state because the
 * queue is on disk and the one running job is in memory, and the row needs both.
 */
data class PreparedChapterQueue(
    /** This chapter's place in the queue, when it is in it. */
    val position: PreparedChapterQueuePosition? = null,
    /** Something else is being prepared, so this chapter can be added to the queue. */
    val isBusy: Boolean = false,
    /** The last request for this chapter was refused because the queue is full. */
    val isFull: Boolean = false,
    /**
     * RA-17: this chapter's job has been taken from the queue but the preparation has not
     * begun yet (reading the text, asking Parrot Cloud). The row already says it is preparing.
     */
    val isStarting: Boolean = false,
    /** The voice of the job that [isStarting] describes. */
    val startingVoiceId: String? = null,
)

/** How far down the queue a chapter is, and what it is waiting for. */
data class PreparedChapterQueuePosition(
    val ahead: Int,
    val aheadChapterNumber: Int? = null,
    val aheadBookTitle: String? = null,
    val aheadRemainingMs: Long? = null,
    /** The voice the waiting job will prepare in (RA-35). */
    val voiceId: String? = null,
)

/** Whether the selected voice can prepare anything at all. */
internal enum class PreparedChapterVoice { USABLE, PACK_MISSING, TERMS_REQUIRED }

/** The same gates read-aloud applies before it plays: pack downloaded, terms accepted. */
internal fun preparedChapterVoice(voice: TtsVoice?, hasAcceptedTerms: Boolean): PreparedChapterVoice = when {
    voice == null || !voice.isNeural -> PreparedChapterVoice.USABLE
    voice.neuralVoicePackage == NeuralVoicePackage.SUPERTONIC && !hasAcceptedTerms ->
        PreparedChapterVoice.TERMS_REQUIRED
    voice.needsDownload -> PreparedChapterVoice.PACK_MISSING
    else -> PreparedChapterVoice.USABLE
}

/**
 * The one decision about the row, kept pure so every state is tested rather than discovered
 * on a phone. Not shown for recorded narration or when read-aloud is not available.
 *
 * Order matters and is the order of the design's table read from the outside in: what is
 * running now, then what stops anything running at all, then what is on disk.
 */
@Suppress("LongParameterList", "ReturnCount")
internal fun derivePreparedChapterRow(
    isReadAloudAvailable: Boolean,
    isNarrationSelected: Boolean,
    chapterHref: String?,
    audio: TtsPreparedChapterAudio,
    preparation: TtsChapterPreparationState,
    voice: PreparedChapterVoice,
    isSlow: Boolean = false,
    areNotificationsAllowed: Boolean = true,
    /** Where the running chapter sits in the book's contents, when it can be placed. */
    runningChapterNumber: Int? = null,
    savedVoiceLabel: String = "another voice",
    thisDeviceName: String = "this device",
    /** Where this chapter stands with the queue; the phase B states come from it. */
    queue: PreparedChapterQueue = PreparedChapterQueue(),
    /** False where the platform prepares nothing (TtsController.canPrepareChapters). */
    canPrepare: Boolean = true,
    /** Whether iOS has stopped the running chapter for now (D2); NONE on Android. */
    pause: PreparationPause = PreparationPause.NONE,
    /** "iPhone"/"iPad" for D2's wording and no notification state; null keeps Android's. */
    deviceName: String? = null,
    /** The voice selected now; a run or a queued job in another voice is named, not shown as this one's (RA-35). */
    selectedVoiceId: String? = null,
    /** RA-45: the book this row belongs to; another book's run at the same chapter file is not this row's. */
    bookId: String? = null,
): PreparedChapterRowState? {
    if (!canPrepare || !isReadAloudAvailable || isNarrationSelected || chapterHref == null) return null
    val runsHere = preparation is TtsChapterPreparationState.Running && preparation.isFor(bookId, chapterHref)
    // iOS cancels the running sentence on pause, so the job is back at the head of the queue
    // rather than Running; either way it is this chapter's run that iOS stopped.
    if (pause != PreparationPause.NONE && deviceName != null &&
        !(preparation is TtsChapterPreparationState.Running && preparation.isCancelling) &&
        (runsHere || queue.position?.ahead == 0)
    ) {
        val running = preparation as? TtsChapterPreparationState.Running
        val partial = audio as? TtsPreparedChapterAudio.Partial
        val done = running?.done ?: partial?.done ?: 0
        val total = running?.total ?: partial?.total ?: 0
        return if (pause == PreparationPause.PAUSED) {
            PreparedChapterRowState.Paused(done, total, deviceName)
        } else {
            PreparedChapterRowState.Resuming(done, total, deviceName)
        }
    }
    // A different chapter preparing no longer takes this row over *while the queue owns
    // it*: the design replaced that lockout with "Add to queue", and the investigation
    // asked that what is on disk here stay visible while it happens. The old state is kept
    // for the one case it still describes honestly — a run this row's queue knows nothing
    // about, where there is no queue to add to and so nothing to offer.
    if (preparation is TtsChapterPreparationState.Running &&
        !runsHere &&
        !queue.isBusy
    ) {
        return PreparedChapterRowState.PreparingAnotherChapter(
            chapterNumber = runningChapterNumber,
            done = preparation.done,
            total = preparation.total,
            remainingMs = preparation.remainingMs,
        )
    }
    val chosenPart = audio as? TtsPreparedChapterAudio.Partial
    fun inAnotherVoice(voiceId: String?, isQueued: Boolean) = PreparedChapterRowState.PreparingInAnotherVoice(
        voiceLabel = preparationVoiceLabel(voiceId) ?: savedVoiceLabel,
        chosenVoiceLabel = preparationVoiceLabel(selectedVoiceId) ?: SYSTEM_VOICE_LABEL,
        isQueued = isQueued,
        chosenDone = chosenPart?.done ?: 0,
        chosenTotal = chosenPart?.total ?: 0,
    )
    // RA-35: only a job whose voice is known and differs is another voice's; changing voice never moves it.
    fun isAnotherVoice(voiceId: String?) = voiceId != null && selectedVoiceId != null && voiceId != selectedVoiceId
    if (runsHere) {
        preparation as TtsChapterPreparationState.Running
        if (!preparation.isCancelling && isAnotherVoice(preparation.voiceId)) {
            return inAnotherVoice(preparation.voiceId, isQueued = false)
        }
        return if (preparation.isCancelling) {
            // "Stopping… / Sentences already done are kept" does not care where it began.
            PreparedChapterRowState.Cancelling(preparation.done, preparation.total)
        } else if (preparation.startSentenceIndex > 0) {
            PreparedChapterRowState.PreparingFromHere(
                startSentenceIndex = preparation.startSentenceIndex,
                readyToIndex = preparation.readyToIndex,
                done = preparation.done,
                total = preparation.total,
                remainingMs = preparation.remainingMs,
                isSlowedByReading = preparation.isSlowedByReading,
            )
        } else {
            PreparedChapterRowState.Preparing(
                preparation.done, preparation.total, preparation.remainingMs, deviceName,
                readyToIndex = preparation.readyToIndex,
                isSlowedByReading = preparation.isSlowedByReading,
            )
        }
    }
    // RA-17: taken from the queue, not begun yet (reading the text, asking Parrot Cloud).
    if (queue.isStarting) {
        if (isAnotherVoice(queue.startingVoiceId)) return inAnotherVoice(queue.startingVoiceId, isQueued = false)
        val done = chosenPart?.done ?: 0
        return PreparedChapterRowState.Preparing(done, chosenPart?.total ?: 0, deviceName = deviceName, readyToIndex = done)
    }
    // Queued beats the voice gate and beats the store: the job's voice is already frozen,
    // and "it is waiting its turn" is the newer fact about this chapter than anything on disk.
    queue.position?.let { position ->
        if (isAnotherVoice(position.voiceId)) return inAnotherVoice(position.voiceId, isQueued = true)
        return PreparedChapterRowState.Queued(
            ahead = position.ahead,
            aheadChapterNumber = position.aheadChapterNumber,
            aheadBookTitle = position.aheadBookTitle,
            aheadRemainingMs = position.aheadRemainingMs,
        )
    }
    if (voice != PreparedChapterVoice.USABLE) {
        return PreparedChapterRowState.VoiceUnusable(voice == PreparedChapterVoice.TERMS_REQUIRED)
    }
    if (preparation is TtsChapterPreparationState.Failed && preparation.isFor(bookId, chapterHref)) {
        return PreparedChapterRowState.Failed(
            reason = preparation.reason,
            done = preparation.done,
            shortfallBytes = preparation.shortfallBytes,
            speechFailure = preparation.speechFailure,
        )
    }
    // A refused notification stops a new preparation but says nothing about audio already
    // on disk, so it is asked after the states that describe what is there.
    // A full queue is only worth saying where the row would otherwise offer to add to it;
    // a chapter that is already ready has nothing to ask for.
    fun nothingPrepared(): PreparedChapterRowState = when {
        // D2: the iPhone sends no progress notification, so it never asks for one.
        !areNotificationsAllowed && deviceName == null -> PreparedChapterRowState.NotificationsBlocked
        queue.isFull -> PreparedChapterRowState.QueueFull
        else -> PreparedChapterRowState.NotPrepared(isSlow = isSlow, canAddToQueue = queue.isBusy)
    }
    return when (audio) {
        TtsPreparedChapterAudio.NotPrepared -> nothingPrepared()
        is TtsPreparedChapterAudio.Ready -> PreparedChapterRowState.Ready(
            audio.bytes, audio.preparedWhileCharging, audio.preparedLastNight,
        )
            .takeUnless { audio.anotherVoice }
            ?: PreparedChapterRowState.ReadyAnotherVoice(
                savedVoiceLabel = savedVoiceLabel,
                deviceWord = if (audio.fromAnotherDevice) "another device" else thisDeviceName,
                readLive = audio.readLive,
                bytes = audio.bytes,
            )
        is TtsPreparedChapterAudio.Partial ->
            if (audio.done > 0) {
                PreparedChapterRowState.Partly(audio.done, audio.total, audio.bytes)
            } else {
                nothingPrepared()
            }
        is TtsPreparedChapterAudio.PartialAnotherVoice -> PreparedChapterRowState.PartlyAnotherVoice(
            done = audio.done,
            total = audio.total,
            savedVoiceLabel = savedVoiceLabel,
            canContinue = audio.canContinueWithSavedVoice,
            bytes = audio.bytes,
        )
    }
}

/** shortcut: English, like [derivePreparedChapterRow]'s other fallback labels; a system voice has no pack name. */
private const val SYSTEM_VOICE_LABEL = "the system voice"


/** What the screen does with the answer to one press, beyond what the row already shows. */
internal enum class PreparedChapterPressOutcome { NONE, OPEN_VOICES, SHOW_FAILURE }

/**
 * An unusable voice sends the user to the Voices sheet, as a sentence tap does. A denied
 * notification permission gets read-aloud's own failure feedback. Everything else is already
 * visible in the row, including the refusal while another chapter is preparing.
 */
internal fun preparedChapterPressOutcome(
    request: TtsChapterPreparationRequest,
): PreparedChapterPressOutcome = when (request) {
    TtsChapterPreparationRequest.VOICE_UNUSABLE -> PreparedChapterPressOutcome.OPEN_VOICES
    TtsChapterPreparationRequest.NOTIFICATIONS_DENIED,
    TtsChapterPreparationRequest.UNAVAILABLE,
    -> PreparedChapterPressOutcome.SHOW_FAILURE
    // The three queue answers are already in the row: queued, in the queue, or full.
    TtsChapterPreparationRequest.STARTED,
    TtsChapterPreparationRequest.QUEUED,
    TtsChapterPreparationRequest.ALREADY_QUEUED,
    TtsChapterPreparationRequest.QUEUE_FULL,
    TtsChapterPreparationRequest.ALREADY_PREPARING,
    TtsChapterPreparationRequest.NOT_ENOUGH_SPACE,
    -> PreparedChapterPressOutcome.NONE
}

/** RA-3 (c): whether the Listen sheet says this phone cannot keep up with this voice right now. */
internal fun fallingBehindLineShows(isFallingBehind: Boolean, state: PreparedChapterRowState?): Boolean =
    // Only where the row below offers to prepare (Prepare chapter, or Continue on a partly
    // prepared one); preparing, queued or ready chapters have nothing to add, and a slow
    // voice's "You may hear pauses" already says it.
    isFallingBehind && ((state is PreparedChapterRowState.NotPrepared && !state.isSlow) || state is PreparedChapterRowState.Partly)

/** What the Delete dialog says it frees. */
internal fun preparedChapterDeleteBytes(state: PreparedChapterRowState?): Long = when (state) {
    is PreparedChapterRowState.Ready -> state.bytes
    is PreparedChapterRowState.ReadyAnotherVoice -> state.bytes
    // RA-24: Delete removes the chapter's whole folder, partial sentences included.
    is PreparedChapterRowState.Partly -> state.bytes
    is PreparedChapterRowState.PartlyAnotherVoice -> state.bytes
    else -> 0L
}
