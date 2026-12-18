package com.retro99.reader.ui.bridge

import com.retro99.reader.ui.playback.IosNarrationTicket

import com.retro99.reader.ui.navigator.NativeReaderTap

/**
 * The reader bridge of iPhone and web: Readium Swift (ReadiumEpubReaderBridge.swift, registered
 * at app startup) or the web's Readium TS (WebEpubReaderBridge). The Kotlin code above it is the
 * same for both (IosBookController, IosAudioController).
 */
interface EpubReaderBridge {
    /**
     * Opens an EPUB publication from the given file path.
     * @param filePath The absolute path to the EPUB file
     * @param onSuccess Called when the publication is successfully opened
     * @param onError Called with an error message if opening fails
     */
    fun openPublication(
        filePath: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    )

    /**
     * Closes the currently open publication and releases resources.
     */
    fun closePublication()

    /**
     * Creates the view that shows the book: a UIViewController on iPhone, a WebReaderView on web.
     * @param settings The initial reader settings to apply
     * @return The view, or null if no publication is open
     */
    fun createReaderViewController(settings: EpubReaderSettings): Any?

    /**
     * Navigates to the next page/resource in the publication.
     */
    fun goToNextPage()

    /**
     * Navigates to the previous page/resource in the publication.
     */
    fun goToPreviousPage()

    /**
     * Navigates to a specific chapter by its href.
     * @param href The href of the chapter to navigate to
     */
    fun goToChapter(href: String)

    /**
     * Navigates to a specific position in the publication.
     * @param href The href of the resource
     * @param type The media type of the resource
     * @param progression The progression within the resource (0.0 to 1.0)
     * @param position The position index, if available
     * @param totalProgression The share of the whole book, used when [href] isn't one of the
     *   publication's resources (e.g. an Audiobookshelf CFI) instead of the start of the book
     */
    fun goToPosition(
        href: String,
        type: String,
        progression: Double?,
        position: Int?,
        totalProgression: Double?,
        // The first element shown, as Readium Kotlin names it; the web goes to it, Swift ignores it.
        cssSelector: String? = null,
    )

    /**
     * Applies reader settings to the publication.
     * @param settings The reader settings to apply
     */
    fun setSettings(settings: EpubReaderSettings)

    /**
     * Sets a callback to be invoked when the reading position changes.
     * @param callback The callback to invoke with position data, or null to clear
     */
    fun setOnPositionChangedCallback(callback: ((PositionLocator) -> Unit)?)

    /**
     * Sets a callback to be invoked when the user taps on a sentence element.
     * Double-tap detection is handled natively in Kotlin for consistent timing control.
     *
     * @param callback The fragment ID and its resource href when known, or null to clear the callback.
     */
    fun setOnSentenceTapCallback(callback: ((String, String?) -> Unit)?)

    // Media playback methods for ReadAloud books

    /**
     * Whether the publication has media overlays (audio narration).
     * @return true if the publication has SMIL files or audio resources
     */
    fun hasMediaOverlays(): Boolean

    /**
     * Initializes the media overlay player.
     * Should be called before attempting to play audio.
     * @param onReady Called when initialization is complete
     */
    fun initializeMediaOverlays(onReady: () -> Unit)

    /**
     * Starts audio playback for the current chapter, optionally seeking to a specific position.
     * @param initialPositionMs Optional initial position in milliseconds to seek to before playing
     */
    fun playAudio(initialPositionMs: Long? = null, ticket: IosNarrationTicket? = null)

    fun playAudioAtSavedFile(initialPositionMs: Long?, chapterHref: String, audioFile: String, ticket: IosNarrationTicket?) =
        playAudio(initialPositionMs, ticket)

    fun narrationFileAt(chapterHref: String, positionMs: Long): String? = null

    /**
     * Resumes audio playback from the current position without seeking.
     */
    fun resumeAudio(ticket: IosNarrationTicket? = null)

    fun cancelNarration(ticket: IosNarrationTicket) = Unit

    fun ownsNarration(ticket: IosNarrationTicket): Boolean = false

    /**
     * Pauses audio playback.
     */
    fun pauseAudio()

    /** Narration's volume, 0 to 1, for the sleep timer's fade. */
    fun setAudioVolume(volume: Float)

    /**
     * Seeks to a specific audio position.
     * @param timestampMs The position in milliseconds
     */
    fun seekToAudioPosition(timestampMs: Long)

