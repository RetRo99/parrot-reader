package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.model.ChapterInfo
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.reader.ReaderSearchResult
import com.retro99.reader.ui.reader.ReaderSearchBatch
import com.retro99.reader.ui.tts.TtsSentence
import kotlinx.coroutines.flow.Flow

/**
 * Result of checking sentence visibility on the current page.
 * Used for pre-emptive page turn logic during TTS playback.
 *
 * @property visibleFraction The fraction of the sentence visible on the current page (0.0 to 1.0).
 *                           1.0 means fully visible, 0.0 means entirely on next/previous page.
 * @property needsPageTurn True if the sentence is split and a page turn will be needed.
 */
data class SentenceVisibilityResult(
    val visibleFraction: Double,
    val needsPageTurn: Boolean,
    /** Some of its lines are on a later page of the same chapter. */
    val continuesOnLaterPage: Boolean = false,
    /** False when the page could not tell (element missing, hidden, no answer); the other fields then read as fully visible. */
    val isKnown: Boolean = true,
) {
    /** Some of it is on the page shown, and the page said so. */
    val showsOnPage: Boolean get() = isKnown && visibleFraction > 0.0

    companion object {
        /** Default result when visibility cannot be determined - assume fully visible */
        val FULLY_VISIBLE = SentenceVisibilityResult(
            visibleFraction = 1.0,
            needsPageTurn = false,
        )

        /** The page could not tell; read aloud's page turning reads it as [FULLY_VISIBLE]. */
        val UNKNOWN = FULLY_VISIBLE.copy(isKnown = false)
    }
}

/**
 * Data class representing a double-tap event on a sentence element.
 *
 * @property fragmentId The ID of the tapped element (e.g., "chapter44.xhtml-sentence50")
 * @property chapterHref The href of the current chapter, if available
 */
data class SentenceDoubleTapEvent(
    val fragmentId: String,
    val chapterHref: String? = null,
)

interface BookController : AutoCloseable {

    /**
     * Whether this book has media overlays (ReadAloud capability).
     * Used to determine if audio-related features should be enabled.
     */
    val hasMediaOverlays: Boolean

    /**
     * Flow of current reading position/locator changes.
     * Emits whenever the user navigates to a new position.
     */
    val currentLocator: Flow<LocatorState>

    /**
     * Whether a page is on screen to turn: false while the reader's view is not composed (the Reader settings sheet's
     * sample page takes its place) or being rebuilt, when [goToChapter] has nothing to move.
     */
    val hasPage: Boolean get() = true

    /**
     * Flow of double-tap events on sentence elements.
     * Emits when the user double-taps on a sentence in the EPUB content.
     * Used to start audio playback from a specific sentence in ReadAloud books.
     */
    val sentenceDoubleTapEvents: Flow<SentenceDoubleTapEvent>

    /**
     * Enables forwarding taps from addressable sentence elements to [sentenceDoubleTapEvents].
     */
    fun enableSentenceTapDetection() = Unit

    /**
     * Whether the selection panel offers "Read from here" (read-aloud from the sentence that
     * holds the start of the selection). The web and Android answer true.
     */
    val canReadFromSelection: Boolean get() = false

    val verifiesPagedTocAnchors: Boolean get() = false

    /** A null read means no comparable geometry. A superseded read cannot validate the old locator. */
    suspend fun pagedTocAnchorStarts(locator: LocatorState, anchorIds: List<String>): PagedTocAnchorRead? = null

    /**
     * Navigates to the next page.
     */
    fun goToNextPage()

    /**
     * Navigates to the previous page.
     */
    fun goToPreviousPage()

    /**
     * Navigates to a specific chapter by its href.
     *
     * @param href The href of the chapter to navigate to
     */
    fun goToChapter(href: String)

    fun goToLocator(locator: LocatorState)

    /**
     * Applies the given reader settings.
     *
     * @param settings The reader settings to apply
     */
    fun setSettings(settings: ReaderSettingsUiModel)

    /**
     * Tells the reader whether the app is in Night, which the Match app theme follows. Called
     * when the reader opens and whenever the app's theme changes with the book open.
     */
    fun setAppDark(appDark: Boolean) = Unit

