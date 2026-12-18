package com.retro99.home.ui.navigation

import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.playback.NowPlayingInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch

/**
 * Follows the playback of a Listen for [ListenReadingTime] (round 8, item 6): it owns the time, watches the player and the visible
 * readers by itself, and checkpoints the open session every [CHECKPOINT_MS], the way the visible reader's reading session does, so it
 * needs no screen and no ViewModel: Home going away does not stop the count, and the end of the playback does. Everything runs in
 * [scope], one thread (the main one), as [ListenReadingTime] expects.
 */
internal class ListenReadingTracker(
    private val time: ListenReadingTime,
    private val scope: CoroutineScope,
    private val nowPlayingInfo: Flow<NowPlayingInfo?>,
    /** The session plays, the silent gaps between read-aloud sentences included (a plain "is playing" is false in them). */
    private val sessionPlaying: () -> Boolean,
    private val visibleReaders: Flow<Set<String>>,
    /** Keeps the open sessions as left-over if the app dies, so process death loses at most one interval. */
    private val checkpoint: () -> Unit,
) {
    private var job: Job? = null

    /** The hidden reader's voice for [bookUuid] played: from now on the session of its playing time is followed until the playback ends. */
    fun voiceStarted(bookUuid: String, bookTitle: String, bookType: BookType) {
        time.voiceStarted(bookUuid, bookTitle, bookType)
        if (job?.isActive != true && time.isTracking) job = scope.launch { follow() }
    }

    private suspend fun follow() {
        val ticker = scope.launch {
            while (true) {
                delay(CHECKPOINT_MS)
                time.tick()
                checkpoint()
            }
        }
        // The state of the session is read, not observed: the engine's running state has no flow every platform shares, and a second's
        // delay in seeing a pause is no error that matters for reading time.
        val playing = flow {
            while (true) {
                emit(sessionPlaying())
                delay(POLL_MS)
            }
        }.distinctUntilChanged()
        try {
            combine(nowPlayingInfo, playing, visibleReaders) { info, isPlaying, visible ->
                time.update(info?.bookUuid, isPlaying, visible, info?.bookTitle)
                time.isTracking
            }.takeWhile { it }.collect {}
        } finally {
            ticker.cancel()
        }
    }

    private companion object {
        const val CHECKPOINT_MS = 30_000L
        const val POLL_MS = 1_000L
    }
}