    /**
     * Sets the playback speed.
     * @param speed The playback speed (e.g., 0.5, 1.0, 1.5, 2.0)
     */
    fun setPlaybackSpeed(speed: Float)

    /**
     * Skips forward by a fixed increment (10 seconds).
     * Uses the player's authoritative position.
     */
    fun skipForward()

    /**
     * Skips backward by a fixed increment (10 seconds).
     * Uses the player's authoritative position.
     */
    fun skipBackward()

    /**
     * Starts audio playback from a specific text fragment (sentence).
     * Used when user double-taps on a sentence to start playback from that point.
     *
     * @param fragmentId The fragment ID of the sentence (e.g., "chapter44.xhtml-sentence50")
     * @param chapterHref Optional chapter href. If null, uses the current chapter.
     */
    fun playFromFragment(fragmentId: String, chapterHref: String? = null, ticket: IosNarrationTicket? = null)

    /**
     * Updates the audio position to match a given text fragment ID without starting playback.
     *
     * This is used when the user navigates while audio is not playing, so the seek bar
     * reflects where playback would start. The position is emitted through the playback
     * state callback.
     *
     * @param fragmentId The fragment ID of the sentence (e.g., "chapter44.xhtml-sentence50")
     */
    fun updatePositionForFragment(fragmentId: String)

    /**
     * "End of ch." at a chapter's end: pauses and loads the first chapter with audio from
     * [chapterHref] on, paused at its first sentence (lit, so the page goes there), and reports that
     * through the playback state callback. False when it did not (the web has none: it keeps its own
     * chapter-end behaviour, and Play starts [chapterHref]).
     */
    fun cueChapterStart(chapterHref: String): Boolean = false

    /**
     * Sets a callback to be invoked when the audio playback state changes.
     * @param callback The callback with isPlaying state and current position in ms
     */
    fun setOnPlaybackStateChangedCallback(callback: ((PlaybackState) -> Unit)?)

    /**
     * Sets a callback to be invoked when the audio locator changes.
     * @param callback The callback with locator details for highlighting
     */
    fun setOnAudioLocatorChangedCallback(callback: ((AudioLocator) -> Unit)?)

    /**
     * Sets a callback to be invoked when the media player is ready.
     * @param callback The callback to invoke when the player is ready
     */
    fun setOnMediaPlayerReadyCallback(callback: (() -> Unit)?)

    /**
     * Sets a callback to be invoked when the current chapter's audio playback completes.
     * Used to trigger auto-play of the next chapter.
     *
     * @param callback The callback with the href of the completed chapter, or null to clear
     */
    fun setOnChapterAudioCompletedCallback(callback: ((String) -> Unit)?)

    /**
     * Applies a highlight for the given audio locator in the navigator.
     */
    fun applyAudioHighlight(locator: AudioLocator)

    /**
     * Draws the read aloud highlight without moving the page: the reader turned away by hand
     * (RA-13). The next [applyAudioHighlight] of the same sentence still goes to it.
     */
    fun markAudioHighlight(locator: AudioLocator)

    /**
     * A reopen's landing: draws the highlight and goes to the page that shows the sentence,
     * even when that sentence is already the highlighted one (round 4, finding 2).
     */
    fun goToAudioHighlight(locator: AudioLocator)

    fun returnToRecordedHighlight(locator: AudioLocator, allowPaused: Boolean, onComplete: () -> Unit) {
        goToAudioHighlight(locator)
        onComplete()
    }

    fun cancelRecordedReturnHighlight() = Unit

    /** Removes the highlight [applyAudioHighlight] drew, if any (read aloud stopping). */
    fun clearAudioHighlight()

    /**
     * Evaluates JavaScript in the navigator's WebView.
     *
     * This is used for checking sentence visibility by querying element positions
     * via getClientRects().
     *
     * @param script The JavaScript code to evaluate
     * @param callback Called with the result string, or null if evaluation failed
     */
    fun evaluateJavaScript(script: String, callback: (String?) -> Unit)

    fun enableSentenceTapDetection(script: String) = evaluateJavaScript(script) {}

    /**
     * Like [evaluateJavaScript], in the loaded page of [href] that is not the one shown (a chapter the navigator keeps
     * ready beside it); the callback gets null when that chapter is not loaded. Only the iPhone navigator can do this;
     * the web reader pins its marks in every loaded frame itself.
     */
    fun evaluateJavaScriptIn(href: String, script: String, callback: (String?) -> Unit) = callback(null)

