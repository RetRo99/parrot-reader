package com.retro99.reader.ui.playback

import com.retro99.reader.ui.reader.chapterToFileMs
import android.util.Log
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.media.MediaOverlayClip
import com.retro99.reader.ui.media.MediaOverlayPlaybackSpeed
import com.retro99.reader.ui.model.AudioLocatorState
import com.retro99.reader.ui.model.PlaybackState
import com.retro99.reader.ui.tts.TtsChapterTimeline
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.annotation.Single
import org.readium.r2.shared.util.Url

private const val TAG = "MediaPlaybackController"

/**
 * Identifies a book currently playing for reconnection and mini-player display.
 */
data class PlayingBookInfo(
    val serverId: String,
    val bookUuid: String,
    val bookType: BookType,
    val bookTitle: String? = null,
    val coverUrl: String? = null,
    val source: ListeningSource = if (bookType == BookType.AUDIOBOOK) ListeningSource.Audiobook else ListeningSource.Narration,
)

/**
 * Holds now-playing metadata set before playback starts.
 * Applied when setCurrentPlayingBook() is called.
 */
private data class PendingNowPlayingInfo(
    val bookUuid: String,
    val bookTitle: String,
    val coverUrl: String?,
)

/**
 * Koin-managed controller for media playback state.
 *
 * This class acts as a bridge between [MediaPlaybackService] (which owns the ExoPlayer
 * and MediaLibrarySession) and UI components like [MediaOverlayPlayer].
 *
 * ## Architecture (Service-Centric)
 *
 * The [MediaPlaybackService] owns both ExoPlayer and MediaLibrarySession. When the service
 * is created, it passes both to this controller via [onServiceCreated]. UI components
 * access these via [currentPlayer] and [currentSession].
 *
 * This architecture allows playback to continue when the user leaves the reader screen:
 * - The ReaderScope is destroyed, but the service continues running with player/session
 * - When the user re-enters the same book, we detect this via [currentPlayingBook]
 *   and reconnect to the existing playback instead of starting fresh
 *
 * ## Thread Safety
 *
 * All public methods use synchronized blocks to ensure that compound operations
 * (read + write + side effect) are atomic.
 */
@Single
class MediaPlaybackController {

    private val lock = Any()

    // The ExoPlayer instance owned by MediaPlaybackService
    // Guarded by lock
    private var _player: ExoPlayer? = null

    // The MediaLibrarySession owned by MediaPlaybackService
    // Guarded by lock
    private var _session: MediaLibrarySession? = null

    // Guarded by lock
    private var _serviceInstance: MediaPlaybackService? = null

    // The engine's last read-aloud state, kept so a service started later takes it.
    // Guarded by lock
    private var ttsSessionState = TtsSessionState()

    // Track which book is currently playing for reconnection
    // Guarded by lock
    private var _currentPlayingBook: PlayingBookInfo? = null

    // Pending now-playing info set before playback starts
    // Applied when setCurrentPlayingBook() is called
    // Guarded by lock
    private var _pendingNowPlayingInfo: PendingNowPlayingInfo? = null

    // Deferred that completes when service is ready (onCreate called)
    // Guarded by lock
    private var _serviceReadyDeferred: CompletableDeferred<Unit>? = null

    // Scope for forwarding service flows to proxy flows
    private val controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var forwardingJob: Job? = null

    // Notified just before the service releases its player; not guarded by lock, since
    // the callbacks reach back into their own components.
    private val serviceDestroyedListeners = CopyOnWriteArrayList<() -> Unit>()

    /**
     * The ExoPlayer instance owned by the service.
     * Returns null if the service is not running.
     */
    val currentPlayer: ExoPlayer?
        get() = synchronized(lock) { _player }

    /**
     * The MediaLibrarySession owned by the service.
     * Returns null if the service is not running.
     */
    val currentSession: MediaSession?
        get() = synchronized(lock) { _session }

    /**
     * The service instance, if running.
     */
    val serviceInstance: MediaPlaybackService?
        get() = synchronized(lock) { _serviceInstance }

    /**
     * Returns the currently playing book info, if any.
     * Used for reconnection when re-entering a book.
     */
    val currentPlayingBook: PlayingBookInfo?
        get() = synchronized(lock) { _currentPlayingBook }

    // ==================== Proxy State Flows ====================
    // These are persistent flows that UI components subscribe to.
    // Values are forwarded from the service when it's running.
    // This ensures subscribers always get the same flow instance, avoiding
    // the race condition where combine() captures a "dead" fallback flow.

