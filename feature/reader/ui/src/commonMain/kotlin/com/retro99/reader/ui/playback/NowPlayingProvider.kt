package com.retro99.reader.ui.playback

import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.ReaderPlaybackSpeed
import kotlinx.coroutines.flow.StateFlow

/**
 * Data class representing the currently playing book information.
 * Used by the mini-player to show what's currently playing.
 */
data class NowPlayingInfo(
    val serverId: String,
    val bookUuid: String,
    val bookType: BookType,
    val bookTitle: String,
    val coverUrl: String?,
    val source: ListeningSource = if (bookType == BookType.AUDIOBOOK) ListeningSource.Audiobook else ListeningSource.Narration,
) {
    val listeningSession: ListeningSession get() = ListeningSession(serverId, bookUuid, bookType, source)
}

data class ListeningSession(val serverId: String, val bookUuid: String, val bookType: BookType, val source: ListeningSource)

enum class ListeningSource(val speedSetting: ReaderPlaybackSpeed) {
    Audiobook(ReaderPlaybackSpeed.Audiobook),
    Narration(ReaderPlaybackSpeed.Narration),
    ReadAloud(ReaderPlaybackSpeed.ReadAloud),
}

/** What a lock screen, notification or browser media session shows. */
data class NowPlayingLabels(val title: String, val artist: String, val album: String)

/**
 * The one rule for every platform and kind of playback, "Chapter / Book / Author": the chapter
 * as title (the book without one), the author on the line under it (the book when the author is
 * not known but a chapter is the title), the book as album.
 */
fun nowPlayingLabels(bookTitle: String?, chapterTitle: String?, author: String?): NowPlayingLabels {
    val book = bookTitle?.takeIf { it.isNotBlank() } ?: "Parrot"
    val chapter = chapterTitle?.takeIf { it.isNotBlank() }
    val by = author?.takeIf { it.isNotBlank() } ?: if (chapter != null) book else ""
    return NowPlayingLabels(title = chapter ?: book, artist = by, album = book)
}

/**
 * Provider interface for now-playing state.
 *
 * This interface allows commonMain UI components to observe playback state
 * without depending on platform-specific implementations like MediaPlaybackController.
 *
 * Platform implementations:
 * - Android: AndroidNowPlayingProvider wraps MediaPlaybackController
 * - iOS: IosNowPlayingProvider bridges state from MediaOverlayPlayer via EpubReaderBridge
 */
interface NowPlayingProvider {

    /**
     * Flow of the currently playing book info.
     * Emits null when nothing is playing.
     */
    val nowPlayingInfo: StateFlow<NowPlayingInfo?>

    /**
     * Flow indicating whether audio is currently playing (not paused).
     */
    val isPlaying: StateFlow<Boolean>

    /**
     * Who asked for the read-aloud voice that plays: the id of the Home Listen request whose hidden reader started it, null for anybody
     * else (a Play of the user, another book, nothing). The engine keeps it across the restarts of one session (a speed change, the
     * next sentence, a chapter hand-over, a retry) and clears it on a start nobody of the Listen asked for (round 7).
     */
    val playbackOwner: Long? get() = null

    /** The media player (narration, audiobooks) keeps an owner too, so [playbackOwner] tells their Listen's playback (QA-BUG-1070). */
    val keepsMediaOwner: Boolean get() = false

    /** Android reports prepared narration to Home before its first Play has a media owner. */
    val showsUnownedMediaPreparation: Boolean get() = false

    /** The Listen request [owner] left: its voice stops when it is the one that plays, and a start it still makes is refused. */
    fun revokePlayback(owner: Long) = Unit

    /** Playing, counting the silent gaps read aloud can have between sentences. */
    val isSessionPlaying: Boolean get() = isPlaying.value

    /**
     * Toggles play/pause state.
     */
    fun togglePlayPause()

    /** Applies a speed only to the session that was shown to the user. */
    fun setListeningSpeed(session: ListeningSession, speed: Float): Boolean = false

    fun supportsChapterSleepTimer(session: ListeningSession): Boolean = false

    /** [take] runs at the chapter boundary and grants the pause only while the same timer is armed. */
    fun armChapterSleepTimer(session: ListeningSession, take: () -> Boolean): Boolean = false

    /** Pauses whatever plays; nothing when it is paused already. */
    fun pause() {
        if (isPlaying.value) togglePlayPause()
    }

    /** Volume of whatever plays, 0 to 1, for the sleep timer's fade. It stays until set again. */
    fun setVolume(volume: Float) = Unit

    /** Where an audiobook or narration is in its track, null when not known (read aloud). */
    val positionMs: Long? get() = null

    /** Moves an audiobook or narration [ms] back; nothing for read aloud, which has no time line. */
    fun seekBack(ms: Long) = Unit

    /**
     * Stops playback completely.
     */
    fun stop()
}

/** Stops playback only when the active media session belongs to [serverId]. */
fun NowPlayingProvider.stopForServer(
    serverId: String,
    onStopping: () -> Unit = {},
): Boolean {
    val activeInfo = nowPlayingInfo.value ?: return false
    if (activeInfo.serverId != serverId) return false

    onStopping()
    stop()
    return true
}