    /**
     * Gets the table of contents for the current publication.
     * @return A list of TOC items, or empty list if no publication is open
     */
    fun getTableOfContents(): List<TocItem>

    /** Pages of the open publication when it is a PDF, else 0. */
    fun pdfPageCount(): Int

    fun isSearchable(): Boolean
    fun searchReadingOrder(): List<String>
    fun searchChapterBoundaries(callback: (List<com.retro99.reader.ui.reader.SearchChapterBoundary>) -> Unit)
    /** Whole-book fraction where each reading-order item starts; empty when unknown. */
    fun chapterStartProgressions(callback: (List<Double>) -> Unit)
    fun search(query: String, token: String, onBatch: (List<SearchResultLocator>, Int, () -> Unit) -> Unit,
        onComplete: (Int) -> Unit, onError: (String, Boolean) -> Unit)
    fun cancelSearch(token: String)
    fun goToSearchLocator(locatorJson: String)
    fun decorateSearch(locators: List<String>, selectedIndex: Int, accent: Int, soft: Int, eink: Boolean)
    fun clearSearchDecorations()

    // Bookmarks and highlights. The system edit menu is suppressed; [callback] receives
    // true whenever the reader selects text or changes the selection.
    fun setOnSelectionChangedCallback(callback: ((Boolean) -> Unit)?)
    fun clearSelection()

    /**
     * Called with a content tap, with the point as a fraction of the navigator size.
     * Long presses that start text selection are never reported: they arrive as a tap
     * cancellation natively instead.
     */
    fun setOnReaderTapCallback(callback: ((NativeReaderTap) -> Unit)?)

    /** Called when any touch on the page ends (a swipe, a tap, a link), whatever the navigator does with it. */
    fun setOnPageTouchCallback(callback: (() -> Unit)?)

    fun setOnRecordedPageTurnCallback(callback: (() -> Unit)?) = Unit

    fun hasFacingRecordedResource(href: String): Boolean? = false

    /** How many resources the navigator shows now (two on a facing spread, one on a single page). */
    fun visibleResourceCount(): Int = 0

    /** An internal link moved. Native supplies the captured origin before reporting the destination. */
    fun setOnLinkJumpCallback(callback: ((PositionLocator?) -> Unit)?)

    /**
     * Frame of the navigator's visible WebView relative to the navigator root, plus the root
     * size, all in points (points and CSS px are both dp here). Lets Kotlin map rects measured
     * inside the WebView onto the Compose space the selection toolbar is anchored in.
     */
    fun webViewGeometry(callback: (EpubWebViewGeometry?) -> Unit)

    /** Replaces every saved highlight on the page. */
    fun applySavedDecorations(decorations: List<SavedDecorationLocator>)

    /** Draws the saved highlights again from their quotes if the page no longer shows them as saved. */
    fun redrawSavedDecorations()

    /** Called with a saved item's id when the reader taps its highlight. */
    fun setOnSavedDecorationTapCallback(callback: ((String) -> Unit)?)
}

/**
 * Registry for the EPUB reader bridge.
 * Swift code registers its implementation here at app startup.
 */
object EpubReaderBridgeRegistry {
    private var bridge: EpubReaderBridge? = null

    /**
     * Registers the Swift implementation of the EPUB reader bridge.
     * Should be called from Swift during app initialization.
     */
    fun register(bridge: EpubReaderBridge) {
        this.bridge = bridge
    }

    /**
     * Gets the registered bridge implementation.
     * @return The bridge, or null if not registered
     */
    fun getBridge(): EpubReaderBridge? = bridge

    /**
     * Checks if a bridge has been registered.
     */
    fun isRegistered(): Boolean = bridge != null
}

// What the shared bridge code asks of the platform (ReaderBridgeHooks.ios.kt / .wasmJs.kt).

/** The open book's language; null where the bridge does not say (the sheet then uses the device's). */
internal expect fun bookLanguage(): String?

/** Takes narration's entry off the lock screen (web: media-session.mjs); the iPhone's follows the mini player. */
internal expect fun clearNarrationMediaEntry()

/** The web media element remains available after its reader callbacks detach. */
interface RetainedNarrationBridge {
    fun hasRetainedNarration(): Boolean
    fun reportRetainedNarration()
    fun forgetRetainedNarration()
}