    private val _isPlaying = MutableStateFlow(false)
    private val _playbackState = MutableStateFlow(PlaybackState.STOPPED)
    private val _totalDuration = MutableStateFlow<Long?>(null)
    private val _isPlayerReady = MutableStateFlow(false)
    private val _currentPosition = MutableStateFlow(0L)
    private val _normalizedPosition = MutableStateFlow(0L)
    private val _currentLocator = MutableStateFlow<AudioLocatorState?>(null)
    private val _readerNarrationChapterCompleted = MutableSharedFlow<Any>(extraBufferCapacity = 1)
    private val _detachedNarrationChapterCompleted = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val _nowPlayingBook = MutableStateFlow<PlayingBookInfo?>(null)
    private val _chapterRequests = MutableSharedFlow<ChapterRequest>(extraBufferCapacity = 2)
    private val _nextTtsSentenceRequest = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val _previousTtsSentenceRequest = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val _ttsChapterPositionRequest = MutableSharedFlow<Long>(extraBufferCapacity = 1)
    private val _ttsStopRequest = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()
    val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()
    val totalDuration: StateFlow<Long?> = _totalDuration.asStateFlow()
    val isPlayerReady: StateFlow<Boolean> = _isPlayerReady.asStateFlow()
    val currentPosition: StateFlow<Long> = _currentPosition.asStateFlow()
    val normalizedPosition: StateFlow<Long> = _normalizedPosition.asStateFlow()
    val currentLocator: StateFlow<AudioLocatorState?> = _currentLocator.asStateFlow()
    internal fun narrationChapterCompleted(writer: Any): Flow<Unit> =
        _readerNarrationChapterCompleted.filter { it === writer }.map { Unit }

    internal val detachedNarrationChapterCompleted: Flow<Unit> = _detachedNarrationChapterCompleted
    val nowPlayingBook: StateFlow<PlayingBookInfo?> = _nowPlayingBook.asStateFlow()
    internal val chapterRequests: Flow<ChapterRequest> = _chapterRequests
    val nextTtsSentenceRequest: Flow<Unit> = _nextTtsSentenceRequest
    val previousTtsSentenceRequest: Flow<Unit> = _previousTtsSentenceRequest
    val ttsChapterPositionRequest: Flow<Long> = _ttsChapterPositionRequest
    val ttsStopRequest: Flow<Unit> = _ttsStopRequest

    // ==================== Playback owner (QA-BUG-1070) ====================

    /** Who asked for the narration or audiobook that plays: the Home Listen request id of its hidden reader, null for anybody else. */
    @Volatile var playbackOwner: Long? = null
        private set

    // Owner ids are never reused in a process and they grow, so one number says which owners were cancelled (as the engine's).
    private var highestRevokedOwner = 0L

    // A pending start holds its ticket and proceeds only while that ticket is current.
    private var startSerial = 0L
    private var stoppedSerial = 0L
    private class NarrationStart(
        var writer: Any?,
        var playWhenReady: Boolean = true,
        var preparing: Boolean = true,
        var preparedPlayer: ExoPlayer? = null,
    ) {
        var transportRevision = 0L
            private set

        fun setTransportIntent(play: Boolean) {
            playWhenReady = play
            transportRevision++
        }
    }
    private var narrationStart: NarrationStart? = null

    // Media3 Stop retains the loaded queue. Only a later remote Play on this same queue can resume it.
    private class StoppedNarration(val writer: Any, val player: ExoPlayer)
    private var stoppedNarration: StoppedNarration? = null

    /** A start made for [owner] (null: anybody else): its ticket, null when that owner was revoked and nothing may start. */
    fun takePlayback(owner: Long?, writer: Any? = null): Long? = synchronized(lock) {
        if (owner != null && owner <= highestRevokedOwner) return null
        val prepared = writer?.let { narrationStart?.attachedPlayer(it) }
        playbackOwner = owner
        stoppedNarration = null
        narrationStart = writer?.let { NarrationStart(it, preparedPlayer = prepared) }
        ++startSerial
    }

    /** A chapter hand-over can follow only its reader's own playback. */
    fun currentStartTicket(writer: Any): Long? = synchronized(lock) {
        startSerial.takeIf { narrationStart?.writer === writer }
    }

    /** False once a newer start, Stop or revoke invalidates [ticket]. */
    fun mayStart(ticket: Long?, writer: Any? = null): Boolean = synchronized(lock) {
        ticket == startSerial && startSerial != stoppedSerial && (writer == null || narrationStart?.writer === writer)
    }

    fun continueNarration(writer: Any, ticket: Long): Long? = continueNarration(writer, ticket, null)

    internal class ChapterRequest internal constructor(
        internal val writer: Any,
        internal val narration: Any,
        internal val transportRevision: Long,
        internal val forward: Boolean,
    )

    /** Preserve the order of transport actions even if the service or reader has not handled the command yet. */
    internal fun captureChapterRequest(forward: Boolean): ChapterRequest? = synchronized(lock) {
        val start = narrationStart ?: return null
        val writer = start.writer ?: return null
        ChapterRequest(writer, start, start.transportRevision, forward)
    }

    internal fun captureChapterSelection(writer: Any, request: ChapterRequest): (() -> Long?)? = synchronized(lock) {
        val start = narrationStart ?: return null
        if (request.narration !== start || request.writer !== writer || start.writer !== writer) return null
        val ticket = startSerial
        return { continueNarration(writer, ticket, request.transportRevision) }
    }

    private fun continueNarration(writer: Any, ticket: Long, playIfRevision: Long?): Long? = synchronized(lock) {
        val previous = narrationStartFor(writer, ticket) ?: return null
        val play = playIfRevision == previous.transportRevision || previous.playWhenReady
        previous.playWhenReady = play
        previous.preparing = true
        ++startSerial
    }

    fun isPreparingNarration(writer: Any): Boolean = synchronized(lock) {
        narrationStart?.takeIf { it.writer === writer }?.preparing == true
    }

