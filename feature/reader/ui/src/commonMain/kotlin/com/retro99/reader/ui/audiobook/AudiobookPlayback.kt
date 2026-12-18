package com.retro99.reader.ui.audiobook

import com.retro99.base.server.ServerAddress
import com.retro99.books.domain.model.BookDomainModel
import com.retro99.server.api.audio.ByteSource
import com.retro99.server.api.audio.ChapterTimeline
import io.ktor.http.encodeURLParameter

/**
 * One audiobook's tracks loaded in a player: Android's playback-service ExoPlayer, iPhone's
 * AVQueuePlayer. Positions are within the current track.
 */
interface AudiobookTrackPlayer {
    val hasPlaybackError: Boolean get() = false
    val chapterTimeline: ChapterTimeline? get() = null
    val isPlaying: Boolean
    val isBuffering: Boolean
    val currentTrackIndex: Int
    val currentPositionMs: Long

    /** The current track's length, 0 when not known yet. */
    val currentTrackDurationMs: Long
    val trackCount: Int
    val speed: Float

    /** Each track's length where the player knows it. */
    fun trackDurationsMs(): List<Long?>

    /** Replaces the loaded tracks with these files, in order. */
    fun setTracks(files: List<String>)

    /** Starts loading the tracks; [Listener.onReady] follows. */
    fun prepare()
    fun play()
    fun pause()
    fun seekTo(positionMs: Long)

    /** Goes to [positionMs] in track [trackIndex], playing on if it was playing. */
    fun seekTo(trackIndex: Int, positionMs: Long)

    /** The app putting the player back at the saved place, not the person seeking: [seekTo] unless a player tells them apart. */
    fun restoreTo(trackIndex: Int, positionMs: Long) = seekTo(trackIndex, positionMs)

    /** A skip forward; one that passes the track's end goes to the next track's start. */
    fun seekForward() {
        val length = currentTrackDurationMs
        val target = currentPositionMs + PlaybackSkip.MS
        if (length > 0 && target >= length) seekToNextTrack() else seekTo(target)
    }

    fun seekBack() = seekTo((currentPositionMs - PlaybackSkip.MS).coerceAtLeast(0L))

    fun seekToNextTrack() {
        if (currentTrackIndex < trackCount - 1) seekTo(currentTrackIndex + 1, 0L)
    }

    /** The previous track's start; on the first track, its start. */
    fun seekToPreviousTrack() {
        if (currentTrackIndex > 0) seekTo(currentTrackIndex - 1, 0L) else seekTo(0L)
    }
    fun setSpeed(speed: Float)

    /**
     * The book's chapters ([timeline] null: none), for what outside the screen shows and does: Android's lock
     * screen title and Next and Previous from it. Nothing on a player that has no such surface.
     */
    fun setChapters(timeline: ChapterTimeline?, bookTitle: String, author: String?) = Unit

    /** 0 to 1, for the sleep timer's fade. */
    fun setVolume(volume: Float) = Unit

    /** One listener at a time; null removes it. */
    fun setListener(listener: Listener?)

    interface Listener {
        /** The tracks are loaded and the current one can play. */
        fun onReady()
        fun onBufferingChanged(isBuffering: Boolean)
        fun onIsPlayingChanged(isPlaying: Boolean)
        fun onTrackChanged(trackIndex: Int)
        fun onAutoplayBlocked() {}
        fun onError(message: String?)
    }
}

/** How far a skip forward or back goes, everywhere: audiobooks, narration, the lock screen (Swift reads it too). */
object PlaybackSkip {
    const val MS: Long = 10_000L
}

/** The book an audiobook player has loaded. */
data class LoadedAudiobook(val serverId: String, val bookUuid: String)

/** Where an audiobook's player lives: Android's playback service, iPhone's app-wide player. */
interface AudiobookPlaybackHost {
    val currentBook: LoadedAudiobook?