    /** The app is on an e-ink display: Match app keeps the plain e-ink page there (see [com.retro99.reader.ui.model.matchAppPage]). */
    fun setEink(eink: Boolean) = Unit

    /**
     * Navigates to a specific position in the publication.
     *
     * @param position The position to navigate to
     */
    fun goToPosition(position: PositionUiModel)

    fun goToReadingPlace(position: PositionUiModel) {
        val anchor = position.textAnchor
        if (anchor == null) {
            goToPosition(position)
            return
        }
        goToSearchResult(
            ReaderSearchResult(
                position.href, position.type, position.title, position.progression, position.position,
                position.totalProgression, anchor.before, anchor.after, null, index = 0,
                locatorJson = placeLocatorJson(position.href, position.type, position.progression, position.cssSelector, anchor),
            ),
        )
    }

    /**
     * Applies a highlight decoration to the given locator and handles split sentences.
     *
     * For sentences that are split across pages, this method will:
     * 1. Apply the highlight immediately
     * 2. Schedule a page turn after the visible portion has been read
     *
     * @param locator The locator to highlight
     * @param sentenceDurationMs The duration of the sentence in milliseconds (for timing page turns)
     */
    suspend fun applyHighlightWithPageTurn(
        locator: LocatorState,
        sentenceDurationMs: Long,
    )

    /**
     * Highlights a sentence read aloud. [goToSentence] moves the page to it; [turnWithVoice]
     * lets a sentence that runs past the page turn it. A page turned by hand keeps both off
     * (RA-13). Platforms without their own version follow the voice as before.
     */
    suspend fun highlightSentence(
        locator: LocatorState,
        sentenceDurationMs: Long,
        goToSentence: Boolean,
        turnWithVoice: Boolean,
    ) {
        if (turnWithVoice) applyHighlightWithPageTurn(locator, sentenceDurationMs)
    }

    /**
     * Draws the sentence's highlight and nothing more: read aloud draws it before it knows whether
     * the page must move (RA-2). Platforms without their own version draw in [followSentence].
     */
    suspend fun drawSentenceHighlight(locator: LocatorState) = Unit

    /**
     * [highlightSentence] after [drawSentenceHighlight]: with [drawn] true the highlight is not
     * drawn again unless the move loads another file. By default it is [highlightSentence].
     */
    suspend fun followSentence(
        locator: LocatorState,
        sentenceDurationMs: Long,
        goToSentence: Boolean,
        turnWithVoice: Boolean,
        drawn: Boolean,
    ) = highlightSentence(locator, sentenceDurationMs, goToSentence, turnWithVoice)

    /**
     * Whether the page shown holds sentence marks: a document built again has none, and the highlight and the double
     * tap need them. [SentenceMarks.UNKNOWN] when the page did not answer (no navigator, no result): not "missing".
     */
    suspend fun sentenceMarks(): SentenceMarks = SentenceMarks.UNKNOWN

    /** Removes the sentence highlight [applyHighlightWithPageTurn] drew, if any. */
    suspend fun clearSentenceHighlight() = Unit

    /**
     * Checks the visibility of a sentence element on the current page.
     * Used for pre-emptive page turn logic during TTS playback.
     *
     * @param elementId The ID of the sentence element to check
     * @return The visibility result including visible fraction and whether page turn is needed
     */
    suspend fun checkSentenceVisibility(elementId: String): SentenceVisibilityResult

    /**
     * Gets the current chapter info (page position and word count) based on the actual viewport display.
     *
     * Unlike the EPUB position (which is based on fixed 1024-character blocks),
     * this returns the actual displayed page that changes based on font size,
     * margins, and viewport dimensions.
     *
     * Note: This is also included in the [currentLocator] flow emissions, but this
     * method can be used for manual refresh after settings changes when the layout
     * may have changed without a navigation event.
     *
     * @return The current chapter info, or null if it cannot be determined
     */
    suspend fun getChapterPageInfo(): ChapterInfo?

    /**
     * Gets the ID of the first visible sentence element in the current viewport.
     *
     * This is used for precise audio positioning when the user manually navigates
     * to a different page/chapter. By finding the first visible sentence, we can
     * start audio playback from the exact position the user is viewing.
     *
     * Sentence elements are identified by having IDs (e.g., "chapter44.xhtml-sentence50").
     *
     * @return The element ID of the first visible sentence, or null if not found
     */
    suspend fun getVisibleSentenceId(): String?

