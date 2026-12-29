package com.retro99.reader.ui.playback

import com.retro99.reader.ui.reader.fileToChapterMs

import com.retro99.reader.ui.reader.chapterToFileMs
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionError
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionCommands
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.github.michaelbull.result.onFailure
import com.retro99.base.deeplink.DeepLinkUriBuilder
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.ProductUsage
import com.retro99.analytics.api.UsageSession
import com.retro99.analytics.api.UsageMode
import com.retro99.analytics.api.UsageEndReason
import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.audiobook.skipAudiobookTrack
import com.retro99.reader.ui.media.MediaOverlayClip
import com.retro99.reader.ui.media.currentNarrationWindow
import com.retro99.reader.ui.media.narrationFilePositionMs
import com.retro99.reader.ui.media.positionInItem
import com.retro99.reader.ui.media.smil.SmilClipRepository
import com.retro99.reader.ui.model.AudioLocatorState
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.PlaybackState
import com.retro99.preferences.api.PreferencesKey
import com.retro99.user.api.UserRegistry
import com.retro99.reader.domain.queue.QueuedAudiobook
import com.retro99.reader.domain.usecase.ObserveDownloadedAudioBooksUseCase
import com.retro99.reader.ui.audiobook.AndroidAudiobookPlaybackHost
import com.retro99.reader.ui.audiobook.AudiobookQueueStarter
import com.retro99.reader.ui.audiobook.StartResult
import com.retro99.reader.ui.playback.auto.CarReadAloudFactory
import com.retro99.reader.ui.playback.auto.CarReadAloudVoiceUnavailable
import com.retro99.reader.ui.playback.auto.CarSpeechTransport
import org.jetbrains.compose.resources.getString
import resources.translations.Res
import resources.translations.car_offline_voice_unavailable
import resources.translations.reader_tts_playback_failed
import com.retro99.reader.ui.playback.auto.AutoCoverArt
import com.retro99.reader.ui.playback.auto.AutoBookExcerpt
import com.retro99.reader.ui.playback.auto.AutoMediaBrowser
import com.retro99.reader.ui.playback.auto.AutoMediaIds
import com.retro99.reader.ui.playback.auto.HeadlessPlaybackSession
import com.retro99.reader.ui.playback.auto.HeadlessSessionFactory
import com.retro99.reader.ui.tts.TtsChapterTimeline
import com.retro99.statistics.domain.OpenReadingSession
import com.retro99.reader.ui.audiobook.ExoAudiobookTrackPlayer
import com.retro99.reader.ui.audiobook.audiobookListeningTracker
import com.retro99.epub.api.NarrationClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.guava.future
import org.koin.android.ext.android.inject
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType

private val CAR_COVER_PATH = Regex("/auto_covers/[0-9a-f]{64}\\.jpg")
private const val TAG = "čič123"

/**
 * Foreground service for audio playback with MediaLibrarySession support.
 *
 * This service owns:
 * - ExoPlayer instance (survives ReaderScope destruction)
 * - MediaLibrarySession (for Android Auto browsing support)
 * - Clip scheduling and CLIP_CHANGED broadcasts
 *
 * The service is started when audio playback begins and stopped when playback ends.
 * Media3's MediaLibraryService automatically handles notification creation and updates.
 *
 * Architecture: Service-centric model following Storyteller's pattern.
 * The service is completely self-sufficient and doesn't depend on ReaderScope components.
 */
@OptIn(UnstableApi::class)
class MediaPlaybackService : MediaLibraryService() {

    private enum class PlaybackContentType {
        MEDIA_OVERLAY,
        TTS,
    }

    private val controller: MediaPlaybackController by inject()
    private val clipRepository: SmilClipRepository by inject()
    private val downloadedAudioBooks: ObserveDownloadedAudioBooksUseCase by inject()
    private val readAloudFactory: CarReadAloudFactory by inject()
    private val carSpeech by lazy {
        CarSpeechTransport(serviceScope) { error ->
            Log.w("ParrotAuto", "Car reading voice could not start", error)
            mediaSession?.sendError(readAloudError(error is CarReadAloudVoiceUnavailable))
        }
    }
    private val autoMediaBrowser by lazy {
        AutoMediaBrowser(downloadedAudioBooks, serviceScope, AutoCoverArt(this)::uri,
            readAloudFactory::isAvailable, readAloudFactory.availabilityChanges) { parent, count ->
            mediaSession?.notifyChildrenChanged(parent, count, null)
        }
    }
    private val audiobookStarter: AudiobookQueueStarter by inject()
    private val audiobookHost: AndroidAudiobookPlaybackHost by inject()
    private val headlessSessionFactory: HeadlessSessionFactory by inject()
    private val openReadingSession: OpenReadingSession by inject()
    private val analytics: Analytics by inject()
    private val productUsage: ProductUsage by inject()
    private val audioExtrasSettings: AudioExtrasSettings by inject()
    private val preferences: com.retro99.preferences.api.Preferences by inject()
    private val userRegistry: UserRegistry by inject()
    private fun carLastSelectionKey() = PreferencesKey.CarLastSelection(userRegistry.getActiveProfileIdOrDefault())
    private var audioExtras: AudioExtrasAttachment? = null
    private var audiobookUsage: UsageSession? = null
    // Lazy: serviceScope is declared below.
    private val audiobookStatistics by lazy {
        audiobookListeningTracker(openReadingSession, serviceScope) { player?.let(::ExoAudiobookTrackPlayer) }
    }

    // Service owns these - they survive ReaderScope destruction
    private var player: ExoPlayer? = null
    private var sessionPlayer: TtsSessionPlayer? = null
    private var mediaSession: MediaLibrarySession? = null

    // Active headless playback session (for Android Auto playback without phone app)
    private var activeHeadlessSession: HeadlessPlaybackSession? = null
    private var carPreparation: ListenableFuture<*>? = null

    // Clip scheduling for text highlighting
    private val clipScheduler = ClipScheduler { clip ->
        notifyClipChanged(clip.fragmentId, clip.textHref, clip.startTimeMs / 1000.0, clip.endTimeMs / 1000.0)
    }

    private val handler = Handler(Looper.getMainLooper())

    // Metadata for notification display
    private var bookTitle: String = "Reading Aloud"
    private var chapterTitle: String? = null
    private var coverArtwork: ByteArray? = null
    private var playbackContentType = PlaybackContentType.MEDIA_OVERLAY
    private var ttsSessionTimeline: TtsSessionTimeline? = null

