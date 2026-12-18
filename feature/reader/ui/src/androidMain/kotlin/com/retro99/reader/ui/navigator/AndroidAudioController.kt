package com.retro99.reader.ui.navigator

import android.util.Log
import com.retro99.reader.ui.di.InitialAudioPosition
import com.retro99.reader.ui.di.ReaderScope
import com.retro99.reader.ui.media.MediaOverlayPlayer
import com.retro99.reader.ui.media.currentNarrationWindow
import com.retro99.reader.ui.model.AudioLocatorState
import com.retro99.reader.ui.reader.chapterToFileMs
import com.retro99.reader.ui.reader.savedChapterLeft
import com.retro99.reader.ui.reader.playChapterHref
import com.retro99.reader.ui.model.AudioPlaybackState
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.PlaybackState
import com.retro99.reader.ui.playback.MediaPlaybackController
import com.retro99.reader.ui.publication.EpubPublication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped
import com.retro99.reader.ui.media.MediaOverlayClip
import org.readium.r2.shared.util.Url
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private const val TAG = "čič123"
private const val SKIP_MS = 10_000L

@Scope(ReaderScope::class)
@Scoped(binds = [AudioController::class])
class AndroidAudioController(
    private val publication: EpubPublication,
    private val player: MediaOverlayPlayer,
    private val mediaPlaybackController: MediaPlaybackController,
    private val initialAudioPosition: InitialAudioPosition,
) : AudioController {

    private var currentBookLocation: LocatorState? = null

    private var controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Whether Play starts fresh (with positioning) or resumes. */
    private val playTaps = PlayTaps()

    /**
     * Tracks whether we're reconnecting to existing playback.
     * When true, we skip prepareChapterDuration calls since the player already has the content.
     * Reset to false after the first chapter change event.
     */
    private var isReconnecting = false

    /**
     * Tracks whether the audio system (SMIL files) has been initialized.
     * This is separate from ExoPlayer's STATE_READY - initialization completes
     * when SMIL files are loaded and indexed, not when media is buffered.
     *
     * This is used to hide the loading overlay once the reader is ready to use,
     * even before the user presses play.
     */
    private val _isAudioInitialized = MutableStateFlow(false)

    /**
     * Current audio locator filtered to only emit when the currently playing book
     * matches this reader's book. This prevents highlighting from being applied
     * to the wrong book when switching books from Android Auto.
     */
    override val currentAudioLocator: StateFlow<AudioLocatorState?> =
        combine(
            mediaPlaybackController.currentLocator,
            mediaPlaybackController.nowPlayingBook,
        ) { locator, nowPlaying ->
            // Only emit locator if it's for this book (or no book info available yet)
            if (nowPlaying == null || nowPlaying.bookUuid == publication.bookUuid) {
                locator
            } else {
                // Different book is playing - don't apply highlights to this reader
                null
            }
        }.stateIn(
            scope = controllerScope,
            started = SharingStarted.Eagerly,
            initialValue = null,
        )

    /**
     * Audio playback state filtered to only show playing state when this book is playing.
     * When a different book is playing (e.g., from Android Auto), this reader shows as stopped.
     */
    override val audioPlaybackState: Flow<AudioPlaybackState>
        get() {
            // Combine base playback state with book check
            val baseStateFlow = combine(
                mediaPlaybackController.normalizedPosition,
                mediaPlaybackController.totalDuration,
                mediaPlaybackController.isPlaying,
                mediaPlaybackController.playbackState,
                _isAudioInitialized,
            ) { positionMs, durationMs, isPlaying, playbackState, isAudioInitialized ->
                AudioPlaybackState(
                    currentPositionMs = positionMs,
                    totalDurationMs = durationMs,
                    isPlaying = isPlaying,
                    playbackState = playbackState,
                    isPlayerReady = isAudioInitialized,
                )
            }

            // Filter based on whether this book is currently playing
            return combine(
                baseStateFlow,
                mediaPlaybackController.nowPlayingBook,
            ) { state, nowPlaying ->
                val isThisBookPlaying = nowPlaying == null || nowPlaying.bookUuid == publication.bookUuid
                if (isThisBookPlaying) {
                    state
                } else {
                    // Different book is playing - show this reader as stopped
                    AudioPlaybackState(
                        currentPositionMs = 0L,
                        totalDurationMs = null,
                        isPlaying = false,
                        playbackState = PlaybackState.STOPPED,
                        isPlayerReady = state.isPlayerReady,
                    )
                }
            }
        }

    /**
     * Playback state filtered by book UUID.
     * Shows STOPPED when a different book is playing.
     */
    override val playbackState: Flow<PlaybackState>
        get() = combine(
            mediaPlaybackController.playbackState,
            mediaPlaybackController.nowPlayingBook,
        ) { state, nowPlaying ->
            val isThisBook = nowPlaying == null || nowPlaying.bookUuid == publication.bookUuid
            if (isThisBook) state else PlaybackState.STOPPED
        }

    override val showPermissionRationale: Flow<Boolean>
        get() = player.showPermissionRationale

    override val chapterAudioCompleted: Flow<String>
        get() = mediaPlaybackController.narrationChapterCompleted(player).map {
            // Return the current chapter href when audio completes
            currentBookLocation?.href ?: ""
        }.filter { it.isNotEmpty() }.unlessPausedAtChapterEnd { chapterEndPauseHref }

    /**
     * Initial chapter href from saved reading progress.
     * Used for initializing media overlays at the correct chapter.
     */
    private val initialChapterHref: String? = initialAudioPosition.href

    /**
     * Initial audio position from saved reading progress.
     * Used to restore the seek bar to the saved position.
     */
    private var initialPositionMs: Long? = initialAudioPosition.positionMs

    override fun narrationFileAt(chapterHref: String, audioMs: Long): String? =
        player.reusedNarrationFileAt(chapterHref, audioMs)

    /** The reader showed another chapter than the saved one: the saved start is used up (QA-BUG-0109). */
    private var leftSavedChapter = false

    /** The saved chapter was left: reset the idle bar once the chapter now shown is prepared, so the reset applies to it. */
    private val barReset = BarReset()

    init {
        controllerScope.launch {
            initializeMediaOverlays()
        }
    }

    private suspend fun initializeMediaOverlays() {
        val chapterHref = initialChapterHref
            ?: publication.publication.readingOrder.firstOrNull()?.href?.toString()
        val chapterUrl = chapterHref?.let { Url(it) }

        // initialize() returns true if this is a reconnection to existing playback
        isReconnecting = player.initialize(chapterHref)
        if (isReconnecting) playTaps.started = hasRetainedPlayback()

        if (!isReconnecting && chapterUrl != null) {
            // Only prepare chapter duration for fresh initialization
            // During reconnection, the player already has the content loaded
            // Use saved position from reading progress (initialPositionMs), not currentPosition (which is 0 at startup)
            // A stored position past its chapter (QA-BUG-0107) comes back repaired to the chapter's start.
            initialPositionMs = player.prepareChapterDuration(chapterUrl, initialPositionMs, savedAudioFile = initialAudioPosition.audioFile)

            // Also set the initial position directly on the controller so the seek bar shows correctly
            // This is needed because the service may not be started yet at this point
            initialPositionMs?.let { mediaPlaybackController.setInitialPosition(player, it) }
        }

        // Mark audio as initialized - this hides the loading overlay
        // Note: This happens after SMIL loading completes, not when ExoPlayer is STATE_READY
        _isAudioInitialized.value = true
    }

    /**
     * "End of ch." paused at a chapter's end: the next Play starts this chapter. The player still
     * holds the finished chapter's end, and playing from there skipped this chapter.
     */
    private var chapterEndPauseHref: String? = null

    override fun pausedAtChapterEnd(nextChapterHref: String) {
        chapterHandOverEnded()
        chapterEndPauseHref = nextChapterHref
        pageFollow.reset()
        // The bar shows the next chapter at its start, not the finished chapter's end.
        val url = Url(nextChapterHref) ?: return
        controllerScope.launch {
            player.prepareChapterDuration(url)
            mediaPlaybackController.setInitialPosition(player, 0L)
        }
    }

    /** The Home Listen request whose hidden reader is tapping Play (QA-BUG-1070); null: the user's own tap. Set only inside [startingFor]. */
    private var tapOwner: Long? = null

    override fun <T> startingFor(owner: Long?, block: () -> T): T {
        tapOwner = owner
        try {
            return block()
        } finally {
            tapOwner = null
        }
    }

    override fun togglePlayback() {
        val isPlaying = mediaPlaybackController.isPlaying.value
        if (!isPlaying && mediaPlaybackController.playWhilePreparingNarration(player, tapOwner)) return
        if (playTaps.starting) playTaps.cancelPending()
        val owner = tapOwner
        // A Listen that was cancelled starts nothing, whenever its hidden reader gets to Play.
        if (owner != null && mediaPlaybackController.isRevoked(owner)) return
        val chapterStart = chapterEndPauseHref
        if (!isPlaying && playTaps.started && !mediaPlaybackController.canResumePlayback()) playTaps.started = false
        when (playTaps.tap(isPlaying, chapterEndPause = chapterStart != null)) {
            PlayTap.Pause -> player.pause()
            PlayTap.ChapterStart -> playFromChapterStart(chapterStart ?: return)
            PlayTap.Start -> {
                val ticket = mediaPlaybackController.takePlayback(owner, player) ?: return
                playTaps.start(controllerScope) { startPlaybackFromCurrentPosition(ticket) }
            }
            PlayTap.Wait -> Unit
            PlayTap.Resume -> player.resume(owner)
        }
    }

    /** A pause or stop while the first Play still waits drops that start, so the old chapter never resumes. */
    private fun cancelPendingStart() {
        if (playTaps.starting) mediaPlaybackController.cancelPendingNarration(player)
        playTaps.cancelPending()
    }

    override fun pause() {
        if (playTaps.starting) cancelPendingStart() else player.pause()
    }

    override fun resume() {
        if (playTaps.started && !playTaps.starting && !player.isPreparingPlayback) {
            player.resume()
        }
    }

    override fun resetPlaybackState() {
        // Only reset if not currently playing - when playing, the audio drives the state
        if (mediaPlaybackController.isPlaying.value || playTaps.starting || player.isPreparingPlayback) return
        playTaps.started = false
    }

    override fun setInitialAudioPosition(positionMs: Long?) {
        chapterEndPauseHref = null
        pageFollow.reset()
        cancelPendingStart()
        // Update the controller so the seek bar reflects the new position
        if (positionMs != null) {
            mediaPlaybackController.setInitialPosition(player, positionMs)
        }
    }

    override fun pauseAudio() = pause()

    override fun stopAudio() {
        chapterEndPauseHref = null
        cancelPendingStart()
        mediaPlaybackController.stop()
    }

    /**
     * Starts playback from the current position shown on the seek bar.
     * Uses saved position (initialPositionMs) if controller position is 0,
     * which indicates no user navigation has occurred since opening the book.
     */
    private suspend fun startPlaybackFromCurrentPosition(ticket: Long) {
        // A chapter just changed: its position is the old chapter's until its preparation ends.
        joinLatest { chapterPreparation }
        val controllerPosition = mediaPlaybackController.normalizedPosition.value
        val positionToUse = idlePlayStart(
            shownMs = controllerPosition,
            savedMs = initialPositionMs,
            savedHref = initialChapterHref,
            chapterHref = currentBookLocation?.href,
            positionChosen = idlePositionChosen,
            leftSavedChapter = leftSavedChapter,
        )
        Log.d(TAG, "startPlaybackFromCurrentPosition: controllerPosition=$controllerPosition, initialPositionMs=$initialPositionMs, using $positionToUse")
        val savedAudioFile = initialAudioPosition.audioFile.takeIf {
            !leftSavedChapter && !idlePositionChosen && positionToUse == initialAudioPosition.positionMs
        }
        executePlayCommand(
            playStartInFile(positionToUse, mediaPlaybackController.normalizedToRawPosition(player, 0L)),
            ticket,
            savedAudioFile,
        )
    }

    override fun seekToAudioPosition(timestampMs: Long) {
        chapterEndPauseHref = null
        // Convert normalized position (from UI) to raw ExoPlayer position
        val rawPosition = mediaPlaybackController.normalizedToRawPosition(player, timestampMs)
        ownMoveTo(rawPosition)
        player.seekTo(rawPosition)
    }

    override fun setPlaybackSpeed(speed: Float) {
        player.setPlaybackSpeed(speed)
    }

    override fun skipForward() {
        val exo = mediaPlaybackController.narrationPlayer(player) ?: return moveIdlePosition(SKIP_MS)
        val targetInItem = (exo.currentPosition + SKIP_MS).coerceAtMost(exo.duration.coerceAtLeast(0L))
        ownMoveTo(targetInItem + (exo.currentNarrationWindow()?.startMs ?: 0L))
        player.seekForward()
    }

    override fun skipBackward() {
        val exo = mediaPlaybackController.narrationPlayer(player) ?: return moveIdlePosition(-SKIP_MS)
        val targetInItem = (exo.currentPosition - SKIP_MS).coerceAtLeast(0L)
        ownMoveTo(targetInItem + (exo.currentNarrationWindow()?.startMs ?: 0L))
        player.seekBackward()
    }

    /** A move that stays in the sentence playing now changes no highlight and turns no page: no mark. */
    private fun ownMoveTo(targetRawMs: Long) {
        val clip = mediaPlaybackController.findClipForFragment(currentAudioLocator.value?.locator?.fragments?.firstOrNull())
        if (clip?.holds(player.getCurrentAudioHref(), targetRawMs) != true) pageFollow.ownMove()
    }

    override fun ownMovePending() = pageFollow.ownMovePending()

    override fun wantsPageCheck() = !mediaPlaybackController.isPlaying.value || pageFollow.ownMovePending()

    override fun onPageReload() = pageFollow.settle()

    private val pageFollow = PageFollow()

    /** A reader reopened after a paused close has no player yet: move where Play starts. */
    private var idlePositionChosen = false

    private fun moveIdlePosition(deltaMs: Long) {
        val end = mediaPlaybackController.totalDuration.value ?: Long.MAX_VALUE
        val position = (mediaPlaybackController.normalizedPosition.value + deltaMs).coerceIn(0L, end)
        mediaPlaybackController.setInitialPosition(player, position)
        idlePositionChosen = true
    }

    override fun playFromFragment(fragmentId: String, chapterHref: String?) {
        val ticket = mediaPlaybackController.takePlayback(tapOwner, player) ?: return
        playFromFragment(fragmentId, chapterHref, ticket)
    }

    override fun continueToChapter(chapterHref: String) = captureChapterContinuation()(chapterHref)

    override fun captureChapterContinuation(): (String) -> Unit {
        val ticket = mediaPlaybackController.currentStartTicket(player) ?: return {}
        return { chapterHref ->
            mediaPlaybackController.continueNarration(player, ticket)?.let { playFromFragment("", chapterHref, it) }
        }
    }

    private fun playFromFragment(fragmentId: String, chapterHref: String?, ticket: Long) {
        chapterPreparation?.cancel()
        chapterEndPauseHref = null
        playTaps.started = true
        val href = chapterHref?.let { Url(it) } ?: currentBookLocation?.href?.let { Url(it) }
        player.play(
            chapterHref = href,
            initialFragmentId = fragmentId,
            ticket = ticket,
        )
    }

    override fun updatePositionForFragment(fragmentId: String) {
        // Only update position when not playing - when playing, the position
        // is driven by the audio playback itself
        if (mediaPlaybackController.isPlaying.value) return

        // First, find the clip WITHOUT seeking ExoPlayer yet.
        // We need to check if audio file switch is needed before seeking,
        // because seeking to a position beyond the current file's duration
        // would cause issues.
        val matchingClip = mediaPlaybackController.findClipForFragment(fragmentId)
        if (matchingClip == null) {
            return
        }

        // The same audio file can contain more than one nonadjacent run.
        val positionMs = (matchingClip.startTime * 1000.0).toLong()
        mediaPlaybackController.updatePositionForFragment(player, fragmentId, skipSeek = true)
        player.switchAudioFileIfNeeded(matchingClip, positionMs)
    }

    override fun dismissPermissionDeniedDialog() {
        player.dismissPermissionDeniedDialog()
    }

    override fun onBookLocationChanged(locator: LocatorState, visibleSentenceId: String?, narrationOnPage: Boolean) {
        val previousHref = currentBookLocation?.href
        currentBookLocation = locator
        // Reading can move elsewhere while the narration holds its own position.
        // Explicit Play from the page supplies a new fragment, without preparing it on every turn.
        if (playTaps.starting || player.isPreparingPlayback ||
            (playTaps.started || chapterEndPauseHref != null) && mediaPlaybackController.canResumePlayback()
        ) return
        if (!leftSavedChapter && savedChapterLeft(false, initialChapterHref, previousHref, locator.href)) {
            leftSavedChapter = true
            // The bar still shows the saved place of the chapter left; once the new chapter is prepared it shows 0 (QA-BUG-0109).
            barReset.savedChapterLeft()
        }
        val change = pageFollow.route(
            previousHref = previousHref,
            locator = locator,
            visibleSentenceId = visibleSentenceId,
            narrationOnPage = narrationOnPage,
            follow = ::updatePositionForFragment,
            changeChapter = { sentenceToFollow, keepPosition -> onChapterChanged(locator, sentenceToFollow, keepPosition) },
        )
        if (resetsStart(change)) resetPlaybackState()
    }

    override fun onNarrationShownWithoutTurn() = pageFollow.shownWithoutTurn()

    /** The page's chapter change still loading that chapter's clips and position. */
    private var chapterPreparation: Job? = null

    /** [keepPosition] when the page change is narration's own: then nothing seeks while its sentence is in this chapter. */
    private fun onChapterChanged(locator: LocatorState, sentenceToFollow: String?, keepPosition: Boolean) {
        // Skip chapter preparation during reconnection - the player already has the content
        if (isReconnecting) {
            isReconnecting = false // Clear flag after first chapter event
            barReset.dropped() // nothing is prepared here: the loaded audio drives the bar
            return
        }

        val chapterUrl = Url(locator.href) ?: return
        // Get the visible fragment ID (sentence) so we can prepare the correct audio file
        // for chapters that span multiple audio files
        val fragmentId = locator.fragments?.firstOrNull()
        // Narration's own move keeps the sentence playing now when it is in this chapter.
        val playingFragmentId = if (keepPosition) narrationSentenceIn(locator, currentAudioLocator.value?.locator) else null
        chapterPreparation?.cancel()
        chapterPreparation = controllerScope.launch {
            player.prepareChapterDuration(chapterUrl, targetFragmentId = fragmentId, playingFragmentId = playingFragmentId)
            if (barReset.prepared() && !mediaPlaybackController.isPlaying.value && !idlePositionChosen) {
                mediaPlaybackController.setInitialPosition(player, 0L)
            }
            sentenceToFollow?.let { updatePositionForFragment(it) }
        }
    }

    override fun hasRetainedPlayback(): Boolean =
        mediaPlaybackController.isBookLoaded(publication.bookUuid) && mediaPlaybackController.canResumePlayback()

    override fun close() {
        player.release()
        controllerScope.cancel()
    }

    override fun setNowPlayingInfo(bookUuid: String, bookTitle: String, coverUrl: String?) {
        mediaPlaybackController.updateNowPlayingBookInfo(bookUuid, bookTitle, coverUrl)
    }

    private fun executePlayCommand(initialPositionMs: Long?, ticket: Long, savedAudioFile: String? = null) {
        val currentLocator = currentBookLocation
        val currentChapterHref = playChapterHref(currentLocator?.href, initialChapterHref)?.let { Url(it) }
        val fragmentId = currentLocator?.fragments?.firstOrNull()
        val progression = currentLocator?.progression
        if (currentChapterHref == null) {
            player.play(initialPositionMs = initialPositionMs, ticket = ticket)
            return
        }
        player.play(currentChapterHref, fragmentId, progression, initialPositionMs, ticket, savedAudioFile)
    }
}

