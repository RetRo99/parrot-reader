package com.retro99.reader.ui.navigator

import com.retro99.reader.domain.model.ReaderSettingsDomainModel.Companion.DEFAULT_DOUBLE_TAP_TIMEOUT_MS
import com.retro99.base.nowMillis
import com.retro99.reader.ui.bridge.AudioLocator
import com.retro99.reader.ui.bridge.EpubReaderBridge
import com.retro99.reader.ui.bridge.EpubWebViewGeometry
import com.retro99.reader.ui.bridge.EpubReaderSettings
import com.retro99.reader.ui.bridge.PositionLocator
import com.retro99.reader.ui.bridge.SavedDecorationLocator
import com.retro99.reader.ui.reader.ReaderSearchResult
import com.retro99.reader.ui.reader.ReaderSearchBatch
import com.retro99.reader.ui.reader.BookNotSearchableException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import com.retro99.reader.ui.tts.TtsSentence
import com.retro99.reader.ui.model.ChapterInfo
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.base.text.sameChapterHref
import com.retro99.server.api.TextAnchor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.resume
import kotlin.math.abs

/**
 * [BookController] above the [EpubReaderBridge], the same on iPhone and web. Each platform's
 * IosBookController (iosMain, wasmJsMain) adds only what its reader does differently: the open
 * methods below, defaulting to the iPhone's Readium Swift.
 */
