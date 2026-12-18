@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.reader.ui.audiobook

import com.retro99.base.server.ServerType
import com.retro99.books.domain.model.BookDomainModel
import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.playback.IosNowPlayingProvider
import com.retro99.reader.ui.playback.NowPlayingInfo
import com.retro99.reader.ui.playback.nowPlayingLabels
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerTokenProvider
import com.retro99.translations.StringRes
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import com.retro99.reader.ui.playback.AudioExtrasSettings
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import com.retro99.statistics.domain.OpenReadingSession
import resources.translations.audiobook_player_unavailable_title
import resources.translations.servers_status_signed_out_body
import resources.translations.web_server_notice_unreachable

// The page's own unreachable-server notice (server-notice.mjs), as a failed request shows it.
private fun jsShowServerNotice(url: String) {
    js("globalThis.parrotServerNotice && globalThis.parrotServerNotice('Failed to fetch', url, '', false, 'GET')")
}

// The browser's Media Session: the system's now-playing entry, media keys and headset buttons.
private fun jsSessionMetadata(title: String, artist: String, album: String, artwork: String?) {
    js("{ const s = navigator.mediaSession; if (s && globalThis.MediaMetadata) s.metadata = new MediaMetadata({ title, artist, album, artwork: artwork ? [{ src: artwork }] : [] }); }")
}
private fun jsSessionState(playing: Boolean, durationS: Double, positionS: Double, rate: Double) {
    js("""{ const s = navigator.mediaSession; if (s) {
        s.playbackState = playing ? 'playing' : 'paused';
        if (durationS > 0) try { s.setPositionState({ duration: durationS, position: Math.min(Math.max(0, positionS), durationS), playbackRate: rate }); } catch (_) {} } }""")
}
private fun jsSessionHandlers(handler: ((String, Double) -> Unit)?) {
    js("""{ const s = navigator.mediaSession; if (s) {
        for (const action of ['play', 'pause', 'seekbackward', 'seekforward', 'previoustrack', 'nexttrack', 'seekto']) {
            try { s.setActionHandler(action, handler ? (d) => handler(action, (d && d.seekTime) || 0) : null); } catch (_) {}
        } } }""")
}
// The reader's Media Session (media-session.mjs) calls this when it lets the keys go.
private fun jsOnReaderReleased(callback: (() -> Unit)?) { js("globalThis.parrotMediaReleased = callback") }
private fun jsSessionClear() {
    js("{ const s = navigator.mediaSession; if (s) { s.metadata = null; s.playbackState = 'none'; try { s.setPositionState(); } catch (_) {} } }")
}

/**
 * The audiobook player on the web: Audiobookshelf books stream from the server into one
 * page-wide audio element (no download), so playback goes on under the mini player after the
 * player screen closes, as on iPhone.
 * The reader's Media Session (media-session.mjs) takes the keys only while its narration or
 * read-aloud plays, and hands them back here when that ends; reconnecting takes them too.
 */
