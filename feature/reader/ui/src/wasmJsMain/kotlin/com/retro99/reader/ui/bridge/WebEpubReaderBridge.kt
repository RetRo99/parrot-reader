@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.reader.ui.bridge

import com.retro99.reader.ui.playback.IosNarrationTicket

import com.retro99.base.ui.compose.argbToCss
import com.retro99.epub.api.isNarratedEpub
import com.retro99.reader.ui.model.PdfPosition
import com.retro99.reader.ui.model.outlinePages
import com.retro99.reader.ui.model.outlineTitle
import com.retro99.reader.ui.navigator.NativeReaderTap
import com.retro99.reader.ui.navigator.WebTtsController
import com.retro99.reader.ui.reader.SearchChapterBoundary
import kotlin.coroutines.resume
import kotlin.js.Promise
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.w3c.dom.HTMLElement

// Spike: the reader bridge on web. Swift implements this interface on iPhone with Readium Swift;
// here Readium's web navigator does the work through `globalThis.parrotReader` (reader-glue.mjs).
// Wired: open, show, page turns, taps, contents, position reports, go to a position, settings,
// scripts in the page, selection, saved highlights, search and its marks, the read-aloud mark
// and sentence taps, and narration of books with their own audio (narration-glue.mjs).

private fun jsManifestFor(path: String): String = js("(globalThis.parrotReader.files[path] || path)")
private fun jsOpen(url: String): Promise<JsAny?> =
    js("globalThis.parrotReader.open(url).then(() => globalThis.parrotNarration.open(url))")
private fun jsThen(promise: Promise<JsAny?>, ok: () -> Unit, failed: (String) -> Unit) {
    js("promise.then(() => ok(), (error) => failed(String(error && error.message || error)))")
}
private fun jsClose() { js("globalThis.parrotReader.close()") }
private fun jsCreateView(initialLocator: String?, preferences: String, background: String): HTMLElement? =
    js("globalThis.parrotReader.createView(initialLocator, preferences, background)")
