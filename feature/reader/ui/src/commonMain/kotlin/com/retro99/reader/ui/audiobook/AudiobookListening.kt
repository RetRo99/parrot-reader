package com.retro99.reader.ui.audiobook

import co.touchlab.kermit.Logger
import com.github.michaelbull.result.onFailure
import com.retro99.reader.domain.audio.buildAudiobookPosition
import com.retro99.reader.domain.audio.chooseTrackDurations
import com.retro99.statistics.domain.AudiobookSessionTracker
import com.retro99.statistics.domain.OpenReadingSession
import com.retro99.statistics.domain.OpenSessionKeeper
import com.retro99.statistics.domain.model.ReadingSessionDomainModel
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch

/**
 * Audiobook listening as Statistics sessions, on every platform. The player's owner holds it
 * (Android's playback service, iPhone's and web's app-wide hosts), never the player screen, so
 * listening with the screen closed counts, and counts once.
 */
fun audiobookListeningTracker(
    openSessions: OpenReadingSession,
    scope: CoroutineScope,
    player: () -> AudiobookTrackPlayer?,
): AudiobookSessionTracker {
    val keeper = object : OpenSessionKeeper {
        override fun open(sessionSoFar: () -> ReadingSessionDomainModel?) = openSessions.open(sessionSoFar)

        // Undispatched: the final session is kept before the host or the process can go.
        override fun close(id: String, session: ReadingSessionDomainModel?) {
            scope.launch(NonCancellable, start = CoroutineStart.UNDISPATCHED) {
                openSessions.close(id, session).onFailure { error -> Logger.e { "Failed to save audiobook statistics: $error" } }
            }
        }
    }
    val tracker = AudiobookSessionTracker(
        saveSession = {}, // the keeper saves
        progression = { player()?.bookProgression() },
        keeper = keeper,
    )
    // Background listening has no reader or page hide to keep the open session: do it now and then.
    scope.launch {
        while (true) {
            delay(CHECKPOINT_INTERVAL_MS)
            if (tracker.isOpen) openSessions.checkpoint()
        }
    }
    return tracker
}

private const val CHECKPOINT_INTERVAL_MS = 30_000L

/**
 * The player's share of the whole book, null while a track's length is unknown.
 * shortcut: only the player's own track lengths, not the server's cached ones the screen has;
 * pass those in if multi-track books often end with unknown lengths.
 */
internal fun AudiobookTrackPlayer.bookProgression(): Double? = buildAudiobookPosition(
    bookUuid = "",
    serverId = "",
    trackIndex = currentTrackIndex,
    offsetMs = currentPositionMs,
    trackCount = trackCount,
    trackDurationsMs = chooseTrackDurations(trackDurationsMs(), null, trackCount),
    timestamp = 0L,
).totalProgression