    fun cancelPendingNarration(writer: Any) {
        synchronized(lock) {
            if (narrationStart?.takeIf { it.writer === writer }?.preparing == true) invalidateStart()
        }
    }

    fun finishNarrationPreparation(writer: Any, ticket: Long) {
        synchronized(lock) { narrationStartFor(writer, ticket)?.preparing = false }
    }

    fun playPreparedNarration(writer: Any, ticket: Long) {
        synchronized(lock) {
            val start = narrationStartFor(writer, ticket) ?: return
            start.preparing = false
            val player = _player?.takeIf { narrationLink.owns(writer) } ?: return
            start.preparedPlayer = player
            player.playWhenReady = start.playWhenReady
        }
    }

    private fun narrationStartFor(writer: Any, ticket: Long): NarrationStart? =
        narrationStart?.takeIf { it.writer === writer && ticket == startSerial }

    private fun NarrationStart.attachedPlayer(writer: Any): ExoPlayer? =
        preparedPlayer?.takeIf { this.writer === writer && it === _player && narrationLink.owns(writer) }

    /** [owner] was cancelled: the hidden reader of a Listen that left starts nothing. */
    fun isRevoked(owner: Long): Boolean = synchronized(lock) { owner <= highestRevokedOwner }

    /** [owner] left: true when its playback was the one that plays (the caller then stops it), and any start it has in flight is stale. */
    fun revokePlayback(owner: Long): Boolean = synchronized(lock) {
        highestRevokedOwner = maxOf(highestRevokedOwner, owner)
        if (playbackOwner != owner) return false
        invalidateStart()
        true
    }

    /** Nothing started since Stop or revoke: a late service startup can be cleaned up. */
    fun staleStartIsAlone(): Boolean = synchronized(lock) { startSerial == stoppedSerial }

    internal fun invalidateForMediaSessionStop() {
        synchronized(lock) {
            val retained = narrationStart?.let { start ->
                val writer = start.writer ?: return@let null
                start.attachedPlayer(writer)?.let { StoppedNarration(writer, it) }
            } ?: stoppedNarration
            invalidateStart()
            stoppedNarration = retained?.takeIf {
                it.player === _player && narrationLink.owns(it.writer) && it.player.mediaItemCount > 0
            }
        }
    }

    private fun invalidateStart() {
        playbackOwner = null
        narrationStart = null
        stoppedNarration = null
        stoppedSerial = ++startSerial
    }

    // Anybody else's start (the device voice, an audiobook, the mini-player's Play): no owner, and a start in flight is stale.
    private fun clearOwner() {
        playbackOwner = null
        narrationStart = null
        stoppedNarration = null
        startSerial++
    }

    // ==================== State Flow Setters (delegate to service) ====================

    fun setChapterClips(writer: Any, clips: List<MediaOverlayClip>) {
        synchronized(lock) { narrationLink.setChapterClips(writer, clips) }
    }

    /** The closed audiobook screen snapshots its own queue immediately before another format takes it. */
    internal var onAudiobookTakeover: (() -> Unit)? = null

    fun prepareForTtsPlayback(
        bookTitle: String,
        chapterTitle: String?,
        coverArtwork: ByteArray?,
    ) {
        synchronized(lock) {
            clearOwner()
            narrationLink.otherPlaybackTook()
            refreshChapterNavigation()
            onAudiobookTakeover?.invoke()
            _serviceInstance?.prepareForTtsPlayback(
                bookTitle = bookTitle,
                chapterTitle = chapterTitle,
                coverArtwork = coverArtwork,
            )
        }
    }

    /**
     * Narration's Play takes the service for [writer], the reader playing: from now on only that reader's writes reach it.
     * [listener] follows the player's own track changes (a chapter spanning files) and learns a file's length.
     */
    fun prepareForMediaOverlayPlayback(writer: Any, listener: Player.Listener) {
        synchronized(lock) {
            onAudiobookTakeover?.invoke()
            _serviceInstance?.prepareForMediaOverlayPlayback()
            // Narration takes the service: a new one starts at 0, a shared one may hold another playback's offset.
            narrationLink.claim(writer)
            narrationPlaybackSpeed.restoreForPlayback()
            refreshChapterNavigation()
            // A player started by this Play has none of narration's listeners yet (QA-BUG-0256); a second add is ignored.
            _player?.addListener(listener)
        }
    }

    /**
     * An audiobook or Android Auto takes the service: narration's chapter offset must not shift its positions, and no
     * open narration reader writes into it any more (QA-BUG-0260).
     */
    fun takeServiceFromNarration() {
        synchronized(lock) {
            _serviceInstance?.releaseCarPlayback()
            clearOwner()
            narrationLink.otherPlaybackTook()
            refreshChapterNavigation()
            _serviceInstance?.setChapterStartOffset(0L)
        }
    }