/** Waits for the job [latest] gives, and for any newer one that replaced it meanwhile. */
internal suspend fun joinLatest(latest: () -> Job?) {
    while (true) {
        val job = latest() ?: return
        job.join()
        if (latest() === job) return
    }
}

/**
 * Where in its audio file Play starts: [chapterMs] is chapter time, [chapterStartInFileMs] the chapter's start in the file.
 * Null at the chapter's start lets the shown page's sentence choose; 0 would seek file 0, another chapter's audio (QA-BUG-0107).
 */
internal fun playStartInFile(chapterMs: Long, chapterStartInFileMs: Long): Long? =
    if (chapterMs <= 0L) null else chapterToFileMs(chapterMs, chapterStartInFileMs)

internal enum class PlayTap { Pause, ChapterStart, Start, Wait, Resume }

/** The first Play after a reset starts from a position; later ones resume. A tap while that start still waits does nothing. */
internal class PlayTaps {
    var started = false

    /** The start launched by the first Play while it waits for the chapter's preparation. */
    private var pending: Job? = null

    /** A start launched that has not played yet. */
    val starting: Boolean get() = pending != null

    fun tap(isPlaying: Boolean, chapterEndPause: Boolean): PlayTap = when {
        starting -> PlayTap.Wait
        isPlaying -> PlayTap.Pause
        chapterEndPause -> PlayTap.ChapterStart.also { started = true }
        !started -> PlayTap.Start.also { started = true }
        else -> PlayTap.Resume
    }

