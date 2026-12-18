package com.retro99.reader.ui.tts

import com.retro99.base.TimeLeft

/** Which of the notification's progress lines to show; the service maps each to its string. */
internal enum class TtsChapterPreparationNotificationLine {
    /** RA-36: "Ready to sentence <M> of <N>", the sheet's own wording. */
    READY_TO,
    READY_TO_LEFT,
    READY_TO_LEFT_SHORT,
    READY_TO_LEFT_HOURS,
    PART_READY,
    PART_READY_LEFT,
    PART_READY_LEFT_SHORT,
    PART_READY_LEFT_HOURS,
    PARTS_READY,
    PARTS_READY_LEFT,
    PARTS_READY_LEFT_SHORT,
    PARTS_READY_LEFT_HOURS,
    STARTING_AT,
    FILLING_BEGINNING,
    CANCELLING,
}

/** Which title to show. The public ones name no book and no chapter, ever. */
internal enum class TtsChapterPreparationNotificationTitle {
    /** "Preparing chapter audio" — the public version, which a locked screen shows. */
    PREPARING_PUBLIC,

    /** "Preparing <chapter title>" — the design's, shown once the phone is unlocked. */
    PREPARING_PRIVATE,

    /** "Preparing chapter audio · <n> more in the queue" — the public one, with a queue. */
    PREPARING_PUBLIC_QUEUE,

    /** "Preparing <chapter title> · <n> more in the queue". */
    PREPARING_PRIVATE_QUEUE,

    /** "Chapter audio ready". */
    DONE_PUBLIC,

    /** "<Chapter title> is ready to listen to without pauses". */
    DONE_PRIVATE,
}

/**
 * Whether the preparation's foreground service may stop.
 *
 * Not "is anything running": with a queue in front of the work, nothing is running at the
 * instant the service starts, and a service that stopped then was killed by Android for
 * never posting its notification. The question is whether anything is left to keep alive.
 */
internal fun chapterPreparationServiceShouldStop(
    state: TtsChapterPreparationState,
    hasQueuedWork: Boolean,
): Boolean = (state !is TtsChapterPreparationState.Running || state.isAutomatic) && !hasQueuedWork

/** What the running notification offers. Both actions belong to every version of it. */
internal enum class TtsChapterPreparationNotificationAction {
    /** Stops the chapter being prepared now. What it has already done is kept. */
    STOP,

    /** Opens the "Chapter audio" sheet. */
    OPEN_QUEUE,
}

/**
 * The design's two actions, in its order. A list rather than a pair, so the service draws
 * them without deciding anything.
 */
internal fun chapterPreparationNotificationActions(): List<TtsChapterPreparationNotificationAction> =
    listOf(
        TtsChapterPreparationNotificationAction.STOP,
        TtsChapterPreparationNotificationAction.OPEN_QUEUE,
    )

/**
 * The notification's title and progress line, decided here so both versions can be
 * tested: a locked screen must never be able to show which book someone is listening to.
 */
internal data class TtsChapterPreparationNotificationText(
    val title: TtsChapterPreparationNotificationTitle,
    val titleArgs: List<Any> = emptyList(),
    /** Null means the notification has no second line, which is the finished one. */
    val line: TtsChapterPreparationNotificationLine? = null,
    val args: List<Any> = emptyList(),
    /** The voice the chapter is being made in ("Kokoro Heart"); a voice names nobody (RA-36). */
    val voiceLabel: String? = null,
    /** Adds "Slower while reading aloud" to the line (RA-37). */
    val isSlowedByReading: Boolean = false,
)

/**
 * The running notification's two versions. The counts and the time left are the same in
 * both, because numbers name nobody; only the title differs.
 *
 * A chapter with no title falls back to the public title rather than to "Preparing " with
 * nothing after it: the design's sentence needs a name, and there is none.
 */