    /** [writer]'s narration book closed: its chapter offset and pending seek are left for no later service or book. */
    fun narrationBookClosed(writer: Any, listener: Player.Listener) {
        synchronized(lock) {
            if (stoppedNarration?.writer === writer) stoppedNarration = null
            narrationStart?.takeIf { it.writer === writer }?.let { start ->
                if (start.preparing) {
                    val playing = start.attachedPlayer(writer)?.takeIf { it.isPlaying }
                    if (playing == null) {
                        invalidateStart()
                    } else {
                        // Cancel the pending selection and keep the old chapter's live playback for a same-book reopening.
                        narrationStart = NarrationStart(
                            writer = null,
                            playWhenReady = playing.playWhenReady,
                            preparing = false,
                            preparedPlayer = playing,
                        )
                        startSerial++
                    }
                } else {
                    start.writer = null
                }
            }
            narrationLink.clear(writer)
            refreshChapterNavigation()
            _player?.removeListener(listener)
        }
    }

    /** [writer] reopened on narration still loaded in the service: it owns it again, with the chapter's offset the service holds. */
    fun reconnectNarration(writer: Any, listener: Player.Listener) {
        synchronized(lock) {
            val service = _serviceInstance ?: return
            if (narrationLink.narrationWithoutReader()) {
                narrationStart?.takeIf { it.writer == null && it.preparedPlayer === _player }?.writer = writer
            }
            narrationLink.reconnect(writer, service.chapterStartOffsetMs)
            refreshChapterNavigation()
            _player?.addListener(listener)
        }
    }

    /** A service runs and another playback, or another reader, holds it: not [writer]'s to stop. */
    fun serviceHeldByOther(writer: Any): Boolean = synchronized(lock) { _player != null && !narrationLink.sharesState(writer) }

    /**
     * The notification's chapter Previous/Next only while something moves between chapters: not while narration plays on
     * with its reader closed (QA-BUG-0253). Guarded by lock.
     */
    private fun refreshChapterNavigation() {
        _serviceInstance?.offerChapterNavigation(!narrationLink.narrationWithoutReader())
    }

    /** The player for narration's own seeks and reads: none unless [writer] owns the service. */
    fun narrationPlayer(writer: Any): ExoPlayer? = synchronized(lock) { _player?.takeIf { narrationLink.owns(writer) } }

    /** The service, to [writer] only while it owns it. Guarded by lock. */
    private fun ownedService(writer: Any): MediaPlaybackService? = _serviceInstance?.takeIf { narrationLink.owns(writer) }

    /** Notification and lock screen labels from narration: only the owning reader's. */
    fun updateNarrationMetadata(writer: Any, bookTitle: String, chapterTitle: String?, coverArtwork: ByteArray?) {
        synchronized(lock) {
            ownedService(writer)?.updateMetadata(bookTitle = bookTitle, chapterTitle = chapterTitle, coverArtwork = coverArtwork)
        }
    }

    internal fun updateTtsSessionState(running: Boolean, audible: Boolean, holdsSentence: Boolean) {
        synchronized(lock) {
            ttsSessionState = TtsSessionState(running, audible, holdsSentence)
            _serviceInstance?.updateTtsSessionState(ttsSessionState)
        }
    }

    internal fun updateTtsChapterTimeline(
        chapterTimeline: TtsChapterTimeline,
        sentenceIndex: Int,
    ) {
        synchronized(lock) {
            _serviceInstance?.updateTtsChapterTimeline(
                chapterTimeline = chapterTimeline,
                sentenceIndex = sentenceIndex,
            )
        }
    }

    fun getChapterClips(): List<MediaOverlayClip> {
        return synchronized(lock) { _serviceInstance?.getChapterClips() ?: emptyList() }
    }

    /** The offset and first seek set before the service exists or after it reset; applied when it binds (QA-BUG-0107, 0127). */
    private val narrationLink = NarrationServiceLink()

    // Recorded narration keeps its rate when the reader closes or another playback uses the player.
    // Guarded by lock.
    private val narrationPlaybackSpeed = MediaOverlayPlaybackSpeed { speed ->
        _player?.playbackParameters = PlaybackParameters(speed)
    }

    private fun serviceSink(service: MediaPlaybackService) = object : NarrationSink {
        override fun setChapterStartOffset(offsetMs: Long) = service.setChapterStartOffset(offsetMs)
        override fun setInitialPosition(chapterMs: Long) = service.setInitialPosition(chapterMs)
        override fun setChapterClips(clips: List<MediaOverlayClip>) = service.setChapterClips(clips)
        override fun setCurrentAudioHref(audioHref: Url) = service.setCurrentAudioHref(audioHref)
        override fun setTotalDuration(durationMs: Long) = service.setTotalDuration(durationMs)
    }

    fun setChapterStartOffset(writer: Any, offsetMs: Long) {
        synchronized(lock) { narrationLink.setChapterStartOffset(writer, offsetMs) }
    }

    fun setCurrentAudioHref(writer: Any, audioHref: Url) {
        synchronized(lock) { narrationLink.setCurrentAudioHref(writer, audioHref) }
    }

    fun normalizedToRawPosition(writer: Any, normalizedPositionMs: Long): Long {
        return synchronized(lock) {
            // [writer]'s own chapter, also while the service is gone or holds another playback's offset.
            chapterToFileMs(normalizedPositionMs, narrationLink.chapterStartOffsetMs(writer))
        }
    }

    fun setTotalDuration(writer: Any, durationMs: Long) {
        synchronized(lock) {
            // The bar's state, unless another playback holds the service and its bar.
            if (narrationLink.sharesState(writer)) _totalDuration.value = durationMs
            narrationLink.setTotalDuration(writer, durationMs)
        }
    }