    /** Launches [play] as the start Play waits for; a failed or cancelled start must not leave Play stuck. */
    fun start(scope: CoroutineScope, play: suspend () -> Unit) {
        val job = scope.launch {
            val thisStart = coroutineContext[Job]!!
            var played = false
            try {
                play()
                played = true
            } finally {
                finished(thisStart, played)
            }
        }
        launched(job)
    }

    /** A start that already ran inside launch (no preparation to wait for) is not pending. */
    fun launched(start: Job) {
        if (start.isActive) pending = start
    }

    /**
     * Called when [start] played, failed or was cancelled; a newer pending start keeps waiting.
     * A start that failed (not cancelled: [cancelPending] already reset) lets the next Play try again.
     */
    fun finished(start: Job, played: Boolean) {
        if (pending === start) pending = null
        if (!played && !start.isCancelled) started = false
    }

    fun cancelPending() {
        pending?.cancel()
        pending = null
        started = false
    }
}

/** Where Play starts with no player yet: [shownMs] unless the saved position still applies. */
internal fun idlePlayStart(
    shownMs: Long,
    savedMs: Long?,
    savedHref: String?,
    chapterHref: String?,
    positionChosen: Boolean,
    /** The reader showed another chapter since opening: the saved start is used up (QA-BUG-0109). */
    leftSavedChapter: Boolean = false,
): Long {
    // The saved position belongs to its own chapter: in another one it ran past the end (book-end Previous).
    val sameChapter = !leftSavedChapter &&
        (chapterHref == null || savedHref?.substringBefore('#') == chapterHref.substringBefore('#'))
    val saved = savedMs?.takeIf { it > 0 && shownMs == 0L && !positionChosen && sameChapter }
    return saved ?: shownMs
}

