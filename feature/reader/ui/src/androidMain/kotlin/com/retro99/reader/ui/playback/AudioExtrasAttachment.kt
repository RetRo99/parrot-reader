package com.retro99.reader.ui.playback

import android.media.audiofx.LoudnessEnhancer
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import co.touchlab.kermit.Logger
import com.retro99.base.nowMillis
import com.retro99.books.domain.ReadAloudPlaceForgetting
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.reader.ui.audiobook.AudiobookTrackTag
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The platform's loudness effect on a player's audio session. */
internal interface LoudnessBoost {
    fun apply(audioSessionId: Int, millibels: Int)
    fun release()
}

internal class AndroidLoudnessBoost : LoudnessBoost {
    private var enhancer: LoudnessEnhancer? = null
    private var sessionId = C.AUDIO_SESSION_ID_UNSET

    override fun apply(audioSessionId: Int, millibels: Int) {
        if (audioSessionId != sessionId) {
            release()
            sessionId = audioSessionId
        }
        if (millibels <= 0) {
            enhancer?.enabled = false
            return
        }
        if (enhancer == null && sessionId != C.AUDIO_SESSION_ID_UNSET) {
            enhancer = try {
                LoudnessEnhancer(sessionId)
            } catch (e: RuntimeException) {
                Logger.w(e) { "No loudness effect for session $sessionId" }
                null
            }
        }
        enhancer?.let {
            it.setTargetGain(millibels)
            it.enabled = true
        }
    }

    override fun release() {
        enhancer?.release()
        enhancer = null
    }
}

/**
 * The seek the app itself makes to put the player back at the saved place, told apart from the
 * person's own seeks by the app announcing it before it seeks (QA-BUG-0379). One process-wide
 * mark, as the player is one per process; any seek discontinuity uses it up.
 */
internal object RestoreSeekMark {
    /** The announcement is good for this long: a seek that never lands must not mark a later one. */
    const val LIFETIME_MS = 2_000L

    private class Announced(val trackIndex: Int, val positionMs: Long, val at: Long)

    @Volatile private var mark: Announced? = null

    fun set(trackIndex: Int, positionMs: Long, at: Long = nowMillis()) {
        mark = Announced(trackIndex, positionMs, at)
    }

    /**
     * True when the seek that just landed at [now] is the announced restore, same item and place,
     * and recent; the mark is gone either way. shortcut: a restore the player clamps to another
     * place (past the end) does not match, so it counts as the person's seek, and the pause goes.
     */
    fun consume(trackIndex: Int, positionMs: Long, now: Long): Boolean {
        val announced = mark
        mark = null
        return announced != null && announced.trackIndex == trackIndex && announced.positionMs == positionMs &&
            now - announced.at in 0..LIFETIME_MS
    }
}

/**
 * Puts [AudioExtras] on the service's ExoPlayer, for audiobooks only: narration and read-aloud
 * clips depend on exact timing and stay as they were. It hangs on the player, so a resume from
 * the lock screen, a headset button or a phone call that ended is rewound like the play button.
 */