    fun emitChapterCompleted(writer: Any) {
        synchronized(lock) { ownedService(writer)?.emitChapterCompleted() }
    }

    fun setPlayingState(writer: Any, isPlaying: Boolean) {
        synchronized(lock) { ownedService(writer)?.setPlayingState(isPlaying) }
    }

    fun setPlaybackState(writer: Any, state: PlaybackState) {
        synchronized(lock) { ownedService(writer)?.setPlaybackState(state) }
    }

    fun findClipForFragment(fragmentId: String?): MediaOverlayClip? {
        return synchronized(lock) { _serviceInstance?.findClipForFragment(fragmentId) }
    }

    fun findPositionForFragment(fragmentId: String?): Long? {
        return synchronized(lock) { _serviceInstance?.findPositionForFragment(fragmentId) }
    }

    fun findPositionForProgression(progression: Double?): Long? {
        return synchronized(lock) { _serviceInstance?.findPositionForProgression(progression) }
    }

    fun updatePositionForFragment(writer: Any, fragmentId: String, skipSeek: Boolean = false): MediaOverlayClip? {
        return synchronized(lock) {
            ownedService(writer)?.updatePositionForFragment(fragmentId, skipSeek)
        }
    }

    fun setInitialPosition(writer: Any, positionMs: Long) {
        Log.d(TAG, "setInitialPosition: positionMs=$positionMs")
        // The controller's state (for UI display).
        // The saved audioTimestampMs is the normalized position (what the UI displays),
        // so we set both _currentPosition and _normalizedPosition to the same value.
        // startForwardingFlows() will protect these values from being overwritten by
        // the service's initial 0 emission.
        synchronized(lock) {
            // Not while another playback holds the service: its bar shows its own place.
            if (narrationLink.sharesState(writer)) {
                _currentPosition.value = positionMs
                _normalizedPosition.value = positionMs
            }
            // Also the service's, when this reader owns it (will seek the player); else kept for its claim.
            narrationLink.setInitialPosition(writer, positionMs)
        }
    }

    fun forceUpdatePosition(writer: Any) {
        synchronized(lock) { ownedService(writer)?.forceUpdatePosition() }
    }

    /**
     * Returns true if the service is running with a valid player/session.
     */
    fun hasActiveSession(): Boolean {
        return synchronized(lock) { _player != null && _session != null }
    }

    /**
     * Checks if the given book is currently playing.
     * Used to determine if we should reconnect to existing playback.
     */
    fun isPlayingBook(bookUuid: String): Boolean {
        return synchronized(lock) {
            _currentPlayingBook?.bookUuid == bookUuid && _player?.isPlaying == true
        }
    }

    /**
     * Checks if the given book is loaded (even if paused).
     * Used to determine if we can resume existing playback.
     */
    fun isBookLoaded(bookUuid: String): Boolean {
        return synchronized(lock) {
            _currentPlayingBook?.bookUuid == bookUuid && _player?.mediaItemCount ?: 0 > 0
        }
    }

    /**
     * Sets the currently playing book info.
     * Called when playback starts for a book.
     *
     * If there's pending metadata from an earlier updateNowPlayingBookInfo() call,
     * it will be merged in (pending takes priority for title/coverUrl if the caller
     * didn't provide them).
     */
    fun setCurrentPlayingBook(
        serverId: String,
        bookUuid: String,
        bookType: BookType,
        bookTitle: String? = null,
        coverUrl: String? = null,
        /** A narration reader: its book is now playing only while no other playback holds the service. */
        narrationWriter: Any? = null,
        source: ListeningSource = if (bookType == BookType.AUDIOBOOK) ListeningSource.Audiobook else ListeningSource.Narration,
    ) {
        synchronized(lock) {
            if (narrationWriter != null && !narrationLink.sharesState(narrationWriter)) return
            // Check if there's pending metadata for this book
            val pending = _pendingNowPlayingInfo
            // Also check current info for the same book (preserves existing metadata)
            val current = _currentPlayingBook?.takeIf { it.bookUuid == bookUuid }

            // Priority: explicit param > pending > current existing value
            val finalTitle = bookTitle
                ?: pending?.takeIf { it.bookUuid == bookUuid }?.bookTitle
                ?: current?.bookTitle
            val finalCoverUrl = coverUrl
                ?: pending?.takeIf { it.bookUuid == bookUuid }?.coverUrl
                ?: current?.coverUrl

            val info = PlayingBookInfo(serverId, bookUuid, bookType, finalTitle, finalCoverUrl, source)
            _currentPlayingBook = info
            _nowPlayingBook.value = info

            // Clear pending info since we've applied it
            if (pending?.bookUuid == bookUuid) {
                _pendingNowPlayingInfo = null
            }

            // Also update the service metadata for deep links
            _serviceInstance?.updateMetadata(
                serverId = serverId,
                bookUuid = bookUuid,
                bookType = bookType,
            )
        }
    }

    /**
     * Clears the currently playing book info.
     * Called when playback is stopped.
     */
    fun clearCurrentPlayingBook() {
        synchronized(lock) {
            _currentPlayingBook = null
            _nowPlayingBook.value = null
        }
    }