/**
 * Drops chapter ends while an "End of ch." pause waits for Play. Loading the next chapter during
 * the pause re-arms the service's end check, which then reports a false end that played on.
 */
internal fun Flow<String>.unlessPausedAtChapterEnd(pendingChapter: () -> String?): Flow<String> =
    filter { pendingChapter() == null }

/**
 * Routes a page change: a hand turn moves narration to the page's first sentence ([follow], or
 * [changeChapter] for another document); narration's own move prepares a new document with
 * keepPosition and seeks nothing; the same page reported again (relayout) does nothing.
 */
internal fun PageFollow.route(
    previousHref: String?,
    locator: LocatorState,
    visibleSentenceId: String?,
    narrationOnPage: Boolean = false,
    follow: (String) -> Unit,
    changeChapter: (sentenceToFollow: String?, keepPosition: Boolean) -> Unit,
): PageChange {
    val change = pageChanged(locator.href, visibleSentenceId, narrationOnPage)
    if (previousHref != locator.href) {
        changeChapter(visibleSentenceId.takeIf { change == PageChange.Hand }, change == PageChange.Own)
    } else if (change == PageChange.Hand && visibleSentenceId != null) {
        follow(visibleSentenceId)
    }
    return change
}

/** Whether a page report while paused makes the next Play start again instead of resume (QA-BUG-0106). */
internal fun resetsStart(change: PageChange): Boolean = change != PageChange.Same

