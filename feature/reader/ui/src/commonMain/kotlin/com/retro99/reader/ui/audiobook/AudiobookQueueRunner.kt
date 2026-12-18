package com.retro99.reader.ui.audiobook

import com.retro99.base.network.MobileDataAnswers
import co.touchlab.kermit.Logger
import com.retro99.base.AppInitializer
import com.retro99.reader.domain.queue.AudiobookQueue
import com.retro99.reader.domain.queue.QueuedAudiobook
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** How a queued book's start ended. */
enum class StartResult {
    Started,

    /** It cannot play (gone, no files, a failed download, no player): leave it off the queue. */
    Unavailable,

    /** It needs a download on a connection that costs data, and the person has not said yes. */
    NeedsMobileData,

    /** [QueuedAudiobookStarter.start]'s takeOver said no: the person started something else. */
    Cancelled,

    /** The runner gave up waiting for the book to get ready (never returned by a starter). */
    TimedOut,
}

/** Puts a queued book on the player and starts it, with no screen involved. */
fun interface QueuedAudiobookStarter {
    /**
     * Loads [book] and, once everything it needs is ready, asks [takeOver] and, when it says yes,
     * replaces what the player holds and plays. [takeOver] says no when the person has started or
     * opened another book meanwhile; the player is then not touched ([StartResult.Cancelled]).
     */
    suspend fun start(book: QueuedAudiobook, takeOver: () -> Boolean): StartResult
}

/** The book that ended and the queued one that took its place on the player. */
data class QueueAdvance(val from: LoadedAudiobook, val to: QueuedAudiobook)

/** Why the first queued book is not playing yet. */
enum class QueueHold { GettingReady, NeedsMobileData, TimedOut }

data class QueueStatus(val book: QueuedAudiobook, val hold: QueueHold)

/** Something the person should be told about the queue, whether or not a screen is open. */
sealed interface QueueNotice {
    val book: QueuedAudiobook

    /** The book could not be started and was taken off the queue. */
    data class Dropped(override val book: QueuedAudiobook) : QueueNotice

    /** Its download needs mobile data: Up next waits for a yes. */
    data class NeedsMobileData(override val book: QueuedAudiobook) : QueueNotice

    /** It took too long to get ready: Up next stopped, the book is still queued. */
    data class TimedOut(override val book: QueuedAudiobook) : QueueNotice
}

/**
 * Starts the next queued audiobook when the playing one ends. App-wide, not a screen's: a locked
 * phone with the player closed advances too. An open player screen hears [advanced] and shows
 * the new book.
 */