private fun jsSetPreferences(preferences: String, background: String) {
    js("globalThis.parrotReader.setPreferences(preferences, background)")
}
private fun jsSetOnTap(callback: ((Double, Double) -> Unit)?) { js("globalThis.parrotReader.setOnTap(callback)") }
private fun jsSetOnTouch(callback: (() -> Unit)?) { js("globalThis.parrotReader.setOnTouch(callback)") }
private fun jsSetOnRecordedPageTurn(callback: (() -> Unit)?) { js("globalThis.parrotReader.setOnRecordedPageTurn(callback)") }
private fun jsSetOnLinkJump(callback: (() -> Unit)?) { js("globalThis.parrotReader.setOnLinkJump(callback)") }
private fun jsPageSawPointer() { js("globalThis.parrotReader.pageSaw = true") }
private fun jsSetSkipLabel(text: String) { js("globalThis.parrotReader.setSkipLabel(text)") }
private fun jsReleaseInput() { js("globalThis.parrotReader.releaseInput()") }
private fun jsNext() { js("globalThis.parrotReader.next()") }
private fun jsPrevious() { js("globalThis.parrotReader.previous()") }
private fun jsGoHref(href: String) { js("globalThis.parrotReader.goHref(href)") }
private fun jsGoLocator(json: String) { js("globalThis.parrotReader.goLocator(json)") }
private fun jsFirstVisibleSelector(): String? = js("globalThis.parrotReader.firstVisibleSelector()")
private fun jsSetOnPosition(callback: ((String, String, String?, Double, Int, Double) -> Unit)?) {
    js("globalThis.parrotReader.setOnPosition(callback)")
}
private fun jsRun(script: String): String? = js("globalThis.parrotReader.run(script)")
private fun jsSetOnSelection(callback: ((Boolean) -> Unit)?) { js("globalThis.parrotReader.setOnSelection(callback)") }
private fun jsClearSelection() { js("globalThis.parrotReader.clearSelection()") }
private fun jsGeometry(callback: (Double, Double, Double, Double, Double, Double) -> Unit) {
    js("globalThis.parrotReader.geometry(callback)")
}
private fun jsDecorate(json: String) { js("globalThis.parrotReader.decorate(json)") }
private fun jsSetOnSavedTap(callback: ((String) -> Unit)?) { js("globalThis.parrotReader.setOnSavedTap(callback)") }
private fun jsSearchable(): Boolean = js("globalThis.parrotReader.searchable()")
private fun jsSearchBoundaries(callback: (String) -> Unit) { js("globalThis.parrotReader.searchBoundaries(callback)") }
private fun jsSearch(
    query: String,
    token: String,
    onBatch: (String, Int, JsAny) -> Unit,
    onComplete: (Int) -> Unit,
    onError: (String, Boolean) -> Unit,
) { js("globalThis.parrotReader.search(query, token, onBatch, onComplete, onError)") }
private fun jsCall(callee: JsAny) { js("callee()") }
private fun jsCancelSearch(token: String) { js("globalThis.parrotReader.cancelSearch(token)") }
private fun jsDecorateSearch(json: String, selected: Int, accent: String, soft: String, eink: Boolean) {
    js("globalThis.parrotReader.decorateSearch(json, selected, accent, soft, eink)")
}
private fun jsClearSearch() { js("globalThis.parrotReader.clearSearch()") }
private fun jsSetOnSentenceTap(callback: ((String) -> Unit)?) { js("globalThis.parrotReader.setOnSentenceTap(callback)") }
private fun jsShowSentence(href: String, type: String, id: String, text: String, styles: String, follow: Boolean, done: (Boolean) -> Unit, start: Int, end: Int) {
    js("globalThis.parrotReader.showSentence(href, type, id, text, styles, follow, done, start, end)")
}
private fun jsClearSentence() { js("globalThis.parrotReader.clearSentence()") }
private fun jsReadingOrderSize(): Int = js("globalThis.parrotReader.readingOrder.length")
private fun jsReadingOrderHref(i: Int): String = js("globalThis.parrotReader.readingOrder[i]")
private fun jsTocSize(): Int = js("globalThis.parrotReader.toc.length")
private fun jsTocHref(i: Int): String = js("globalThis.parrotReader.toc[i].href")
private fun jsTocTitle(i: Int): String = js("globalThis.parrotReader.toc[i].title")
private fun jsTocLevel(i: Int): Int = js("globalThis.parrotReader.toc[i].level")
private fun jsNarrationDuration(): Double = js("globalThis.parrotNarration.duration()")
private fun jsNarrationResourceTypes(): String = js("globalThis.parrotNarration.resourceTypes()")
private fun jsNarrationResourceHrefs(): String = js("globalThis.parrotNarration.resourceHrefs()")
private fun jsNarrationLoad(done: () -> Unit) { js("globalThis.parrotNarration.load().then(() => done(), () => done())") }
private fun jsNarrationListen(
    onState: (Boolean, Double, Double) -> Unit,
    onLocator: (String, String, String?, Double) -> Unit,
    onChapterEnd: (String) -> Unit,
) { js("globalThis.parrotNarration.listen(onState, onLocator, onChapterEnd)") }
private fun jsNarrationPlay(href: String?, positionMs: Double, fragment: String?, progression: Double, fromPage: Boolean) {
    js("globalThis.parrotNarration.play(href, positionMs, fragment, progression, fromPage)")
}
private fun jsNarrationResume() { js("globalThis.parrotNarration.resume()") }
private fun jsNarrationPause() { js("globalThis.parrotNarration.pause()") }
private fun jsNarrationVolume(volume: Double) { js("globalThis.parrotNarration.volume(volume)") }
private fun jsNarrationSeek(positionMs: Double) { js("globalThis.parrotNarration.seek(positionMs)") }
private fun jsNarrationSkip(forward: Boolean) { js("globalThis.parrotNarration.skip(forward)") }
private fun jsNarrationSpeed(value: Double) { js("globalThis.parrotNarration.speed(value)") }
private fun jsNarrationMoveTo(href: String?, fragment: String) { js("globalThis.parrotNarration.moveTo(href, fragment)") }
private fun jsNarrationRetained(): Boolean = js("globalThis.parrotNarration.hasRetainedPlayback()")
private fun jsNarrationReportRetained(): Unit = js("globalThis.parrotNarration.reportRetainedPlayback()")
private fun jsNarrationForgetRetained(): Unit = js("globalThis.parrotNarration.forgetRetainedPlayback()")
private fun jsNarrationClose() { js("globalThis.parrotNarration.close()") }
// The open book's page count when it is a PDF (pdf-glue.mjs shows it), else 0.
private fun jsPdfPages(): Int = js("(globalThis.parrotReader.pdfPages || 0)")
private fun jsChapterStarts(): String = js("globalThis.parrotReaderFit.chapterStarts()")
private fun jsLocate(share: Double): String? = js("globalThis.parrotReaderFit.locate(share)")

