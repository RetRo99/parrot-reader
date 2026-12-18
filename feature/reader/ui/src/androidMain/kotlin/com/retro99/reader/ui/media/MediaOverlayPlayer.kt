package com.retro99.reader.ui.media

import com.retro99.reader.ui.reader.narrationChapterEndMs
import com.retro99.reader.ui.reader.repairedNarrationPosition
import com.retro99.reader.ui.reader.chapterPrepareSeek
import com.retro99.reader.ui.reader.chapterToFileMs
import com.retro99.reader.ui.reader.samePlaylistSeek
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.epub.api.SmilClip
import com.retro99.reader.ui.di.ReaderScope
import com.retro99.reader.ui.media.smil.SmilLoadingManager
import com.retro99.reader.ui.model.PlaybackState
import com.retro99.reader.ui.playback.ForegroundServiceController
import com.retro99.reader.ui.playback.MediaPlaybackController
import com.retro99.reader.ui.playback.MediaSessionManager
import com.retro99.reader.ui.playback.NotificationPermissionHandler
import com.retro99.reader.ui.playback.PermissionDenialState
import com.retro99.reader.ui.playback.SchedulableClip
import com.retro99.reader.ui.publication.EpubPublication
import java.lang.ref.WeakReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Url
import kotlin.coroutines.cancellation.CancellationException

private const val TAG = "čič123"

/** Conversion factor from seconds to milliseconds */
private const val SECONDS_TO_MS = 1000.0

/** How long a start past its file's end holds position updates while the file's length is unknown (round 5). */
private const val FILE_END_WAIT_MS = 5_000L

/** Seek increment in milliseconds (10 seconds) */
private const val SEEK_INCREMENT_MS = 10_000L

/**
 * Player for EPUB Media Overlays (SMIL-based text-audio synchronization).
 *
 * This player:
 * 1. Parses SMIL files from the EPUB to get text-audio sync data
 * 2. Uses ExoPlayer to play the audio files
 * 3. Tracks playback position and emits the current Locator for text highlighting
 *
 * Audio files are read directly from the EPUB container using Readium's Publication API
 * and provided to ExoPlayer via ByteArrayDataSource.
 *
 * @param epubPublication The EpubPublication containing the EPUB (Readium Publication is extracted internally)
 */