    /**
     * Clears [bookUuid] as now playing when no service runs. A reader marks its book at open,
     * before any service, and closing it paused then leaves a mini player with nothing to play.
     */
    fun clearIdleBook(bookUuid: String) {
        synchronized(lock) {
            if (_serviceInstance != null || _currentPlayingBook?.bookUuid != bookUuid) return
            _currentPlayingBook = null
            _nowPlayingBook.value = null
        }
    }

    /**
     * Updates the now-playing book info with additional metadata.
     * Called when title and cover URL become available (e.g., from ReaderViewModel).
     *
     * If playback hasn't started yet (_currentPlayingBook is null), stores the info
     * as pending metadata to be applied when setCurrentPlayingBook() is called.
     * Otherwise, updates immediately if the bookUuid matches.
     */
    fun updateNowPlayingBookInfo(bookUuid: String, bookTitle: String, coverUrl: String?) {
        synchronized(lock) {
            val current = _currentPlayingBook
            if (current != null && current.bookUuid == bookUuid) {
                val updated = current.copy(bookTitle = bookTitle, coverUrl = coverUrl)
                _currentPlayingBook = updated
                _nowPlayingBook.value = updated
            } else {
                _pendingNowPlayingInfo = PendingNowPlayingInfo(bookUuid, bookTitle, coverUrl)
            }
        }
    }

    /**
     * Gets the current playback position in milliseconds.
     * Used for reconnection to restore UI state.
     */
    fun getCurrentPosition(): Long? {
        return synchronized(lock) { _player?.currentPosition }
    }

    /**
     * Checks if there's active media loaded (even if paused or stopped).
     * Used to determine if we can reconnect to existing playback.
     */
    fun hasLoadedMedia(): Boolean {
        return synchronized(lock) {
            _player?.mediaItemCount?.let { it > 0 } ?: false
        }
    }

    // ==================== Playback Control ====================

    /**
     * Pauses playback.
     * Called from mini-player or other UI components.
     */
    fun pause() {
        synchronized(lock) {
            narrationStart?.setTransportIntent(false)
            _player?.pause()
        }
    }

    internal fun setNarrationPlaybackSpeed(writer: Any, speed: Float) = synchronized(lock) {
        narrationPlaybackSpeed.select(speed, applyNow = narrationLink.owns(writer))
    }

    internal fun setListeningSpeed(session: ListeningSession, speed: Float): Boolean = synchronized(lock) {
        val current = _currentPlayingBook ?: return@synchronized false
        if (ListeningSession(current.serverId, current.bookUuid, current.bookType, current.source) != session) {
            return@synchronized false
        }
        val player = _player ?: return@synchronized false
        if (session.source == ListeningSource.Narration) {
            narrationPlaybackSpeed.select(speed)
        } else {
            player.setPlaybackSpeed(speed)
        }
        true
    }

    /** Volume of the player every kind of playback shares. */
    fun setVolume(volume: Float) {
        synchronized(lock) {
            _player?.volume = volume
        }
    }

    /** Back [ms] within the playing track, never before its start. */
    fun seekBack(ms: Long) {
        synchronized(lock) {
            _player?.let { it.seekTo((it.currentPosition - ms).coerceAtLeast(0L)) }
        }
    }

    /**
     * Resumes playback.
     * Called from mini-player or other UI components.
     */
    fun play(owner: Long? = null) {
        synchronized(lock) {
            if (owner != null && owner <= highestRevokedOwner) return
            playbackOwner = owner
            if (narrationStart?.also { it.setTransportIntent(true) }?.preparing != true) _player?.play()
        }
    }

    /** Take over an existing start on the user's Play, without touching the old queue. */
    internal fun playWhilePreparingNarration(writer: Any, owner: Long?): Boolean = synchronized(lock) {
        val start = narrationStart?.takeIf { it.writer === writer && it.preparing } ?: return false
        if (start.playWhenReady) {
            if (owner == null) playbackOwner = null
            return true
        }
        if (owner != null && owner <= highestRevokedOwner) return true
        playbackOwner = owner
        start.setTransportIntent(true)
        true
    }

    /** Media3 forwards ordinary transport itself. An in-flight chapter takes the new intent when ready. */
    fun onMediaSessionPlayWhenReady(player: ExoPlayer, play: Boolean): Boolean = synchronized(lock) {
        if (_player !== player) return false
        playbackOwner = null
        val start = narrationStart
        if (start == null) {
            // Media3 prepares a stopped, nonempty queue before forwarding an explicit Play.
            val stopped = stoppedNarration
            if (play && stopped != null && stopped.player === player && narrationLink.owns(stopped.writer) &&
                player.mediaItemCount > 0 && player.playbackState != Player.STATE_IDLE
            ) {
                stoppedNarration = null
                narrationStart = NarrationStart(stopped.writer, preparing = false, preparedPlayer = player)
                startSerial++
            }
            return false
        }
        start.setTransportIntent(play)
        if (!start.preparing) return false
        if (!play) _player?.pause()
        true
    }