abstract class BridgeBookController(
    protected val bridge: EpubReaderBridge,
) : BookController {

    // --- Platform parts ---

    /** Puts the words back after a reflow (ShownPlace); the web's reader-glue.mjs keeps the place itself. */
    protected open val keepsPlaceOnReflow: Boolean get() = true

    /** Scroll mode's screen step (ScrollPageStep) is taken here; the web's reader-glue.mjs takes it itself. */
    protected open val stepsScrollPages: Boolean get() = true

    /** Blank pages Readium adds at a chapter's end (ChapterPageCalculator). */
    protected open val blankEndPages: Int get() = 1

    /** The selection's viewport is the window, not the reader's frame (PageSize.window). */
    protected open val toolbarInWindow: Boolean get() = false

    /** Whether the last press on the page was a finger's; a mouse's double-click selects a word. */
    protected open fun lastPressByFinger(): Boolean = true

    /** A tap as the shared reader takes it. */
    protected open fun pointerTap(tap: NativeReaderTap): NativeReaderTap = tap

    /** The first element shown, as Readium Kotlin names it, saved with the place. */
    protected open fun firstVisibleSelector(): String? = null

    /** The saved place of a PDF page; null for any other book. */
    protected open fun pdfLocator(locator: PositionLocator): LocatorState? = null

    /** Goes to a stored place in a reflowable book. */
    protected open fun goToPlace(href: String, type: String, progression: Double?, position: Int?, totalProgression: Double?, cssSelector: String?) =
        bridge.goToPosition(href, type, progression, position, totalProgression, cssSelector)

    /** Opens the page a saved place names when the book is a PDF; false for any other book. */
    protected open fun goToPdfPage(position: Int?, totalProgression: Double?): Boolean = false

    /** Pages side by side the bridge is told: the iPhone's as shown ([setPagesShown]). */
    protected open fun pagesPerScreen(asked: Int?): Int? = pagesShown

    /** The selection's rect for the toolbar, in the page's CSS px. */
    protected open suspend fun selectionRect(text: PageText): PageRect? = text.rect

    /** Draws the read aloud highlight of [locator]; false when the page cannot show it (no page turn then). */
    protected abstract suspend fun showHighlight(locator: LocatorState, fragmentId: String?, follow: Boolean): Boolean

    /** Draws the highlight with no turn of its own: at the sentence when [goToSentence], else where it is (RA-13). */
    protected abstract suspend fun markHighlight(locator: LocatorState, goToSentence: Boolean)

    // --- Shared ---

    override val hasMediaOverlays: Boolean
        get() = bridge.hasMediaOverlays()

    private val _currentLocator = MutableSharedFlow<LocatorState>(
        replay = 1,
        extraBufferCapacity = 1,
    )
    override val currentLocator: Flow<LocatorState> = _currentLocator

    /**
     * SharedFlow for emitting double-tap events on sentence elements.
     * Gesture events are not replayed to late subscribers.
     */
    private val _sentenceDoubleTapEvents = MutableSharedFlow<SentenceDoubleTapEvent>(
        extraBufferCapacity = 1,
    )
    override val sentenceDoubleTapEvents: Flow<SentenceDoubleTapEvent> = _sentenceDoubleTapEvents

    private var controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var pendingPageTurnJob: Job? = null
    private val locatorMutex = Mutex()

    /**
     * Cache for chapter word counts, keyed by chapter href.
     * Word count is static per chapter, so we only fetch it once per chapter.
     */
    private val place = ChapterPlaceReader({ blankEndPages }, ::runPageScript)

    /**
     * Current double-tap timeout in milliseconds.
     */
    private var doubleTapTimeoutMs: Int = DEFAULT_DOUBLE_TAP_TIMEOUT_MS
    private var scrollMode = false

    private var holdTaps = false
    private var lastWindowPress: NativeReaderTapEvent.Press? = null
    private var ignoreTapsUntilMs = 0L

    /** Pages side by side for a reflowable book, by [reflowPagesOnScreen]; null until the view says. */
    private var pagesShown: Int? = null

    private val sentenceDoubleTapRecognizer = SentenceDoubleTapRecognizer()

    /** The place last shown, by its first words, put back when the text reflows. */
    private val shown = ShownPlace<LocatorState>()
    private var placeJob: Job? = null
    private var shownCount = 0
    private var appliedSettings: ReaderSettingsUiModel? = null
    private var appliedPages: Int? = null

    /** The app's theme, which Match app follows (see [com.retro99.reader.ui.model.resolved]). */
    private var appDark: Boolean = false
    private var appEink: Boolean = false

    /** Echo dedupe for [nativeReaderTaps]: last tap's fractions and down time. */
    private var lastTapX = Double.NaN
    private var lastTapY = Double.NaN
    private var lastTapAtMs = 0L

    private val _selectionChanges = MutableSharedFlow<Boolean>(extraBufferCapacity = 16)
    override val selectionChanges: Flow<Boolean> = _selectionChanges

    private val _nativeReaderTaps = MutableSharedFlow<NativeReaderTapEvent>(extraBufferCapacity = 16)
    override val nativeReaderTaps: Flow<NativeReaderTapEvent> = _nativeReaderTaps
    override val handlesNativeTaps: Boolean = true

    private val _pageTouches = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    override val pageTouches: Flow<Unit> = _pageTouches

    private val recordedTurns = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    override val recordedPageTurnInputs: Flow<Unit> = recordedTurns

    private val _linkJumps = MutableSharedFlow<LocatorState?>(extraBufferCapacity = 1)
    override val linkJumps: Flow<LocatorState?> = _linkJumps

    private val _savedDecorationTaps = MutableSharedFlow<String>(extraBufferCapacity = 4)
    override val savedDecorationTaps: Flow<String> = _savedDecorationTaps

    init {
        setupCallbacks()
        bridge.setOnSelectionChangedCallback { present -> _selectionChanges.tryEmit(present) }
        bridge.setOnSavedDecorationTapCallback { id -> _savedDecorationTaps.tryEmit(id) }
        bridge.setOnPageTouchCallback {
            releasePlace()
            _pageTouches.tryEmit(Unit)
        }
        bridge.setOnRecordedPageTurnCallback { recordedTurns.tryEmit(Unit) }
        bridge.setOnLinkJumpCallback { origin ->
            // Native already captured the place. The web bridge holds its destination report until this callback.
            _linkJumps.tryEmit(origin?.toLocatorState() ?: _currentLocator.replayCache.firstOrNull())
        }
        bridge.setOnReaderTapCallback { tap ->
            // Readium surfaces one physical tap through both its touches pipeline and its
            // fallback tap recognizer; the second arrival is an echo of the first.
            val now = nowMillis()
            val isEcho = !lastTapX.isNaN() &&
                now - lastTapAtMs < NATIVE_TAP_ECHO_MS &&
                abs(tap.xFraction - lastTapX) < NATIVE_TAP_ECHO_SLOP &&
                abs(tap.yFraction - lastTapY) < NATIVE_TAP_ECHO_SLOP
            lastTapX = tap.xFraction
            lastTapY = tap.yFraction
            lastTapAtMs = now
            if (!isEcho) offerTap(pointerTap(tap))
        }
        // Only inject tap detection script for ReadAloud books
        if (bridge.hasMediaOverlays()) {
            enableSentenceTapDetection()
        }
    }

    private fun offerTap(tap: NativeReaderTap) {
        val now = nowMillis()
        if (now < ignoreTapsUntilMs) return
        // A mouse's double-click selects a word. Only finger taps share the sentence window.
        val windowMs = if (holdTaps && !tap.mouse) doubleTapTimeoutMs else 0
        val press = NativeReaderTapEvent.Press(tap, now, windowMs)
        if (windowMs > 0) {
            lastWindowPress?.cancelDeferredTurnIfFollowedBy(now, windowMs)
            lastWindowPress = press
        }
        _nativeReaderTaps.tryEmit(press)
    }

    private fun PositionLocator.toLocatorState(
        chapterInfo: ChapterInfo? = null,
        textAnchor: TextAnchor? = null,
    ) = LocatorState(
        href = href,
        type = type,
        title = title,
        progression = progression,
        position = position,
        totalProgression = totalProgression,
        fragments = null,
        chapterInfo = chapterInfo,
        cssSelector = cssSelector,
        textAnchor = textAnchor,
    )

    private fun setupCallbacks() {
        bridge.setOnPositionChangedCallback { locator ->
            // Every chapter (and a rebuilt view) is a page document of its own: a narrated book's
            // sentence taps need the tap script in each, not only in the one showing when the
            // book opened. The script installs itself once per document.
            if (bridge.hasMediaOverlays()) enableSentenceTapDetection()
            // The fair lock keeps emissions in page-turn order under fast flips.
            controllerScope.launch {
                locatorMutex.withLock {
                    // A PDF page has no text to measure: save the shared PDF place.
                    pdfLocator(locator)?.let { page ->
                        _currentLocator.emit(page)
                        return@withLock
                    }
                    val chapterInfo = place.chapterInfo(locator.href)
                    val textAnchor = place.textAnchor()
                    val state = locator.toLocatorState(chapterInfo, textAnchor)
                    // Held across a reflow: the saved place stays the words the reader was reading.
                    val kept = shown.shown(locator.href, state.takeIf { textAnchor != null })
                    // The element of the place is for keepPlace; the saved position keeps what firstVisibleSelector says.
                    val saved = kept?.textAnchor ?: textAnchor
                    _currentLocator.emit(state.copy(textAnchor = saved, cssSelector = savedSelector(saved)))
                    // The page a book opens on can report before its text is ready: read the words
                    // again, or a text size change right after opening has no place to keep.
                    if (textAnchor == null && keepsPlaceOnReflow) {
                        val count = ++shownCount
                        controllerScope.launch {
                            delay(ANCHOR_RETRY_MS)
                            val later = place.textAnchor() ?: return@launch
                            locatorMutex.withLock {
                                if (count != shownCount || shown.place != null) return@withLock
                                shown.shown(locator.href, state.copy(textAnchor = later))
                                _currentLocator.emit(state.copy(textAnchor = later, cssSelector = savedSelector(later)))
                            }
                        }
                    } else {
                        shownCount++
                    }
                }
            }
        }

        // Set up callback for tap events from JavaScript
        // Double-tap detection is handled natively for consistent timing control
        bridge.setOnSentenceTapCallback(::onSentenceTap)
    }

    /**
     * Called from JavaScript when a sentence element is tapped.
     * We handle double-tap detection natively for consistent timing control.
     */
    private fun onSentenceTap(fragmentId: String, resourceHref: String?) {
        val isDoubleTap = sentenceDoubleTapRecognizer.registerTap(
            fragmentId = fragmentId,
            timeoutMs = doubleTapTimeoutMs,
            resourceHref = resourceHref,
        )
        if (!isDoubleTap) return
        // The reader may already have seen both presses, or the second may still be on its way.
        val now = nowMillis()
        ignoreTapsUntilMs = now + doubleTapTimeoutMs
        lastWindowPress?.cancelDeferredTurnIfFollowedBy(now, doubleTapTimeoutMs)
        lastWindowPress = null
        _nativeReaderTaps.tryEmit(NativeReaderTapEvent.SentenceDoubleTap(now, doubleTapTimeoutMs))
        // In a browser the second click also selected the word under it.
        bridge.clearSelection()
        _selectionChanges.tryEmit(false)

        val chapterHref = resourceHref ?: _currentLocator.replayCache.firstOrNull()?.href
        controllerScope.launch {
            _sentenceDoubleTapEvents.emit(
                SentenceDoubleTapEvent(
                    fragmentId = fragmentId,
                    chapterHref = chapterHref,
                ),
            )
        }
    }

    /**
     * Injects the tap detection JavaScript into the navigator's WebView.
     * Native code handles double-tap detection timing for consistent behavior.
     *
     * Uses a small delay to ensure the WebView content is loaded.
     * The script has built-in protection against multiple injections.
     */
    override fun enableSentenceTapDetection() {
        controllerScope.launch {
            // Small delay to ensure WebView content is loaded
            delay(SCRIPT_INJECTION_DELAY_MS)
            bridge.enableSentenceTapDetection(DoubleTapDetector.getTapDetectionScript("SentenceTap"))
        }
    }

    override fun goToNextPage() = turnPage(forward = true)

    override fun goToPreviousPage() = turnPage(forward = false)

    /** Scroll mode scrolls a screen (ScrollPageStep) and leaves the file only at its end. */
    private fun turnPage(forward: Boolean) {
        releasePlace()
        if (!scrollMode || !stepsScrollPages) return if (forward) bridge.goToNextPage() else bridge.goToPreviousPage()
        controllerScope.launch {
            val top = ScrollPageStep.target(runPageScript(ScrollPageStep.MEASURE), forward)
            if (top != null) runPageScript(ScrollPageStep.scrollTo(top))
            else if (forward) bridge.goToNextPage() else bridge.goToPreviousPage()
        }
    }

    override fun goToChapter(href: String) {
        forgetPlace()
        bridge.goToChapter(href)
    }

    override fun goToLocator(locator: LocatorState) {
        forgetPlace()
        if (goToPdfPage(locator.position, locator.totalProgression)) return
        goToPlace(
            href = locator.href,
            type = locator.type,
            progression = locator.progression,
            position = locator.position,
            totalProgression = locator.totalProgression,
            cssSelector = locator.cssSelector,
        )
    }

    override fun setAppDark(appDark: Boolean) = setAppAppearance(appDark, appEink = false)

    internal fun setAppAppearance(appDark: Boolean, appEink: Boolean) {
        if (appDark == this.appDark && appEink == this.appEink) return
        this.appDark = appDark
        this.appEink = appEink
        appliedSettings?.let(::setSettings)
    }

    override fun setSettings(settings: ReaderSettingsUiModel) {
        doubleTapTimeoutMs = settings.doubleTapTimeoutMs
        holdTaps = settings.ttsEnabled
        scrollMode = settings.scrollMode == true
        // Readium keeps the fraction, not the words: a change that reflows goes back to them.
        val reflows = keepsPlaceOnReflow &&
            appliedSettings?.let { settings.reflowsFrom(it) || appliedPages != pagesShown } == true
        appliedSettings = settings
        appliedPages = pagesShown
        val bridgeSettings = EpubReaderSettings.from(settings, appDark = appDark, appEink = appEink)
        bridge.setSettings(settings = bridgeSettings.copy(pagesPerScreen = pagesPerScreen(bridgeSettings.pagesPerScreen)))
        if (reflows) keepPlace()
    }

    /** The reader's own move: the words shown from now on are the place. */
    protected fun releasePlace() {
        placeJob?.cancel()
        shownCount++ // a late re-read of the page before must not become the place
        shown.release()
    }

    /** A jump: the place is wherever it lands. */
    protected fun forgetPlace() {
        placeJob?.cancel()
        shownCount++
        shown.forget()
    }

    /** Goes back to the words first on the page last shown and holds them (ShownPlace). */
    override suspend fun awaitPageLayout() {
        do {
            val pending = placeJob
            pending?.join()
        } while (pending !== placeJob)
    }

    internal fun keepPlace() {
        val place = shown.place ?: return
        val anchor = place.textAnchor ?: return
        shown.hold()
        // The element the page started in goes with the words: where they repeat, Readium's text
        // search would land on the first copy (QA-BUG-0165).
        val locatorJson = placeLocatorJson(place.href, place.type, place.progression, place.cssSelector, anchor)
        // The search jump lands by the text, again once the layout has settled (the bridge's land).
        bridge.goToSearchLocator(locatorJson)
        // Readium can still land a page off the text (seen on the iPhone after a text size
        // change): once it has settled, step to the page that holds the words.
        placeJob?.cancel()
        if (scrollMode) return
        val wanted = PageAnchor(
            quote = anchor.after.split(" ").take(PLACE_QUOTE_WORDS).joinToString(" "),
            before = anchor.before.takeLast(PLACE_BEFORE_CHARS),
            progression = place.progression,
        )
        val relation = suspend { SavedPageScript.parseRelation(runPageScript(SavedPageScript.placeRelation(wanted))) }
        placeJob = controllerScope.launch {
            // A rebuilt reader (after Display) may not have its page yet: null, look again.
            repeat(3) {
                delay(PLACE_SETTLE_MS)
                if (relation() == null) return@repeat
                nudgeToPlace(
                    relation = relation,
                    held = { shown.isHeld },
                    paginated = { !scrollMode },
                    edge = { SavedPageScript.parseRelation(runPageScript(PAGE_EDGE_SCRIPT)) },
                    move = { forward -> if (forward) bridge.goToNextPage() else bridge.goToPreviousPage() },
                )
                return@launch
            }
        }
    }

    /** Shows a reflowable book as [pages] side by side (1 or 2) with [settings], the reader's current ones. */
    fun setPagesShown(pages: Int, settings: ReaderSettingsUiModel) {
        if (pages == pagesShown) return
        pagesShown = pages
        setSettings(settings)
    }

    override fun goToPosition(position: PositionUiModel) {
        forgetPlace()
        if (goToPdfPage(position.position, position.totalProgression)) return
        goToPlace(
            href = position.href,
            type = position.type,
            progression = position.progression,
            position = position.position,
            totalProgression = position.totalProgression,
            cssSelector = position.cssSelector,
        )
    }

    override val isSearchable: Boolean get() = bridge.isSearchable()
    override val searchIgnoresCaseAndAccents: Boolean get() = true
    override fun searchReadingOrder(): List<String> = bridge.searchReadingOrder()
    override suspend fun searchChapterBoundaries(): List<com.retro99.reader.ui.reader.SearchChapterBoundary> =
        suspendCancellableCoroutine { continuation ->
            bridge.searchChapterBoundaries { if (continuation.isActive) continuation.resume(it) }
        }
    override suspend fun chapterStartProgressions(): List<Double> =
        suspendCancellableCoroutine { continuation ->
            bridge.chapterStartProgressions { if (continuation.isActive) continuation.resume(it) }
        }
    private var searchSequence = 0

    override fun search(query: String): Flow<ReaderSearchBatch> = callbackFlow {
        val token = "search-${kotlin.random.Random.nextLong()}-${++searchSequence}"
        bridge.search(query, token, onBatch = { results, count, acknowledge ->
            launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    send(ReaderSearchBatch(results.map { result ->
                        ReaderSearchResult(
                            href = result.href,
                            type = result.type,
                            title = result.title,
                            progression = result.progression,
                            position = result.position,
                            totalProgression = result.totalProgression,
                            before = result.before,
                            match = result.match,
                            after = result.after,
                            index = result.index,
                            locatorJson = result.locatorJson,
                        )
                    }, count))
                } finally { acknowledge() }
            }
        }, onComplete = { count ->
            launch {
                send(ReaderSearchBatch(emptyList(), count, isComplete = true))
                close()
            }
        }, onError = { message, unavailable ->
            close(if (unavailable) BookNotSearchableException(noTextLayer = message == "no-text-layer") else IllegalStateException(message))
        })
        awaitClose { bridge.cancelSearch(token) }
    }

    override fun goToSearchResult(result: ReaderSearchResult) {
        forgetPlace()
        controllerScope.launch { bridge.goToSearchLocator(withoutBadSelector(result.locatorJson)) }
    }

    /** The element the page starts in, saved only when it holds the words saved with it (QA-BUG-3542). */
    private suspend fun savedSelector(anchor: TextAnchor?): String? {
        val selector = firstVisibleSelector() ?: return null
        return selectorForPlace(selector, parseSelectorText(runPageScript(selectorTextScript(selector))), anchor)
    }

    /**
     * [locatorJson] without a cssSelector whose element does not hold its words, when the place is in the
     * chapter shown: places saved before QA-BUG-3542 carry such selectors. A place in another chapter goes
     * as it is (the bridge's own land drops a selector that finds nothing).
     */
    private suspend fun withoutBadSelector(locatorJson: String): String {
        val json = runCatching { Json.parseToJsonElement(locatorJson).jsonObject }.getOrNull() ?: return locatorJson
        val selector = json["locations"]?.jsonObject?.get("cssSelector")?.jsonPrimitive?.contentOrNull ?: return locatorJson
        val href = json["href"]?.jsonPrimitive?.contentOrNull ?: return locatorJson
        if (!sameChapterHref(href, _currentLocator.replayCache.firstOrNull()?.href ?: return locatorJson)) return locatorJson
        return placeJsonWithoutBadSelector(locatorJson, parseSelectorText(runPageScript(selectorTextScript(selector))))
    }
    override fun decorateSearch(results: List<ReaderSearchResult>, selectedIndex: Int, accent: Int, soft: Int, onAccent: Int, eink: Boolean) {
        bridge.decorateSearch(results.map { it.locatorJson }, results.indexOfFirst { it.index == selectedIndex }, accent, soft, eink)
        results.firstOrNull { it.index == selectedIndex }?.let { result ->
            bridge.evaluateJavaScript(SearchAnchorResolver.script(result, if (eink) 0xff000000.toInt() else accent,
                if (eink) 0xffffffff.toInt() else onAccent)) {}
        }
    }
    override fun clearSearchDecorations() {
        bridge.clearSearchDecorations()
        bridge.evaluateJavaScript(SearchAnchorResolver.CLEAR) {}
    }
    override suspend fun searchSentenceId(result: ReaderSearchResult): String? =
        runPageScript(SearchAnchorResolver.script(result))?.removeSurrounding("\"")?.takeUnless { it == "null" || it.isBlank() }

    /**
     * Applies a highlight decoration to the given locator and handles split sentences: the
     * highlight first, then a page turn once the part on this page has been read.
     */
    override fun cancelScheduledSentencePageTurn() { pendingPageTurnJob?.cancel() }

    override fun hasFacingRecordedResource(href: String): Boolean? = bridge.hasFacingRecordedResource(href)

    override suspend fun applyHighlightWithPageTurn(
        locator: LocatorState,
        sentenceDurationMs: Long,
    ) = highlightAndTurn(locator, sentenceDurationMs, follow = true)

    override suspend fun followRecordedSentence(locator: LocatorState, durationMs: Long) =
        highlightAndTurn(locator, durationMs, follow = true, recorded = true)

    protected open suspend fun showRecordedHighlight(locator: LocatorState, fragmentId: String?): Boolean =
        showHighlight(locator, fragmentId, follow = true)

    /** [follow] false leaves the page shown (a later part of a long sentence after its turn), as Android's goToSentence. */
    private suspend fun highlightAndTurn(locator: LocatorState, sentenceDurationMs: Long, follow: Boolean, recorded: Boolean = false) {
        // The last sentence's turn must not fire while this one is shown (Android cancels before nav.go).
        pendingPageTurnJob?.cancel()
        val fragmentId = locator.fragments?.firstOrNull()
        val shown = if (recorded) showRecordedHighlight(locator, fragmentId) else showHighlight(locator, fragmentId, follow)
        if (!shown) return

        if (fragmentId != null) {
            // The shared rule (RA-23, A2), as on Android.
            pendingPageTurnJob = controllerScope.launchReadAloudPageTurn(
                visibility = checkSentenceVisibility(fragmentId),
                chunk = locator.readAloudChunk,
                durationMs = sentenceDurationMs,
                narratedHref = chapterOf(locator.href),
                pageHref = { _currentLocator.replayCache.firstOrNull()?.href?.let(::chapterOf) },
                visibilityNow = { checkSentenceVisibility(fragmentId) },
                // The reader's own page step: in scroll mode a screen down.
                turn = { turnPage(forward = true) },
            )
        }
    }

    private fun chapterOf(href: String) = href.substringBefore('#').removePrefix("/")

    /** Whether [href]'s chapter is the one on screen: an element id (p1, s0) can be in every chapter. */
    protected fun showsChapterOf(href: String) =
        _currentLocator.replayCache.firstOrNull()?.href?.let(::chapterOf) == chapterOf(href)

    /**
     * RA-13 as on Android: a page turned by hand keeps the highlight drawn and the page where
     * it is; following, the highlight goes to the sentence and turns with it.
     */
    override suspend fun highlightSentence(
        locator: LocatorState,
        sentenceDurationMs: Long,
        goToSentence: Boolean,
        turnWithVoice: Boolean,
    ) {
        if (turnWithVoice) return highlightAndTurn(locator, sentenceDurationMs, follow = goToSentence)
        pendingPageTurnJob?.cancel()
        markHighlight(locator, goToSentence)
    }

    /**
     * Checks the visibility of a sentence element on the current page using JavaScript.
     *
     * Uses `getClientRects()` to get the bounding rectangles for each line of the sentence.
     * In paginated EPUB mode, lines that are on the next virtual page will have their
     * left edge beyond the viewport width.
     *
     * A page turn is triggered if:
     * 1. The sentence is entirely on the next page (all lines off-screen)
     * 2. Less than 50% of the sentence is visible
     * 3. The sentence starts in the "awkward buffer" (last 10% of page width)
     *
     * @param elementId The ID of the sentence element to check
     * @return The visibility result including visible fraction and whether page turn is needed
     */
    override suspend fun checkSentenceVisibility(elementId: String): SentenceVisibilityResult {
        val rawResult = runPageScript(SentenceVisibilityChecker.getVisibilityCheckScript(elementId))
            ?: return SentenceVisibilityResult.UNKNOWN
        return SentenceVisibilityChecker.parseVisibilityResult(rawResult, elementId)
    }

    override suspend fun sentenceMarks(): SentenceMarks =
        SentenceMarkProbe.parse(runPageScript(SentenceMarkProbe.getScript()))

    override suspend fun getChapterPageInfo(): ChapterInfo? {
        // For manual refresh, we don't have the href, so we can't include cached word count
        // This is fine since this method is mainly used for page info after settings changes
        return place.chapterInfo(href = null)
    }

    override suspend fun getVisibleSentenceId(): String? =
        runPageScript(VisibleSentenceDetector.getScript())?.let(VisibleSentenceDetector::parseResult)

    override suspend fun getVisibleTextRange(): VisibleTextRange? =
        runPageScript(VisibleTextRangeDetector.getScript())?.let(VisibleTextRangeDetector::parseResult)

    override fun clearSelection() = bridge.clearSelection()

    /**
     * Maps the WebView-local selection rect onto the space the Compose toolbar is anchored
     * in, mirroring [com.retro99.reader.ui.navigator.AndroidBookController.selectionForToolbar].
     * The WebView carries its own frame and insets inside the navigator, so the raw
     * getBoundingClientRect values would anchor the toolbar at the wrong position.
     */
    override suspend fun selectionForToolbar(): PageText? {
        val text = SavedPageScript.parseAnchor(runPageScript(SavedPageScript.selection())) ?: return null
        val rect = selectionRect(text) ?: return text
        val geometry = suspendCancellableCoroutine<EpubWebViewGeometry?> { continuation ->
            bridge.webViewGeometry { value -> if (continuation.isActive) continuation.resume(value) }
        } ?: return text
        if (geometry.width <= 0.0 || geometry.rootWidth <= 0.0) return text
        // viewport.width is the WebView's CSS px width, so this absorbs zoom; points are dp.
        val scale = geometry.width / (text.viewport?.width?.takeIf { it > 0.0 } ?: geometry.width)
        return text.copy(
            rect = PageRect(
                left = geometry.x + rect.left * scale,
                top = geometry.y + rect.top * scale,
                right = geometry.x + rect.right * scale,
                bottom = geometry.y + rect.bottom * scale,
            ),
            viewport = PageSize(width = geometry.rootWidth, height = geometry.rootHeight, window = toolbarInWindow),
        )
    }

    override suspend fun hasReadableContent(): Boolean =
        runPageScript(ChapterSentenceExtractor.getReadableContentCheckScript())
            ?.trim()?.removeSurrounding("\"")
            // WKWebView hands a JavaScript boolean back as an NSNumber, which Swift prints as 1.
            ?.let { value -> value.equals("true", ignoreCase = true) || value == "1" } == true

    // The same page scripts Android runs, so a chapter is cut into the same sentences.
    override suspend fun getChapterSentences(): List<TtsSentence> = getChapterSentencesOrNull().orEmpty()

    override suspend fun getVisibleFixedChapterSentences(href: String): List<TtsSentence>? =
        runPageScriptIn(href) { ChapterSentenceExtractor.getScript() }
            ?.let(ChapterSentenceExtractor::parseResultOrNull)
            .also { if (it != null) bridge.redrawSavedDecorations() }

    override suspend fun getChapterSentencesOrNull(): List<TtsSentence>? =
        runPageScript(ChapterSentenceExtractor.getScript())
            ?.let(ChapterSentenceExtractor::parseResultOrNull)
            // The script wraps sentences in spans, which shifts Readium's highlight ranges.
            .also { bridge.redrawSavedDecorations() }

    override suspend fun clearSentenceHighlight() {
        pendingPageTurnJob?.cancel()
        bridge.clearAudioHighlight()
    }

    override suspend fun runPageScript(script: String): String? = suspendCancellableCoroutine { continuation ->
        bridge.evaluateJavaScript(script) { value ->
            if (continuation.isActive) continuation.resume(value)
        }
    }

    override suspend fun runPageScriptIn(href: String, script: () -> String): String? = suspendCancellableCoroutine { continuation ->
        bridge.evaluateJavaScriptIn(href, script()) { value ->
            if (continuation.isActive) continuation.resume(value)
        }
    }

    override fun applySavedDecorations(marks: List<PageMark>) {
        bridge.applySavedDecorations(
            marks.filter { mark -> mark.tappable }.map { mark ->
                SavedDecorationLocator(
                    id = mark.id,
                    href = mark.href,
                    type = mark.mediaType ?: "application/xhtml+xml",
                    progression = mark.progression,
                    before = mark.before,
                    highlight = mark.quote,
                    after = mark.after,
                    fill = mark.fill,
                    darkPage = mark.darkPage,
                    cssSelector = mark.cssSelector,
                )
            },
        )
    }

    override fun close() {
        pendingPageTurnJob?.cancel()
        sentenceDoubleTapRecognizer.reset()
        bridge.setOnSelectionChangedCallback(null)
        bridge.setOnSavedDecorationTapCallback(null)
        bridge.setOnReaderTapCallback(null)
        // Note: No need to call getRemoveTapDetectorScript() here.
        // The WebView and its JavaScript context will be destroyed when the
        // navigator is closed, so the event listener will be cleaned up automatically.
        controllerScope.cancel()
        bridge.setOnPositionChangedCallback(null)
        bridge.setOnSentenceTapCallback(null)
    }

    private companion object {
        const val PLACE_SETTLE_MS = 1500L
        const val ANCHOR_RETRY_MS = 1000L

        /** Delay before injecting tap detection script to ensure WebView is ready */
        private const val SCRIPT_INJECTION_DELAY_MS = 500L

        /** Echo dedupe for reader taps: max age and positional slop of an echo. */
        private const val NATIVE_TAP_ECHO_MS = 100L
        private const val NATIVE_TAP_ECHO_SLOP = 0.02
    }
}

internal fun LocatorState.toAudioLocator(): AudioLocator {
    return AudioLocator(
        href = href,
        type = type,
        title = title,
        progression = progression,
        position = position,
        totalProgression = totalProgression,
        fragment = fragments?.firstOrNull(),
        sentenceDurationMs = 0L, // Not used for highlighting, only for audio locator emissions
    )
}