    /**
     * The text on screen from the first visible word to the last, for
     * recaps. Null when no text is visible: never a chapter-end fallback.
     */
    suspend fun getVisibleTextRange(): VisibleTextRange? = null

    /**
     * Returns whether the current chapter contains readable text without modifying its content.
     */
    suspend fun hasReadableContent(): Boolean = false

    /**
     * Returns the ordered list of sentences for the currently rendered chapter.
     *
     * Used by the on-device TTS pipeline to synthesize and highlight speech without
     * requiring media overlays. Platforms that do not support TTS return an empty list.
     */
    suspend fun getChapterSentences(): List<TtsSentence> = emptyList()

    /**
     * [getChapterSentences], told apart: null when the page did not answer (no navigator, no result, a script or parse
     * error), empty when it answered and the chapter has no sentence (an image).
     */
    suspend fun getChapterSentencesOrNull(): List<TtsSentence>? = getChapterSentences()

    /**
     * The hrefs of the reading order, in spine order. Empty when the platform cannot report
     * them. Read-aloud uses it to find the next chapter that has text (TTS-F14).
     */
    suspend fun readingOrderHrefs(): List<String> = emptyList()

    /** How many positions the book has (Readium's position list), for book page numbers; null when unknown. */
    suspend fun positionCount(): Int? = null

    /**
     * Start of each reading-order item as a fraction (0..1) of the whole book, used to draw
     * chapter ticks on the jump slider. Empty when the platform cannot compute it.
     */
    suspend fun chapterStartProgressions(): List<Double> = emptyList()

    /** Navigates to a fraction (0..1) of the whole book. Returns false when unsupported. */
    suspend fun goToTotalProgression(progression: Double): Boolean = false

    val isSearchable: Boolean get() = false
    val searchIgnoresCaseAndAccents: Boolean get() = false
    fun searchReadingOrder(): List<String> = emptyList()
    suspend fun searchChapterBoundaries(): List<com.retro99.reader.ui.reader.SearchChapterBoundary> = emptyList()

    /** Cold stream; closing collection must cancel native work and release its iterator. */
    fun search(query: String): Flow<ReaderSearchBatch> = kotlinx.coroutines.flow.flow {
        throw com.retro99.reader.ui.reader.BookNotSearchableException()
    }

    fun goToSearchResult(result: ReaderSearchResult) { throw UnsupportedOperationException() }

    /** Separate group from narration decorations. */
    fun decorateSearch(results: List<ReaderSearchResult>, selectedIndex: Int, accent: Int, soft: Int, onAccent: Int, eink: Boolean) = Unit
    fun clearSearchDecorations() = Unit
    suspend fun searchSentenceId(result: ReaderSearchResult): String? = null

    // Bookmarks and highlights. The page work itself is [SavedPageScript], shared by both
    // platforms; these are the few hooks that differ per platform.

    /**
     * Emits true when the reader selects text or changes the selection, false when the
     * selection goes away. The system selection menu is suppressed; the reader shows its own.
     */
    val selectionChanges: Flow<Boolean> get() = kotlinx.coroutines.flow.emptyFlow()

    fun clearSelection() = Unit

    /** Runs a page script in the current chapter; the raw result, or null. */
    /** Wait for a pending reflow to finish before measuring a saved word's page. */
    suspend fun awaitPageLayout() = Unit

    suspend fun runPageScript(script: String): String? = null

    /**
     * Runs a page script in the loaded page of [href] when it is not the one shown (a chapter the navigator keeps ready
     * beside it); null when that chapter is not loaded or the platform cannot reach it. [script] is made only when there
     * is a page to run it in.
     */
    suspend fun runPageScriptIn(href: String, script: () -> String): String? = null

    /** Selection bounds in navigator coordinates, including platform WebView insets. */
    suspend fun selectionForToolbar(): PageText? = SavedPageScript.parseAnchor(runPageScript(SavedPageScript.selection()))