    /** Stop leaves no resumable playback even if Media3 kept its now-idle queue. */
    fun canResumePlayback(): Boolean = synchronized(lock) {
        _player?.let { it.mediaItemCount > 0 && it.playbackState != Player.STATE_IDLE } == true
    }

    /**
     * Stops playback and releases resources.
     * This will trigger service destruction if nothing else is keeping it alive.
     */
    fun stop() {
        synchronized(lock) {
            invalidateStart()
            ttsSessionState = TtsSessionState()
            _player?.stop()
            _player?.clearMediaItems()
            _serviceInstance?.stopSelf()
        }
    }

    // ==================== Chapter Navigation ====================

    /** Both directions wait for the reader to finish the preceding chapter selection. */
    internal suspend fun requestChapter(request: ChapterRequest) {
        _chapterRequests.emit(request)
    }

    fun requestNextTtsSentence() {
        _nextTtsSentenceRequest.tryEmit(Unit)
    }

    fun requestPreviousTtsSentence() {
        _previousTtsSentenceRequest.tryEmit(Unit)
    }

    fun requestTtsChapterPosition(positionMs: Long) {
        _ttsChapterPositionRequest.tryEmit(positionMs)
    }

    /** A media-session Stop while read aloud holds the session: the engine ends it (QA-BUG-1192). */
    fun requestTtsStop() {
        _ttsStopRequest.tryEmit(Unit)
    }

    // ==================== Clip Scheduling ====================

    /**
     * Schedules clip callbacks for a specific track in the playlist.
     * Delegates to [MediaPlaybackService.scheduleClipsForTrack].
     *
     * @param trackIndex The index of the track in the playlist
     * @param clips The clips to schedule for this track
     */
    fun scheduleClipsForTrack(writer: Any, trackIndex: Int, clips: List<SchedulableClip>) {
        synchronized(lock) {
            ownedService(writer)?.scheduleClipsForTrack(trackIndex, clips)
        }
    }

    /**
     * Clears all scheduled clips.
     * Called when switching books or stopping playback.
     */
    fun clearScheduledClips(writer: Any) {
        synchronized(lock) {
            ownedService(writer)?.clearScheduledClips()
        }
    }

    /**
     * Called by [MediaPlaybackService] when it's created.
     * The service passes its owned player and session.
     */
    fun onServiceCreated(
        service: MediaPlaybackService,
        player: ExoPlayer,
        session: MediaLibrarySession,
    ) {
        Log.d(TAG, "onServiceCreated() called")
        val deferredToComplete: CompletableDeferred<Unit>?
        synchronized(lock) {
            _serviceInstance = service
            narrationLink.bind(serviceSink(service))
            _player = player
            _session = session
            deferredToComplete = _serviceReadyDeferred
            // The engine sends only changes: a service started mid-wait starts from where it is.
            service.updateTtsSessionState(ttsSessionState)
            Log.d(TAG, "onServiceCreated: _serviceReadyDeferred=$deferredToComplete")
        }
        // Start forwarding service flows to proxy flows
        startForwardingFlows(service)
        // Complete outside the lock to avoid potential deadlocks
        if (deferredToComplete != null) {
            Log.d(TAG, "onServiceCreated: completing deferred")
            deferredToComplete.complete(Unit)
        } else {
            Log.w(TAG, "onServiceCreated: NO deferred to complete!")
        }
    }

    /**
     * Called before the service's player is released, so whoever is still using that
     * player can let go of it instead of calling into a dead one (TTS-F32).
     */
    fun addOnServiceDestroyedListener(listener: () -> Unit) {
        serviceDestroyedListeners.addIfAbsent(listener)
    }

    fun removeOnServiceDestroyedListener(listener: () -> Unit) {
        serviceDestroyedListeners.remove(listener)
    }

    /**
     * Called by [MediaPlaybackService] when it's destroyed.
     */
    fun onServiceDestroyed() {
        Log.d(TAG, "onServiceDestroyed() called")
        // Before the player reference goes, so users of it hear about it while they can
        // still identify which player went away.
        serviceDestroyedListeners.forEach { listener -> listener() }
        stopForwardingFlows()
        synchronized(lock) {
            narrationLink.unbind()
            narrationStart?.preparedPlayer = null
            stoppedNarration = null
            _serviceInstance = null
            _player = null
            _session = null
            _currentPlayingBook = null
            _serviceReadyDeferred = null
        }
    }

