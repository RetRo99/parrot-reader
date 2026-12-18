package com.retro99.reader.ui.navigator

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * Common playback contract for synchronized spoken narration.
 *
 * ReadAloud and TTS use different content sources, but expose the same reader-facing controls.
 */
interface NarrationController : AutoCloseable {

    /** The book's end reached, though files with no text may follow it (F13b 5). */
    val isBookEnded: Boolean get() = false

    val isPlaying: Flow<Boolean>

    val isLoading: Flow<Boolean>

    /** True while a session is running, including the silent gaps between sentences of a slow voice. */
    val isSessionActive: Flow<Boolean>
        get() = isPlaying

    /** True only while a user-initiated playback request is being started. */
    val isPlaybackStartPending: Flow<Boolean>
        get() = isLoading

    /** Emits the href of a chapter after its narration finishes naturally. */
    val chapterCompleted: Flow<String>

    /** The screen's chapter hand-over ended without starting the next chapter (the book's end, a pause there). */
    fun chapterHandOverEnded() = Unit

    /** "End of ch." paused at a chapter's end: the place becomes [nextChapterHref]'s start (round 4, finding 3). */
    fun pausedAtChapterEnd(nextChapterHref: String) = chapterHandOverEnded()

    fun togglePlayback()

    /**
     * Runs [block], a Play asked for on behalf of Home's Listen request [owner] (its hidden reader; null: the user's own), so the engine
     * (device voice, round 7) or the media player (narration, QA-BUG-1070) keeps who asked for the voice it starts.
     */
    fun <T> startingFor(owner: Long?, block: () -> T): T = block()

    /**
     * Pauses playback without the toggle race. Interruption flows (spoken word taps)
     * pair this with [resume] and only call it while this controller reports [isPlaying].
     */
    fun pause()

    /** Resumes playback paused by [pause]. Never starts fresh playback. */
    fun resume()

    fun setPlaybackSpeed(speed: Float)

    fun skipForward()

    fun skipBackward()

    fun playFromSentence(fragmentId: String, chapterHref: String? = null)

    fun playFromChapterStart(chapterHref: String)

    /** The chapter hand-over: reading goes on into [chapterHref] after the chapter before it ended. */
    fun continueToChapter(chapterHref: String) = playFromChapterStart(chapterHref)

    /** Capture any playback state the hand-over needs before the next chapter's page loads. */
    fun captureChapterContinuation(): (String) -> Unit = ::continueToChapter

    /**
     * RA-57: the reader moved the page away from the voice (a Contents pick, a hand turn), so the
     * hand-over leaves the page where it is and [continueToChapter] reads the next chapter without it.
     */
    val keepsPageAtHandOver: Boolean get() = false

    /** From a chapter's end until the next chapter's first sentence, or the hand-over ends any other way (RA-57). */
    val isInChapterHandOver: Flow<Boolean> get() = flowOf(false)
}