    // Read-aloud session state from the engine (D2, D3): a wait is running and not audible.
    private var ttsState = TtsSessionState()
    private val waitWakeLock: PowerManager.WakeLock by lazy {
        (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Parrot:ReadAloudWait")
            .apply { setReferenceCounted(false) }
    }

    // Book identification for deep link navigation
    private var serverId: String? = null
    private var bookUuid: String? = null
    private var bookType: BookType? = null

    // Track connected Android Auto controllers for URI permission granting
    private val automotiveControllers = mutableSetOf<String>()
    private val carCoverGrants = mutableMapOf<String, MutableSet<Uri>>()

    // ==================== Service-Owned State Flows ====================
    // These flows are the source of truth for playback state, surviving ReaderScope destruction

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _playbackState = MutableStateFlow(PlaybackState.STOPPED)
    val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    private val _totalDuration = MutableStateFlow<Long?>(null)
    val totalDuration: StateFlow<Long?> = _totalDuration.asStateFlow()

    private val _isPlayerReady = MutableStateFlow(false)
    val isPlayerReady: StateFlow<Boolean> = _isPlayerReady.asStateFlow()

    private val _chapterAudioCompleted = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val chapterAudioCompleted: Flow<Unit> = _chapterAudioCompleted.asSharedFlow()

    // ==================== Position Tracking (from LocatorTracker) ====================

    private val _currentPosition = MutableStateFlow(0L)
    val currentPosition: StateFlow<Long> = _currentPosition.asStateFlow()

    private val _chapterStartOffset = MutableStateFlow(0L)

    /** The chapter's start in its audio file that positions are normalized by. */
    val chapterStartOffsetMs: Long get() = _chapterStartOffset.value

    val normalizedPosition: StateFlow<Long> = combine(
        _currentPosition,
        _chapterStartOffset
    ) { rawPosition, offset ->
        fileToChapterMs(rawPosition, offset)
    }.stateIn(serviceScope, SharingStarted.Eagerly, 0L)

    // Current chapter's clips
    private var currentChapterClips: List<MediaOverlayClip> = emptyList()
    private var currentAudioHref: Url? = null
    private var currentAudioFileClips: List<MediaOverlayClip> = emptyList()
    private var hasNotifiedChapterExceeded = false

    // Position update job
    private var positionUpdateJob: Job? = null

    // ==================== Locator Tracking ====================

    private data class LocatorWithClip(
        val locator: Locator,
        val clip: MediaOverlayClip,
    )

    private val _currentLocatorWithClip = MutableStateFlow<LocatorWithClip?>(null)

    val currentLocator: StateFlow<AudioLocatorState?> = _currentLocatorWithClip.asStateFlow()
        .map { locatorWithClip ->
            if (locatorWithClip == null) return@map null
            val locator = locatorWithClip.locator
            val clip = locatorWithClip.clip
            val durationMs = ((clip.endTime - clip.startTime) * SECONDS_TO_MS).toLong()
            AudioLocatorState(
                locator = LocatorState(
                    href = locator.href.toString(),
                    type = locator.mediaType.toString(),
                    title = locator.title,
                    progression = locator.locations.progression,
                    position = locator.locations.position,
                    totalProgression = locator.locations.totalProgression,
                    fragments = locator.locations.fragments,
                ),
                sentenceDurationMs = durationMs,
            )
        }.stateIn(
            scope = serviceScope,
            started = SharingStarted.Eagerly,
            initialValue = null,
        )

    // Callback for when chapter audio playback exceeds the clip range
    var onChapterClipsExceeded: (() -> Unit)? = null

    // ==================== Internal State ====================

    private var wasPlaying: Boolean = false
    private val stateLock = Any()

    private val taskRemovedTimeoutMs = 30 * 60 * 1000L // 30 minutes

    private val stopSelfRunnable = Runnable {
        val currentPlayer = player
        if (currentPlayer == null || !currentPlayer.isPlaying) {
            stopSelf()
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (mediaItem != null) {
                playbackContentType = if (mediaItem.mediaId.startsWith(TTS_MEDIA_ID_PREFIX)) {
                    PlaybackContentType.TTS
                } else {
                    ttsSessionTimeline = null
                    PlaybackContentType.MEDIA_OVERLAY
                }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            Log.d(TAG, "SERVICE onIsPlayingChanged: isPlaying=$isPlaying, clipsCount=${currentChapterClips.size}")
            _isPlaying.value = isPlaying
            audiobookStatistics.setPlaying(isPlaying)
            updateAudiobookUsage()
            if (!isPlaying && player?.playbackState == Player.STATE_READY && player?.playWhenReady == false) {
                audiobookUsage?.checkpoint(UsageEndReason.Paused)
            }
            synchronized(stateLock) {
                wasPlaying = isPlaying
            }
            if (isPlaying) {
                handler.removeCallbacks(stopSelfRunnable)
                startPositionUpdates()
            } else {
                stopPositionUpdates()
            }
        }

        override fun onPlaybackStateChanged(playerState: Int) {
            val stateName = when (playerState) {
                Player.STATE_IDLE -> "IDLE"
                Player.STATE_BUFFERING -> "BUFFERING"
                Player.STATE_READY -> "READY"
                Player.STATE_ENDED -> "ENDED"
                else -> "UNKNOWN($playerState)"
            }
            Log.d(TAG, "SERVICE onPlaybackStateChanged: state=$stateName, clipsCount=${currentChapterClips.size}")

            val p = player ?: return
            updatePlaybackStateInternal(playerState, p.isPlaying)
            _isPlayerReady.value = playerState == Player.STATE_READY
            updateAudiobookUsage()

            when (playerState) {
                Player.STATE_ENDED -> {
                    if (bookType == BookType.AUDIOBOOK) {
                        audiobookUsage?.checkpoint(UsageEndReason.Completed)
                        val localKey = "${serverId ?: return}:${bookUuid ?: return}"
                        productUsage.observeCompletion(localKey, completed = true, UsageMode.Audiobook)
                    }
                    _isPlaying.value = false
                    // Not an ENDED a seek already overtook (narration's start past its file's end, repaired when the
                    // file's length became known, item b): that chapter has not been played.
                    if (narrationChapterEndCounts(playbackContentType == PlaybackContentType.MEDIA_OVERLAY, p.playbackState)) {
                        _chapterAudioCompleted.tryEmit(Unit)
                    }
                }
                Player.STATE_READY -> {
                    val duration = p.duration
                    if (playbackContentType == PlaybackContentType.TTS) {
                        ttsSessionTimeline?.let { timeline ->
                            _totalDuration.value = timeline.chapterTimeline.durationMs
                        }
                    } else if (duration > 0 && _totalDuration.value == null) {
                        _totalDuration.value = duration
                    }
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            audiobookUsage?.update(null, productUsage.isAppForeground)
            audiobookUsage?.checkpoint(UsageEndReason.Error)
            Log.e(TAG, "SERVICE onPlayerError: ${error.errorCodeName}", error)
            _playbackState.value = PlaybackState.ERROR
            _isPlaying.value = false
            stopSelf()
        }
    }

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "onCreate() called")

        // Create ExoPlayer - this service owns it
        val playbackPlayer = newPlaybackPlayer(this)
        player = playbackPlayer

        playbackPlayer.addListener(playerListener)
        audioExtras = AudioExtrasAttachment(
            player = playbackPlayer,
            extras = audioExtrasSettings.state,
            scope = serviceScope,
            isAudiobook = { controller.currentPlayingBook?.bookType == BookType.AUDIOBOOK },
            preferences = preferences,
            bookKey = { controller.currentPlayingBook?.bookUuid },
        )
        Log.d(TAG, "ExoPlayer created: ${player != null}")

        val notificationPlayer = TtsSessionPlayer(
            player = playbackPlayer,
            timelineProvider = {
                if (playbackContentType == PlaybackContentType.TTS) {
                    ttsSessionTimeline
                } else {
                    null
                }
            },
            seekRequester = { positionMs ->
                controller.requestTtsChapterPosition(positionMs)
            },
            holdsSentence = { ttsState.holdsSentence },
            stopRequester = {
                stopCarPlayback()
                mediaSessionStopRequester({ playbackContentType == PlaybackContentType.TTS }, controller)()
            },
            setCarItem = ::prepareCarItem,
            playWhenReadyRequester = { carSpeech.request(it) || controller.onMediaSessionPlayWhenReady(playbackPlayer, it) },
        )
        sessionPlayer = notificationPlayer

        // Create MediaLibrarySession - for Android Auto support
        val sessionActivityIntent = createSessionActivityIntent()

        mediaSession = MediaLibrarySession.Builder(this, notificationPlayer, LibraryCallback())
            .setSessionActivity(sessionActivityIntent)
            .setMediaButtonPreferences(createMediaButtonPreferences())
            .build()
        Log.d(TAG, "MediaLibrarySession created: ${mediaSession != null}")

        // Register the session with the service - REQUIRED for notification to appear
        // Without this, the service doesn't know which session to use for the notification
        addSession(mediaSession!!)
        Log.d(TAG, "Session added to service")

        // Set up notification provider - REQUIRED for foreground service notification
        // Without this, startForeground() is never called and the service gets killed
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build()
        )
        Log.d(TAG, "MediaNotificationProvider set")

        // Notify controller that service is ready
        Log.d(TAG, "Calling controller.onServiceCreated()")
        controller.onServiceCreated(this, playbackPlayer, mediaSession!!)
        serviceScope.launch {
            var seconds = 0
            while (isActive) {
                delay(1_000L)
                updateAudiobookUsage()
                if (++seconds % 30 == 0) audiobookUsage?.checkpoint()
            }
        }
        Log.d(TAG, "onCreate() completed")
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        productUsage.setAppForeground(false)
        val currentPlayer = player
        Log.d(TAG, "onTaskRemoved: player=${currentPlayer != null}, mediaItemCount=${currentPlayer?.mediaItemCount}, isPlaying=${currentPlayer?.isPlaying}")
        if (currentPlayer == null || currentPlayer.mediaItemCount == 0) {
            Log.d(TAG, "onTaskRemoved: stopping self (no player or no media)")
            stopSelf()
            return
        }

        // If paused with content loaded, schedule a timeout to stop the service
        if (!currentPlayer.isPlaying) {
            Log.d(TAG, "onTaskRemoved: scheduling stop in $taskRemovedTimeoutMs ms (paused)")
            handler.postDelayed(stopSelfRunnable, taskRemovedTimeoutMs)
        } else {
            Log.d(TAG, "onTaskRemoved: keeping service running (playing)")
        }
    }

    override fun onDestroy() {
        audiobookUsage?.finish(UsageEndReason.Cleared)
        audiobookStatistics.finish()
        Log.d(TAG, "onDestroy() called", Exception("stack trace"))
        handler.removeCallbacks(stopSelfRunnable)
        stopPositionUpdates()
        if (waitWakeLock.isHeld) waitWakeLock.release()

        carSpeech.close()
        // Close any active headless session first (before canceling scope)
        closeHeadlessSession()

        carCoverGrants.keys.toList().forEach(::revokeCarCovers)
        serviceScope.cancel()
        controller.onServiceDestroyed()

        mediaSession?.release()
        mediaSession = null
        sessionPlayer = null

        audioExtras?.release()
        audioExtras = null
        player?.removeListener(playerListener)
        player?.release()
        player = null

        // Reset state
        playbackContentType = PlaybackContentType.MEDIA_OVERLAY
        currentChapterClips = emptyList()
        currentAudioFileClips = emptyList()
        currentAudioHref = null
        ttsSessionTimeline = null
        onChapterClipsExceeded = null

        super.onDestroy()
    }

    // ==================== Metadata Updates ====================

    /**
     * Updates metadata for notifications and lockscreen.
     * Called by components when book/chapter info changes.
     */
    fun updateMetadata(
        bookTitle: String? = null,
        chapterTitle: String? = null,
        coverArtwork: ByteArray? = null,
        serverId: String? = null,
        bookUuid: String? = null,
        bookType: BookType? = null,
    ) {
        if ((serverId != null && serverId != this.serverId) ||
            (bookUuid != null && bookUuid != this.bookUuid) ||
            (bookType != null && bookType != this.bookType)
        ) {
            audiobookStatistics.finish()
            audiobookUsage?.finish(UsageEndReason.BookChanged)
            audiobookUsage = null
        }
        if (bookTitle != null) this.bookTitle = bookTitle
        if (chapterTitle != null) this.chapterTitle = chapterTitle
        if (coverArtwork != null) this.coverArtwork = coverArtwork
        if (serverId != null) this.serverId = serverId
        if (bookUuid != null) this.bookUuid = bookUuid
        if (bookType != null) this.bookType = bookType
        audioExtras?.refresh()
        audiobookStatistics.setBook(
            this.bookUuid.takeIf { this.bookType == BookType.AUDIOBOOK },
            this.bookTitle,
        )
        audiobookStatistics.setPlaying(player?.isPlaying == true)
        if (this.bookType == BookType.AUDIOBOOK && this.bookUuid != null && audiobookUsage == null) {
            audiobookUsage = UsageSession(analytics, productUsage::meaningfulSession)
        }
        updateAudiobookUsage()

        // Update session activity for deep link
        updateSessionActivity()
    }

    private fun updateAudiobookUsage() {
        val p = player ?: return
        audiobookUsage?.update(
            mode = UsageMode.Audiobook.takeIf { p.isPlaying && bookType == BookType.AUDIOBOOK },
            foreground = productUsage.isAppForeground,
            buffering = p.playWhenReady && p.playbackState == Player.STATE_BUFFERING,
            listeningMode = UsageMode.Audiobook,
        )
    }

    /**
     * Builds MediaMetadata for the current book/chapter.
     */
    fun buildCurrentMetadata(): MediaMetadata =
        nowPlayingLabels(bookTitle, chapterTitle, author = null).metadataBuilder()
            .setArtworkDataIfSmall(coverArtwork, TAG).build()

    fun prepareForTtsPlayback(
        bookTitle: String,
        chapterTitle: String?,
        coverArtwork: ByteArray?,
    ) {
        releaseCarPlayback(keepSpeech = carSpeech.ownsEngine)
        // Every sentence start prepares again, and setMediaButtonPreferences below publishes the session at once: with the timeline
        // gone it published the raw item position (5121 ms for a moment, QA-BUG-3038). Read aloud's own update follows with the new one.
        if (playbackContentType != PlaybackContentType.TTS) ttsSessionTimeline = null
        playbackContentType = PlaybackContentType.TTS
        clearScheduledClips()
        currentChapterClips = emptyList()
        currentAudioHref = null
        currentAudioFileClips = emptyList()
        hasNotifiedChapterExceeded = false
        onChapterClipsExceeded = null
        _chapterStartOffset.value = 0L
        _totalDuration.value = null
        _currentPosition.value = 0L
        _currentLocatorWithClip.value = null
        this.bookTitle = bookTitle
        this.chapterTitle = chapterTitle
        this.coverArtwork = coverArtwork
        updateSessionActivity()
        mediaSession?.setMediaButtonPreferences(createMediaButtonPreferences())
    }

    fun prepareForMediaOverlayPlayback() {
        releaseCarPlayback()
        playbackContentType = PlaybackContentType.MEDIA_OVERLAY
        ttsSessionTimeline = null
        player?.playbackParameters = androidx.media3.common.PlaybackParameters(1f)
        mediaSession?.setMediaButtonPreferences(createMediaButtonPreferences())
    }

    internal fun updateTtsSessionState(state: TtsSessionState) {
        val holdsChanged = ttsState.holdsSentence != state.holdsSentence
        ttsState = state
        if (holdsChanged) sessionPlayer?.onHoldsSentenceChanged()
        player?.let { p -> updatePlaybackStateInternal(p.playbackState, p.isPlaying) }
        // The CPU must stay awake while the next sentence is made with the screen off (D3);
        // ExoPlayer's own wake lock lapses once it has played its last clip.
        if (state.running && !state.audible) {
            // shortcut: 10 minutes per wait, so a stuck wait cannot hold the CPU for ever.
            if (!waitWakeLock.isHeld) waitWakeLock.acquire(WAIT_WAKE_LOCK_TIMEOUT_MS)
        } else if (waitWakeLock.isHeld) {
            waitWakeLock.release()
        }
    }

    internal fun updateTtsChapterTimeline(
        chapterTimeline: TtsChapterTimeline,
        sentenceIndex: Int,
    ) {
        ttsSessionTimeline = TtsSessionTimeline(
            chapterTimeline = chapterTimeline,
            sentenceIndex = sentenceIndex,
        )
        _totalDuration.value = chapterTimeline.durationMs
    }

    /** Whether the notification offers chapter Previous/Next: not while narration plays with no reader to move it. */
    internal var offersChapterNavigation = true
        private set

    internal fun offerChapterNavigation(offer: Boolean) {
        if (offer == offersChapterNavigation) return
        offersChapterNavigation = offer
        val session = mediaSession ?: return
        session.setMediaButtonPreferences(createMediaButtonPreferences())
        // Connected controllers stop (or start again) being offered the chapter commands (round 6).
        session.connectedControllers.forEach { controller ->
            val (sessionCommands, playerCommands) =
                connectionCommands(MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller).build())
            session.setAvailableCommands(controller, sessionCommands, playerCommands)
        }
    }