// The font families a browser knows by itself; any other is a face reader-fit.mjs gives the page
// from a file, and its name goes into the page's CSS quoted ("Source Serif 4" is not a CSS word).
private val genericFamilies = setOf("serif", "sans-serif", "cursive", "fantasy", "monospace")

/** The HTML element Readium draws the book into; the web reader view hosts it. */
class WebReaderView(val element: HTMLElement)

private fun String.jsonString(): String =
    "\"" + replace("\\", "\\\\").replace("\"", "\\\"") + "\""


private fun JsonObject.text(name: String): String? = (get(name) as? JsonPrimitive)?.contentOrNull

private fun locatorJson(
    href: String, type: String, progression: Double?, position: Int?, totalProgression: Double?, cssSelector: String? = null,
): String {
    val locations = listOfNotNull(
        progression?.let { "\"progression\":$it" },
        position?.let { "\"position\":$it" },
        totalProgression?.let { "\"totalProgression\":$it" },
        // reader-glue.mjs opens by progression first and goes to this element only when it is not on that page.
        cssSelector?.let { "\"cssSelector\":${it.jsonString()}" },
    ).joinToString(",")
    return "{\"href\":${href.jsonString()},\"type\":${type.jsonString()},\"locations\":{$locations}}"
}

private const val NARRATION_CHAPTER_WAIT_MS = 3_000L

internal fun pageColours(settings: EpubReaderSettings, appIsDark: Boolean): Pair<String, String> =
    webPageColours(settings.theme, appIsDark).let { it.background to it.text }

// The same choices the iPhone bridge makes for Readium Swift, in Readium web's names.
// "Keep the book's formatting" leaves the layout settings unset so the book's own apply.
internal fun readerPreferencesJson(settings: EpubReaderSettings, appIsDark: Boolean): String {
    val page = webPageColours(settings.theme, appIsDark)
    val own = !settings.publisherStyles
    val align = ReadiumChoices.webTextAlign(settings.textAlign)
    val entries = listOfNotNull(
        "\"backgroundColor\":\"${page.background}\"",
        "\"textColor\":\"${page.text}\"",
        // Visited links too: the browser's purple is no easier to read on the dark page.
        "\"linkColor\":\"${page.link}\"",
        "\"visitedColor\":\"${page.link}\"",
        "\"fontSize\":${settings.fontSize}",
        // Text size as a font size, as on the phones. Readium web's default is CSS zoom on the
        // page's body, which multiplies every position the shared page scripts write there:
        // a note's marks landed past the end of the chapter and widened it, so a wrong,
        // earlier place was saved and the last page would not turn.
        // shortcut: Readium calls this preference deprecated; if it goes, keep the zoom and
        // divide the positions by the body's zoom in SavedPageScript.
        "\"deprecatedFontSize\":true",
        "\"textNormalization\":${settings.textNormalization}",
        "\"pageGutter\":${settings.marginHorizontal}",
        // Scroll mode takes its side margins from these instead (else the text meets the window's edges).
        "\"scrollPaddingLeft\":${settings.marginHorizontal}",
        "\"scrollPaddingRight\":${settings.marginHorizontal}",
        settings.scrollMode?.let { "\"scroll\":$it" },
        // Pages on screen: the glue lays them out itself (fitSpread), so "pages" is ours too.
        settings.pagesPerScreen?.let { "\"pages\":$it" },
        // null for the book's own font, not left out: Readium's submitPreferences merges, so a
        // left-out font keeps the one chosen before on the page (an added font just removed, too).
        settings.readiumFontFamily.let { "\"fontFamily\":${if (it == null) "null" else (if (it in genericFamilies) it else "\"$it\"").jsonString()}" },
        // The same for weight, line height, spacing and alignment: null puts back the book's own.
        "\"fontWeight\":${settings.readiumFontWeight?.let { (it * 400).toInt() } ?: "null"}",
        "\"lineHeight\":${if (own) settings.lineHeight else "null"}",
        "\"paragraphSpacing\":${if (own) settings.paragraphSpacing else "null"}",
        "\"textAlign\":${if (own) "\"${align.first}\"" else "null"}",
        // Readium's web navigator has no centred or end alignment: the glue sets them in the page itself.
        align.second?.takeIf { own }?.let { "\"align\":\"$it\"" },
    )
    return entries.joinToString(",", "{", "}")
}