/** Whether [rawMs] in the audio file [audioHref] falls inside this sentence. */
internal fun MediaOverlayClip.holds(audioHref: Url?, rawMs: Long): Boolean =
    this.audioHref == audioHref && rawMs >= (startTime * 1000).toLong() && rawMs < (endTime * 1000).toLong()

internal enum class PageChange { Same, Own, Hand }

/**
 * Tells a hand turn from narration's own page change: a seek or skip lights its sentence and the
 * page follows, late on a slow device, after the seek's buffering or after a Pause tap. As
 * IosAudioController.markOwnMove on iPhone, the first new page after a seek is narration's own;
 * quick skips that each turn a page each own one. Android marks seeks while playing too, since that
 * page can arrive once the player no longer plays. [ownWindow] is 3 s, not iPhone's 2 s: the
 * longest tap-to-page delay measured was 1.4 s (emulator-5560, 2026-11-03), doubled for margin.
 * A skip whose sentence is already on the shown page uses its mark up ([shownWithoutTurn]).
 * shortcut: a time bound, not a tag on the move; while playing, the sentence before the seek can
 * report first and use the mark up. Upgrade if the book controller ever tags its own moves.
 */
internal class PageFollow(
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val ownWindow: Duration = 3.seconds,
) {
    private var ownMoveAt: TimeMark? = null
    private var ownMoves = 0
    private var settleAt: TimeMark? = null
    private var page: Pair<String, String?>? = null

    fun ownMove() {
        ownMoveAt = timeSource.markNow()
        ownMoves++
    }

    fun ownMovePending(): Boolean = ownMoves > 0 && ownMoveAt?.let { it.elapsedNow() < ownWindow } == true

    /** Chapter end or a new start position: no earlier skip's page is still to come. */
    fun reset() {
        ownMoves = 0
    }

    /** A skip whose sentence was already on the shown page turns no page: its mark is used up. */
    fun shownWithoutTurn() {
        if (ownMoves > 0) ownMoves--
    }

    /** The reader's view was rebuilt (rotation, font reload): pages within [ownWindow] are its relayout, never a hand turn. */
    fun settle() {
        settleAt = timeSource.markNow()
    }

    /**
     * A page is its document and first sentence; ids may restart in each document. A page that still
     * shows narration's sentence ([narrationOnPage]: relayout, rotation) is never a hand turn.
     */
    fun pageChanged(href: String, visibleSentenceId: String?, narrationOnPage: Boolean = false): PageChange {
        val page = href to visibleSentenceId
        if (page == this.page) return PageChange.Same
        this.page = page
        val own = ownMovePending()
        ownMoves = if (own) ownMoves - 1 else 0
        val settling = settleAt?.let { it.elapsedNow() < ownWindow } == true
        return if (own || narrationOnPage || settling) PageChange.Own else PageChange.Hand
    }
}

/**
 * The idle bar's reset once the saved chapter is left (QA-BUG-0109): it applies to the first chapter preparation that
 * finishes after leaving (one replaced before it finished passes it on, so the chapter actually shown gets it). A chapter
 * change that prepares nothing (reconnecting to loaded audio) uses it up, so it never fires on a later, unrelated change.
 */
internal class BarReset {
    private var pending = false

    fun savedChapterLeft() {
        pending = true
    }

    /** The chapter change prepares nothing: the loaded audio drives the bar. */
    fun dropped() {
        pending = false
    }

    /** A chapter's preparation finished: true for the first one after the saved chapter was left. */
    fun prepared(): Boolean = pending.also { pending = false }
}