    /** The player when [bookUuid] is loaded in it. */
    fun playerFor(bookUuid: String): AudiobookTrackPlayer?

    /** The player of whatever book is loaded, to save its place before another starts. */
    fun currentPlayer(): AudiobookTrackPlayer?
    fun isPlayingBook(bookUuid: String): Boolean

    /** The track files in [directory], or null when it is not a directory. */
    fun listTrackFiles(directory: String): List<String>?

    /** The bytes of a downloaded track, for reading the chapters inside it; null where this platform cannot read files here (web). */
    fun openTrackFile(path: String): ByteSource? = null

    /** The connection costs the person data (mobile data, a hotspot, metered Wi-Fi); false where this platform cannot tell. */
    fun isMetered(): Boolean = false

    /** Asks for what background playback needs (Android: notifications); false when refused. */
    suspend fun ensurePermission(): Boolean

    /** Starts what playback needs and returns its empty player, or why it could not start. */
    suspend fun start(): Result<AudiobookTrackPlayer>

    /** The book now loaded in the player, for the lock screen and the mini player. */
    fun setCurrentBook(serverId: String, bookUuid: String, bookTitle: String, coverUrl: String?, author: String?)

    fun updateNowPlayingBookInfo(bookUuid: String, bookTitle: String, coverUrl: String?, author: String?)

    /** The screen closed with nothing playing: release what playback held. */
    fun release()

    /**
     * The screen closed while playing: [save] keeps the listening place when playback later
     * pauses or stops; null once a screen holds the player again. It reads the player's place
     * before its first suspension, so start it undispatched.
     */
    fun saveWhileClosed(save: (suspend (AudiobookTrackPlayer) -> Unit)?) {}

    /** Skipping silence needs the platform's player to do it (Android's); elsewhere the control is not shown. */
    val supportsSkipSilence: Boolean get() = false

    /** A volume boost needs the platform's loudness effect (Android's); elsewhere the control is not shown. */
    val supportsVolumeBoost: Boolean get() = false

    /**
     * [callback] gets the loaded book when it plays through to its last track's end while the
     * person wants it playing (not paused, not stopped by the sleep timer); null removes it.
     * The Up next queue starts the next book from it. Nothing on a host that does not report it.
     */
    fun setOnBookEnded(callback: ((LoadedAudiobook) -> Unit)?) {}

    /**
     * The addresses to stream [book]'s tracks from its server, in order, where this platform
     * streams instead of playing downloaded files (web); null plays the downloaded files.
     */
    suspend fun streamTracks(serverId: String, book: BookDomainModel?): Result<List<String>>? = null
}

/** A start failure shown to the person as is. */
class AudiobookStartException(message: String) : Exception(message)

/** The author line the lock screen shows under the title; null when the book names none. */
internal fun BookDomainModel.authorLine(): String? = when (this) {
    is BookDomainModel.LibraryBook -> author
    is BookDomainModel.StorytellerBook -> authors.joinToString(", ") { it.name }
}?.takeIf { it.isNotBlank() }

/**
 * Stream addresses for a server audiobook's files ([filepaths]: its "|"-joined file paths, as
 * Audiobookshelf's /api/items/{id}/file/{ino}), with the sign-in in the query: an audio element
 * cannot send headers, and Audiobookshelf takes `?token=` on these routes.
 */
internal fun audiobookStreamUrls(baseUrl: String, filepaths: String, token: String): List<String> =
    filepaths.split('|').filter { it.isNotBlank() }.map { path ->
        val separator = if ('?' in path) '&' else '?'
        ServerAddress.serverUrl(baseUrl, path) + "${separator}token=${token.encodeURLParameter()}"
    }

/** Track names for streamed tracks: 01, 02, ..., as the downloaded files are named. */
internal fun streamedTrackTitles(count: Int): List<String> = List(count) { (it + 1).toString().padStart(2, '0') }

