package com.retro99.reader.ui.reader

import com.retro99.reader.ui.navigator.ChapterPreparationOffer
import com.retro99.reader.ui.tts.MAX_PREPARATION_JOBS
import com.retro99.reader.ui.tts.TtsChapterPreparationRequest

data class ChapterPreparationFeedback(
    val offer: ChapterPreparationOffer,
    val reason: Reason,
) {
    enum class Reason { QUEUE_FULL, LOW_STORAGE, FAILED }

    internal fun canRetry(queueSize: Int): Boolean = reason != Reason.QUEUE_FULL || queueSize < MAX_PREPARATION_JOBS
}

internal fun TtsChapterPreparationRequest.offerFeedback(offer: ChapterPreparationOffer): ChapterPreparationFeedback? {
    val reason = when (this) {
        TtsChapterPreparationRequest.QUEUE_FULL -> ChapterPreparationFeedback.Reason.QUEUE_FULL
        TtsChapterPreparationRequest.NOT_ENOUGH_SPACE -> ChapterPreparationFeedback.Reason.LOW_STORAGE
        TtsChapterPreparationRequest.NOTIFICATIONS_DENIED,
        TtsChapterPreparationRequest.VOICE_UNUSABLE,
        TtsChapterPreparationRequest.UNAVAILABLE -> ChapterPreparationFeedback.Reason.FAILED
        TtsChapterPreparationRequest.STARTED,
        TtsChapterPreparationRequest.QUEUED,
        TtsChapterPreparationRequest.ALREADY_QUEUED,
        TtsChapterPreparationRequest.ALREADY_PREPARING -> return null
    }
    return ChapterPreparationFeedback(offer, reason)
}

private val ReaderViewState.showsChapterPreparationPrompt: Boolean
    get() = listenSource == ListenSource.DEVICE_VOICE && isReadingOn && !isWaitingForFirstAudio

internal val ReaderViewState.visibleChapterPreparationOffer: ChapterPreparationOffer?
    get() = chapterPreparationOffer.takeIf { showsChapterPreparationPrompt }

internal val ReaderViewState.visibleChapterPreparationFeedback: ChapterPreparationFeedback?
    get() {
        if (!showsChapterPreparationPrompt) return null
        val queuedRefusal = offeredPreparationRequest
            ?.takeIf { it.nextHref == queuedChapterBlockedByStorage?.chapterHref }
            ?.let { ChapterPreparationFeedback(it, ChapterPreparationFeedback.Reason.LOW_STORAGE) }
        val feedback = chapterPreparationFeedback ?: queuedRefusal ?: return null
        val status = preparedChapterStatuses[normaliseTocHref(feedback.offer.nextHref)]
        return feedback.takeIf {
            status.canOfferPreparation() || queuedRefusal != null && status is PreparedChapterStatus.Queued
        }
    }
