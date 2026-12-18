package com.retro99.reader.ui.tts

import com.retro99.reader.domain.tts.ChapterAudioQueueCounts
import com.retro99.reader.domain.tts.ChapterAudioQueueStatus
import com.retro99.reader.ui.reader.chapterAudioQueueSummary
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine

/**
 * The Settings screen's and the notification's view of the chapter-audio queue.
 *
 * [TtsChapterAudioQueue] is already app-wide and already holds the queue, so this adds no
 * state of its own beyond the asks for the sheet.
 */
// Each platform binds its subclass under both the interface and its own name: Settings
// resolves the interface across the module boundary, and the sheet's host resolves the
// class, so it can also take an ask once it has been answered.
open class QueueChapterAudioQueueStatus(
    private val queue: TtsChapterAudioQueue,
    private val pauseState: PreparationPauseState,
) : ChapterAudioQueueStatus {

    /**
     * Replays the last ask and buffers one, because the two things that ask for the sheet
     * both arrive before anything is listening: a notification tap starts the activity, and
     * the Settings row is pressed on a screen the host is composed under. Dropping the ask
     * would open the app and then do nothing, which is exactly the bug this closes.
     */
    private val asks = MutableSharedFlow<Unit>(
        replay = 1,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    override val counts: Flow<ChapterAudioQueueCounts> = combine(
        queue.entries,
        queue.runningChapterHref,
        pauseState.pause,
    ) { entries, runningHref, pause ->
            val summary = chapterAudioQueueSummary(entries, runningHref)
            // A paused chapter is not running, so the queue counts it as waiting: one leaves
            // "waiting" for "paused" (design D2, "1 paused · 2 waiting").
            if (pause == PreparationPause.PAUSED && summary.preparing == 0 && summary.waiting > 0) {
                ChapterAudioQueueCounts(waiting = summary.waiting - 1, paused = 1)
            } else {
                ChapterAudioQueueCounts(preparing = summary.preparing, waiting = summary.waiting)
            }
        }
        // The queue lives in the active profile's database, and there is not always one —
        // the app can be running before a profile is chosen. A Settings row is not worth
        // crashing a screen for: no readable queue reads as an empty one.
        // Nothing is logged here: the dao and the queue runner already report their own
        // failures, and this flow is collected by a Settings row for as long as it is on
        // screen, so logging would repeat one fact rather than tell a new one.
        .catch { emit(ChapterAudioQueueCounts()) }

    override val automaticPreparationStatus = queue.automaticPreparationStatus.catch { emit(null) }

    override fun requestOpen() {
        asks.tryEmit(Unit)
    }

    override val openRequests: Flow<Unit> = asks

    /** The host calls this once it has shown the sheet, so re-entering a screen does not reopen it. */
    fun consumeOpenRequest() {
        asks.resetReplayCache()
    }

}