// How read-aloud marks the spoken sentence: Android's choice of highlight, underline or both, in
// the colours of the same settings.
internal fun spokenStyleJson(settings: EpubReaderSettings): String {
    val highlight = "\"highlight\":\"${settings.highlightColorArgb.argbToCss()}\""
    val underline = "\"underline\":\"${settings.underlineColorArgb.argbToCss()}\""
    return when (settings.highlightStyle) {
        "UNDERLINE" -> "{$underline}"
        "HIGHLIGHT_UNDERLINE" -> "{$highlight,$underline}"
        else -> "{$highlight}"
    }
}

class WebEpubReaderBridge : EpubReaderBridge, RetainedNarrationBridge {
    // Where the page is, from its own reports: narration plays the page's chapter.
    private var pageHref: String? = null
    private var pageProgression: Double? = null

    private var onPlaybackState: ((PlaybackState) -> Unit)? = null
    private var onAudioLocator: ((AudioLocator) -> Unit)? = null
    private var onPlayerReady: (() -> Unit)? = null
    private var onChapterAudioCompleted: ((String) -> Unit)? = null
    private var narrationLoaded = false


    // How the spoken sentence is marked: Android's choice of highlight, underline or both, in
    // the colours of the same settings.
    private var spokenStyle = "{}"

    private fun rememberSpokenStyle(settings: EpubReaderSettings) {
        spokenStyle = spokenStyleJson(settings)
    }

    /**
     * Marks the spoken sentence and brings it onto the page; false when the page has no such
     * sentence. [text] is what is being spoken, to tell the sentence from another chapter's
     * sentence with the same id.
     */
    /** [follow] false: marked where it is, the page stays (turned away by hand, RA-13). [part]: only those characters of the element's text are marked (RA-59). */
    suspend fun showSentence(href: String, type: String, id: String, text: String, follow: Boolean = true, part: IntRange? = null): Boolean =
        suspendCancellableCoroutine { continuation ->
            jsShowSentence(href, type, id, text, spokenStyle, follow, { shown -> if (continuation.isActive) continuation.resume(shown) }, part?.first ?: -1, part?.let { it.last + 1 } ?: -1)
        }

    fun clearSentence() = jsClearSentence()

    /**
     * Marks the narrated sentence [id] of chapter [href] and brings it onto the page; returns
     * once the page shows it, false when it cannot. Ids may repeat from chapter to chapter, so
     * when the page shows another chapter it first goes there and waits for the page to say so.
     */
    suspend fun showNarration(href: String, type: String, id: String): Boolean {
        if (pageHref != href) {
            jsGoLocator("{\"href\":${href.jsonString()},\"type\":${type.jsonString()},\"locations\":{\"fragments\":[${id.jsonString()}]}}")
            if (withTimeoutOrNull(NARRATION_CHAPTER_WAIT_MS) { while (pageHref != href) delay(50) } == null) return false
        }
        return showSentence(href, type, id, "")
    }

    private fun listenToNarration() {
        jsNarrationListen(
            onState = { playing, positionMs, durationMs ->
                onPlaybackState?.invoke(PlaybackState(playing, positionMs.toLong(), durationMs.toLong()))
            },
            onLocator = { href, type, fragment, clipMs ->
                onAudioLocator?.invoke(AudioLocator(href, type, null, null, null, null, fragment, clipMs.toLong()))
            },
            onChapterEnd = { href -> onChapterAudioCompleted?.invoke(href) },
        )
    }
    override fun openPublication(filePath: String, onSuccess: () -> Unit, onError: (String) -> Unit) {
        listenToNarration()
        outline = null
        jsThen(jsOpen(jsManifestFor(filePath)), onSuccess, onError)
    }

    override fun closePublication() {
        WebTtsController.stopForPublicationChange()
        jsNarrationClose()
        narrationLoaded = false
        pageHref = null
        pageProgression = null
        outline = null
        jsClose()
    }