@OptIn(UnstableApi::class)
@Scope(ReaderScope::class)
@Scoped
class MediaOverlayPlayer(
    private val epubPublication: EpubPublication,
    private val analytics: Analytics,
    private val smilLoadingManager: SmilLoadingManager,
    private val notificationPermissionHandler: NotificationPermissionHandler,
    private val mediaPlaybackController: MediaPlaybackController,
    private val mediaSessionManager: MediaSessionManager,
    private val foregroundServiceController: ForegroundServiceController,
) {
    /**
     * The service's ExoPlayer while this reader owns the service (its Play took it, or it reconnected to its own narration).
     * Null with no service, and while an audiobook, read-aloud, Android Auto or another reader holds it: this reader's
     * seeks, playlists and speed never reach their player (QA-BUG-0260).
     */
    private val exoPlayer: ExoPlayer?
        get() = mediaPlaybackController.narrationPlayer(this)

    /** A start that may lie past its file's end, checked once the file's length is known (item b). */
    private val fileEndHold = FileEndHold()

    private val fileEndSeeks = FileEndSeekListener(
        hold = fileEndHold,
        fileLengthMs = { exoPlayer?.duration?.takeIf { it != C.TIME_UNSET } },
        holdEnded = { mediaPlaybackController.forceUpdatePosition(this) },
    )

    private val publication: Publication = epubPublication.publication

    /**
     * Internal coroutine scope for this player.
     * Uses SupervisorJob so that failure of one child doesn't cancel siblings.
     * Uses Dispatchers.Main for UI-related operations.
     */
    private val playerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    // Custom DataSource.Factory that reads audio from the EPUB container
    private val dataSourceFactory = PublicationDataSource.Factory(publication)

    /**
     * Flow that emits true when the permission denial dialog should show a rationale
     * (user can be asked again) vs directing to settings (permanently denied).
     */
    val showPermissionRationale: StateFlow<Boolean> =
        notificationPermissionHandler.denialState.map { state ->
            state is PermissionDenialState.ShowRationale
        }.stateIn(playerScope, SharingStarted.Eagerly, false)

    // Book metadata for media session
    private var bookTitle: String = "Reading Aloud"

    // Current audio file being played (tracked by href)
    private var currentAudioHref: Url? = null

    // Playlist tracking: maps audio href to track index in ExoPlayer playlist
    private var audioHrefToTrackIndex: Map<Url, Int> = emptyMap()

    // Ordered list of audio hrefs in the current playlist
    private var playlistAudioHrefs: List<Url> = emptyList()
    private var playlistWindows: List<NarrationWindow> = emptyList()

    // The player the current playlist was built on. MediaPlaybackService owns the player
    // and creates a new one every time it is created, so the playlist cache above can
    // outlive the player it describes. Weak so a released player is not held onto.
    private var playlistPlayer: WeakReference<ExoPlayer> = WeakReference(null)

    /** Whether [playlistAudioHrefs] and [audioHrefToTrackIndex] describe the live player. */
    private val playlistBelongsToCurrentPlayer: Boolean
        get() = exoPlayer != null && playlistPlayer.get() === exoPlayer

    // Duration per audio file (from SMIL clips): maxEndTime - minStartTime
    private var audioDurations: Map<Url, Long> = emptyMap()

    // Chapter start offset per audio file (minStartTime of clips in that audio)
    // Used to normalize position display so chapter starts at 0:00
    private var audioStartOffsets: Map<Url, Long> = emptyMap()

    // Current chapter href being played (for chapter navigation from notifications)
    private var currentChapterHref: String? = null

    // Mutex to prevent concurrent playInternal() calls from double-taps
    private val playMutex = Mutex()
    private var playJob: Job? = null

    /** The reader's tap can return before the service and chapter are ready. */
    internal val isPreparingPlayback: Boolean
        get() = mediaPlaybackController.isPreparingNarration(this)

    /**
     * Listener for media item (track) transitions within a playlist.
     * When ExoPlayer automatically transitions from one audio file to the next,
     * we need to update the duration and start offset for the new track.
     * It also learns a file's length when it loads, to repair a start past the file's end (item b).
     * Added to the player when this reader claims the service or reconnects (QA-BUG-0256), removed at release.
     */
    private val trackTransitionListener = object : Player.Listener {
        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            exoPlayer?.let(::repairStartPastFileEnd)
        }

        override fun onEvents(player: Player, events: Player.Events) {
            if (!events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION)) return
            val window = player.currentNarrationWindow()?.takeIf { it.endMs == null } ?: return
            val endMs = player.narrationFileEndMs() ?: return
            val startMs = audioStartOffsets[window.audioHref] ?: return
            if (endMs > startMs) mediaPlaybackController.setTotalDuration(this@MediaOverlayPlayer, endMs - startMs)
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            // A seek from the notification, a headset, Android Auto or the service wins over a repair still waiting for the
            // file's length (round 6); this reader's own seek to the held start, reported later and maybe clamped, does not
            // (round 7).
            fileEndSeeks.onPositionDiscontinuity(oldPosition, newPosition, reason)
        }

        override fun onPlayerError(error: PlaybackException) {
            // No length will come: position updates resume (round 5).
            if (fileEndHold.playerFailed()) mediaPlaybackController.forceUpdatePosition(this@MediaOverlayPlayer)
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val player = exoPlayer ?: return
            val newTrackIndex = player.currentMediaItemIndex
            val newAudioHref = playlistAudioHrefs.getOrNull(newTrackIndex)

            // Only handle automatic transitions (not seeks or playlist changes we initiate)
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                if (newAudioHref != null && newAudioHref != currentAudioHref) {
                    currentAudioHref = newAudioHref

                    // Update duration for the new audio file
                    val newDuration = audioDurations[newAudioHref]
                    if (newDuration != null && newDuration > 0) {
                        mediaPlaybackController.setTotalDuration(this@MediaOverlayPlayer, newDuration)
                    }

                    // Update start offset for position normalization
                    val newStartOffset = audioStartOffsets[newAudioHref] ?: 0L
                    mediaPlaybackController.setChapterStartOffset(this@MediaOverlayPlayer, newStartOffset)

                    // Update filtered clips for the new audio file
                    mediaPlaybackController.setCurrentAudioHref(this@MediaOverlayPlayer, newAudioHref)
                }
            }
        }
    }

    init {
        Log.d(TAG, "MediaOverlayPlayer init START")

        // Read both directions in order so each skip starts from the chapter the previous one selected.
        playerScope.launch {
            mediaPlaybackController.chapterRequests.collect { request ->
                val findChapter = if (request.forward) {
                    smilLoadingManager::findNextChapterWithAudio
                } else {
                    smilLoadingManager::findPreviousChapterWithAudio
                }
                skipChapter(request, findChapter)
            }
        }

        // Note: Audio attributes are now configured by MediaPlaybackService (handleAudioFocus=true)

        // Initialize media session for system integration
        Log.d(TAG, "MediaOverlayPlayer init: calling mediaSessionManager.initialize()")
        mediaSessionManager.initialize()

        // Set book info for deep link navigation from notification
        Log.d(TAG, "MediaOverlayPlayer init: calling mediaSessionManager.setBookInfo()")
        mediaSessionManager.setBookInfo(
            this,
            epubPublication.serverId,
            epubPublication.bookUuid,
            epubPublication.bookType,
        )

        // Set initial book title from publication metadata
        bookTitle = publication.metadata.title ?: "Reading Aloud"
        mediaSessionManager.updateMetadata(this, bookTitle)
        Log.d(TAG, "MediaOverlayPlayer init END")
    }

    /**
     * Initializes the player with lazy SMIL loading.
     *
     * This builds a lightweight index of SMIL files without fully parsing them.
     * Full parsing happens on-demand when a chapter is prepared.
     *
     * If the same book is already playing (e.g., user left reader and returned),
     * this reconnects to the existing playback instead of starting fresh.
     *
     * @param initialChapterHref The initial chapter href to optimize index building for
     * @return true if this was a reconnection to existing playback (caller should skip prepareChapterDuration)
     */
    suspend fun initialize(initialChapterHref: String? = null): Boolean {
        Log.d(TAG, "initialize() START")
        val bookUuid = epubPublication.bookUuid

        // Check if this book is already loaded in the service (even if paused)
        // This handles reconnection when user leaves and re-enters the reader
        val isBookLoaded = mediaPlaybackController.isBookLoaded(bookUuid)
        Log.d(TAG, "initialize(): isBookLoaded=$isBookLoaded for bookUuid=$bookUuid")
        if (isBookLoaded) {
            // Reconnect to existing playback - don't reinitialize anything
            // The player, clips, and index are already set up in the service
            Log.d(TAG, "initialize(): RECONNECTING to existing playback")
            reconnectToExistingPlayback()
            return true
        }

        // New book or no existing playback - initialize fresh
        Log.d(TAG, "initialize(): FRESH initialization")
        smilLoadingManager.initialize(playerScope)

        // Load cover image ASYNC - don't block initialization on cover loading
        // The notification will show without cover initially, then update when ready
        playerScope.launch {
            val coverArtwork = epubPublication.cover()
            mediaSessionManager.updateMetadata(this@MediaOverlayPlayer, bookTitle, coverArtwork = coverArtwork)
        }

        // Build initial index - must complete before getClipsForChapter to avoid fallback scan
        val chapterHref = initialChapterHref
            ?: publication.readingOrder.firstOrNull()?.href?.toString()
            ?: return false

        val buildIndexStartTime = System.currentTimeMillis()
        smilLoadingManager.buildInitialIndex(chapterHref)
        return false
    }

    /**
     * Reconnects to existing playback when re-entering the reader.
     *
     * Called when the user left the reader while audio was playing and then returned.
     * The service is still playing, so we just need to sync our UI state with it.
     * Service-owned state flows already contain the correct state - we just need to
     * re-register our local listeners.
     */
    private fun reconnectToExistingPlayback() {
        Log.d(TAG, "reconnectToExistingPlayback() START")

        // Service already owns the state flows and position updates.
        // Just force an immediate position/locator update to sync UI
        // This reader owns the service again, with our listener on its player; the service holds the chapter's offset this
        // reader never prepared: keep it for a Play after the service stops.
        mediaPlaybackController.reconnectNarration(this, trackTransitionListener)
        Log.d(TAG, "reconnectToExistingPlayback(): calling forceUpdatePosition()")
        mediaPlaybackController.forceUpdatePosition(this)

        Log.d(TAG, "reconnectToExistingPlayback() END")
    }

    /**
     * Starts or resumes playback for the current chapter.
     *
     * @param chapterHref The href of the current chapter (XHTML file)
     * @param initialFragmentId Optional fragment ID to start from (e.g., "chapter44.xhtml-sentence50")
     * @param initialProgression Optional text progression (0.0 to 1.0) to estimate audio position
     * @param initialPositionMs Optional initial position in milliseconds to seek to before playing
     *                          (used if fragment ID and progression are not provided or not found)
     * @param ticket A playback start approved by [MediaPlaybackController].
     */
    fun play(
        chapterHref: Url? = null,
        initialFragmentId: String? = null,
        initialProgression: Double? = null,
        initialPositionMs: Long? = null,
        ticket: Long,
        savedAudioFile: String? = null,
    ) {
        if (!mediaPlaybackController.mayStart(ticket, this)) return
        playJob?.cancel()
        playJob = playerScope.launch {
            try {
                playMutex.withLock {
                    playInternal(chapterHref, initialFragmentId, initialProgression, initialPositionMs, ticket, savedAudioFile)
                }
            } finally {
                mediaPlaybackController.finishNarrationPreparation(this@MediaOverlayPlayer, ticket)
            }
        }
    }

    private suspend fun playInternal(
        chapterHref: Url?,
        initialFragmentId: String?,
        initialProgression: Double?,
        initialPositionMs: Long?,
        ticket: Long,
        savedAudioFile: String?,
    ) {
        Log.d(TAG, "playInternal: START chapterHref=$chapterHref, fragmentId=$initialFragmentId")
        // A newer start (the user's Play, another book) or the cancel of this Listen came first: this one starts nothing (QA-BUG-1070).
        if (!mediaPlaybackController.mayStart(ticket, this)) return

        // Find a chapter with audio BEFORE starting the foreground service.
        // This prevents ForegroundServiceDidNotStartInTimeException when the user
        // clicks play on a chapter without audio (e.g., cover page, table of contents).
        val chapterToPlay = if (chapterHref != null) {
            val chapterWithAudio = smilLoadingManager.findChapterWithAudio(
                chapterHref.removeFragment().toString(),
            )
            Log.d(TAG, "playInternal: chapterWithAudio=$chapterWithAudio")
            if (chapterWithAudio == null) {
                // No chapters have audio - nothing to play
                Log.w(TAG, "playInternal: NO chapters with audio found!")
                analytics.logException(
                    IllegalStateException("No chapters with audio found"),
                    DiagnosticContext(screen = "reader", operation = "find_audio_chapter", outcome = "failed"),
                )
                return
            }
            Url(chapterWithAudio)
        } else {
            // No chapter specified - will resume current audio
            Log.d(TAG, "playInternal: no chapter specified, will resume")
            null
        }

        if (!mediaPlaybackController.mayStart(ticket, this)) return

        // Narration never waits on or refuses over the notification permission: a media
        // session's notification needs none. The ask, when a screen is open, runs alongside (RA-27).
        playerScope.launch { notificationPermissionHandler.ensurePermission() }

        // Note: Audio focus is now handled automatically by ExoPlayer with handleAudioFocus=true

        // Prepare a deferred to wait for service ready BEFORE starting service
        Log.d(TAG, "playInternal: preparing service ready deferred")
        val serviceReadyDeferred = mediaPlaybackController.prepareServiceReady()

        // Start foreground service for background playback
        Log.d(TAG, "playInternal: starting foreground service")
        val serviceStarted = foregroundServiceController.startService()
        if (!serviceStarted) {
            // App was backgrounded during permission dialog or other system restriction
            Log.w(TAG, "playInternal: foreground service start BLOCKED")
            analytics.logException(
                IllegalStateException("Cannot start foreground service from background"),
                DiagnosticContext(screen = "reader", operation = "start_foreground_service", outcome = "failed"),
            )
            return
        }
        Log.d(TAG, "playInternal: foreground service started, awaiting service ready")

        // Wait for the service to be created and player to be available
        val player = mediaPlaybackController.awaitServiceReady(serviceReadyDeferred)
        if (!mediaPlaybackController.mayStart(ticket, this)) {
            if (mediaPlaybackController.staleStartIsAlone()) foregroundServiceController.stopService()
            return
        }
        if (player == null) {
            // Service didn't start in time - this is critical, stop the service
            Log.e(TAG, "playInternal: service did NOT start in time (timeout)")
            foregroundServiceController.stopService()
            analytics.logException(
                IllegalStateException("Service did not start in time"),
                DiagnosticContext(screen = "reader", operation = "start_playback_service", outcome = "failed"),
            )
            return
        }
        Log.d(TAG, "playInternal: service ready, player=$player")
        mediaPlaybackController.prepareForMediaOverlayPlayback(this, trackTransitionListener)

        // Register this book as currently playing for reconnection support
        // Include book title for NowPlayingProvider display
        mediaPlaybackController.setCurrentPlayingBook(
            serverId = epubPublication.serverId,
            bookUuid = epubPublication.bookUuid,
            bookType = epubPublication.bookType,
            bookTitle = bookTitle,
            narrationWriter = this,
        )

        if (chapterToPlay != null) {
            Log.d(TAG, "playInternal: calling prepareChapter($chapterToPlay)")
            // prepareChapter will handle seeking and then set playWhenReady
            // Note: If we found a different chapter with audio, we ignore the initial
            // fragment/progression since they were for the original chapter
            val useInitialPosition = chapterToPlay.toString() == chapterHref?.removeFragment()
                ?.toString()
            prepareChapter(
                chapterToPlay,
                if (useInitialPosition) initialFragmentId else null,
                if (useInitialPosition) initialProgression else null,
                if (useInitialPosition) initialPositionMs else null,
                ticket,
                savedAudioFile = savedAudioFile.takeIf { useInitialPosition },
            )
            Log.d(TAG, "playInternal: prepareChapter returned")
        } else {
            Log.d(TAG, "playInternal: resuming without chapter change")
            // No chapter change - check if we need to switch audio files for the target fragment
            val targetClip = initialFragmentId?.let { mediaPlaybackController.findClipForFragment(it) }
            val targetAudioHref = targetClip?.audioHref

            // Determine position to seek to
            val positionToSeek = initialPositionMs
                ?: targetClip?.let { (it.startTime * SECONDS_TO_MS).toLong() }
                ?: mediaPlaybackController.findPositionForProgression(initialProgression)
            Log.d(TAG, "playInternal: positionToSeek=$positionToSeek, currentAudioHref=$currentAudioHref, targetAudioHref=$targetAudioHref")

            // Check if we need to switch audio files (for multi-audio-file chapters)
            if (targetClip != null && (targetAudioHref != currentAudioHref || playlistWindows.isNotEmpty())) {
                switchAudioFileIfNeeded(targetClip, positionToSeek ?: 0L)
            } else if (positionToSeek != null && positionToSeek > 0) {
                exoPlayer?.let { it.seekTo(it.currentNarrationWindow().positionInItem(positionToSeek)) }
            }

            mediaPlaybackController.playPreparedNarration(this, ticket)
        }
        Log.d(TAG, "playInternal: END")
    }

    fun pause() {
        // Note: Audio focus is handled automatically by ExoPlayer with handleAudioFocus=true
        // A transport control, as the notification's: it pauses whatever plays, also another playback this reader shows.
        mediaPlaybackController.pause()
    }

    /**
     * Resumes playback from the current position without seeking. A transport control like [pause]: the Play tap resumes
     * only after this reader's own Play, and the shown position may be another playback's, so no fresh start here.
     */
    fun resume(owner: Long? = null) {
        mediaPlaybackController.play(owner)
    }

    /**
     * Clears the notification permission denial state, so a stale one does not persist
     * across book sessions.
     */
    fun dismissPermissionDeniedDialog() {
        notificationPermissionHandler.clearDenialState()
    }

    fun seekTo(positionMs: Long) {
        // The person's seek wins over a repair still waiting for the file's length (round 5).
        fileEndHold.userSeek()
        val player = exoPlayer ?: return
        val currentWindow = player.currentNarrationWindow()
        val matchingIndex = currentWindow?.takeUnless { it.contains(positionMs) }?.let { window ->
            narrationTrackIndex(playlistAudioHrefs, playlistWindows, window.audioHref, null, positionMs)
        }
        val matchingWindow = matchingIndex?.let(playlistWindows::getOrNull)
        if (matchingIndex != null && matchingWindow?.contains(positionMs) == true) {
            player.seekTo(matchingIndex, matchingWindow.positionInItem(positionMs))
        } else {
            player.seekTo(currentWindow.positionInItem(positionMs))
        }
        mediaPlaybackController.forceUpdatePosition(this)
    }

    /**
     * Seeks forward by 10 seconds from the current position.
     * The position is clamped to the duration of the current media.
     */
    fun seekForward() {
        val player = exoPlayer ?: return
        val newPosition = (player.currentPosition + SEEK_INCREMENT_MS)
            .coerceAtMost(player.duration.coerceAtLeast(0L))
        seekTo(newPosition + (player.currentNarrationWindow()?.startMs ?: 0L))
    }

    /**
     * Seeks backward by 10 seconds from the current position.
     * The position is clamped to 0.
     */
    fun seekBackward() {
        val player = exoPlayer ?: return
        val newPosition = (player.currentPosition - SEEK_INCREMENT_MS)
            .coerceAtLeast(0L)
        seekTo(newPosition + (player.currentNarrationWindow()?.startMs ?: 0L))
    }

    fun setPlaybackSpeed(speed: Float) {
        mediaPlaybackController.setNarrationPlaybackSpeed(this, speed)
    }

    /** Notification and Android Auto chapter buttons explicitly start the selected chapter. */
    private suspend fun skipChapter(request: MediaPlaybackController.ChapterRequest, findChapter: suspend (String) -> String?) {
        val current = currentChapterHref ?: return
        val prepare = mediaPlaybackController.captureChapterSelection(this, request) ?: return
        val target = findChapter(current)?.let { Url(it) } ?: return
        val ticket = prepare() ?: return
        try {
            if (!prepareChapterAsync(target, null, null, null, ticket)) {
                Log.w(TAG, "skipChapter: failed to prepare $target")
            }
        } finally {
            mediaPlaybackController.finishNarrationPreparation(this, ticket)
        }
    }

    /**
     * Prepares the duration for a specific chapter without starting playback.
     * This allows the UI to show the chapter duration before the user presses play.
     *
     * Uses lazy loading to parse SMIL files on-demand.
     *
     * @param chapterHref The href of the chapter to get duration for
     * @param initialPositionMs Optional initial position in milliseconds to seek to
     * @param targetFragmentId Optional fragment ID of the visible text. If provided and the chapter
     *                         spans multiple audio files, the audio file containing this fragment
     *                         will be prepared instead of the first audio file by startTime.
     */
    suspend fun prepareChapterDuration(
        chapterHref: Url,
        initialPositionMs: Long? = null,
        targetFragmentId: String? = null,
        /** Narration's own move: when this sentence is in the chapter, the player stays where it is. */
        playingFragmentId: String? = null,
        savedAudioFile: String? = null,
    ): Long? {
        val normalizedHref = chapterHref.removeFragment().toString()

        // Load clips for this chapter using lazy loading
        val smilClips = smilLoadingManager.getClipsForChapter(normalizedHref)

        val allChapterClips = convertSmilClipsToMediaOverlayClips(smilClips)

        if (allChapterClips.isEmpty()) {
            val nextChapterWithAudio = smilLoadingManager.findNextChapterWithAudio(normalizedHref)
            if (nextChapterWithAudio != null) {
                // The stored time names this chapter: it is no place in the next one, which is prepared from its own start.
                prepareChapterDuration(Url(nextChapterWithAudio)!!, null, targetFragmentId, playingFragmentId)
            }
            // Returned in this chapter's frame: with no audio its length is a known 0, so a stored time repairs to its start.
            return repairedNarrationPosition(initialPositionMs, 0L)
        }

        // Store ALL clips in the controller/service for fragment lookup.
        // This is important because chapters may span multiple audio files, and we need
        // to be able to find any sentence regardless of which audio file it's in.
        mediaPlaybackController.setChapterClips(this, allChapterClips)

        // Single-pass calculation: compute audioStartOffsets, audioDurations, audioFiles,
        // and find targetClip all in one iteration for better performance on slow devices.
        data class AudioStats(var minStart: Long = Long.MAX_VALUE, var maxEnd: Long = 0L)
        val audioStatsMap = mutableMapOf<Url, AudioStats>()
        for (clip in allChapterClips) {
            val startMs = (clip.startTime * SECONDS_TO_MS).toLong()
            val endMs = (clip.endTime * SECONDS_TO_MS).toLong()

            // Update min/max stats for this audio file
            val stats = audioStatsMap.getOrPut(clip.audioHref) { AudioStats() }
            if (startMs < stats.minStart) stats.minStart = startMs
            if (endMs > stats.maxEnd) stats.maxEnd = endMs

        }
        // The first match: a sentence across two audio files has a clip in each.
        val playingClip = firstClipForFragment(allChapterClips, playingFragmentId)
        var targetClip: MediaOverlayClip? = firstClipForFragment(allChapterClips, targetFragmentId)

        // Audio already playing in another chapter (a skip ran past its end) is no own move to keep.
        val keepPosition = playingClip != null
        if (keepPosition) targetClip = playingClip

        // Convert to final maps
        audioStartOffsets = audioStatsMap.mapValues { it.value.minStart }
        audioDurations = audioStatsMap.mapValues { it.value.maxEnd - it.value.minStart }
        val tracks = narrationTrackClips(allChapterClips)
        val audioFiles = tracks.map { it.first().audioHref }
        val windows = reusedNarrationWindows(tracks, audioFiles)

        // Determine which audio file to start at
        val savedHref = savedAudioHrefForWindows(savedAudioFile, windows)
        val targetAudioHref = targetClip?.audioHref ?: savedHref ?: audioFiles.firstOrNull()
        val initialStartOffset = audioStartOffsets[targetAudioHref] ?: 0L
        val savedFilePositionMs = initialPositionMs?.let { chapterToFileMs(it, initialStartOffset) }
        val targetTrackIndex = narrationTrackIndex(audioFiles, windows, targetAudioHref, targetClip, savedFilePositionMs)
            .coerceAtLeast(0)

        // Set duration, start offset, and audio href filter for the initial track
        val initialDuration = audioDurations[targetAudioHref]
        if (initialDuration != null && initialDuration > 0) {
            mediaPlaybackController.setTotalDuration(this, initialDuration)
        }
        mediaPlaybackController.setChapterStartOffset(this, initialStartOffset)
        if (targetAudioHref != null) {
            mediaPlaybackController.setCurrentAudioHref(this, targetAudioHref)
        }

        // The chapter's real length for judging a stored position: to the next chapter's start in the file, else the file's end,
        // not only to its last clip (audio after the last clip is part of the chapter).
        val repairDurationMs: Long? = if (initialPositionMs == null) null else {
            val lastEnd = audioStatsMap[targetAudioHref]?.maxEnd ?: 0L
            val openVisit = windows.getOrNull(targetTrackIndex)?.let { it.endMs == null } == true
            val nextStart = if (openVisit) null else nextChapterStartInFile(normalizedHref, targetAudioHref)
            // The loaded file's duration, else the publication's metadata for the file; neither known leaves the end unknown.
            val fileDuration = exoPlayer?.let { player ->
                player.narrationFileEndMs()?.takeIf {
                    it > 0 && currentAudioHref == targetAudioHref && player.currentMediaItemIndex == targetTrackIndex
                }
            } ?: targetAudioHref?.let { publication.linkWithHref(it)?.duration }?.let { (it * SECONDS_TO_MS).toLong() }
            narrationChapterEndMs(lastEnd, nextStart, fileDuration)?.minus(initialStartOffset)
        }
        val repairedChapterMs = repairedNarrationPosition(initialPositionMs, repairDurationMs)

        // Determine the position to seek to within the target track
        // Narration's own move stays where the player is, also when the playlist is rebuilt.
        // Stored chapter time moves into the file; none, or one outside its chapter, starts the chapter (QA-BUG-0107).
        val positionToSeek = chapterPrepareSeek(
            playingNowMs = exoPlayer?.narrationFilePositionMs()?.takeIf { keepPosition },
            sentenceStartMs = targetClip?.let { (it.startTime * SECONDS_TO_MS).toLong() },
            savedMs = initialPositionMs,
            lengthMs = repairDurationMs,
            chapterStartInFileMs = initialStartOffset,
        )

        // Check if we need to rebuild the playlist
        val needsNewPlaylist = playlistNeedsRebuild(
            cachedAudioHrefs = playlistAudioHrefs,
            chapterAudioHrefs = audioFiles,
            cachedTrackIndexes = audioHrefToTrackIndex,
            playlistBelongsToCurrentPlayer = playlistBelongsToCurrentPlayer,
        ) || playlistWindows != windows || exoPlayer?.currentMediaItemIndex != targetTrackIndex

        if (needsNewPlaylist) {
            preparePlaylist(audioFiles, targetTrackIndex, positionToSeek, tracks, windows)
        } else {
            // Same playlist and track: seek there, 0 included (not when narration's own skip moved the page)
            samePlaylistSeek(positionToSeek, keepPosition)?.let { seekMs ->
                exoPlayer?.let { player -> seekChapter(player, player.currentMediaItemIndex, seekMs, initialStartOffset) }
                updatePositionUnlessChecking()
            }
        }

        // Track the current chapter for navigation from notifications/Android Auto
        currentChapterHref = normalizedHref

        // Prefetch next chapter in background
        smilLoadingManager.prefetchNextChapter(normalizedHref)
        return repairedChapterMs
    }

    /** Where the chapter after [normalizedHref] starts in [audioHref], when it shares that file. */
    private suspend fun nextChapterStartInFile(normalizedHref: String, audioHref: Url?): Long? {
        val next = smilLoadingManager.findNextChapterWithAudio(normalizedHref) ?: return null
        val clips = convertSmilClipsToMediaOverlayClips(smilLoadingManager.getClipsForChapter(next))
        return clips.filter { it.audioHref == audioHref }.minOfOrNull { (it.startTime * SECONDS_TO_MS).toLong() }
    }

    fun release() {
        // Cancel the scope to stop any in-flight coroutines
        playerScope.cancel()

        // Read before the close gives the service up: ours, or held by another playback or reader.
        val heldByOther = mediaPlaybackController.serviceHeldByOther(this)

        // The book closes: its chapter offset and pending seek must not reach a later audiobook, read-aloud or book;
        // our listener leaves the service's player (it is the service's, so it is not released here).
        mediaPlaybackController.narrationBookClosed(this, trackTransitionListener)
        fileEndHold.clear()

        // Release media session manager (no longer releases MediaSession - service owns it)
        mediaSessionManager.release()

        // A loaded session remains available in the mini player when paused.
        val retainPlayback = mediaPlaybackController.isBookLoaded(epubPublication.bookUuid) &&
            mediaPlaybackController.canResumePlayback()
        if (heldByOther) {
            Log.d(TAG, "release: keeping service running (another playback holds it)")
        } else if (!retainPlayback) {
            Log.d(TAG, "release: stopping service (playback not active)")
            foregroundServiceController.stopService()
            // With no service there is no onServiceDestroyed to clear what setBookInfo published.
            mediaPlaybackController.clearIdleBook(epubPublication.bookUuid)
        } else {
            Log.d(TAG, "release: keeping service running (playback loaded)")
        }

        smilLoadingManager.release()
    }

    /**
     * Prepares playback for a specific chapter.
     * Uses lazy loading to parse SMIL files on-demand.
     *
     * If preparation fails (exception, no clips, no audio), the foreground service
     * is stopped and playback state is reset to prevent zombie notifications.
     *
     * @param chapterHref The href of the chapter to prepare
     * @param initialFragmentId Optional fragment ID to start from
     * @param initialProgression Optional text progression (0.0 to 1.0) to estimate audio position
     * @param initialPositionMs Optional initial position to seek to after audio is ready
     *                          (used if fragment ID and progression are not provided or not found)
     */
    private suspend fun prepareChapter(
        chapterHref: Url,
        initialFragmentId: String? = null,
        initialProgression: Double? = null,
        initialPositionMs: Long? = null,
        ticket: Long,
        savedAudioFile: String? = null,
    ) {
        Log.d(TAG, "prepareChapter: $chapterHref, fragmentId=$initialFragmentId")
        try {
            val success = prepareChapterAsync(
                chapterHref,
                initialFragmentId,
                initialProgression,
                initialPositionMs,
                ticket,
                savedAudioFile,
            )
            Log.d(TAG, "prepareChapter: prepareChapterAsync returned success=$success")
            if (!success && mediaPlaybackController.mayStart(ticket, this)) {
                // No playable content - emit completion to skip to next chapter
                Log.w(TAG, "prepareChapter: no playable content, handling failure")
                handlePreparationFailure(
                    reason = "Chapter preparation returned no playable content",
                    emitCompletion = true,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!mediaPlaybackController.mayStart(ticket, this)) return
            Log.e(TAG, "prepareChapter: exception", e)
            analytics.logException(e, DiagnosticContext(screen = "reader", operation = "prepare_chapter", outcome = "failed"))
            handlePreparationFailure("Exception during chapter preparation: ${e.message}")
        }
    }

    /**
     * Handles preparation failure by stopping the foreground service and resetting state.
     * This prevents zombie notifications when SMIL parsing fails, audio is missing, etc.
     *
     * @param reason Description of why preparation failed
     * @param emitCompletion If true, emits a chapter completion event to skip to next chapter
     */
    private fun handlePreparationFailure(reason: String, emitCompletion: Boolean = false) {
        mediaPlaybackController.setPlayingState(this, false)
        mediaPlaybackController.setPlaybackState(this, PlaybackState.ERROR)
        foregroundServiceController.stopService()

        if (emitCompletion) {
            // Emit completion event so coordinator can skip to next chapter
            mediaPlaybackController.emitChapterCompleted(this)
        }
    }

    /**
     * Async implementation of chapter preparation with lazy SMIL loading.
     * Uses playlist approach to load ALL audio files for the chapter.
     *
     * @return false only when the current start finds no playable content
     */
    private suspend fun prepareChapterAsync(
        chapterHref: Url,
        initialFragmentId: String?,
        initialProgression: Double?,
        initialPositionMs: Long?,
        ticket: Long,
        savedAudioFile: String? = null,
    ): Boolean {
        if (!mediaPlaybackController.mayStart(ticket, this)) return true
        val totalStartTime = System.currentTimeMillis()
        val normalizedHref = chapterHref.removeFragment().toString()

        // Load clips for this chapter using lazy loading
        val smilClips = smilLoadingManager.getClipsForChapter(normalizedHref)
        if (!mediaPlaybackController.mayStart(ticket, this)) return true

        // Convert SmilClip to MediaOverlayClip
        val allChapterClips = convertSmilClipsToMediaOverlayClips(smilClips)

        if (allChapterClips.isEmpty()) {
            return false
        }

        // Only update clips if they're different from what's already stored.
        // This prevents resetting position when prepareChapterAsync is called after
        // prepareChapterDuration has already set up the clips and position.
        val existingClips = mediaPlaybackController.getChapterClips()
        val clipsAlreadySet = existingClips.size == allChapterClips.size &&
            existingClips.firstOrNull()?.fragmentId == allChapterClips.firstOrNull()?.fragmentId

        val clipsWereUpdated = !clipsAlreadySet
        if (clipsWereUpdated) {
            mediaPlaybackController.setChapterClips(this, allChapterClips)
        }

        // Single-pass calculation: compute audioStartOffsets, audioDurations, audioFiles,
        // and find targetClip all in one iteration for better performance on slow devices.
        val singlePassStartTime = System.currentTimeMillis()
        data class AudioStats(var minStart: Long = Long.MAX_VALUE, var maxEnd: Long = 0L)
        val audioStatsMap = mutableMapOf<Url, AudioStats>()

        for (clip in allChapterClips) {
            val startMs = (clip.startTime * SECONDS_TO_MS).toLong()
            val endMs = (clip.endTime * SECONDS_TO_MS).toLong()

            // Update min/max stats for this audio file
            val stats = audioStatsMap.getOrPut(clip.audioHref) { AudioStats() }
            if (startMs < stats.minStart) stats.minStart = startMs
            if (endMs > stats.maxEnd) stats.maxEnd = endMs

        }
        val targetClip = firstClipForFragment(allChapterClips, initialFragmentId)

        // Convert to final maps
        audioStartOffsets = audioStatsMap.mapValues { it.value.minStart }
        audioDurations = audioStatsMap.mapValues { it.value.maxEnd - it.value.minStart }
        val tracks = narrationTrackClips(allChapterClips)
        val audioFiles = tracks.map { it.first().audioHref }
        val windows = reusedNarrationWindows(tracks, audioFiles)

        // Determine which audio file to start at:
        // 1. If initialFragmentId is provided, use the audio file containing that fragment
        // 2. If we already have a currentAudioHref (from previous switchAudioFileIfNeeded), keep using it
        // 3. Otherwise, default to the first audio file
        val savedHref = savedAudioHrefForWindows(savedAudioFile, windows)
        val targetAudioHref = targetClip?.audioHref
            ?: savedHref
            ?: currentAudioHref?.takeIf { it in audioStatsMap }
            ?: audioFiles.firstOrNull()
            ?: return false
        val targetTrackIndex = narrationTrackIndex(audioFiles, windows, targetAudioHref, targetClip, initialPositionMs)
            .coerceAtLeast(0)

        // Only update duration if we're changing tracks or don't have a duration set
        val currentDuration = mediaPlaybackController.totalDuration.value
        val targetDuration = audioDurations[targetAudioHref]
        if (targetDuration != null && targetDuration > 0 && currentDuration != targetDuration) {
            mediaPlaybackController.setTotalDuration(this, targetDuration)
        }

        // Update metadata with chapter title for notification display
        val chapterTitle = getChapterTitle(chapterHref)
        mediaSessionManager.updateMetadata(this, bookTitle, chapterTitle)

        // Stop can unprepare or clear a queue without replacing its ExoPlayer.
        val hasPreparedPlaylist = exoPlayer?.let { player ->
            player.playbackState != Player.STATE_IDLE && player.mediaItemCount == playlistAudioHrefs.size
        } == true
        val needsNewPlaylist = playlistNeedsRebuild(
            cachedAudioHrefs = playlistAudioHrefs,
            chapterAudioHrefs = audioFiles,
            cachedTrackIndexes = audioHrefToTrackIndex,
            playlistBelongsToCurrentPlayer = playlistBelongsToCurrentPlayer && hasPreparedPlaylist,
        ) || playlistWindows != windows

        if (needsNewPlaylist) {
            // Need to build a new playlist - calculate position to seek to
            val positionToSeek = newPlaylistStart(
                initialPositionMs,
                targetClip?.let { (it.startTime * SECONDS_TO_MS).toLong() },
                mediaPlaybackController.findPositionForFragment(initialFragmentId),
                mediaPlaybackController.findPositionForProgression(initialProgression),
                audioStartOffsets[targetAudioHref] ?: 0L,
            )
            preparePlaylist(audioFiles, targetTrackIndex, positionToSeek, tracks, windows)
            val newStartOffset = audioStartOffsets[targetAudioHref] ?: 0L
            mediaPlaybackController.setChapterStartOffset(this, newStartOffset)
            updatePositionUnlessChecking()
        } else {
            // Playlist already set up: always to the chapter's track and place, with its length, offset and clip filter.
            // A skip from the notification or Android Auto knows no place; on the same track it used to leave the audio
            // (and the offset) in the old chapter of a shared file (item a, QA-BUG-0107).
            val player = exoPlayer ?: return false
            val expectedTrackIndex = targetTrackIndex
            val chapterStartInFile = audioStartOffsets[targetAudioHref] ?: 0L
            val known = initialPositionMs
                ?: targetClip?.let { (it.startTime * SECONDS_TO_MS).toLong() }
                ?: mediaPlaybackController.findPositionForProgression(initialProgression)
            val newDuration = audioDurations[targetAudioHref]
            if (newDuration != null && newDuration > 0) {
                mediaPlaybackController.setTotalDuration(this, newDuration)
            }
            mediaPlaybackController.setChapterStartOffset(this, chapterStartInFile)
            mediaPlaybackController.setCurrentAudioHref(this, targetAudioHref)
            // The notification reads the item's metadata, built once with the first chapter's title (QA-BUG-0255).
            itemsNeedingMetadata(List(player.mediaItemCount, player::getMediaItemAt), mediaSessionManager.buildCurrentMetadata())
                .forEach { (index, item) -> player.replaceMediaItem(index, item) }
            seekChapter(player, expectedTrackIndex, loadedPlaylistSeek(known, chapterStartInFile), chapterStartInFile)
            updatePositionUnlessChecking()
            currentAudioHref = targetAudioHref
        }

        // If clips were updated (new chapter), ensure audio href filter is set
        // This handles the case where we reused the playlist and same track
        if (clipsWereUpdated) {
            mediaPlaybackController.setCurrentAudioHref(this, targetAudioHref)
        }

        // Set playWhenReady AFTER all seeking/preparation is done.
        // This ensures playback starts from the correct position without flickering.
        // A start that went stale while the chapter loaded (its Listen was cancelled, another playback began) stays silent (QA-BUG-1070).
        if (!mediaPlaybackController.mayStart(ticket, this)) return true
        mediaPlaybackController.playPreparedNarration(this, ticket)

        // Track the current chapter for navigation from notifications/Android Auto
        currentChapterHref = normalizedHref

        // Prefetch next chapter in background
        smilLoadingManager.prefetchNextChapter(normalizedHref)
        return true
    }

    /**
     * Prepares ExoPlayer with a playlist containing all audio files for the chapter.
     *
     * This enables seamless switching between audio files using seekTo(trackIndex, positionMs)
     * instead of re-preparing the player. ExoPlayer only buffers the current track,
     * so this doesn't increase memory usage or loading time.
     *
     * @param audioHrefs Ordered list of audio file hrefs for this chapter
     * @param initialTrackIndex The track index to start at
     * @param initialPositionMs The position within the initial track to start at
     */
    private fun preparePlaylist(
        audioHrefs: List<Url>,
        initialTrackIndex: Int,
        initialPositionMs: Long,
        trackClips: List<List<MediaOverlayClip>> = emptyList(),
        windows: List<NarrationWindow> = emptyList(),
    ) {
        Log.d(TAG, "preparePlaylist: audioHrefs=${audioHrefs.size}, initialTrack=$initialTrackIndex, initialPos=$initialPositionMs")
        if (audioHrefs.isEmpty()) {
            Log.w(TAG, "preparePlaylist: audioHrefs is EMPTY, returning")
            return
        }

        // Build MediaItems for all audio files
        val mediaSources = audioHrefs.mapIndexed { index, audioHref ->
            val audioUrl = publication.baseUrl?.resolve(audioHref)?.toString()
                ?: audioHref.toString()

            val window = windows.getOrNull(index)
            val mediaItem = MediaItem.Builder()
                .setUri(audioUrl)
                .setMediaMetadata(mediaSessionManager.buildCurrentMetadata())
                .apply { window?.let(::setTag) }
                .build()

            val source = ProgressiveMediaSource.Factory(dataSourceFactory).createMediaSource(mediaItem)
            window.clip(source)
        }

        // Set playlist and seek to initial position
        val player = exoPlayer
        Log.d(TAG, "preparePlaylist: exoPlayer=$player")
        if (player == null) {
            Log.e(TAG, "preparePlaylist: exoPlayer is NULL, cannot prepare!")
            return
        }
        Log.d(TAG, "preparePlaylist: calling setMediaSources with ${mediaSources.size} sources")
        // The file's length is unknown until it loads: a stored start past it is checked then (item b).
        val initialWindow = windows.getOrNull(initialTrackIndex)
        val positionInItem = initialWindow.positionInItem(initialPositionMs)
        val startInFile = audioStartOffsets[audioHrefs[initialTrackIndex]] ?: 0L
        holdForFileEnd(initialTrackIndex, positionInItem, initialWindow.positionInItem(startInFile))
        // A source refresh can notify listeners synchronously during setMediaSources.
        playlistWindows = windows
        player.setMediaSources(mediaSources, initialTrackIndex, positionInItem)
        Log.d(TAG, "preparePlaylist: calling player.prepare()")
        player.prepare()
        Log.d(TAG, "preparePlaylist: player.prepare() called, playbackState=${player.playbackState}, mediaItemCount=${player.mediaItemCount}")

        // Update tracking
        playlistAudioHrefs = audioHrefs
        playlistPlayer = WeakReference(player)
        audioHrefToTrackIndex = buildMap {
            audioHrefs.forEachIndexed { index, href -> if (href !in this) put(href, index) }
        }
        currentAudioHref = audioHrefs.getOrNull(initialTrackIndex)

        // Update controller's clip filter for the new audio file
        currentAudioHref?.let { mediaPlaybackController.setCurrentAudioHref(this, it) }

        // Schedule clip callbacks for text highlighting
        scheduleClipsForAllTracks(trackClips)
        Log.d(TAG, "preparePlaylist: completed")
    }

    /**
     * Schedules PlayerMessage callbacks for all tracks in the playlist.
     * This enables CLIP_CHANGED broadcasts when playback reaches clip boundaries,
     * allowing text highlighting to work even when the UI reconnects after being destroyed.
     */
    private fun scheduleClipsForAllTracks(trackClips: List<List<MediaOverlayClip>>) {
        if (trackClips.isEmpty()) return

        // Clear any previously scheduled clips
        mediaPlaybackController.clearScheduledClips(this)

        trackClips.forEachIndexed { trackIndex, clips ->
            val schedulableClips = clips.map { clip ->
                SchedulableClip(
                    fragmentId = clip.fragmentId,
                    textHref = clip.textHref.toString(),
                    startTimeMs = (clip.startTime * SECONDS_TO_MS).toLong(),
                    endTimeMs = (clip.endTime * SECONDS_TO_MS).toLong(),
                )
            }
            mediaPlaybackController.scheduleClipsForTrack(this, trackIndex, schedulableClips)
        }
    }

    /**
     * Switches to a different audio file in the playlist.
     * Uses seekTo(trackIndex, positionMs) for seamless switching without re-preparing.
     *
     * @param clip The target clip, which identifies its run even when the file is used again
     * @param positionMs The position to seek to in the target audio file
     */
    fun switchAudioFileIfNeeded(clip: MediaOverlayClip, positionMs: Long) {
        val audioHref = clip.audioHref
        val trackIndex = narrationTrackIndex(playlistAudioHrefs, playlistWindows, audioHref, clip)
        val player = exoPlayer
        if (trackIndex >= 0 && player?.currentMediaItemIndex == trackIndex) {
            player.seekTo(playlistWindows.getOrNull(trackIndex).positionInItem(positionMs))
        } else if (trackIndex >= 0) {
            // Audio file is in current playlist - use seekTo for seamless switch
            currentAudioHref = audioHref

            // Update duration, start offset, and audio href filter for the new audio file
            val durationMs = audioDurations[audioHref]
            if (durationMs != null && durationMs > 0) {
                mediaPlaybackController.setTotalDuration(this, durationMs)
            }
            val startOffset = audioStartOffsets[audioHref] ?: 0L
            mediaPlaybackController.setChapterStartOffset(this, startOffset)
            mediaPlaybackController.setCurrentAudioHref(this, audioHref)

            // Seamless track switch using ExoPlayer's playlist capability
            player?.seekTo(trackIndex, playlistWindows.getOrNull(trackIndex).positionInItem(positionMs))
        } else {
            // Audio file not in playlist (shouldn't happen normally)
            preparePlaylist(listOf(audioHref), 0, positionMs)
        }
    }

    /** Seeks [player] to [startMs] in [track], repaired to the chapter's start if it lies past the file's end (item b). */
    private fun seekChapter(player: ExoPlayer, track: Int, startMs: Long, chapterStartInFileMs: Long) {
        val window = playlistWindows.getOrNull(track)
        val positionInItem = window.positionInItem(startMs)
        holdForFileEnd(track, positionInItem, window.positionInItem(chapterStartInFileMs))
        seekToHeldStart(player, fileEndHold, track, positionInItem)
        repairStartPastFileEnd(player)
    }

    /**
     * The service's position and sentence, unless a start still waits for its file's length: at a start past the file's end
     * the service would find no sentence there and end the chapter (checkChapterExceeded) before the repair (item b, seen on
     * the Samsung in round 4). The repair updates them once it has run.
     */
    private fun updatePositionUnlessChecking() {
        if (!fileEndHold.holding) mediaPlaybackController.forceUpdatePosition(this)
    }

    /** Holds position updates for a start until its file's length is known, at most [FILE_END_WAIT_MS] (round 5). */
    private fun holdForFileEnd(track: Int, startMs: Long, chapterStartInFileMs: Long) {
        val id = fileEndHold.arm(track, startMs, chapterStartInFileMs)
        playerScope.launch {
            delay(FILE_END_WAIT_MS)
            if (fileEndHold.waitRanOut(id)) {
                Log.w(TAG, "holdForFileEnd: no file length after $FILE_END_WAIT_MS ms, position updates resume")
                mediaPlaybackController.forceUpdatePosition(this@MediaOverlayPlayer)
            }
        }
    }

    /**
     * Once the length of the file a start was checked against is known: a start at or past its end (a stored time past a
     * chapter's end, one file per chapter) moves to the chapter's own start, before the player ends there and hands over
     * to the next chapter (item b). The service ignores the ENDED this seek overtakes.
     */
    private fun repairStartPastFileEnd(player: ExoPlayer) {
        // Also after the hold's wait ran out: a late length still repairs (round 6).
        if (!fileEndHold.repairArmed) return
        fileEndHold.lengthKnown(player.currentMediaItemIndex, player.duration.takeIf { it != C.TIME_UNSET })
            ?.let { (track, startMs) ->
                Log.d(TAG, "repairStartPastFileEnd: start past the file's end ${player.duration}, starting at $startMs")
                player.seekTo(track, startMs)
            }
        if (!fileEndHold.holding) mediaPlaybackController.forceUpdatePosition(this)
    }

    /** The file hint is needed only if the playlist splits a reused file into multiple items. */
    internal fun reusedNarrationFileAt(chapterHref: String, chapterPositionMs: Long): String? {
        if (chapterHref.substringBefore('#') != currentChapterHref) return null
        val window = exoPlayer?.currentNarrationWindow() ?: return null
        val filePosition = chapterToFileMs(chapterPositionMs, audioStartOffsets[window.audioHref] ?: 0L)
        return window.audioHref.toString().takeIf { window.contains(filePosition) }
    }

    /**
     * Gets the currently loaded audio file href.
     */
    fun getCurrentAudioHref(): Url? = currentAudioHref

    /**
     * Converts SmilClip (from shared parser) to MediaOverlayClip (Android-specific).
     *
     * SmilClip contains string references that are already resolved to absolute paths
     * (relative to publication root) by SmilLoadingManager.parseSmilFile().
     * This method parses them as Readium Url objects and extracts fragment IDs.
     *
     * @param smilClips The clips from the shared parser with resolved paths
     * @return List of MediaOverlayClip with Readium Url objects
     */
    private fun convertSmilClipsToMediaOverlayClips(
        smilClips: List<SmilClip>,
    ): List<MediaOverlayClip> {
        return smilClips.mapNotNull { raw ->
            try {
                // Paths are already resolved to absolute paths in SmilLoadingManager.parseSmilFile()
                // so we just need to parse them as URLs and extract fragment IDs
                val textUrl = Url(raw.textSrc) ?: return@mapNotNull null
                val fragmentId = textUrl.fragment

                val audioUrl = Url(raw.audioSrc) ?: return@mapNotNull null

                MediaOverlayClip(
                    textHref = textUrl.removeFragment(),
                    fragmentId = fragmentId,
                    audioHref = audioUrl.removeFragment(),
                    startTime = raw.clipBegin,
                    endTime = raw.clipEnd,
                )
            } catch (e: Exception) {
                analytics.logException(e, DiagnosticContext(screen = "reader", operation = "convert_clip", outcome = "failed"))
                null
            }
        }
    }

    /**
     * Gets the chapter title from the publication's reading order or table of contents.
     *
     * First tries to find the chapter in the reading order by matching the href.
     * Falls back to the table of contents if not found in reading order.
     *
     * @param chapterHref The href of the chapter
     * @return The chapter title, or null if not found
     */
    private fun getChapterTitle(chapterHref: Url): String? {
        val normalizedHref = chapterHref.removeFragment().toString()

        // Try reading order first (most common case)
        val readingOrderTitle = publication.readingOrder.find { link ->
            link.href.toString().substringBefore('#') == normalizedHref
        }?.title

        if (readingOrderTitle != null) {
            return readingOrderTitle
        }

        // Fall back to table of contents (may have more descriptive titles)
        return findTitleInToc(publication.tableOfContents, normalizedHref)
    }

    /**
     * Recursively searches the table of contents for a matching href.
     */
    private fun findTitleInToc(
        links: List<org.readium.r2.shared.publication.Link>,
        normalizedHref: String,
    ): String? {
        for (link in links) {
            if (link.href.toString().substringBefore('#') == normalizedHref) {
                return link.title
            }
            // Search children recursively
            val childTitle = findTitleInToc(link.children, normalizedHref)
            if (childTitle != null) {
                return childTitle
            }
        }
        return null
    }
}

/** Where a new playlist starts: the first position known, else the chapter's own start in its file, never file 0 (QA-BUG-0107). */
internal fun newPlaylistStart(initialMs: Long?, clipStartMs: Long?, fragmentMs: Long?, progressionMs: Long?, chapterStartInFileMs: Long): Long =
    initialMs ?: clipStartMs ?: fragmentMs ?: progressionMs ?: chapterStartInFileMs

/**
 * Where a chapter change on an already loaded playlist seeks in the chapter's track: the first place known, else the chapter's
 * own start in its file. Always a seek: a skip from the notification or Android Auto knows no place, and without it the audio
 * stayed in the old chapter of a shared file (item a, QA-BUG-0107).
 */
internal fun loadedPlaylistSeek(knownStartMs: Long?, chapterStartInFileMs: Long): Long = knownStartMs ?: chapterStartInFileMs