internal class AudioExtrasAttachment(
    private val player: ExoPlayer,
    extras: StateFlow<AudioExtras>,
    private val scope: CoroutineScope,
    private val isAudiobook: () -> Boolean,
    private val boost: LoudnessBoost = AndroidLoudnessBoost(),
    now: () -> Long = ::nowMillis,
    private val preferences: Preferences? = null,
    private val bookKey: () -> String? = { null },
    /** Where the preference reads and writes run, one at a time and never on the main looper. */
    private val io: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
) : Player.Listener {

    private var current = extras.value
    private val pause = PauseClock(now)
    private val clock = now
    private var boostFailed = false
    private val collecting: Job = scope.launch {
        extras.collect {
            current = it
            refresh()
        }
    }

    // A book deleted from the device takes its stored pause with it (QA-BUG-0380).
    private val deletions: Job = scope.launch {
        ReadAloudPlaceForgetting.bookUuids.collect { uuid ->
            withContext(io) { loadCacheOnce() }
            if (cache?.book == uuid || bookKey() == uuid) forgetPause()
        }
    }

    // Declared before init: the warm-up launched there may run at once. Guarded by cacheLock: a pause stored on the main looper must never be overwritten by the older value read in the warm-up.
    private val cacheLock = Any()
    @Volatile private var cache: StoredPause? = null
    @Volatile private var cacheLoaded = false

    init {
        player.addListener(this)
        refresh()
        // Warm the stored pause off the main looper, so a resume rarely has to read it there.
        scope.launch(io) { loadCacheOnce() }
    }

    /** What plays is an audiobook track: the book is known and the loaded item is one of its tracks. */
    private fun audiobookPlaying() =
        isAudiobook() && player.currentMediaItem?.localConfiguration?.tag === AudiobookTrackTag

    /** The settings, or which book is loaded, changed. */
    fun refresh() {
        val audiobook = audiobookPlaying()
        // Skip silence cuts audio, never the position: ExoPlayer still reports media time.
        player.skipSilenceEnabled = audiobook && current.skipSilence
        if (boostFailed) return
        // The effect sits on the audio session after the player's own volume (the sleep timer's
        // fade), so a fade scales the boosted sound and the two combine without a jump.
        try {
            boost.apply(player.audioSessionId, if (audiobook) current.volumeBoostMillibels else 0)
        } catch (e: RuntimeException) {
            // The effect can die under us (IllegalState, UnsupportedOperation): playback goes on without it.
            boostFailed = true
            Logger.w(e) { "Volume boost stopped for this session" }
            try { boost.release() } catch (_: RuntimeException) {}
        }
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        refresh()
        if (!audiobookPlaying()) {
            pause.forget()
            return
        }
        if (!playWhenReady) {
            startPause()
            return
        }
        // Playing but held back (a phone call): the pause goes on until the hold ends.
        if (player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) return
        resume()
    }

    /** A phone call took the focus: Media3 holds playback without clearing playWhenReady. Other holds are no pause. */
    override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
        if (!audiobookPlaying()) return
        when (playbackSuppressionReason) {
            Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS -> if (player.playWhenReady) startPause()
            Player.PLAYBACK_SUPPRESSION_REASON_NONE -> if (player.playWhenReady) resume()
        }
    }

    /** The book is over: its pause says nothing about a later listen. */
    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_ENDED) forgetPause()
    }

    private fun startPause() {
        val fresh = !pause.isPaused
        pause.paused()
        if (fresh) store(clock())
    }

    private fun resume() {
        val inMemory = pause.resumed()
        if (inMemory != null) {
            clearStore()
            rewind(inMemory)
            return
        }
        val stored = storedPause() ?: return
        // Already at the saved place (not at a fresh track's 0, where the restore seek is still to come).
        if (player.currentPosition > 0 && stored.matches(player.currentMediaItemIndex, player.currentPosition)) {
            clearStore()
            rewind(clock() - stored.at)
        } else {
            // After a restart the app seeks to the saved place just after Play: rewind from there.
            restoreUntil = clock() + RESTORE_WINDOW_MS
        }
    }

    private fun rewind(pausedForMs: Long) {
        if (!current.smartRewind) return
        val position = player.currentPosition
        val target = SmartRewind.resumePositionMs(position, pausedForMs)
        if (target != position) player.seekTo(target)
    }

    private class StoredPause(val book: String, val at: Long, val track: Int, val positionMs: Long) {
        fun matches(track: Int, positionMs: Long) =
            track == this.track && abs(positionMs - this.positionMs) <= PLACE_TOLERANCE_MS
    }

    // The stored pause lives in memory; the preferences are read once and written off the main looper.

    /** Reads the stored pause outside the lock and keeps it only if nothing newer was stored meanwhile. */
    private fun loadCacheOnce() {
        if (cacheLoaded) return
        val read = readStored()
        synchronized(cacheLock) {
            if (!cacheLoaded) {
                cache = read
                cacheLoaded = true
            }
        }
    }

    private var restoreUntil = 0L

    // The pause is also kept in the preferences, so a restart of the service or app in between
    // does not lose it: "book|paused at|track|position".
    private fun store(at: Long) {
        val key = bookKey() ?: return
        val pause = StoredPause(key, at, player.currentMediaItemIndex, player.currentPosition)
        synchronized(cacheLock) {
            cache = pause
            cacheLoaded = true
        }
        scope.launch(io) {
            preferences?.putString(
                PreferencesKey.AudioLastPause,
                "${pause.book}|${pause.at}|${pause.track}|${pause.positionMs}",
            )
        }
    }

    private fun clearStore() {
        synchronized(cacheLock) {
            cache = null
            cacheLoaded = true
        }
        scope.launch(io) { preferences?.remove(PreferencesKey.AudioLastPause) }
    }

    private fun readStored(): StoredPause? {
        val parts = preferences?.getStringOrNull(PreferencesKey.AudioLastPause)?.split('|') ?: return null
        if (parts.size != 4) return null
        return StoredPause(
            book = parts[0],
            at = parts[1].toLongOrNull() ?: return null,
            track = parts[2].toIntOrNull() ?: return null,
            positionMs = parts[3].toLongOrNull() ?: return null,
        )
    }

    private fun anyStoredPause(): StoredPause? {
        loadCacheOnce()
        return cache
    }

    /** The stored pause of this book, null for another book (or nothing stored). */
    private fun storedPause(): StoredPause? =
        anyStoredPause()?.takeIf { it.book == bookKey() && clock() >= it.at }

    override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int,
    ) {
        if (reason != Player.DISCONTINUITY_REASON_SEEK) return
        val appRestore = RestoreSeekMark.consume(newPosition.mediaItemIndex, newPosition.positionMs, clock())
        // A seek while paused moved the place: the pause no longer says where playback was.
        if (!player.playWhenReady) {
            // The app restoring the saved place before Play is not the person's seek: the pause stays.
            if (appRestore && storedPause()?.matches(newPosition.mediaItemIndex, newPosition.positionMs) == true) return
            forgetPause()
            return
        }
        // The restart's restore seek, right after Play: rewind from the saved place.
        if (clock() <= restoreUntil) {
            restoreUntil = 0L
            val stored = storedPause() ?: return
            if (!appRestore || !stored.matches(newPosition.mediaItemIndex, newPosition.positionMs)) return
            clearStore()
            rewind(clock() - stored.at)
        }
    }

    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        // After a restart the first playlist is the same book: the stored pause stays for the resume.
        if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) {
            if (pause.isPaused) forgetPause()
            // A pause stored for another book is stale once this one is loaded.
            val key = bookKey()
            if (key != null && anyStoredPause()?.book.let { it != null && it != key }) clearStore()
        }
        refresh()
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = refresh()

    private fun forgetPause() {
        pause.forget()
        clearStore()
    }

    override fun onAudioSessionIdChanged(audioSessionId: Int) = refresh()

    private companion object {
        /** The app saves the place a little after a pause, so a restored place can lag it by seconds. */
        const val PLACE_TOLERANCE_MS = 30_000L
        const val RESTORE_WINDOW_MS = 5_000L
    }

    fun release() {
        collecting.cancel()
        deletions.cancel()
        player.removeListener(this)
        boost.release()
    }
}
