package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.model.AudioLocatorState
import com.retro99.reader.ui.model.AudioPlaybackState
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.PlaybackState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Controller interface for audio playback in ReadAloud books.
 *
 * This controller is injected into the ViewModel and provides:
 * - Playback control methods (play, pause, resume, seek, etc.)
 * - Unified playback state via [audioPlaybackState]
 * - Platform-agnostic API for audio playback
 *
 * Platform implementations:
 * - Android: Uses ExoPlayer with SMIL parsing
 * - iOS: Bridges to Swift MediaOverlayPlayer with AVPlayer
 */
interface AudioController : NarrationController {

    /** Whether recorded narration for this controller's book is playing when the reader closes. */
    fun isPlayingThisBook(): Boolean = false

    /** A loaded session for this book can be resumed without choosing a reading location. */
    fun hasRetainedPlayback(): Boolean = isPlayingThisBook()

    /** Exact loaded native file for the recorded chapter and offset being saved, if needed. */
    fun narrationFileAt(chapterHref: String, audioMs: Long): String? = null

    // State observation flows

    /**
     * Unified playback state for ReadAloud books.
     * Includes position, playing state, playback state, and readiness.
     */
    val audioPlaybackState: Flow<AudioPlaybackState>

    override val isPlaying: Flow<Boolean>
        get() = audioPlaybackState
            .map { playbackState -> playbackState.isPlaying }
            .distinctUntilChanged()

    override val isLoading: Flow<Boolean>
        get() = audioPlaybackState
            .map { playbackState -> playbackState.playbackState == PlaybackState.BUFFERING }
            .distinctUntilChanged()

    /**
     * Flow of playback state changes for ReadAloud books.
     * This includes states like PLAYING, PAUSED, BUFFERING, STOPPED, and ERROR.
     * Use this to show error feedback to the user when SMIL parsing fails or other errors occur.
     * Returns an empty flow if the book doesn't support media overlays.
     */
    val playbackState: Flow<PlaybackState>



    /**
     * Flow that emits true when the permission denial dialog should show a rationale
     * (user can be asked again) vs directing to settings (permanently denied).
     *
     * **Platform behavior:**
     * - **Android**: Emits true when user denied but can be asked again.
     * - **iOS**: Always emits false (no-op).
     */
    val showPermissionRationale: Flow<Boolean>

    // Media playback methods for ReadAloud books

    /**
     * Toggles audio playback (play/pause).
     *
     * The controller internally tracks whether playback has been started:
     * - If not started yet: starts playback from the initial position or visible sentence
     * - If started and playing: pauses
     * - If started and paused: resumes from current position
     *
     * Uses the visible sentence ID set via [setVisibleSentenceId] for precise positioning.
     */
    override fun togglePlayback()

    /**
     * Resets the playback state so the next play starts fresh.
     * Should be called when the user navigates to a new position while paused.
     */
    fun resetPlaybackState()

    /**
     * Sets the initial audio position for playback.
     * Used when the user resolves a position conflict by choosing the remote position,
     * so the audio starts from the remote position's timestamp instead of the local one.
     *
     * This also resets the playback state so the next play starts from this position.
     *
     * @param positionMs The audio position in milliseconds, or null to clear the initial position
     */
    fun setInitialAudioPosition(positionMs: Long?)

    /**
     * Pauses audio playback.
     */
    fun pauseAudio()

    /**
     * Stops narration. Platforms with a background media service should release it here.
     */
    fun stopAudio() {
        pauseAudio()
        resetPlaybackState()
    }

    /**
     * Seeks to a specific audio position.
     *
     * @param timestampMs The position in milliseconds
     */
    fun seekToAudioPosition(timestampMs: Long)

    /**
     * Sets the playback speed.
     *
     * @param speed The playback speed (e.g., 0.5, 1.0, 1.5, 2.0)
     */
    override fun setPlaybackSpeed(speed: Float)

    /**
     * Skips forward by a fixed increment (10 seconds).
     * Uses the player's authoritative position rather than ViewModel state.
     */
    override fun skipForward()

    /**
     * Skips backward by a fixed increment (10 seconds).
     * Uses the player's authoritative position rather than ViewModel state.
     */
    override fun skipBackward()

    /**
     * Starts audio playback from a specific text fragment (sentence).
     * Used when user double-taps on a sentence to start playback from that point.
     *
     * @param fragmentId The fragment ID of the sentence (e.g., "chapter44.xhtml-sentence50")
     * @param chapterHref Optional chapter href. If null, uses the current chapter.
     */
    fun playFromFragment(fragmentId: String, chapterHref: String? = null)

    override fun playFromSentence(fragmentId: String, chapterHref: String?) {
        playFromFragment(fragmentId, chapterHref)
    }

    override fun playFromChapterStart(chapterHref: String) {
        playFromFragment(fragmentId = "", chapterHref = chapterHref)
    }

    /**
     * Updates the audio position to match a given text fragment ID without starting playback.
     *
     * This is used when the user navigates while audio is not playing, so the seek bar
     * reflects where playback would start. The position is emitted through [audioPlaybackState].
     *
     * @param fragmentId The fragment ID of the sentence (e.g., "chapter44.xhtml-sentence50")
     */
    fun updatePositionForFragment(fragmentId: String)

    /**
     * Dismisses the permission denied dialog.
     */
    fun dismissPermissionDeniedDialog()

    /**
     * Updates the now-playing book info with the title and cover URL.
     * Called when this metadata becomes available (e.g., after reader initialization).
     *
     * @param bookUuid The book's unique identifier
     * @param bookTitle The book's title for display
     * @param coverUrl The cover image URL (from server, not EPUB internal)
     */
    fun setNowPlayingInfo(bookUuid: String, bookTitle: String, coverUrl: String?)

    /** [narrationOnPage]: the new page still shows narration's current sentence (a relayout or rotation, or the page following narration). */
    fun onBookLocationChanged(locator: LocatorState, visibleSentenceId: String?, narrationOnPage: Boolean = false)

    /** Narration's new sentence showed on the page already shown, so no page will follow it. */
    fun onNarrationShownWithoutTurn() = Unit

    /** The reader's view was rebuilt (rotation, font reload): its next pages are a relayout. */
    fun onPageReload() = Unit

    /** A skip's page may still come: only then is a highlight shown without a turn worth checking. */
    fun ownMovePending(): Boolean = false

    /** Whether a page change needs narration's sentence checked on it (a WebView call): not while plainly playing. */
    fun wantsPageCheck(): Boolean = false

    /**
     * Flow of current audio locator with timing information.
     * Emits whenever the audio playback moves to a new sentence.
     * Includes sentence duration for pre-emptive page turn calculations.
     */
    val currentAudioLocator: StateFlow<AudioLocatorState?>

    /**
     * Flow that emits when the current chapter's audio playback completes.
     * Used to trigger auto-play of the next chapter.
     *
     * Emits the href of the completed chapter when audio reaches the end.
     * Also emits when a chapter has no audio content, allowing the coordinator
     * to skip to the next chapter.
     */
    val chapterAudioCompleted: Flow<String>

    override val chapterCompleted: Flow<String>
        get() = chapterAudioCompleted
}

/**
 * Narration's sentence when it is in [page]'s document, else null: sentence ids restart in each
 * document, and after an End of ch. pause narration still holds the finished chapter's last one.
 */
internal fun narrationSentenceIn(page: LocatorState, narration: LocatorState?): String? {
    fun String.document() = substringBefore('#').trimStart('/')
    if (narration == null || narration.href.document() != page.href.document()) return null
    return narration.fragments?.firstOrNull()
}
