package com.retro99.reader.ui.audio

import com.retro99.reader.ui.audiobook.PlaybackSkip
import com.retro99.reader.ui.bridge.AudioLocator
import com.retro99.reader.ui.bridge.RetainedNarrationBridge
import com.retro99.reader.ui.di.InitialAudioPosition
import com.retro99.reader.ui.di.ReaderScope
import com.retro99.reader.ui.model.AudioLocatorState
import com.retro99.reader.ui.model.AudioPlaybackState
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.PlaybackState
import com.retro99.reader.ui.navigator.AudioController
import com.retro99.reader.ui.playback.IosNarrationTicket
import com.retro99.reader.ui.playback.IosNowPlayingProvider
import com.retro99.reader.ui.playback.ListeningSession
import com.retro99.reader.ui.playback.ListeningSource
import com.retro99.reader.ui.playback.NowPlayingInfo
import com.retro99.reader.ui.publication.EpubPublication
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.flowOf
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped

/**
 * iOS implementation of [AudioController].
 * Delegates audio playback operations to the bridge from [EpubPublication].
 */
@Scope(ReaderScope::class)
@Scoped(binds = [AudioController::class])
class IosAudioController(
    @Provided private val publication: EpubPublication,
    @Provided private val initialAudioPosition: InitialAudioPosition,
    private val nowPlayingProvider: IosNowPlayingProvider,
) : AudioController {

    private val bridge = publication.bridge
    private val retainedBridge = bridge as? RetainedNarrationBridge
    private val narrationWriter = Any()
    private var requestingOwner: Long? = null
    private var closed = false
    private var narrationInfo: NowPlayingInfo? = null

    override fun <T> startingFor(owner: Long?, block: () -> T): T {
        val previous = requestingOwner
        requestingOwner = owner
        return try { block() } finally { requestingOwner = previous }
    }

    private var mediaOverlaysInitialized = false

    /**
     * Tracks whether playback has been started at least once.
     * Used to determine whether to start fresh (with positioning) or resume.
     */
    private var hasStartedPlayback = false
    private var narrationHasPlayed = false

    /**
     * Initial audio position from saved reading progress.
     * Used on first playback, then cleared.
     * Initialized from the injected InitialAudioPosition.
     */
    private var initialPositionMs: Long? = initialAudioPosition.positionMs
    private var savedAudioFile: String? = initialAudioPosition.audioFile

    override fun narrationFileAt(chapterHref: String, audioMs: Long): String? =
        if (!closed && nowPlayingProvider.keepsMediaOwner && nowPlayingProvider.narrationFor(narrationWriter) != null) {
            bridge.narrationFileAt(chapterHref, audioMs)
        } else null

    /**
     * Currently visible sentence ID, updated by the sync coordinator.
     * Used for precise positioning when starting playback.
     */
    private var currentVisibleSentenceId: String? = null

    // Internal mutable flows for state observation
    private val _audioPlaybackState = MutableStateFlow(
        AudioPlaybackState(
            currentPositionMs = initialAudioPosition.positionMs,
            totalDurationMs = null,
            isPlaying = false,
            playbackState = PlaybackState.STOPPED,
            isPlayerReady = false,
        )
    )
    private val _playbackState = MutableStateFlow(PlaybackState.STOPPED)
    private val _currentAudioLocator = MutableStateFlow<AudioLocatorState?>(null)
    private val _chapterAudioCompleted = MutableSharedFlow<String>(extraBufferCapacity = 1)

    // AudioController state observation flows
    override val audioPlaybackState: Flow<AudioPlaybackState> = _audioPlaybackState
    override val playbackState: Flow<PlaybackState> = _playbackState
    override val currentAudioLocator: StateFlow<AudioLocatorState?> = _currentAudioLocator

    override fun isPlayingThisBook(): Boolean {
        val info = nowPlayingProvider.nowPlayingInfo.value ?: return false
        return _audioPlaybackState.value.isPlaying &&
            nowPlayingProvider.readAloud == null && nowPlayingProvider.audiobook == null &&
            info.serverId == publication.serverId && info.bookUuid == publication.bookUuid
    }

    override fun hasRetainedPlayback(): Boolean =
        if (nowPlayingProvider.keepsMediaOwner) currentNarration()?.let { it.bridge.ownsNarration(it) } == true
        else nowPlayingProvider.readAloud == null && nowPlayingProvider.audiobook == null && retainedBridge?.hasRetainedNarration() == true

    // iOS doesn't need permission rationale - always false
    override val showPermissionRationale: Flow<Boolean> = flowOf(false)

    override val chapterAudioCompleted: Flow<String> = _chapterAudioCompleted.asSharedFlow()

    init {
        setupCallbacks()
        if (hasRetainedPlayback()) {
            hasStartedPlayback = true
            narrationHasPlayed = true
            retainedBridge?.reportRetainedNarration()
        }
        initializeMediaOverlaysIfNeeded()
    }

    private fun initializeMediaOverlaysIfNeeded() {
        if (mediaOverlaysInitialized) {
            return
        }

        if (!bridge.hasMediaOverlays()) {
            // For non-readaloud books, mark as ready immediately
            _audioPlaybackState.value = _audioPlaybackState.value.copy(
                isPlayerReady = true,
            )
            return
        }

        bridge.initializeMediaOverlays {
            mediaOverlaysInitialized = true
            // The callback will trigger isPlayerReady update via setupCallbacks
        }
    }

    private fun setupCallbacks() {
        bridge.setOnPlaybackStateChangedCallback { state ->
            if (state.isPlaying) narrationHasPlayed = true
            // As updatePositionForFragment: before the first play a saved place stays. The player's
            // report as it gets ready (its 0) replaced it on the bar, where Play and a skip start.
            val keepPlace = !state.isPlaying && !narrationHasPlayed && !hasStartedPlayback &&
                _audioPlaybackState.value.currentPositionMs != null
            if (nowPlayingProvider.keepsMediaOwner) {
                currentNarration()
                nowPlayingProvider.updateNarrationPlayback(narrationWriter, narrationInfo, state.isPlaying)
            } else {
                nowPlayingProvider.updateIsPlaying(state.isPlaying)
            }
            _playbackState.value = if (state.isPlaying) {
                PlaybackState.PLAYING
            } else {
                PlaybackState.PAUSED
            }
            _audioPlaybackState.value = _audioPlaybackState.value.copy(
                currentPositionMs = if (keepPlace) _audioPlaybackState.value.currentPositionMs else state.currentPositionMs,
                totalDurationMs = state.durationMs,
                isPlaying = state.isPlaying,
                playbackState = _playbackState.value,
            )
        }

        bridge.setOnMediaPlayerReadyCallback {
            _audioPlaybackState.value = _audioPlaybackState.value.copy(
                isPlayerReady = true,
            )
        }

        bridge.setOnAudioLocatorChangedCallback { locator ->
            _currentAudioLocator.value = locator.toAudioLocatorState()
        }

        bridge.setOnChapterAudioCompletedCallback { chapterHref ->
            if (closed) {
                val session = ListeningSession(publication.serverId, publication.bookUuid, publication.bookType, ListeningSource.Narration)
                nowPlayingProvider.narrationChapterCompleted(session)
            }
            _chapterAudioCompleted.tryEmit(chapterHref)
        }
    }

    /**
     * "End of ch." paused at a chapter's end: the next Play starts this chapter. The player still
     * holds the finished chapter's end, and playing from there skipped this chapter.
     */
    private var chapterEndPauseHref: String? = null

    override fun pausedAtChapterEnd(nextChapterHref: String) {
        chapterHandOverEnded()
        // iPhone's player does not stop at a chapter's end (chapters can share one file): it pauses
        // and loads the next chapter at its start, so the bar, a skip and Play (in the app or on the
        // lock screen) all have it. Without that (the web) the next Play starts the chapter.
        if (!bridge.cueChapterStart(nextChapterHref)) chapterEndPauseHref = nextChapterHref
    }

    override fun togglePlayback() {
        if (closed) return
        val isCurrentlyPlaying = _audioPlaybackState.value.isPlaying
        if (isCurrentlyPlaying) {
            pauseAudio()
        } else {
            val chapterStart = chapterEndPauseHref
            if (chapterStart != null) {
                chapterEndPauseHref = null
                playFromChapterStart(chapterStart)
                hasStartedPlayback = true
            } else if (!hasStartedPlayback ||
                (nowPlayingProvider.keepsMediaOwner && currentNarration() == null)
            ) {
                startPlaybackFromCurrentPosition()
            } else if (nowPlayingProvider.keepsMediaOwner) {
                val ticket = nowPlayingProvider.takeNarrationPlayback(narrationWriter, publication, requestingOwner) ?: return
                bridge.resumeAudio(ticket)
            } else {
                bridge.resumeAudio()
            }
        }
    }

    override fun pause() = pauseAudio()

    override fun resume() {
        if (closed || !hasStartedPlayback) return
        val current = currentNarration()
        if (current != null || !nowPlayingProvider.keepsMediaOwner) bridge.resumeAudio(current)
    }

    override fun resetPlaybackState() {
        // Only reset if not currently playing - when playing, the audio drives the state
        if (_audioPlaybackState.value.isPlaying) return
        hasStartedPlayback = false
    }

    override fun setInitialAudioPosition(positionMs: Long?) {
        chapterEndPauseHref = null
        hasStartedPlayback = false
        savedAudioFile = null
        // Update the playback state flow so the seek bar reflects the new position
        _audioPlaybackState.value = _audioPlaybackState.value.copy(
            currentPositionMs = positionMs,
        )
    }

    override fun pauseAudio() {
        if (closed) return
        if (!nowPlayingProvider.keepsMediaOwner || currentNarration() != null) bridge.pauseAudio()
    }

    override fun stopAudio() {
        if (closed) return
        chapterEndPauseHref = null
        if (nowPlayingProvider.keepsMediaOwner) {
            currentNarration()?.let(nowPlayingProvider::stopNarration)
        } else {
            if (retainedBridge == null) bridge.pauseAudio() else retainedBridge.forgetRetainedNarration()
            if (nowPlayingProvider.readAloud == null && nowPlayingProvider.audiobook == null) {
                nowPlayingProvider.updateIsPlaying(false)
                nowPlayingProvider.updateNowPlayingInfo(null)
            }
        }
        hasStartedPlayback = false
    }

    /**
     * Starts playback from the current position shown on the seek bar.
     * The _audioPlaybackState maintains the position - either from saved state or user navigation.
     */
    private fun startPlaybackFromCurrentPosition() {
        val currentPosition = _audioPlaybackState.value.currentPositionMs
        val audioFile = savedAudioFile
        val chapter = initialAudioPosition.href
        hasStartedPlayback = startNarration { ticket ->
            if (audioFile != null && chapter != null) {
                bridge.playAudioAtSavedFile(currentPosition, chapter, audioFile, ticket)
            } else {
                bridge.playAudio(currentPosition, ticket)
            }
        }
        if (hasStartedPlayback) savedAudioFile = null
    }

    override fun seekToAudioPosition(timestampMs: Long) {
        chapterEndPauseHref = null
        bridge.seekToAudioPosition(timestampMs)
    }

    override fun setPlaybackSpeed(speed: Float) {
        bridge.setPlaybackSpeed(speed)
    }

    override fun skipForward() {
        if (playStartsFresh()) return moveStartPosition(PlaybackSkip.MS)
        bridge.skipForward()
    }

    override fun skipBackward() {
        if (playStartsFresh()) return moveStartPosition(-PlaybackSkip.MS)
        bridge.skipBackward()
    }

    private fun playStartsFresh() = !hasStartedPlayback && !_audioPlaybackState.value.isPlaying

    // As Android's moveIdlePosition: before Play (a reader reopened after a paused close) Play
    // starts from the bar's place, so a skip moves that place, even to 0.
    private fun moveStartPosition(deltaMs: Long) {
        val state = _audioPlaybackState.value
        val end = state.totalDurationMs ?: Long.MAX_VALUE
        val position = ((state.currentPositionMs ?: 0L) + deltaMs).coerceIn(0L, end)
        _audioPlaybackState.value = state.copy(currentPositionMs = position)
    }

    override fun playFromFragment(fragmentId: String, chapterHref: String?) {
        chapterEndPauseHref = null
        hasStartedPlayback = startNarration { ticket -> bridge.playFromFragment(fragmentId, chapterHref, ticket) }
    }

    override fun captureChapterContinuation(): (String) -> Unit {
        if (!nowPlayingProvider.keepsMediaOwner) return ::playFromChapterStart
        val ticket = nowPlayingProvider.narrationFor(narrationWriter)
        return { href ->
            if (ticket != null && nowPlayingProvider.narrationFor(narrationWriter) === ticket) {
                bridge.playFromFragment("", href, ticket)
            }
        }
    }

    override fun continueToChapter(chapterHref: String) = captureChapterContinuation()(chapterHref)

    override fun updatePositionForFragment(fragmentId: String) {
        // Only update position when not playing - when playing, the position
        // is driven by the audio playback itself
        if (_audioPlaybackState.value.isPlaying) return
        // Don't overwrite initial position before user has started playback
        if (!hasStartedPlayback && _audioPlaybackState.value.currentPositionMs != null) return
        bridge.updatePositionForFragment(fragmentId)
    }

    // No notification permission to ask for here.
    override fun dismissPermissionDeniedDialog() = Unit


    override fun onBookLocationChanged(locator: LocatorState, visibleSentenceId: String?, narrationOnPage: Boolean) = Unit

    override fun setNowPlayingInfo(bookUuid: String, bookTitle: String, coverUrl: String?) {
        val info = NowPlayingInfo(publication.serverId, bookUuid, publication.bookType, bookTitle, coverUrl)
        narrationInfo = info
        if (!nowPlayingProvider.keepsMediaOwner) nowPlayingProvider.updateNowPlayingInfo(info)
        else if (requestingOwner == null) nowPlayingProvider.prepareNarrationInfo(narrationWriter, info)
    }

    private fun currentNarration(): IosNarrationTicket? =
        nowPlayingProvider.narrationFor(narrationWriter)
            ?: if (!closed) nowPlayingProvider.adoptNarration(narrationWriter, publication)?.also { hasStartedPlayback = true } else null

    private fun startNarration(start: (IosNarrationTicket?) -> Unit): Boolean {
        if (closed) return false
        val ticket = if (nowPlayingProvider.keepsMediaOwner) {
            nowPlayingProvider.takeNarrationPlayback(narrationWriter, publication, requestingOwner) ?: return false
        } else {
            null
        }
        ensureMediaOverlaysInitialized {
            if (ticket == null || ticket.isCurrent()) start(ticket)
        }
        return true
    }

    private fun ensureMediaOverlaysInitialized(onReady: () -> Unit) {
        if (mediaOverlaysInitialized) {
            onReady()
            return
        }

        bridge.initializeMediaOverlays {
            mediaOverlaysInitialized = true
            onReady()
        }
    }

    // The app's mini player keeps the existing bridge session until another book opens.
    override fun close() {
        closed = true
        if (nowPlayingProvider.keepsMediaOwner) {
            val ticket = nowPlayingProvider.narrationFor(narrationWriter)
            if (ticket == null) nowPlayingProvider.clearPreparedNarration(narrationWriter)
            else if (narrationHasPlayed && bridge.ownsNarration(ticket)) ticket.detached = true
            else nowPlayingProvider.stopNarration(ticket)
            return
        }
        // Read aloud's entry (the mini player of a book read by a voice) is not narration's to end.
        if (hasRetainedPlayback() || nowPlayingProvider.readAloud != null) return
        nowPlayingProvider.updateIsPlaying(false)
        nowPlayingProvider.updateNowPlayingInfo(null)
    }
}

private fun AudioLocator.toAudioLocatorState(): AudioLocatorState {
    return AudioLocatorState(
        locator = LocatorState(
            href = href,
            type = type,
            title = title,
            progression = progression,
            position = position,
            totalProgression = totalProgression,
            fragments = fragment?.let { listOf(it) },
        ),
        sentenceDurationMs = sentenceDurationMs,
    )
}
