package com.retro99.reader.ui.bridge

import com.retro99.reader.ui.playback.IosNarrationTicket

import com.retro99.reader.ui.navigator.NativeReaderTap
import com.retro99.reader.ui.reader.SearchChapterBoundary

/** A bridge with no reader behind it: records what the shared code asks and lets a test answer. */
internal class FakeEpubReaderBridge : EpubReaderBridge {
    val calls = mutableListOf<String>()

    /** The answer to a page script; null by default. */
    var scriptAnswer: (String) -> String? = { null }
    var mediaOverlays = false

    /** Opens wait here until the test calls one. */
    val pendingOpens = mutableListOf<() -> Unit>()

    /** Opens that fail when the test calls them. */
    val pendingFailures = mutableListOf<() -> Unit>()

    /** The publication the bridge holds, as Swift's does: only the latest open (no close after it) sets it. */
    var openedPath: String? = null
    private var openGeneration = 0

    var onPosition: ((PositionLocator) -> Unit)? = null
    var onPlaybackState: ((PlaybackState) -> Unit)? = null

    override fun openPublication(filePath: String, onSuccess: () -> Unit, onError: (String) -> Unit) {
        calls += "open $filePath"
        val generation = ++openGeneration
        pendingOpens += {
            if (generation == openGeneration) { openedPath = filePath; onSuccess() } else onError("Superseded by a later open")
        }
        pendingFailures += { onError("Failed to open $filePath") }
    }
    override fun closePublication() {
        calls += "close"
        openGeneration++
        openedPath = null
    }
    override fun createReaderViewController(settings: EpubReaderSettings): Any? = null
    override fun goToNextPage() { calls += "next" }
    override fun goToPreviousPage() { calls += "previous" }
    override fun goToChapter(href: String) { calls += "chapter $href" }
    override fun goToPosition(href: String, type: String, progression: Double?, position: Int?, totalProgression: Double?, cssSelector: String?) {
        calls += "goToPosition $href $progression $position $totalProgression $cssSelector"
    }
    override fun setSettings(settings: EpubReaderSettings) { calls += "settings" }
    override fun setOnPositionChangedCallback(callback: ((PositionLocator) -> Unit)?) { onPosition = callback }
    var onSentenceTap: ((String, String?) -> Unit)? = null
    override fun setOnSentenceTapCallback(callback: ((String, String?) -> Unit)?) { onSentenceTap = callback }
    override fun hasMediaOverlays(): Boolean = mediaOverlays
    var deferMediaOverlayPreparation = false
    private val audioPreparation = mutableListOf<() -> Unit>()

    override fun initializeMediaOverlays(onReady: () -> Unit) {
        if (deferMediaOverlayPreparation) audioPreparation += onReady else onReady()
    }

    fun finishMediaOverlayPreparation() {
        deferMediaOverlayPreparation = false
        val callbacks = audioPreparation.toList()
        audioPreparation.clear()
        callbacks.forEach { it() }
    }
    private var narrationTicket: IosNarrationTicket? = null
    override fun playAudio(initialPositionMs: Long?, ticket: IosNarrationTicket?) {
        narrationTicket = ticket
        calls += "play $initialPositionMs"
    }
    override fun resumeAudio(ticket: IosNarrationTicket?) {
        narrationTicket = ticket
        calls += "resume"
    }
    override fun pauseAudio() { calls += "pause" }
    override fun cancelNarration(ticket: IosNarrationTicket) {
        if (narrationTicket !== ticket) return
        narrationTicket = null
        pauseAudio()
    }
    override fun ownsNarration(ticket: IosNarrationTicket) = narrationTicket === ticket
    override fun setAudioVolume(volume: Float) = Unit
    override fun seekToAudioPosition(timestampMs: Long) = Unit
    override fun setPlaybackSpeed(speed: Float) = Unit
    override fun skipForward() { calls += "skipForward" }
    override fun skipBackward() { calls += "skipBackward" }
    override fun playFromFragment(fragmentId: String, chapterHref: String?, ticket: IosNarrationTicket?) {
        narrationTicket = ticket
        calls += "playFrom $fragmentId $chapterHref"
    }
    override fun updatePositionForFragment(fragmentId: String) { calls += "moveTo $fragmentId" }
    /** True: the player loads the next chapter at an "End of ch." pause (iPhone); false: the web. */
    var cues = false
    override fun cueChapterStart(chapterHref: String): Boolean { calls += "cue $chapterHref"; return cues }
    override fun setOnPlaybackStateChangedCallback(callback: ((PlaybackState) -> Unit)?) { onPlaybackState = callback }
    override fun setOnAudioLocatorChangedCallback(callback: ((AudioLocator) -> Unit)?) = Unit
    override fun setOnMediaPlayerReadyCallback(callback: (() -> Unit)?) = Unit
    override fun setOnChapterAudioCompletedCallback(callback: ((String) -> Unit)?) = Unit
    /** "apply" (Swift also goes to the sentence) or "mark" (the page stays), in order. */
    val highlights = mutableListOf<String>()
    override fun applyAudioHighlight(locator: AudioLocator) { highlights += "apply" }
    override fun markAudioHighlight(locator: AudioLocator) { highlights += "mark" }
    override fun goToAudioHighlight(locator: AudioLocator) = Unit
    override fun clearAudioHighlight() = Unit
    override fun evaluateJavaScript(script: String, callback: (String?) -> Unit) = callback(scriptAnswer(script))
    override fun getTableOfContents(): List<TocItem> = emptyList()
    override fun pdfPageCount(): Int = 0
    override fun isSearchable(): Boolean = false
    override fun searchReadingOrder(): List<String> = emptyList()
    override fun searchChapterBoundaries(callback: (List<SearchChapterBoundary>) -> Unit) = callback(emptyList())
    override fun chapterStartProgressions(callback: (List<Double>) -> Unit) = callback(emptyList())
    override fun search(
        query: String,
        token: String,
        onBatch: (List<SearchResultLocator>, Int, () -> Unit) -> Unit,
        onComplete: (Int) -> Unit,
        onError: (String, Boolean) -> Unit,
    ) = onComplete(0)
    override fun cancelSearch(token: String) = Unit
    override fun goToSearchLocator(locatorJson: String) { calls += "goToSearchLocator" }
    override fun decorateSearch(locators: List<String>, selectedIndex: Int, accent: Int, soft: Int, eink: Boolean) = Unit
    override fun clearSearchDecorations() = Unit
    override fun setOnSelectionChangedCallback(callback: ((Boolean) -> Unit)?) = Unit
    override fun clearSelection() = Unit
    override fun setOnReaderTapCallback(callback: ((NativeReaderTap) -> Unit)?) = Unit
    override fun setOnPageTouchCallback(callback: (() -> Unit)?) = Unit
    override fun setOnLinkJumpCallback(callback: ((PositionLocator?) -> Unit)?) = Unit
    override fun webViewGeometry(callback: (EpubWebViewGeometry?) -> Unit) = callback(null)
    override fun applySavedDecorations(decorations: List<SavedDecorationLocator>) = Unit
    override fun redrawSavedDecorations() = Unit
    override fun setOnSavedDecorationTapCallback(callback: ((String) -> Unit)?) = Unit
}