    override fun createReaderViewController(settings: EpubReaderSettings): Any? {
        rememberSpokenStyle(settings)
        val initial = settings.initialPosition?.let {
            if (jsPdfPages() > 0) pdfLocatorJson(it.position, it.totalProgression)
            else locatorJson(it.href, it.type, it.progression, it.position, it.totalProgression, it.cssSelector)
        }
        return jsCreateView(initial, preferencesJson(settings), colours(settings).first)?.let(::WebReaderView)
    }

    /** Whether the app is drawn dark; set by the web reader view, read for "Match app". */
    var appIsDark: Boolean = true

    private fun colours(settings: EpubReaderSettings) = pageColours(settings, appIsDark)
    private fun preferencesJson(settings: EpubReaderSettings) = readerPreferencesJson(settings, appIsDark)

    override fun goToNextPage() = jsNext()
    override fun goToPreviousPage() = jsPrevious()
    override fun goToChapter(href: String) = jsGoHref(href)
    override fun goToPosition(
        href: String, type: String, progression: Double?, position: Int?, totalProgression: Double?, cssSelector: String?,
    ) = jsGoLocator(
        if (jsPdfPages() > 0) pdfLocatorJson(position, totalProgression)
        else locatorJson(href, type, progression, position, totalProgression, cssSelector),
    )

    // A PDF place is its page, the same on every platform (PdfPosition): a saved place from
    // another device that has only the share of the book still finds its page.
    private fun pdfLocatorJson(position: Int?, totalProgression: Double?): String =
        locatorJson(PdfPosition.HREF, PdfPosition.TYPE, null, PdfPosition.page(position, totalProgression, jsPdfPages()), null)

    /** The first element on the page as the phones' place names it (Readium Kotlin's rule). */
    fun firstVisibleSelector(): String? = jsFirstVisibleSelector()

    override fun setSettings(settings: EpubReaderSettings) {
        rememberSpokenStyle(settings)
        jsSetPreferences(preferencesJson(settings), colours(settings).first)
    }

    override fun setOnPositionChangedCallback(callback: ((PositionLocator) -> Unit)?) =
        jsSetOnPosition(callback?.let { report ->
            { href, type, title, progression, position, totalProgression ->
                pageHref = href
                pageProgression = progression.takeIf { it >= 0 }
                val pages = jsPdfPages()
                // pdf-glue.mjs reports the page; the rest is Android's PDF place (PdfPosition).
                if (pages > 0) PdfPosition.locator(position, pages, PdfPosition.outlineTitle(pdfOutline(), position)).let { page ->
                    report(PositionLocator(page.href, page.type, page.title, page.progression, page.position, page.totalProgression))
                } else report(PositionLocator(
                    href = href,
                    type = type,
                    title = title,
                    progression = progression.takeIf { it >= 0 },
                    position = position.takeIf { it >= 0 },
                    totalProgression = totalProgression.takeIf { it >= 0 },
                ))
            }
        })

    /** Where each reading-order file starts, as a share of the book (Readium's position list). */
    fun chapterStartProgressions(): List<Double> = if (jsPdfPages() > 0) listOf(0.0) else
        Json.parseToJsonElement(jsChapterStarts()).jsonArray.mapNotNull { it.jsonPrimitive.doubleOrNull }

    /** Goes to a share of the book, placed as Readium's locateProgression places it. */
    fun goToTotalProgression(share: Double): Boolean =
        if (jsPdfPages() > 0) { jsGoLocator(pdfLocatorJson(null, share)); true }
        else jsLocate(share)?.let { jsGoLocator(it); true } ?: false

    // The PDF's outline as (page, title), read once per book.
    private var outline: List<Pair<Int, String>>? = null
    private fun pdfOutline(): List<Pair<Int, String>> =
        outline ?: PdfPosition.outlinePages(getTableOfContents().map { it.href to it.title }).also { outline = it }

    override fun getTableOfContents(): List<TocItem> =
        List(jsTocSize()) { TocItem(href = jsTocHref(it), title = jsTocTitle(it), level = jsTocLevel(it)) }

    override fun setOnReaderTapCallback(callback: ((NativeReaderTap) -> Unit)?) =
        jsSetOnTap(callback?.let { report -> { x, y -> report(NativeReaderTap(x, y)) } })