    /**
     * When true, the platform reports taps on the reader content natively through
     * [nativeReaderTaps], and Compose's own tap zones are disabled. iOS hands interop
     * touches over to UIKit after ~150 ms, so Compose never sees more than a truncated
     * tap; the native gesture pipeline sees the full touch, and a long press that starts
     * text selection arrives as a tap cancellation instead of a tap.
     */
    val handlesNativeTaps: Boolean get() = false

    /** Native taps and sentence recognizer results in arrival order. */
    val nativeReaderTaps: Flow<NativeReaderTapEvent> get() = kotlinx.coroutines.flow.emptyFlow()

    /** A reversible bars reveal can overlap the sentence that just received the first touch. */
    fun keepSentenceRepeatOnPage(tap: NativeReaderTap, windowMs: Int) = Unit

    /** Replaces every bookmark and highlight decoration. */
    fun applySavedDecorations(marks: List<PageMark>) = Unit

    /** Ids of highlights the reader tapped. */
    val savedDecorationTaps: Flow<String> get() = kotlinx.coroutines.flow.emptyFlow()

    /**
     * Emits when the page is rebuilt under us - a rotation recreates the navigator and with it
     * the document the marks were drawn into, so they have to be drawn again.
     */
    val pageReloads: Flow<Unit> get() = kotlinx.coroutines.flow.emptyFlow()

    /**
     * A touch on the page itself ended (a swipe, a tap, a link): what the navigator moves on its
     * own, with no intent through the screen. A page move right after one is the reader's hand.
     */
    val pageTouches: Flow<Unit> get() = kotlinx.coroutines.flow.emptyFlow()

    /** A native paged horizontal swipe, used separately from general touches. */
    val manualPageSwipes: Flow<Unit> get() = kotlinx.coroutines.flow.emptyFlow()

    /** A reader gesture or key that can turn the page. Ordinary taps and layout moves do not qualify. */
    val recordedPageTurnInputs: Flow<Unit> get() = manualPageSwipes

    fun cancelScheduledSentencePageTurn() = Unit

    /** Recorded-only follow can be canceled without changing the Device Voice decoration path. */
    suspend fun followRecordedSentence(locator: LocatorState, durationMs: Long) =
        applyHighlightWithPageTurn(locator, durationMs)

    /** Move to the already playing sentence, even when it was the last one highlighted. */
    suspend fun returnToRecordedSentence(locator: LocatorState, durationMs: Long) =
        applyHighlightWithPageTurn(locator, durationMs)

    fun isVisibleFixedResource(href: String): Boolean = false

    suspend fun getVisibleFixedChapterSentences(href: String): List<TtsSentence>? = null

    /** A recorded target in a second visible resource. Null means the viewport is unknown. */
    fun hasFacingRecordedResource(href: String): Boolean? = false

    /**
     * The reader followed a link in the page and the place changes: carrying the place it leaves (read before it
     * moves, so a reader that moves first cannot change it). A return point for the return dot (R3). Android, iPhone and web.
     */
    val linkJumps: Flow<LocatorState?> get() = kotlinx.coroutines.flow.emptyFlow()
}

data class PagedTocAnchorRead(val isCurrent: Boolean, val starts: Map<String, Double>? = null)

/**
 * A tap on the reader content, with the tap point as a fraction of the navigator size. [mouse]: a
 * web mouse click, its x mirrored in a right-to-left book so the left side is the left button's.
 */
data class NativeReaderTap(val xFraction: Double, val yFraction: Double, val mouse: Boolean = false)

/** Native taps share the reader overlay's timing policy. The native sentence recognizer can cancel a pending tap. */
sealed interface NativeReaderTapEvent {
    data class Press(val tap: NativeReaderTap, val atMs: Long, val windowMs: Int) : NativeReaderTapEvent {
        internal var deferredTurnCanceled = false
            private set

        // The bridge can see the next touch while the overlay awaits a saved-content probe.
        internal fun cancelDeferredTurnIfFollowedBy(followedAtMs: Long, windowMs: Int) {
            if (followedAtMs - atMs in 0L until windowMs.toLong()) deferredTurnCanceled = true
        }
    }
    data class SentenceDoubleTap(val atMs: Long, val windowMs: Int) : NativeReaderTapEvent
}