    /** What a controller may send: Media3's defaults, Next/Previous for headset keys, and our own session commands. */
    private fun connectionCommands(defaults: MediaSession.ConnectionResult): Pair<SessionCommands, Player.Commands> {
        // Add seek commands for Bluetooth headset buttons
        val playerCommands = Player.Commands.Builder()
            .addAll(defaults.availablePlayerCommands)
            .add(Player.COMMAND_SEEK_TO_NEXT)
            .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
            .add(Player.COMMAND_SEEK_TO_PREVIOUS)
            .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            .build()
        // CLIP_CHANGED, and chapter navigation only while something moves between chapters (round 6)
        val sessionCommands = defaults.availableSessionCommands.buildUpon()
            .add(SessionCommand(COMMAND_CLIP_CHANGED, Bundle.EMPTY))
            .apply { chapterSessionCommands(offersChapterNavigation).forEach { add(SessionCommand(it, Bundle.EMPTY)) } }
            .build()
        return sessionCommands to playerCommands
    }

    private fun createMediaButtonPreferences(): ImmutableList<CommandButton> {
        val specs = mediaButtonSpecs(isTts = playbackContentType == PlaybackContentType.TTS, chapterNavigation = offersChapterNavigation)
        return ImmutableList.copyOf(specs.map(::commandButtonFor))
    }