    /**
     * Called by the web reader view when a press reaches it in Compose, which means no Compose
     * control (bar, sheet, dialog) is under the pointer and the page may keep the press.
     */
    fun pageSawPointer() = jsPageSawPointer()

    /** The text of the button that takes the keyboard from the page to the reader's controls. */
    fun setSkipLabel(text: String) = jsSetSkipLabel(text)

    /** Called when the reader view leaves the screen: Compose takes presses itself again. */
    fun releaseInput() = jsReleaseInput()
    override fun setOnSentenceTapCallback(callback: ((String, String?) -> Unit)?) =
        jsSetOnSentenceTap(callback?.let { report -> { fragmentId -> report(fragmentId, null) } })
    override fun hasMediaOverlays(): Boolean =
        isNarratedEpub(jsNarrationDuration(), jsNarrationResourceTypes().split("\n"), jsNarrationResourceHrefs().split("\n"))
    override fun initializeMediaOverlays(onReady: () -> Unit) {
        if (narrationLoaded) {
            onReady()
            onPlayerReady?.invoke()
            return
        }
        jsNarrationLoad {
            narrationLoaded = true
            onReady()
            onPlayerReady?.invoke()
        }
    }
    // The page's chapter, from the given position, else the page's first narrated sentence.
    override fun playAudio(initialPositionMs: Long?, ticket: IosNarrationTicket?) =
        jsNarrationPlay(pageHref, initialPositionMs?.toDouble() ?: -1.0, null, pageProgression ?: -1.0, fromPage = true)
    override fun resumeAudio(ticket: IosNarrationTicket?) = jsNarrationResume()
    override fun pauseAudio() = jsNarrationPause()
    override fun setAudioVolume(volume: Float) = jsNarrationVolume(volume.toDouble())
    override fun seekToAudioPosition(timestampMs: Long) = jsNarrationSeek(timestampMs.toDouble())
    override fun setPlaybackSpeed(speed: Float) = jsNarrationSpeed(speed.toDouble())
    override fun skipForward() = jsNarrationSkip(true)
    override fun skipBackward() = jsNarrationSkip(false)
    override fun playFromFragment(fragmentId: String, chapterHref: String?, ticket: IosNarrationTicket?) =
        jsNarrationPlay(chapterHref?.substringBefore('#') ?: pageHref, -1.0, fragmentId, -1.0, fromPage = false)
    // "": the page's first narrated sentence.
    override fun updatePositionForFragment(fragmentId: String) = jsNarrationMoveTo(pageHref, fragmentId)
    override fun hasRetainedNarration(): Boolean = jsNarrationRetained()
    override fun reportRetainedNarration() = jsNarrationReportRetained()
    override fun forgetRetainedNarration() = jsNarrationForgetRetained()
    override fun setOnPlaybackStateChangedCallback(callback: ((PlaybackState) -> Unit)?) { onPlaybackState = callback }
    override fun setOnAudioLocatorChangedCallback(callback: ((AudioLocator) -> Unit)?) { onAudioLocator = callback }
    override fun setOnMediaPlayerReadyCallback(callback: (() -> Unit)?) { onPlayerReady = callback }
    override fun setOnChapterAudioCompletedCallback(callback: ((String) -> Unit)?) { onChapterAudioCompleted = callback }
    // IosBookController marks narration through showNarration and waits for it; this is the
    // same without waiting, for any other caller.
    override fun applyAudioHighlight(locator: AudioLocator) {
        val id = locator.fragment ?: return
        if (locator.href == pageHref) jsShowSentence(locator.href, locator.type, id, "", spokenStyle, true, {}, -1, -1)
    }
    override fun markAudioHighlight(locator: AudioLocator) {
        val id = locator.fragment ?: return
        if (locator.href == pageHref) jsShowSentence(locator.href, locator.type, id, "", spokenStyle, false, {}, -1, -1)
    }
    override fun goToAudioHighlight(locator: AudioLocator) = applyAudioHighlight(locator)
    override fun clearAudioHighlight() = clearSentence()
    override fun pdfPageCount(): Int = jsPdfPages().coerceAtLeast(0)
    override fun chapterStartProgressions(callback: (List<Double>) -> Unit) = callback(chapterStartProgressions())
    // A press, a wheel turn or a key on the page: read-aloud takes the page move after it for the reader's own (QA-BUG-0724).
    override fun setOnPageTouchCallback(callback: (() -> Unit)?) = jsSetOnTouch(callback)