    /**
     * Start forwarding values from service flows to proxy flows.
     * This ensures UI components always receive updates regardless of when they subscribe.
     *
     * Note: Position flows have special handling to avoid a race condition where the service
     * emits 0 before seeking to the saved position. We capture the saved position values
     * BEFORE starting to forward, and skip any 0 emissions if we have saved values.
     */
    private fun startForwardingFlows(service: MediaPlaybackService) {
        Log.d(TAG, "startForwardingFlows() - before: _currentPosition=${_currentPosition.value}, _normalizedPosition=${_normalizedPosition.value}")
        forwardingJob?.cancel()
        forwardingJob = Job()

        val scope = CoroutineScope(controllerScope.coroutineContext + forwardingJob!!)

        // Capture saved position values BEFORE forwarding starts.
        // These were set by setInitialPosition() when the book opened.
        // We use these to skip the service's initial 0 emission.
        val savedCurrentPosition = _currentPosition.value
        val savedNormalizedPosition = _normalizedPosition.value

        service.isPlaying.onEach { _isPlaying.value = it }.launchIn(scope)
        service.playbackState.onEach { _playbackState.value = it }.launchIn(scope)
        service.totalDuration.onEach { _totalDuration.value = it }.launchIn(scope)
        service.isPlayerReady.onEach { _isPlayerReady.value = it }.launchIn(scope)
        val currentZeros = OpeningZeroFilter(savedCurrentPosition)
        service.currentPosition.onEach {
            // Skip the service's 0 before it seeks to the saved place; later zeros are real.
            if (!currentZeros.accept(it)) {
                Log.d(TAG, "startForwardingFlows: skipping currentPosition 0 (saved=$savedCurrentPosition)")
                return@onEach
            }
            Log.d(TAG, "startForwardingFlows: currentPosition forwarding $it")
            _currentPosition.value = it
        }.launchIn(scope)
        val normalizedZeros = OpeningZeroFilter(savedNormalizedPosition)
        service.normalizedPosition.onEach {
            // Skip the service's 0 before it seeks to the saved place; later zeros, such as the
            // next chapter's start after "End of ch.", are real.
            if (!normalizedZeros.accept(it)) {
                Log.d(TAG, "startForwardingFlows: skipping normalizedPosition 0 (saved=$savedNormalizedPosition)")
                return@onEach
            }
            Log.d(TAG, "startForwardingFlows: normalizedPosition forwarding $it")
            _normalizedPosition.value = it
        }.launchIn(scope)
        service.currentLocator.onEach { _currentLocator.value = it }.launchIn(scope)
        service.chapterAudioCompleted.onEach {
            synchronized(lock) {
                if (_serviceInstance !== service) return@synchronized
                // Choose one owner for this boundary so the mini-player cannot clear the reader's timer.
                val reader = narrationLink.attachedReader
                if (reader != null) {
                    _readerNarrationChapterCompleted.tryEmit(reader)
                } else if (narrationLink.narrationWithoutReader()) {
                    _detachedNarrationChapterCompleted.tryEmit(Unit)
                }
            }
        }.launchIn(scope)
    }

    /**
     * Stop forwarding and reset proxy flows to default values.
     */
    private fun stopForwardingFlows() {
        Log.d(TAG, "stopForwardingFlows()")
        forwardingJob?.cancel()
        forwardingJob = null

        // Reset proxy flows to default values
        _isPlaying.value = false
        _playbackState.value = PlaybackState.STOPPED
        _totalDuration.value = null
        _isPlayerReady.value = false
        _currentPosition.value = 0L
        _normalizedPosition.value = 0L
        _currentLocator.value = null
        _nowPlayingBook.value = null
    }

    /**
     * Prepares a deferred that will complete when the service is created.
     * Must be called BEFORE starting the service. Returns immediately if
     * the service is already running.
     */
    fun prepareServiceReady(): CompletableDeferred<Unit> {
        return synchronized(lock) {
            // If service is already running, return an already-completed deferred
            if (_player != null) {
                Log.d(TAG, "prepareServiceReady: service already running, returning completed deferred")
                CompletableDeferred(Unit)
            } else {
                // Reuse the existing deferred if one is already in-flight (e.g. double-tap)
                val existing = _serviceReadyDeferred
                if (existing != null && !existing.isCompleted) {
                    Log.d(TAG, "prepareServiceReady: reusing existing in-flight deferred")
                    existing
                } else {
                    // Create a new deferred to wait on
                    Log.d(TAG, "prepareServiceReady: creating new deferred")
                    val deferred = CompletableDeferred<Unit>()
                    _serviceReadyDeferred = deferred
                    deferred
                }
            }
        }
    }

    /**
     * Suspends until the service is ready, with a timeout.
     * Call [prepareServiceReady] BEFORE starting the service, then await
     * the returned deferred after starting the service.
     *
     * @param timeoutMs Maximum time to wait in milliseconds
     * @return The ExoPlayer if service started successfully, null if timeout
     */
    suspend fun awaitServiceReady(
        deferred: CompletableDeferred<Unit>,
        timeoutMs: Long = SERVICE_READY_TIMEOUT_MS,
    ): ExoPlayer? {
        Log.d(TAG, "awaitServiceReady: waiting for deferred (timeout=${timeoutMs}ms)")
        val result = withTimeoutOrNull(timeoutMs) {
            deferred.await()
        }
        val player = if (result != null) currentPlayer else null
        Log.d(TAG, "awaitServiceReady: result=${result != null}, player=${player != null}")
        return player
    }

    companion object {
        private const val SERVICE_READY_TIMEOUT_MS = 5000L
    }
}

/** Read aloud as the engine reports it (D2, D3); see ReadAloudMediaSession.updateSessionState. */
internal data class TtsSessionState(
    val running: Boolean = false,
    val audible: Boolean = false,
    val holdsSentence: Boolean = false,
)

/** Drops the service's 0 until the first real position, when a saved place [saved] is waiting for its seek. */
internal class OpeningZeroFilter(private var saved: Long) {
    fun accept(position: Long): Boolean {
        if (position == 0L && saved > 0L) return false
        if (position != 0L) saved = 0L
        return true
    }
}