class AudiobookQueueRunner(
    private val queue: AudiobookQueue,
    private val host: AudiobookPlaybackHost,
    private val starter: QueuedAudiobookStarter,
    /** The sleep timer has just ended playback: the person is asleep, so nothing starts. */
    private val sleepTimerEndedPlayback: () -> Boolean,
    private val scope: CoroutineScope,
    private val mobileData: MobileDataAnswers = MobileDataAnswers.Session,
    private val startTimeoutMs: Long = START_TIMEOUT_MS,
    private val watchEveryMs: Long = WATCH_EVERY_MS,
) : AppInitializer {
    private val advances = MutableSharedFlow<QueueAdvance>(extraBufferCapacity = 4)
    val advanced: SharedFlow<QueueAdvance> = advances.asSharedFlow()
    private val statusState = MutableStateFlow<QueueStatus?>(null)

    /** The first queued book while it is being got ready, or why it is held; null otherwise. */
    val status: StateFlow<QueueStatus?> = statusState.asStateFlow()
    private val noticeFlow = MutableSharedFlow<QueueNotice>(extraBufferCapacity = 4)
    val notices: SharedFlow<QueueNotice> = noticeFlow.asSharedFlow()

    init {
        host.setOnBookEnded { ended -> scope.launch { onBookEnded(ended) } }
    }

    // The runner exists from app start so the host reports ends; nothing else to do.
    override fun initialize() = Unit

    private var advancing = false

    /** The person said yes to mobile data for [book]: Up next goes on if nothing is playing. */
    fun allowMobileData(book: QueuedAudiobook) {
        mobileData.accept(MobileDataAnswers.AUDIOBOOK_DOWNLOAD_KIND)
        val held = statusState.value
        if (held?.book != book || held.hold != QueueHold.NeedsMobileData) return
        scope.launch {
            val from = host.currentBook ?: LoadedAudiobook("", "")
            if (isIdle(from)) advance(from)
        }
    }

    suspend fun onBookEnded(ended: LoadedAudiobook) {
        if (sleepTimerEndedPlayback()) return
        advance(ended)
    }

    private suspend fun advance(ended: LoadedAudiobook) {
        if (advancing) return
        advancing = true
        try {
            while (true) {
                val next = queue.entries.value.firstOrNull() ?: return
                // The book that just ended can be queued behind itself; starting it again would loop.
                if (next.serverId == ended.serverId && next.bookUuid == ended.bookUuid) {
                    queue.remove(next)
                    continue
                }
                when (start(next, ended)) {
                    StartResult.Started -> {
                        queue.remove(next)
                        statusState.value = null
                        return
                    }
                    StartResult.Unavailable -> {
                        Logger.w { "Queued audiobook ${next.bookUuid} could not start and was dropped from the queue" }
                        queue.remove(next)
                        statusState.value = null
                        noticeFlow.tryEmit(QueueNotice.Dropped(next))
                    }
                    StartResult.NeedsMobileData -> {
                        statusState.value = QueueStatus(next, QueueHold.NeedsMobileData)
                        noticeFlow.tryEmit(QueueNotice.NeedsMobileData(next))
                        return
                    }
                    StartResult.TimedOut -> {
                        statusState.value = QueueStatus(next, QueueHold.TimedOut)
                        noticeFlow.tryEmit(QueueNotice.TimedOut(next))
                        return
                    }
                    StartResult.Cancelled -> {
                        statusState.value = null
                        // Only a changed queue goes on; a person who started something else is left alone.
                        if (!isIdle(ended) || queue.entries.value.firstOrNull() == next) return
                    }
                }
            }
        } finally {
            advancing = false
        }
    }

    /** Nothing but the ended book is on the player, and it is not playing: the person has not taken over. */
    private fun isIdle(ended: LoadedAudiobook, closedCounts: Boolean = true): Boolean {
        val current = host.currentBook
        val sameBook = if (current == null) closedCounts else (current.serverId == ended.serverId && current.bookUuid == ended.bookUuid)
        return sameBook && host.currentPlayer()?.isPlaying != true
    }

    /**
     * Gets [next] going while the book stays in the queue, shown as getting ready. Given up on when
     * the person starts or opens another book, or takes it off the front of the queue; held when it
     * needs a yes to mobile data; and abandoned after [startTimeoutMs] with a notice.
     */
    private suspend fun start(next: QueuedAudiobook, ended: LoadedAudiobook): StartResult = coroutineScope {
        statusState.value = QueueStatus(next, QueueHold.GettingReady)
        // A player closed (no current book) while getting ready is the person saying stop; one that was never open is not.
        val hadBook = host.currentBook != null
        val wanted = { isIdle(ended, closedCounts = !hadBook) && queue.entries.value.firstOrNull() == next }
        val work = async {
            withTimeoutOrNull(startTimeoutMs) {
                starter.start(next) {
                    // Before the player changes hands: the old screen's listener must not read the next book as its own.
                    wanted().also { yes ->
                        if (yes) {
                            host.currentPlayer()?.setListener(null)
                            advances.tryEmit(QueueAdvance(from = ended, to = next))
                        }
                    }
                }
            }
        }
        val watch = launch {
            while (true) {
                delay(watchEveryMs)
                if (!wanted()) {
                    work.cancel()
                    return@launch
                }
            }
        }
        try {
            work.await() ?: StartResult.TimedOut
        } catch (e: CancellationException) {
            // The watcher cancelled the work; a cancelled caller is not that.
            if (!currentCoroutineContext().isActive) throw e
            StartResult.Cancelled
        } finally {
            watch.cancel()
        }
    }

    private companion object {
        /** How long a queued book may take to get ready (a download) before Up next gives up on it. */
        const val START_TIMEOUT_MS = 10 * 60_000L
        const val WATCH_EVERY_MS = 1_000L
    }
}