    override fun setOnRecordedPageTurnCallback(callback: (() -> Unit)?) = jsSetOnRecordedPageTurn(callback)
    override fun setOnLinkJumpCallback(callback: ((PositionLocator?) -> Unit)?) =
        jsSetOnLinkJump(callback?.let { report -> { report(null) } })
    // The saved highlights are the page glue's own drawing.
    override fun redrawSavedDecorations() = Unit
    override fun evaluateJavaScript(script: String, callback: (String?) -> Unit) = callback(jsRun(script))
    override fun isSearchable(): Boolean = jsSearchable()
    // Opening a saved item also checks its file against this list.
    override fun searchReadingOrder(): List<String> = List(jsReadingOrderSize(), ::jsReadingOrderHref)
    override fun searchChapterBoundaries(callback: (List<SearchChapterBoundary>) -> Unit) = jsSearchBoundaries { json ->
        callback(Json.parseToJsonElement(json).jsonArray.map {
            SearchChapterBoundary(it.jsonObject.text("href").orEmpty(), it.jsonObject["progression"]?.jsonPrimitive?.doubleOrNull)
        })
    }
    override fun search(
        query: String,
        token: String,
        onBatch: (List<SearchResultLocator>, Int, () -> Unit) -> Unit,
        onComplete: (Int) -> Unit,
        onError: (String, Boolean) -> Unit,
    ) = jsSearch(query, token, { json, count, acknowledge ->
        // A batch is one file's matches as Readium locators; the list shows their words with
        // white space collapsed, the locator keeps them as the page has them.
        val locators = Json.parseToJsonElement(json).jsonArray
        onBatch(locators.mapIndexed { i, element ->
            val locator = element.jsonObject
            val at = locator["locations"]?.jsonObject
            val text = locator["text"]?.jsonObject
            fun shown(name: String) = text?.text(name)?.replace(Regex("\\s+"), " ")
            SearchResultLocator(
                href = locator.text("href").orEmpty(),
                type = locator.text("type").orEmpty(),
                title = locator.text("title"),
                progression = at?.get("progression")?.jsonPrimitive?.doubleOrNull,
                position = at?.get("position")?.jsonPrimitive?.intOrNull,
                totalProgression = at?.get("totalProgression")?.jsonPrimitive?.doubleOrNull,
                before = shown("before"),
                match = shown("highlight"),
                after = shown("after"),
                index = count - locators.size + i,
                locatorJson = element.toString(),
            )
        }, count) { jsCall(acknowledge) }
    }, onComplete, onError)
    override fun cancelSearch(token: String) = jsCancelSearch(token)
    override fun goToSearchLocator(locatorJson: String) = jsGoLocator(locatorJson)
    override fun decorateSearch(locators: List<String>, selectedIndex: Int, accent: Int, soft: Int, eink: Boolean) =
        jsDecorateSearch(locators.joinToString(",", "[", "]"), selectedIndex, accent.argbToCss(), soft.argbToCss(), eink)
    override fun clearSearchDecorations() = jsClearSearch()
    override fun setOnSelectionChangedCallback(callback: ((Boolean) -> Unit)?) = jsSetOnSelection(callback)
    override fun clearSelection() = jsClearSelection()

    override fun webViewGeometry(callback: (EpubWebViewGeometry?) -> Unit) {
        var geometry: EpubWebViewGeometry? = null // stays null when no page is showing
        jsGeometry { x, y, width, height, rootWidth, rootHeight ->
            geometry = EpubWebViewGeometry(x, y, width, height, rootWidth, rootHeight)
        }
        callback(geometry)
    }

    override fun applySavedDecorations(decorations: List<SavedDecorationLocator>) = jsDecorate(
        buildJsonArray {
            for (mark in decorations) addJsonObject {
                put("id", mark.id)
                put("href", mark.href)
                put("type", mark.type)
                put("progression", mark.progression)
                put("before", mark.before)
                put("highlight", mark.highlight)
                put("after", mark.after)
                put("tint", mark.fill.argbToCss())
            }
        }.toString(),
    )

    override fun setOnSavedDecorationTapCallback(callback: ((String) -> Unit)?) = jsSetOnSavedTap(callback)
}