    private fun commandButtonFor(spec: MediaButtonSpec): CommandButton {
        val icon = when (spec.action) {
            MediaButtonAction.SEEK_BACK_10 -> CommandButton.ICON_SKIP_BACK_10
            MediaButtonAction.SEEK_FORWARD_10 -> CommandButton.ICON_SKIP_FORWARD_10
            MediaButtonAction.PREVIOUS -> CommandButton.ICON_PREVIOUS
            MediaButtonAction.NEXT -> CommandButton.ICON_NEXT
        }
        val slot = when (spec.slot) {
            MediaButtonSlot.BACK -> CommandButton.SLOT_BACK
            MediaButtonSlot.FORWARD -> CommandButton.SLOT_FORWARD
            MediaButtonSlot.OVERFLOW -> CommandButton.SLOT_OVERFLOW
        }
        return CommandButton.Builder(icon)
            .setDisplayName(spec.displayName)
            .setSlots(slot)
            .apply {
                when (spec.action) {
                    MediaButtonAction.SEEK_BACK_10 ->
                        setPlayerCommand(Player.COMMAND_SEEK_BACK)
                    MediaButtonAction.SEEK_FORWARD_10 ->
                        setPlayerCommand(Player.COMMAND_SEEK_FORWARD)
                    // Session commands, so the button is offered whatever the player's
                    // own commands are, and lands in onCustomCommand below.
                    MediaButtonAction.PREVIOUS ->
                        setSessionCommand(SessionCommand(COMMAND_PREVIOUS_CHAPTER, Bundle.EMPTY))
                    MediaButtonAction.NEXT ->
                        setSessionCommand(SessionCommand(COMMAND_NEXT_CHAPTER, Bundle.EMPTY))
                }
            }
            .build()
    }

