package com.retro99.reader.domain.tts

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * The chapter-audio queue as screens outside the reader see it: the Settings row, and the
 * preparation notification's "Open queue" action.
 *
 * It exists because `feature:settings:ui` does not depend on `feature:reader:ui` and should
 * not: the queue, the sheet and the preparation job are all the reader's. This is the same
 * seam [PreparedAudioStorage] already is for the prepared-audio total — a small interface in
 * `feature:reader:domain`, which both sides do depend on, implemented on the reader's side
 * and wired by Koin.
 *
 * Android and iPhone have a queue; the web gets [None], which has nothing and opens nothing.
 */
interface ChapterAudioQueueStatus {

    /** What the Settings row says: "<n> preparing · <m> waiting". */
    val counts: Flow<ChapterAudioQueueCounts>

    val automaticPreparationStatus: Flow<AutomaticPreparationStatus?>
        get() = flowOf(null)

    /**
     * Asks for the "Chapter audio" sheet to be shown. The sheet belongs to the reader, so
     * what happens is that whoever hosts it sees this and shows it — which is why this is an
     * ask and not a navigation: the caller may be the Settings screen or a notification
     * tap, and neither knows where the sheet lives.
     */
    fun requestOpen()

    /** Each ask for the sheet, in order and once each. */
    val openRequests: Flow<Unit>

    /** "iPhone" or "iPad" where Settings uses the iPhone wording (design D2); null keeps Android's. */
    val deviceName: String?
        get() = null

    /** Used on iPhone, and where no platform implementation is wired in, such as a unit test. */
    companion object None : ChapterAudioQueueStatus {
        override val counts: Flow<ChapterAudioQueueCounts> = flowOf(ChapterAudioQueueCounts())
        override fun requestOpen() = Unit
        override val openRequests: Flow<Unit> = flowOf()
    }
}

data class AutomaticPreparationStatus(
    val completedAtMs: Long,
    val localNightKey: String,
    val chapterCount: Int,
    /** Null means the run prepared chapters from multiple books. */
    val bookTitle: String?,
    val isLastNight: Boolean = false,
    val lastRunWhen: String = "",
    /** How many of [chapterCount] came by cloud first, made on another of the person's devices. */
    val cloudCount: Int = 0,
    /** The other devices' one word, "phone" or "tablet"; null when mixed or unknown. */
    val otherDeviceKind: String? = null,
)

/**
 * How many chapters are being prepared and how many wait behind them.
 *
 * [preparing] is 0 or 1 — the queue runs one chapter at a time — but it is a count and not a
 * flag, because the row's words are a count and phase C may yet prepare more than one.
 */
data class ChapterAudioQueueCounts(
    val preparing: Int = 0,
    val waiting: Int = 0,
    /** The running chapter iOS has paused (design D2); counted here instead of in [preparing]. */
    val paused: Int = 0,
) {
    val total: Int get() = preparing + waiting + paused

    /** Nothing in the queue: the row says so rather than "0 preparing · 0 waiting". */
    val isEmpty: Boolean get() = total == 0
}