@Single(binds = [AudiobookPlaybackHost::class])
class WebAudiobookPlaybackHost(
    private val nowPlaying: IosNowPlayingProvider,
    @Provided private val serverRegistry: ServerRegistry,
    @Provided private val tokenProvider: ServerTokenProvider,
    @Provided private val openReadingSession: OpenReadingSession,
    @Provided private val audioExtras: AudioExtrasSettings,
) : AudiobookPlaybackHost {

    private var player: WebAudiobookTrackPlayer? = null
    private var book: LoadedAudiobook? = null
    private var bookTitle = ""
    private var author: String? = null
    private var coverUrl: String? = null
    private val scope = MainScope()
    private val listening = audiobookListeningTracker(openReadingSession, scope) { player }
    private var closedScreenSave: (suspend (AudiobookTrackPlayer) -> Unit)? = null
    private var wasPlaying = false
    private var closedSaveJob: Job? = null
    private var onBookEnded: ((LoadedAudiobook) -> Unit)? = null

    override val currentBook: LoadedAudiobook? get() = book

    override fun playerFor(bookUuid: String): AudiobookTrackPlayer? =
        player?.takeIf { book?.bookUuid == bookUuid && it.trackCount > 0 }

    override fun currentPlayer(): AudiobookTrackPlayer? = player

    override fun isPlayingBook(bookUuid: String): Boolean = book?.bookUuid == bookUuid && player?.isPlaying == true

    // Nothing is downloaded on the web: tracks come from streamTracks.
    override fun listTrackFiles(directory: String): List<String>? = null

    override suspend fun streamTracks(serverId: String, book: BookDomainModel?): Result<List<String>> {
        val server = serverRegistry.getServer(serverId)
        val unavailable = Result.failure<List<String>>(AudiobookStartException(getString(StringRes.audiobook_player_unavailable_title)))
        if (server?.type != ServerType.Audiobookshelf) return unavailable
        // Before the book: a signed-out server's books are gone from the shelf, so the book is null too.
        val token = tokenProvider.getToken(serverId)
            ?: return Result.failure(AudiobookStartException(getString(StringRes.servers_status_signed_out_body)))
        val filepaths = (book as? BookDomainModel.StorytellerBook)?.audiobook?.filepath ?: return unavailable
        return Result.success(audiobookStreamUrls(server.baseUrl, filepaths, token))
    }

    // The web needs no permission to play while the tab is hidden.
    override suspend fun ensurePermission(): Boolean = true

    override suspend fun start(): Result<AudiobookTrackPlayer> {
        // New tracks follow: the open session ends at the old book's place.
        listening.setPlaying(false)
        player?.let { return Result.success(it) }
        val created = WebAudiobookTrackPlayer(
            onUpdate = ::showInSession,
            onLoadFailed = ::loadFailed,
            onBookEnded = { book?.let { ended -> onBookEnded?.invoke(ended) } },
            smartRewind = { audioExtras.state.value.smartRewind },
        )
        player = created
        // A closing tab says nothing: under the mini player the place is saved every 10 s too.
        closedSaveJob = scope.launch {
            while (true) {
                delay(CLOSED_SAVE_INTERVAL_MS)
                if (created.isPlaying) saveClosedScreenPlace()
            }
        }
        jsOnReaderReleased(::takeSession)
        takeSession()
        return Result.success(created)
    }

    override fun setCurrentBook(serverId: String, bookUuid: String, bookTitle: String, coverUrl: String?, author: String?) {
        nowPlaying.stopWebReadAloud()
        book = LoadedAudiobook(serverId, bookUuid)
        listening.setBook(bookUuid, bookTitle)
        this.bookTitle = bookTitle
        this.author = author
        this.coverUrl = coverUrl
        takeSession()
        nowPlaying.audiobook = this
        nowPlaying.updateNowPlayingInfo(NowPlayingInfo(serverId, bookUuid, BookType.AUDIOBOOK, bookTitle, coverUrl))
    }

    override fun updateNowPlayingBookInfo(bookUuid: String, bookTitle: String, coverUrl: String?, author: String?) {
        val loaded = book?.takeIf { it.bookUuid == bookUuid } ?: return
        setCurrentBook(loaded.serverId, bookUuid, bookTitle, coverUrl, author)
    }

    override fun setOnBookEnded(callback: ((LoadedAudiobook) -> Unit)?) {
        onBookEnded = callback
    }

    override fun saveWhileClosed(save: (suspend (AudiobookTrackPlayer) -> Unit)?) {
        closedScreenSave = save
    }

    // Undispatched: the place is read now, before release() empties the player.
    private fun saveClosedScreenPlace() {
        val p = player ?: return
        val save = closedScreenSave ?: return
        scope.launch(start = CoroutineStart.UNDISPATCHED) { save(p) }
    }

    override fun release() {
        saveClosedScreenPlace()
        closedScreenSave = null
        listening.finish()
        closedSaveJob?.cancel()
        player?.release()
        player = null
        book = null
        jsOnReaderReleased(null)
        jsSessionHandlers(null)
        jsSessionClear()
        if (nowPlaying.audiobook === this) {
            nowPlaying.audiobook = null
            nowPlaying.updateNowPlayingInfo(null)
            nowPlaying.updateIsPlaying(false)
        }
    }

    // The keys, the now-playing entry and its state are the audiobook's (again).
    private fun takeSession() {
        if (book != null) nowPlayingLabels(bookTitle, chapterTitle = null, author).let { jsSessionMetadata(it.title, it.artist, it.album, coverUrl) }
        val p = player ?: return
        jsSessionHandlers(::onSessionAction)
        jsSessionState(p.isPlaying, p.currentTrackDurationMs / 1000.0, p.currentPositionMs / 1000.0, p.speed.toDouble())
    }

    private suspend fun loadFailed(): String {
        book?.let { loaded -> serverRegistry.getServer(loaded.serverId)?.baseUrl?.let(::jsShowServerNotice) }
        return getString(StringRes.web_server_notice_unreachable)
    }

    private fun onSessionAction(action: String, seekTimeSeconds: Double) {
        val p = player ?: return
        when (action) {
            "play" -> p.play()
            "pause" -> p.pause()
            "seekbackward" -> p.seekBack()
            "seekforward" -> p.seekForward()
            "previoustrack" -> p.seekToPreviousTrack()
            "nexttrack" -> p.seekToNextTrack()
            "seekto" -> p.seekTo((seekTimeSeconds * 1000).toLong())
        }
    }

    private fun showInSession() {
        val p = player ?: return
        val playing = p.isPlaying
        jsSessionState(playing, p.currentTrackDurationMs / 1000.0, p.currentPositionMs / 1000.0, p.speed.toDouble())
        if (wasPlaying && !playing) saveClosedScreenPlace()
        listening.setPlaying(playing)
        wasPlaying = playing
        if (nowPlaying.audiobook === this) nowPlaying.updateIsPlaying(playing)
    }

    private companion object {
        const val CLOSED_SAVE_INTERVAL_MS = 10_000L
    }
}