    private fun createSessionActivityIntent(): PendingIntent {
        val intent = if (serverId != null && bookUuid != null && bookType != null) {
            val deepLinkUri = DeepLinkUriBuilder.buildReaderUri(serverId!!, bookUuid!!, bookType!!.value)
            Intent(Intent.ACTION_VIEW, deepLinkUri.toUri()).apply {
                setPackage(packageName)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        } else {
            packageManager.getLaunchIntentForPackage(packageName)
                ?: Intent().apply {
                    setPackage(packageName)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
        }

        return PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun updateSessionActivity() {
        mediaSession?.sessionActivity = createSessionActivityIntent()
    }

    // ==================== Android Auto Support ====================

    private suspend fun readAloudError(missingVoice: Boolean): SessionError {
        val message = if (missingVoice) Res.string.car_offline_voice_unavailable else Res.string.reader_tts_playback_failed
        return SessionError(if (missingVoice) SessionError.ERROR_SESSION_SETUP_REQUIRED else SessionError.ERROR_UNKNOWN, getString(message))
    }

    private fun MediaSession.isTrustedCar(browser: MediaSession.ControllerInfo): Boolean =
        browser.isPackageNameVerified && browser.isTrusted && (isAutomotiveController(browser) || isAutoCompanionController(browser))

    private fun grantCarCover(session: MediaSession, browser: MediaSession.ControllerInfo, item: MediaItem) {
        val uri = item.mediaMetadata.artworkUri ?: return
        if (!session.isTrustedCar(browser) || uri.scheme != "content" || uri.authority != "$packageName.fileprovider" ||
            uri.encodedPath?.matches(CAR_COVER_PATH) != true) return
        val pkg = browser.packageName
        val granted = carCoverGrants.getOrPut(pkg) { mutableSetOf() }
        if (uri in granted) return
        try {
            grantUriPermission(pkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            granted.add(uri)
        } catch (e: RuntimeException) {
            Log.w("ParrotAuto", "Could not grant car cover", e)
        }
    }

    private fun revokeCarCovers(pkg: String) {
        carCoverGrants.remove(pkg)?.forEach { uri ->
            revokeUriPermission(pkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    // ==================== Clip Scheduling ====================

    /**
     * Schedules clip callbacks for a specific track in the playlist.
     *
     * When playback reaches a clip's start time, connected controllers are
     * notified via CLIP_CHANGED broadcast, enabling text highlighting even
     * when the UI was disconnected and reconnected.
     *
     * @param trackIndex The index of the track in the playlist
     * @param clips The clips to schedule for this track
     */
    fun scheduleClipsForTrack(trackIndex: Int, clips: List<SchedulableClip>) {
        val currentPlayer = player ?: return
        clipScheduler.scheduleClipsForTrack(currentPlayer, trackIndex, clips)
    }

    /**
     * Clears all scheduled clips.
     * Called when switching books or stopping playback.
     */
    fun clearScheduledClips() {
        clipScheduler.clearScheduledClips()
    }

    // ==================== CLIP_CHANGED Broadcast ====================

    /**
     * Notifies all connected controllers about a clip change.
     * This is called when playback reaches a new clip boundary.
     */
    private fun notifyClipChanged(fragmentId: String?, textHref: String, startTime: Double, endTime: Double) {
        val session = mediaSession ?: return

        val bundle = Bundle().apply {
            putString(EXTRA_FRAGMENT_ID, fragmentId)
            putString(EXTRA_TEXT_HREF, textHref)
            putDouble(EXTRA_START_TIME, startTime)
            putDouble(EXTRA_END_TIME, endTime)
        }

        session.connectedControllers.forEach { controllerInfo ->
            session.sendCustomCommand(
                controllerInfo,
                SessionCommand(COMMAND_CLIP_CHANGED, Bundle.EMPTY),
                bundle,
            )
        }
    }

    // ==================== MediaLibrarySession.Callback ====================

    internal inner class LibraryCallback(
        private val carBrowser: AutoMediaBrowser = autoMediaBrowser,
        private val lastCarSelection: () -> String? = { preferences.getStringOrNull(carLastSelectionKey()) },
    ) : MediaLibrarySession.Callback {
        private val searches = mutableMapOf<MediaSession.ControllerInfo, Job>()

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            // NOT `super.onConnect(session, controller)`: the default body of this
            // deprecated overload is Media3's "not implemented" result, which carries
            // SessionCommands.EMPTY and Player.Commands.EMPTY. Seeding from it left the
            // session with no play, pause or seek at all (actions=176 on the platform
            // session) and, because COMMAND_GET_TIMELINE was missing too, left Media3's
            // own notification controller looking at an empty timeline. It then declined
            // to post a notification and so never called startForeground, which is why
            // playback had no media notification and the system stopped the service about
            // a minute after the screen went off (TTS-F30, TTS-F31). The two-argument
            // AcceptedResultBuilder is the one that fills in the real defaults, trusted
            // and untrusted alike.
            val defaultCommands = MediaSession.ConnectionResult
                .AcceptedResultBuilder(session, controller)
                .build()

            // Track Android Auto controllers for URI permission granting
            val librarySession = session as? MediaLibrarySession
            val isAutomotiveController = librarySession?.isAutomotiveController(controller) ?: false
            val isAutoCompanionController = librarySession?.isAutoCompanionController(controller) ?: false

            if (isAutomotiveController || isAutoCompanionController) {
                automotiveControllers.add(controller.packageName)
                Log.d(TAG, "Android Auto controller connected: ${controller.packageName}")

                // Grant artwork permissions for currently playing item
                player?.currentMediaItem?.let { grantCarCover(session, controller, it) }
            }

            val (sessionCommands, playerCommands) = connectionCommands(defaultCommands)

            val resultBuilder = MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(sessionCommands)
                .setAvailablePlayerCommands(playerCommands)

            // Create buttons for seek (primary) and chapter navigation (overflow)
            // Following the same pattern as official Storyteller app
            val allButtons = createMediaButtonPreferences()

            // Set button preferences for notification controller
            if (session.isMediaNotificationController(controller)) {
                Log.d(TAG, "Configuring buttons for media notification controller")
                resultBuilder.setMediaButtonPreferences(allButtons)
            }

            // Set button preferences for Android Auto controllers
            if (isAutomotiveController || isAutoCompanionController) {
                Log.d(TAG, "Configuring buttons for Android Auto controller")
                resultBuilder.setMediaButtonPreferences(allButtons)
            }

            return resultBuilder.build()
        }

        override fun onDisconnected(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ) {
            searches.remove(controller)?.cancel()
            // Clean up automotive controller tracking
            if (automotiveControllers.remove(controller.packageName)) {
                Log.d(TAG, "Android Auto controller disconnected: ${controller.packageName}")
            }
            if (session.connectedControllers.none { it != controller && it.packageName == controller.packageName && session.isTrustedCar(it) }) {
                revokeCarCovers(controller.packageName)
            }
            super.onDisconnected(session, controller)
        }

        override fun onPlayerCommandRequest(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            playerCommand: Int,
        ): Int {
            // Intercept next/previous commands for chapter navigation
            when (playerCommand) {
                Player.COMMAND_SEEK_TO_NEXT,
                Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                -> {
                    enqueueChapterCommand(forward = true)
                    return SessionResult.RESULT_ERROR_NOT_SUPPORTED
                }
                Player.COMMAND_SEEK_TO_PREVIOUS,
                Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                -> {
                    enqueueChapterCommand(forward = false)
                    return SessionResult.RESULT_ERROR_NOT_SUPPORTED
                }
            }
            return SessionResult.RESULT_SUCCESS
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            Log.d(TAG, "onCustomCommand: ${customCommand.customAction}")
            when (customCommand.customAction) {
                COMMAND_PREVIOUS_CHAPTER -> {
                    enqueueChapterCommand(forward = false)
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                COMMAND_NEXT_CHAPTER -> {
                    enqueueChapterCommand(forward = true)
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
            }
            return super.onCustomCommand(session, controller, customCommand, args)
        }

        override fun onMediaButtonEvent(
            session: MediaSession,
            controllerInfo: MediaSession.ControllerInfo,
            intent: Intent,
        ): Boolean {
            val keyEvent = intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)

            if (keyEvent?.action == KeyEvent.ACTION_DOWN) {
                when (keyEvent.keyCode) {
                    // Next/Previous -> Chapter navigation
                    KeyEvent.KEYCODE_MEDIA_NEXT -> {
                        enqueueChapterCommand(forward = true)
                        return true
                    }
                    KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                        enqueueChapterCommand(forward = false)
                        return true
                    }
                    // Fast-forward/Rewind -> 10 second seek
                    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                        seekForward()
                        return true
                    }
                    KeyEvent.KEYCODE_MEDIA_REWIND -> {
                        seekBackward()
                        return true
                    }
                }
            }
            return super.onMediaButtonEvent(session, controllerInfo, intent)
        }

        // ==================== Android Auto Browsing ====================

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> =
            Futures.immediateFuture(LibraryResult.ofItem(carBrowser.getRootItem(), params))

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> = serviceScope.future {
            carBrowser.getItem(mediaId)?.let { item ->
                grantCarCover(session, browser, item)
                LibraryResult.ofItem(item, null)
            }
                ?: LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE)
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = serviceScope.future {
            val children = carBrowser.getChildren(parentId, page, pageSize)
            Log.d("ParrotAuto", "Browse parent=$parentId page=$page size=$pageSize returned=${children?.size}")
            listResult(session, browser, children, params)
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> = serviceScope.future {
            searches.remove(browser)?.cancel()
            val first = kotlinx.coroutines.CompletableDeferred<Unit>()
            val watching = serviceScope.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    carBrowser.searchResults(query).collect { matches ->
                        session.notifySearchResultChanged(browser, query, matches.size, params)
                        first.complete(Unit)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("ParrotAuto", "Car search update failed", e)
                    first.completeExceptionally(e)
                } finally {
                    first.complete(Unit)
                }
            }
            searches[browser] = watching
            first.await()
            LibraryResult.ofVoid()
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = serviceScope.future {
            listResult(session, browser, carBrowser.page(carBrowser.search(query), page, pageSize), params)
        }

        private fun listResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            rows: List<MediaItem>?,
            params: LibraryParams?,
        ): LibraryResult<ImmutableList<MediaItem>> {
            if (rows == null) return LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE)
            rows.forEach { grantCarCover(session, browser, it) }
            return LibraryResult.ofItemList(rows, params)
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = serviceScope.future {
            val car = mediaSession.isAutoCompanionController(controller) || mediaSession.isAutomotiveController(controller) ||
                (automotiveControllers.isNotEmpty() && controller.isTrusted)
            Log.d("ParrotAuto", "Resumption car=$car package=${controller.packageName} forPlayback=$isForPlayback")
            if (!car) throw UnsupportedOperationException("No car session to resume")
            val item = lastCarSelection()?.let { carBrowser.getItem(it) }
            if (item?.mediaMetadata?.isPlayable != true) throw UnsupportedOperationException("Last car item is unavailable")
            grantCarCover(mediaSession, controller, item)
            // This also serves metadata-only requests. Media3 sends Prepare and Play when actually requested.
            MediaSession.MediaItemsWithStartPosition(listOf(item), C.INDEX_UNSET, C.TIME_UNSET)
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = serviceScope.future {
            val request = requireNotNull(mediaItems.singleOrNull()) { "Select one book" }
            val query = request.requestMetadata.searchQuery
            val item = when {
                request.mediaId.isNotEmpty() -> carBrowser.getItem(request.mediaId)
                query != null -> carBrowser.resolveSearch(query)
                else -> null
            }
            if (item == null && AutoMediaIds.parseBookId(request.mediaId)?.type == BookType.EBOOK) {
                val error = readAloudError(true)
                mediaSession.sendError(controller, error)
                throw IllegalStateException(error.message)
            }
            require(item?.mediaMetadata?.isPlayable == true) { "No downloaded audio for this selection" }
            Log.d("ParrotAuto", "Resolved selection type=${item.mediaMetadata.mediaType}")
            MediaSession.MediaItemsWithStartPosition(listOf(item), startIndex, startPositionMs)
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> =
            Futures.immediateFailedFuture(UnsupportedOperationException("Select a book to play"))
    }

    /** Called by the session player when Media3 installs the selection. Its separate Play/Pause
     * sets playWhenReady even while opening a publication or reading the audiobook's saved place. */
    private fun prepareCarItem(item: MediaItem): ListenableFuture<*>? {
        val selection = AutoMediaIds.parseBookId(item.mediaId)
        if (selection == null && item.mediaId != AutoBookExcerpt.ID) return null
        if (carSpeech.selection == item.mediaId) return carPreparation ?: Futures.immediateFuture(Unit)
        val exo = player ?: return Futures.immediateFailedFuture<Unit>(IllegalStateException("Player is unavailable"))
        carPreparation?.cancel(false)
        val previous = activeHeadlessSession
        activeHeadlessSession = null
        previous?.close() // Capture its position before the old tracks go.
        audiobookHost.checkpointAndDetach()
        exo.pause()
        controller.clearCurrentPlayingBook()
        prepareForMediaOverlayPlayback()
        controller.takeServiceFromNarration()
        val ticket = controller.takePlayback(null)
        val selectionKey = carLastSelectionKey()
        if (selection?.type == BookType.EBOOK) carSpeech.select(item.mediaId)
        exo.clearMediaItems()
        bookType = null
        bookUuid = null
        serverId = null
        chapterTitle = null
        coverArtwork = null
        audiobookStatistics.finish()
        audiobookUsage?.finish(UsageEndReason.BookChanged)
        audiobookUsage = null
        return serviceScope.future(start = CoroutineStart.UNDISPATCHED) {
            try {
                previous?.closeAndAwaitSave()
                if (!controller.mayStart(ticket)) return@future
                val pairedRecordings = item.mediaMetadata.extras?.getBoolean(AutoMediaIds.PAIRED_RECORDINGS) == true
                when (selection?.type) {
                    null -> {
                        updateMetadata(bookTitle = item.mediaMetadata.title.toString())
                        exo.setMediaItem(item)
                        exo.prepare()
                    }
                    BookType.EBOOK -> {
                        val speech = checkNotNull(readAloudFactory.prepare(selection.serverId, selection.uuid)) { "No readable offline text" }
                        if (!controller.mayStart(ticket) || carSpeech.selection != item.mediaId) {
                            speech.close()
                            return@future
                        }
                        controller.setCurrentPlayingBook(selection.serverId, selection.uuid, BookType.EBOOK, speech.bookTitle)
                        updateMetadata(bookTitle = speech.bookTitle, chapterTitle = speech.chapterTitle, coverArtwork = speech.coverArtwork,
                            serverId = selection.serverId, bookUuid = selection.uuid, bookType = BookType.EBOOK)
                        carSpeech.attach(item.mediaId, speech)
                    }
                    BookType.AUDIOBOOK -> {
                        val result = audiobookStarter.prepareDownloaded(QueuedAudiobook(selection.serverId, selection.uuid), audiobookHost.attachPlayer(exo), pairedRecordings) {
                            controller.mayStart(ticket)
                        }
                        if (result == StartResult.Cancelled) return@future
                        check(result == StartResult.Started) { "Audiobook is unavailable" }
                    }
                    else -> {
                        val session = checkNotNull(headlessSessionFactory.createSession(selection.serverId, selection.uuid, exo, pairedRecordings, downloadedOnly = true)) {
                            "Narrated EPUB is unavailable"
                        }
                        if (!controller.mayStart(ticket)) {
                            session.close()
                            return@future
                        }
                        activeHeadlessSession = session
                        controller.setCurrentPlayingBook(selection.serverId, selection.uuid, BookType.READALOUD, session.bookTitle, session.coverUrl)
                        updateMetadata(bookTitle = session.bookTitle, serverId = selection.serverId, bookUuid = selection.uuid, bookType = BookType.READALOUD)
                        session.play(startPlaying = false)
                        if (session !== activeHeadlessSession || !controller.mayStart(ticket)) return@future
                        check(exo.mediaItemCount > 0) { "EPUB contains no playable narration" }
                    }
                }
                if (controller.mayStart(ticket) && selectionKey == carLastSelectionKey()) {
                    preferences.putString(selectionKey, item.mediaId)
                }
                Log.d("ParrotAuto", "Prepared selection: tracks=${exo.mediaItemCount} playWhenReady=${exo.playWhenReady}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (selection?.type == BookType.EBOOK && carSpeech.selection == item.mediaId) {
                    carSpeech.close()
                    mediaSession?.sendError(readAloudError(e is CarReadAloudVoiceUnavailable))
                }
                Log.e("ParrotAuto", "Could not prepare the selected audio", e)
                closeHeadlessSession()
                throw e
            }
        }.also { carPreparation = it }
    }

    internal fun stopCarPlayback() {
        carSpeech.close()
        carPreparation?.cancel(false)
        carPreparation = null
        val old = activeHeadlessSession ?: return
        if (!old.checkpointOnStop()) {
            old.close()
            activeHeadlessSession = null
        }
    }

    /** Capture the old book while its tracks are still installed, then detach its listeners. */
    internal fun releaseCarPlayback(keepSpeech: Boolean = false) {
        if (!keepSpeech) carSpeech.close()
        carPreparation?.cancel(false)
        carPreparation = null
        activeHeadlessSession?.close()
        activeHeadlessSession = null
    }

    private fun closeHeadlessSession() {
        activeHeadlessSession?.let { session ->
            Log.d(TAG, "closeHeadlessSession: Closing active session")
            session.close()
            activeHeadlessSession = null
            // Clear now playing info since headless playback stopped
            controller.clearCurrentPlayingBook()
        }
    }

    private fun seekForward() {
        if (playbackContentType == PlaybackContentType.TTS) {
            sessionPlayer?.seekForward()
            return
        }
        val currentPlayer = player ?: return
        val newPosition = (currentPlayer.currentPosition + SEEK_INCREMENT_MS)
            .coerceAtMost(currentPlayer.duration.coerceAtLeast(0L))
        currentPlayer.seekTo(newPosition)
    }

    private fun seekBackward() {
        if (playbackContentType == PlaybackContentType.TTS) {
            sessionPlayer?.seekBack()
            return
        }
        val currentPlayer = player ?: return
        val newPosition = (currentPlayer.currentPosition - SEEK_INCREMENT_MS)
            .coerceAtLeast(0L)
        currentPlayer.seekTo(newPosition)
    }

    // ==================== Chapter Navigation Methods ====================

    private fun enqueueChapterCommand(forward: Boolean) {
        val request = controller.captureChapterRequest(forward)
        serviceScope.launch {
            if (forward) navigateToNextChapter(request) else navigateToPreviousChapter(request)
        }
    }

    /** Where this Next/Previous goes: also SEEK_TO_NEXT/PREVIOUS player commands and media keys, which end up here. */
    private fun chapterKeyRoute() = chapterKeyRoute(
        tts = playbackContentType == PlaybackContentType.TTS,
        headless = activeHeadlessSession != null,
        chapterNavigation = offersChapterNavigation,
    )

    /**
     * Navigates to the next chapter.
     * For headless playback (Android Auto), uses the headless session.
     * For normal playback, signals the controller to navigate.
     */
    private suspend fun navigateToNextChapter(request: MediaPlaybackController.ChapterRequest?) {
        Log.d(TAG, "navigateToNextChapter()")
        // An audiobook's tracks are this player's items; only narration has a chapter overlay to ask (QA-BUG-0182).
        if (player?.let { skipAudiobookTrack(it, forward = true) } == true) return
        when (chapterKeyRoute()) {
            ChapterKeyRoute.TTS_SENTENCE -> controller.requestNextTtsSentence()
            ChapterKeyRoute.HEADLESS_CHAPTER -> activeHeadlessSession?.skipToNextChapter()
            ChapterKeyRoute.READER_CHAPTER -> request?.let { controller.requestChapter(it) }
            ChapterKeyRoute.SEEK_10 -> seekForward()
        }
    }

    /**
     * Navigates to the previous chapter.
     * For headless playback (Android Auto), uses the headless session.
     * For normal playback, signals the controller to navigate.
     */
    private suspend fun navigateToPreviousChapter(request: MediaPlaybackController.ChapterRequest?) {
        Log.d(TAG, "navigateToPreviousChapter()")
        if (player?.let { skipAudiobookTrack(it, forward = false) } == true) return
        when (chapterKeyRoute()) {
            ChapterKeyRoute.TTS_SENTENCE -> controller.requestPreviousTtsSentence()
            ChapterKeyRoute.HEADLESS_CHAPTER -> activeHeadlessSession?.skipToPreviousChapter()
            ChapterKeyRoute.READER_CHAPTER -> request?.let { controller.requestChapter(it) }
            ChapterKeyRoute.SEEK_10 -> seekBackward()
        }
    }

    // ==================== Position Tracking Methods ====================

    private fun startPositionUpdates() {
        stopPositionUpdates()
        positionUpdateJob = serviceScope.launch {
            while (isActive) {
                player?.let { p ->
                    _currentPosition.update { currentChapterPosition(p) }
                    updateCurrentLocator()
                }
                delay(POSITION_UPDATE_INTERVAL_MS)
            }
        }
    }

    private fun stopPositionUpdates() {
        positionUpdateJob?.cancel()
        positionUpdateJob = null
    }

    private fun updatePlaybackStateInternal(playerState: Int, isPlaying: Boolean) {
        _playbackState.value = when {
            isPlaying -> PlaybackState.PLAYING
            playerState == Player.STATE_BUFFERING -> PlaybackState.BUFFERING
            // A read-aloud wait: the last clip ended and the next sentence is being made (D2).
            playerState == Player.STATE_ENDED && playbackContentType == PlaybackContentType.TTS && ttsState.holdsSentence ->
                if (ttsState.running) PlaybackState.BUFFERING else PlaybackState.PAUSED
            playerState == Player.STATE_ENDED -> PlaybackState.STOPPED
            playerState == Player.STATE_IDLE -> PlaybackState.STOPPED
            else -> PlaybackState.PAUSED
        }
    }

    private fun updateCurrentLocator() {
        val currentPosition = player?.narrationFilePositionMs() ?: return
        val currentTimeSeconds = currentPosition / SECONDS_TO_MS

        val currentClip = findClipAtTime(currentTimeSeconds)

        if (currentClip != null && currentClip.fragmentId != null) {
            val locator = Locator(
                href = currentClip.textHref,
                mediaType = MediaType.XHTML,
                locations = Locator.Locations(
                    fragments = listOf(currentClip.fragmentId),
                ),
            )
            val currentFragments = _currentLocatorWithClip.value?.locator?.locations?.fragments
            if (currentFragments != locator.locations.fragments) {
                Log.d(TAG, "SERVICE updateLocator: fragment=${currentClip.fragmentId}")
                _currentLocatorWithClip.value = LocatorWithClip(locator, currentClip)
            }
        } else {
            checkChapterExceeded(currentTimeSeconds)
        }
    }

    private fun checkChapterExceeded(currentTimeSeconds: Double) {
        // Media3 advances clipped visits itself, including open-ended visits that reach the file's EOF.
        if (hasNotifiedChapterExceeded || player?.currentNarrationWindow() != null) return
        if (NarrationClock.ended(activeNarrationClips(), currentTimeSeconds)) {
            hasNotifiedChapterExceeded = true
            player?.pause()
            _chapterAudioCompleted.tryEmit(Unit)
            onChapterClipsExceeded?.invoke()
        }
    }

    private fun findClipAtTime(timeSeconds: Double): MediaOverlayClip? {
        val window = player?.currentNarrationWindow()
        return if (window != null) window.clipAt(timeSeconds) else NarrationClock.clipAt(activeNarrationClips(), timeSeconds)
    }

    private fun activeNarrationClips(): List<MediaOverlayClip> =
        currentAudioFileClips.ifEmpty { currentChapterClips }

    // ==================== Public State Management Methods ====================

    /** Sets the chapter clips for position tracking. */
    fun setChapterClips(clips: List<MediaOverlayClip>) {
        Log.d(TAG, "SERVICE setChapterClips: count=${clips.size}")
        currentChapterClips = clips
        currentAudioHref = null
        currentAudioFileClips = emptyList()
        hasNotifiedChapterExceeded = false
    }

    /** Gets the current chapter clips. */
    fun getChapterClips(): List<MediaOverlayClip> = currentChapterClips

    /** Sets the chapter start offset for position normalization. */
    fun setChapterStartOffset(offsetMs: Long) {
        _chapterStartOffset.value = offsetMs
    }

    /** Sets the current audio file href for clip filtering. */
    fun setCurrentAudioHref(audioHref: Url) {
        if (audioHref != currentAudioHref) {
            currentAudioHref = audioHref
            currentAudioFileClips = currentChapterClips.filter { it.audioHref == audioHref }
        }
    }

    /** Converts a normalized position back to raw ExoPlayer position. */
    fun normalizedToRawPosition(normalizedPositionMs: Long): Long {
        return chapterToFileMs(normalizedPositionMs, _chapterStartOffset.value)
    }

    /** Sets the total duration (from SMIL clips). */
    fun setTotalDuration(durationMs: Long) {
        _totalDuration.value = durationMs
    }

    /** Emits a chapter completion event. */
    fun emitChapterCompleted() {
        _chapterAudioCompleted.tryEmit(Unit)
    }

    /** Sets the playing state immediately (for optimistic updates). */
    fun setPlayingState(isPlaying: Boolean) {
        _isPlaying.value = isPlaying
    }

    /** Sets the playback state immediately. */
    fun setPlaybackState(state: PlaybackState) {
        _playbackState.value = state
    }

    /** Finds the clip for a given text fragment ID. */
    fun findClipForFragment(fragmentId: String?): MediaOverlayClip? {
        return fragmentId?.let {
            currentChapterClips.find { clip -> clip.fragmentId == it }
        }
    }

    /** Finds the audio position for a given fragment ID. */
    fun findPositionForFragment(fragmentId: String?): Long? {
        return findClipForFragment(fragmentId)
            ?.let { clip -> (clip.startTime * SECONDS_TO_MS).toLong() }
    }

    /** Finds the audio position for a given text progression. */
    fun findPositionForProgression(progression: Double?): Long? {
        val clip = NarrationClock.clipIndexForProgression(progression, currentChapterClips.map { c -> NarrationClock.sentenceKey(c.textHref.toString(), c.fragmentId) })?.let(currentChapterClips::get)
        return clip?.let { (it.startTime * SECONDS_TO_MS).toLong() }
    }

    /** Updates position for a fragment and optionally seeks. */
    fun updatePositionForFragment(fragmentId: String, skipSeek: Boolean = false): MediaOverlayClip? {
        val matchingClip = findClipForFragment(fragmentId)
        val positionMs = matchingClip?.let { (it.startTime * SECONDS_TO_MS).toLong() }
        if (positionMs != null) {
            if (skipSeek) {
                _currentPosition.value = positionMs
            } else {
                _currentPosition.value = positionMs
                player?.let { it.seekTo(it.currentNarrationWindow().positionInItem(positionMs)) }
            }
        }
        return matchingClip
    }

    /** Sets the initial position. */
    fun setInitialPosition(positionMs: Long) {
        // The saved value is chapter time; the player and _currentPosition run on file time (QA-BUG-0127).
        val rawMs = chapterToFileMs(positionMs, _chapterStartOffset.value)
        _currentPosition.value = rawMs
        player?.let { it.seekTo(it.currentNarrationWindow().positionInItem(rawMs)) }
    }

    /** Forces an update of the current position and locator. */
    fun forceUpdatePosition() {
        player?.let { p ->
            _currentPosition.value = currentChapterPosition(p)
            updateCurrentLocator()
        }
    }

    private fun currentChapterPosition(playbackPlayer: ExoPlayer): Long {
        if (playbackContentType != PlaybackContentType.TTS) {
            return playbackPlayer.narrationFilePositionMs()
        }

        val timeline = ttsSessionTimeline ?: return playbackPlayer.currentPosition
        return timeline.chapterTimeline.chapterPositionMs(
            sentenceIndex = timeline.sentenceIndex,
            sentencePositionMs = playbackPlayer.currentPosition,
            sentenceDurationMs = playbackPlayer.duration,
        )
    }

    companion object {
        private const val SEEK_INCREMENT_MS = com.retro99.reader.ui.audiobook.PlaybackSkip.MS
        private const val WAIT_WAKE_LOCK_TIMEOUT_MS = 10 * 60_000L
        private const val POSITION_UPDATE_INTERVAL_MS = 100L
        private const val SECONDS_TO_MS = 1000.0
        private const val TTS_MEDIA_ID_PREFIX = "tts:"

        // Custom session command for clip changes
        const val COMMAND_CLIP_CHANGED = "com.retro99.CLIP_CHANGED"
        const val EXTRA_FRAGMENT_ID = "fragmentId"
        const val EXTRA_TEXT_HREF = "textHref"
        const val EXTRA_START_TIME = "startTime"
        const val EXTRA_END_TIME = "endTime"

        // Custom session commands for chapter navigation
        const val COMMAND_PREVIOUS_CHAPTER = "com.retro99.PREVIOUS_CHAPTER"
        const val COMMAND_NEXT_CHAPTER = "com.retro99.NEXT_CHAPTER"
    }
}

/** The service's player. Its audio attributes and focus are pinned by a test (QA-BUG-1078). */
internal fun newPlaybackPlayer(context: Context): ExoPlayer =
    ExoPlayer.Builder(context)
        .setAudioAttributes(com.retro99.reader.ui.tts.spokenAudioAttributes(), true)
        .setSeekBackIncrementMs(com.retro99.reader.ui.audiobook.PlaybackSkip.MS)
        .setSeekForwardIncrementMs(com.retro99.reader.ui.audiobook.PlaybackSkip.MS)
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_LOCAL)
        .build()

/**
 * Whether narration's STATE_ENDED event completes the chapter: only while the player is still ended when the event arrives.
 * A seek that overtook it (the repair of a start past its file's end, or the person's own seek back) means the chapter was
 * not played to its end.
 */
internal fun narrationChapterEndCounts(isNarration: Boolean, stateNow: Int): Boolean =
    isNarration && stateNow == Player.STATE_ENDED