internal fun chapterPreparationNotificationText(
    running: TtsChapterPreparationState.Running?,
    chapterTitle: String? = null,
    isPublic: Boolean = true,
): TtsChapterPreparationNotificationText {
    val (line, args) = progressLine(running)
    val named = !isPublic && !chapterTitle.isNullOrBlank()
    // "<n> more in the queue" is a count, and a count names nobody, so it is in both
    // versions. With nothing behind this chapter there is no queue to mention and the
    // titles are the ones they already were.
    val ahead = (running?.queuedAhead ?: 0).coerceAtLeast(0)
    val title = when {
        named && ahead > 0 -> TtsChapterPreparationNotificationTitle.PREPARING_PRIVATE_QUEUE
        named -> TtsChapterPreparationNotificationTitle.PREPARING_PRIVATE
        ahead > 0 -> TtsChapterPreparationNotificationTitle.PREPARING_PUBLIC_QUEUE
        else -> TtsChapterPreparationNotificationTitle.PREPARING_PUBLIC
    }
    return TtsChapterPreparationNotificationText(
        title = title,
        titleArgs = when {
            named && ahead > 0 -> listOf(chapterTitle.orEmpty(), ahead)
            named -> listOf(chapterTitle.orEmpty())
            ahead > 0 -> listOf(ahead)
            else -> emptyList()
        },
        line = line,
        args = args,
        voiceLabel = preparationVoiceLabel(running?.voiceId),
        isSlowedByReading = running?.isSlowedByReading == true && running.isCancelling.not(),
    )
}

/** The finished notification: one line, and the same split. */
internal fun chapterPreparationDoneText(
    chapterTitle: String? = null,
    isPublic: Boolean = true,
): TtsChapterPreparationNotificationText {
    val named = !isPublic && !chapterTitle.isNullOrBlank()
    return TtsChapterPreparationNotificationText(
        title = if (named) {
            TtsChapterPreparationNotificationTitle.DONE_PRIVATE
        } else {
            TtsChapterPreparationNotificationTitle.DONE_PUBLIC
        },
        titleArgs = if (named) listOf(chapterTitle.orEmpty()) else emptyList(),
    )
}

/** The counts and the time left, shared by both versions: numbers name nobody. RA-36: the sheet's measure. */
private fun progressLine(
    running: TtsChapterPreparationState.Running?,
): Pair<TtsChapterPreparationNotificationLine, List<Any>> {
    val note = running?.let(::preparationProgressNote)
        ?: return TtsChapterPreparationNotificationLine.READY_TO to listOf<Any>(0, 0)
    val counts: List<Any> = note.counts
    return when (note.kind) {
        PreparationProgressKind.CANCELLING -> TtsChapterPreparationNotificationLine.CANCELLING to emptyList()
        PreparationProgressKind.FILLING_BEGINNING -> TtsChapterPreparationNotificationLine.FILLING_BEGINNING to counts
        PreparationProgressKind.STARTING_AT -> TtsChapterPreparationNotificationLine.STARTING_AT to counts
        PreparationProgressKind.READY_PART -> when (val left = note.timeLeft) {
            null -> TtsChapterPreparationNotificationLine.PART_READY to counts
            TimeLeft.UnderMinute -> TtsChapterPreparationNotificationLine.PART_READY_LEFT_SHORT to counts
            is TimeLeft.Minutes -> TtsChapterPreparationNotificationLine.PART_READY_LEFT to counts + left.minutes
            is TimeLeft.Hours ->
                TtsChapterPreparationNotificationLine.PART_READY_LEFT_HOURS to counts + left.hours + left.minutes
        }
        PreparationProgressKind.READY_PARTS -> when (val left = note.timeLeft) {
            null -> TtsChapterPreparationNotificationLine.PARTS_READY to counts
            TimeLeft.UnderMinute -> TtsChapterPreparationNotificationLine.PARTS_READY_LEFT_SHORT to counts
            is TimeLeft.Minutes -> TtsChapterPreparationNotificationLine.PARTS_READY_LEFT to counts + left.minutes
            is TimeLeft.Hours ->
                TtsChapterPreparationNotificationLine.PARTS_READY_LEFT_HOURS to counts + left.hours + left.minutes
        }
        PreparationProgressKind.READY_TO -> when (val left = note.timeLeft) {
            null -> TtsChapterPreparationNotificationLine.READY_TO to counts
            TimeLeft.UnderMinute -> TtsChapterPreparationNotificationLine.READY_TO_LEFT_SHORT to counts
            is TimeLeft.Minutes -> TtsChapterPreparationNotificationLine.READY_TO_LEFT to counts + left.minutes
            is TimeLeft.Hours ->
                TtsChapterPreparationNotificationLine.READY_TO_LEFT_HOURS to counts + left.hours + left.minutes
        }
    }
}

/** Kept out of the stub so the implementation can use it without being written twice. */
internal fun chapterPreparationProgressLine(
    running: TtsChapterPreparationState.Running?,
): Pair<TtsChapterPreparationNotificationLine, List<Any>> = progressLine(running)
