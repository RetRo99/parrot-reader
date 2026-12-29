package com.retro99.reader.ui.navigator

import com.retro99.reader.domain.model.ReaderSettingsDomainModel.Companion.DEFAULT_DOUBLE_TAP_TIMEOUT_MS
import com.retro99.reader.domain.model.ReaderSettingsDomainModel.Companion.DEFAULT_HIGHLIGHT_COLOR
import com.retro99.reader.domain.model.ReaderSettingsDomainModel.Companion.DEFAULT_UNDERLINE_COLOR
import com.retro99.reader.ui.di.ReaderScope
import com.retro99.reader.ui.model.ChapterInfo
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.ReadAloudChunk
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReadAloudHighlightStyle
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.model.ReaderTextAlignUi
import androidx.compose.ui.graphics.toArgb
import com.retro99.reader.ui.model.ReaderThemeUi
import com.retro99.reader.ui.model.matchAppPage
import com.retro99.reader.ui.model.resolved
import com.retro99.reader.ui.model.opensAtElement
import com.retro99.reader.ui.reader.ReaderSearchResult
import com.retro99.reader.ui.reader.ReaderSearchBatch
import com.retro99.reader.ui.reader.BookNotSearchableException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import org.readium.r2.shared.util.data.decodeString
import com.retro99.reader.ui.reader.SearchChapterBoundary
import org.readium.r2.shared.util.resource.content.DefaultResourceContentExtractorFactory
import org.readium.r2.shared.publication.services.search.isSearchable
import com.retro99.reader.ui.tts.TtsSentence
import com.retro99.server.api.InstallationDeviceIdentity
import com.retro99.server.api.TextAnchor
import com.retro99.reader.ui.tts.TtsTrace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.navigator.epub.css.RsProperties
import androidx.compose.ui.unit.DpSize
import com.retro99.base.ui.compose.reflowPagesOnScreen
import com.retro99.base.ui.compose.fixedPagesOnScreen
import com.retro99.reader.ui.bridge.ReadiumChoices
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Scope
import org.koin.core.annotation.Scoped
import org.readium.r2.navigator.DecorableNavigator
import org.readium.r2.navigator.Decoration
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.preferences.Axis
import org.readium.r2.navigator.preferences.ReadingProgression
import org.readium.r2.navigator.pdf.PdfNavigatorFragment
import org.readium.r2.navigator.epub.EpubPreferences
import org.readium.r2.navigator.preferences.FontFamily
import org.readium.r2.navigator.preferences.ColumnCount
import org.readium.r2.navigator.preferences.Spread
import org.readium.r2.navigator.preferences.TextAlign
import org.readium.r2.navigator.preferences.Theme
import org.readium.r2.shared.publication.Layout
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.locateProgression
import org.readium.r2.shared.publication.services.positions
import org.readium.r2.shared.publication.services.positionsByReadingOrder
import org.readium.r2.shared.publication.services.search.search
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType

/** Decoration group name for ReadAloud text highlighting */
private const val READALOUD_DECORATION_GROUP = "readaloud"

/** Boxes drawn into the page for the read aloud decoration group that lie on the screen (see [AndroidBookController.highlightBoxesOnScreen]). */
private const val HIGHLIGHT_ON_SCREEN_JS = """
    (function() {
        var n = 0;
        document.querySelectorAll('[data-group="$READALOUD_DECORATION_GROUP"] *').forEach(function(box) {
            var r = box.getBoundingClientRect();
            if (r.width > 0 && r.height > 0 && r.bottom > 0 && r.top < window.innerHeight && r.right > 0 && r.left < window.innerWidth) n++;
        });
        return n;
    })()
"""

/** Saved highlights: the fill behind the text, and the tap target for its detail sheet. */
private const val SAVED_DECORATION_GROUP = "saved"

/**
 * Android implementation of [BookController] using Readium's EpubNavigatorFragment.
 *
 * This controller wraps the Readium navigator fragment and provides navigation
 * and settings functionality. It is created by the View after the publication
 * is ready and the navigator fragment is instantiated.
 *
 * For ReadAloud books with media overlays, this controller delegates audio playback
 * to [AndroidAudioController] and handles text highlighting in the navigator.
 *
 * @param context Android context for creating the media player
 * @param analytics Analytics instance for logging errors and events
 * @param smilParser Parser for SMIL media overlay files
 * @param quickScanner Quick scanner for SMIL file indexing
 */
@Scope(ReaderScope::class)
@Scoped(binds = [BookController::class])
class AndroidBookController internal constructor(
    @Provided private val installationDeviceIdentity: InstallationDeviceIdentity,
) : BookController {

    private val _navigator = MutableStateFlow<EpubNavigatorFragment?>(null)
    /** Set instead of [_navigator] when the book is a PDF. */
    private val pdf = MutableStateFlow<PdfPages?>(null)
    private var publication: Publication? = null
    private var publicationHasSearchText: Boolean? = null
    private var controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var pendingPageTurnJob: Job? = null
    private var landingJob: Job? = null
    private var landingDestination: (suspend () -> Unit)? = null
    private var pageTouchGeneration = 0L

    /**
     * Queue of actions to execute when the navigator becomes available.
     * Actions are executed in order and cleared after execution.
     */
    private val pendingActions = mutableListOf<(EpubNavigatorFragment) -> Unit>()

    /**
     * Current reader settings, used for highlight color (ARGB Int).
     */
    private var highlightColorArgb: Int = DEFAULT_HIGHLIGHT_COLOR

    /**
     * Current reader settings, used for underline color (ARGB Int).
     */
    private var underlineColorArgb: Int = DEFAULT_UNDERLINE_COLOR

    /**
     * Current highlight style setting.
     */
    private var highlightStyle: ReadAloudHighlightStyle = ReadAloudHighlightStyle.HIGHLIGHT

    /**
     * Current double-tap timeout in milliseconds.
     */
    private var doubleTapTimeoutMs: Int = DEFAULT_DOUBLE_TAP_TIMEOUT_MS

    /** Two pages or one for a fixed-layout book ([fixedLayoutSpread]); null for reflowable. */
    private var spread: Spread? = null

    /** Pages side by side for a reflowable book ([reflowColumns]); null for fixed layout. */
    private var columns: ColumnCount? = null

    /** The place last shown, by its first words, put back when the reader is resized or reflows. */
    private val shown = ShownPlace<ReflowCapture>()

    /** Page on which a touch released a held reflow anchor, before another page was captured. */
    private var releasedAt: Locator? = null

    /** The settings last submitted, to tell a change that reflows the text. */
    private var appliedSettings: ReaderSettingsUiModel? = null

    /** The app's theme, which Match app follows (see [ReaderThemeUi.resolved]). */
    private var appDark: Boolean = false
    private var eink: Boolean = false
    private var resizeJob: Job? = null

    private val sentenceDoubleTapRecognizer = SentenceDoubleTapRecognizer()

    /**
     * Current highlighted locator, used to refresh decoration when settings change.
     */
    private var currentHighlightedLocator: Locator? = null

    /**
     * Cache for chapter word counts, keyed by chapter href.
     * Word count is static per chapter, so we only fetch it once per chapter.
     */
    private val place = ChapterPlaceReader { script -> runPageScript(script)?.let(::cleanWebViewJson) }

    override fun cancelScheduledSentencePageTurn() = cancelPendingPageTurn()

    private fun cancelPendingPageTurn() {
        pendingPageTurnJob?.cancel()
    }

    /**
     * SharedFlow for emitting double-tap events on sentence elements.
     * Gesture events are not replayed to late subscribers.
     */
    private val _sentenceDoubleTapEvents = MutableSharedFlow<SentenceDoubleTapEvent>(
        extraBufferCapacity = 1,
    )

    /**
     * Flow of double-tap events on sentence elements.
     * Emits when the user double-taps on a sentence in the EPUB content.
     */
    override val sentenceDoubleTapEvents: Flow<SentenceDoubleTapEvent> =
        _sentenceDoubleTapEvents.asSharedFlow()

    /**
     * Whether this book has media overlays (ReadAloud capability).
     * Used to determine if double-tap detection should be enabled.
     */
    override var hasMediaOverlays: Boolean = false
        private set

    /**
     * Returns the navigator if initialized, null otherwise.
     */
    private val navigator: EpubNavigatorFragment?
        get() = _navigator.value

    /**
     * Safely executes an action with the navigator if it's initialized.
     * If the navigator is not yet initialized, the action is queued and will be
     * executed when [init] is called.
     */
    private fun withNavigator(action: (EpubNavigatorFragment) -> Unit) {
        val nav = navigator
        if (nav != null) {
            action(nav)
        } else {
            pendingActions.add(action)
        }
    }

    /*
     * Suspend version of [withNavigatorOrNull] for use in coroutines.
     * Returns null if the navigator hasn't been initialized yet.
     */
    private inline fun <T> withNavigatorOrNull(
        action: (EpubNavigatorFragment) -> T
    ): T? {
        return navigator?.let(action)
    }

    fun init(
        navigator: EpubNavigatorFragment,
        publication: Publication,
        hasMediaOverlays: Boolean = false,
    ) {
        // The reader's DI scope can outlive its Android view (rotation or font reload).
        // close() cancels the old view's jobs; the replacement needs a live scope again.
        if (!controllerScope.isActive) {
            controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        }
        // The reader view's update block calls this again with the same navigator on any recomposition.
        val rebuilt = _navigator.value !== navigator
        if (rebuilt) {
            navigator.addDecorationListener(SAVED_DECORATION_GROUP, savedDecorationListener)
        }
        _navigator.value = navigator
        this.publication = publication
        lastReadingOrder = publication.readingOrderHrefs()
        this.hasMediaOverlays = hasMediaOverlays
        if (savedDecorations.isNotEmpty()) applySavedDecorations(savedDecorations)
        // A new navigator means a new document: whatever was drawn into the old one is gone.
        if (rebuilt) _pageReloads.tryEmit(Unit)

        // Execute any pending actions that were queued before initialization
        executePendingActions(navigator)

        // Media-overlay books already contain addressable sentence elements.
        if (hasMediaOverlays) {
            enableSentenceTapDetection()
        }
    }

    /** Shows a PDF: page moves and the saved place go through [pages]. */
    internal fun initPdf(navigator: PdfNavigatorFragment<*, *>, publication: Publication) {
        if (pdf.value?.navigator === navigator) return
        pdf.value = PdfPages(navigator, publication)
        this.publication = publication
    }

    override suspend fun chapterStartProgressions(): List<Double> {
        val currentPublication = publication ?: return emptyList()
        val positions = currentPublication.positionsByReadingOrder()
        return positions.map { chapterPositions ->
            chapterPositions.firstOrNull()?.locations?.totalProgression ?: 0.0
        }
    }

    override suspend fun goToTotalProgression(progression: Double): Boolean {
        shown.forget()
        pdf.value?.let { pages -> pages.goToPage(null, progression.coerceIn(0.0, 1.0)); return true }
        val currentPublication = publication ?: run {
            android.util.Log.d("ParrotReaderPosition", "goToTotalProgression $progression: publication not ready")
            return false
        }
        val locator = currentPublication.locateProgression(progression.coerceIn(0.0, 1.0))
        android.util.Log.d("ParrotReaderPosition", "goToTotalProgression $progression -> ${locator?.href}")
        if (locator == null) return false
        withNavigator { navigator -> navigator.goLanding(locator) }
        return true
    }

    @OptIn(ExperimentalReadiumApi::class)
    override fun search(query: String): Flow<ReaderSearchBatch> = flow {
        val currentPublication = publication ?: throw BookNotSearchableException()
        val iterator = currentPublication.search(query) ?: throw BookNotSearchableException()
        var count = 0
        try {
            while (true) {
                currentCoroutineContext().ensureActive()
                val collection = iterator.next().fold({ it }, { throw IllegalStateException(it.message) })
                if (collection == null) break
                val results = collection.locators.map { locator ->
                    currentCoroutineContext().ensureActive()
                    val text = locator.text
                    ReaderSearchResult(
                        href = locator.href.toString(),
                        type = locator.mediaType.toString(),
                        title = locator.title,
                        progression = locator.locations.progression,
                        position = locator.locations.position,
                        totalProgression = locator.locations.totalProgression,
                        before = text.before,
                        match = text.highlight,
                        after = text.after,
                        index = count++,
                        locatorJson = locator.toJSON().toString(),
                    )
                }
                emit(ReaderSearchBatch(results, count))
            }
            if (count == 0 && !hasSearchText(currentPublication)) throw BookNotSearchableException(noTextLayer = true)
            emit(ReaderSearchBatch(emptyList(), count, isComplete = true))
        } finally {
            iterator.close()
        }
    }.flowOn(Dispatchers.IO)

    @OptIn(ExperimentalReadiumApi::class)
    override val isSearchable: Boolean get() = publication?.isSearchable == true && publicationHasSearchText != false
    override val searchIgnoresCaseAndAccents: Boolean get() = android.os.Build.VERSION.SDK_INT >= 24
    override fun searchReadingOrder(): List<String> = publication?.readingOrder?.map { it.href.toString() }.orEmpty()

    @OptIn(ExperimentalReadiumApi::class)
    private suspend fun hasSearchText(pub: Publication): Boolean {
        publicationHasSearchText?.let { return it }
        val factory = DefaultResourceContentExtractorFactory()
        for (link in pub.readingOrder) {
            currentCoroutineContext().ensureActive()
            val resource = pub.get(link) ?: continue
            try {
                val mediaType = link.mediaType ?: continue
                val extractor = factory.createExtractor(resource, mediaType) ?: continue
                val text = extractor.extractText(resource).fold({ it }, { throw IllegalStateException(it.toString()) })
                if (text.isNotBlank()) { publicationHasSearchText = true; return true }
            } finally { resource.close() }
        }
        publicationHasSearchText = false
        return false
    }

    override suspend fun searchChapterBoundaries(): List<SearchChapterBoundary> = withContext(Dispatchers.IO) {
        val pub = publication ?: return@withContext emptyList()
        fun flatten(links: List<Link>): List<Link> = links.flatMap { listOf(it) + flatten(it.children) }
        val result = mutableListOf<SearchChapterBoundary>()
        for ((href, links) in flatten(pub.tableOfContents).groupBy { it.href.toString().substringBefore('#') }) {
            currentCoroutineContext().ensureActive()
            val fragments = links.filter { '#' in it.href.toString() }
            links.filter { '#' !in it.href.toString() }.forEach { result += SearchChapterBoundary(it.href.toString(), 0.0) }
            if (fragments.isEmpty()) continue
            val resource = Url(href)?.let { pub.get(it) } ?: continue
            try {
                val html = resource.read().getOrNull()?.decodeString()?.getOrNull() ?: continue
                val document = Jsoup.parse(html)
                val text = Parser.unescapeEntities(document.body().text(), false)
                if (text.isEmpty()) continue
                for (link in fragments) {
                    currentCoroutineContext().ensureActive()
                    val clone = document.clone()
                    val fragment = android.net.Uri.decode(link.href.toString().substringAfter('#'))
                    val target = clone.getElementById(fragment) ?: continue
                    val marker = "\uE000EMBERSEARCHBOUNDARY\uE001"
                    target.prependText(marker)
                    val marked = Parser.unescapeEntities(clone.body().text(), false)
                    val offset = marked.indexOf(marker)
                    if (offset >= 0) result += SearchChapterBoundary(link.href.toString(), (offset.toDouble() / text.length).coerceIn(0.0, 1.0))
                }
            } finally { resource.close() }
        }
        result
    }

    override fun goToSearchResult(result: ReaderSearchResult) {
        shown.forget()
        val locator = Locator.fromJSON(JSONObject(result.locatorJson)) ?: return
        android.util.Log.d("PlaceLocator", "goToSearchResult ${result.locatorJson}")
        withNavigator { nav -> nav.goLanding(locator.href) { nav.go(nav.withoutSelectorTheWordsRunPast(locator)) } }
    }

    override fun decorateSearch(results: List<ReaderSearchResult>, selectedIndex: Int, accent: Int, soft: Int, onAccent: Int, eink: Boolean) {
        val decorations = results.mapNotNull { result ->
            val locator = Locator.fromJSON(JSONObject(result.locatorJson)) ?: return@mapNotNull null
            val selected = result.index == selectedIndex
            Decoration("search-${result.index}", locator, searchHitStyle(selected, accent, soft, eink))
        }
        controllerScope.launch { withNavigatorOrNull { nav ->
            (nav as? DecorableNavigator)?.applyDecorations(decorations, "book-search")
            val result = results.firstOrNull { it.index == selectedIndex }
            if (result != null && nav.currentLocator.value.href.toString().substringBefore('#') == result.href.substringBefore('#')) {
                nav.evaluateJavascript(SearchAnchorResolver.script(result,
                    if (eink) android.graphics.Color.BLACK else accent, if (eink) android.graphics.Color.WHITE else onAccent))
            }
        } }
    }

    override fun clearSearchDecorations() {
        controllerScope.launch { withNavigatorOrNull {
            (it as? DecorableNavigator)?.applyDecorations(emptyList(), "book-search")
            it.evaluateJavascript(SearchAnchorResolver.CLEAR)
        } }
    }

    override suspend fun searchSentenceId(result: ReaderSearchResult): String? = withNavigatorOrNull { nav ->
        if (nav.currentLocator.value?.href?.toString()?.substringBefore('#') != result.href.substringBefore('#')) return@withNavigatorOrNull null
        nav.evaluateJavascript(SearchAnchorResolver.script(result))?.let { cleanWebViewJson(it) }
            ?.takeUnless { it == "null" || it.isBlank() }?.removeSurrounding("\"")
    }

    /**
     * Executes all pending actions and clears the queue.
     */
    private fun executePendingActions(navigator: EpubNavigatorFragment) {
        pendingActions.forEach { action ->
            action(navigator)
        }
        pendingActions.clear()
    }

    /**
     * Injects the tap detection JavaScript into the navigator's WebView.
     * This script listens for click events and calls back to native code.
     * Native code handles double-tap detection timing.
     *
     * Uses a small delay to ensure the WebView content is loaded.
     * The script has built-in protection against multiple injections.
     */
    override fun enableSentenceTapDetection() {
        controllerScope.launch {
            // Small delay to ensure WebView content is loaded
            delay(SCRIPT_INJECTION_DELAY_MS)
            val script = DoubleTapDetector.getTapDetectionScript("SentenceTap")
            withNavigatorOrNull { it.evaluateJavascript(script) }
        }
    }

    /**
     * Called from JavaScript when a sentence element is tapped.
     * This method is invoked via the JavaScript interface from a background thread.
     * We handle double-tap detection natively for consistent timing control.
     */
    fun onSentenceTap(fragmentId: String) {
        val isDoubleTap = sentenceDoubleTapRecognizer.registerTap(
            fragmentId = fragmentId,
            timeoutMs = doubleTapTimeoutMs,
        )
        if (!isDoubleTap) return

        controllerScope.launch {
            // Access navigator state on Main thread for thread safety
            val currentHref = withNavigatorOrNull { navigator ->
                navigator.currentLocator.value.href.toString()
            }
            _sentenceDoubleTapEvents.emit(
                SentenceDoubleTapEvent(
                    fragmentId = fragmentId,
                    chapterHref = currentHref,
                ),
            )
        }
    }

    override val hasPage: Boolean get() = _navigator.value != null || pdf.value != null

    /**
     * Flow of current reading position/locator changes.
     * Converts Readium's Locator to the common LocatorState model.
     * Enriches the state with chapter info (page position and cached word count).
     * Delays the first emission by 500ms.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    override val currentLocator: Flow<LocatorState>
        get() = merge(epubLocator, pdf.flatMapLatest { pages -> pages?.locators ?: emptyFlow() })

    @OptIn(ExperimentalCoroutinesApi::class)
    private val epubLocator: Flow<LocatorState> = _navigator.flatMapLatest { navigator ->
        navigator?.currentLocator?.mapNotNull { locator ->
            val href = locator.href.toString()

            val chapterInfo = place.chapterInfo(href)

            val visibleLocator = navigator.firstVisibleElementLocator()
            val shownSelector = visibleLocator?.locations?.otherLocations?.get("cssSelector")
                as? String
            // The anchor script first, as on iPhone and web: it starts at the first character
            // on the page. Readium's text starts at the first visible element, which can be a
            // paragraph begun on the page before, so a linked copy was matched up to a page early.
            val textAnchor = place.textAnchor()
                ?: visibleLocator?.text?.toTextAnchor()
                ?: locator.text.toTextAnchor()
            // Saved only with words its element holds (QA-BUG-3542).
            val cssSelector = selectorForPlace(shownSelector, shownSelector?.let { navigator.selectorText(it) }, textAnchor)
            val visiblePlace = SavedPageScript.parseAnchor(navigator.evaluateJavascript(SavedPageScript.firstVisiblePlace()))
            if (!currentCapture(locator, navigator.currentLocator.value)) {
                android.util.Log.d("ParrotReflow", "discarded stale page capture progression=${locator.locations.progression} current=${navigator.currentLocator.value.locations.progression}")
                return@mapNotNull null
            }
            val kept = shown.shown(
                href,
                textAnchor?.let { anchor ->
                    ReflowCapture(reflowPlaceLocator(locator, anchor, cssSelector), anchor, cssSelector,
                        visiblePlace?.let { PageAnchor(quote = it.quote, before = it.before, progression = it.progression) })
                },
            )
            if (!shown.isHeld) releasedAt = null

            val progression = savedProgression(locator.locations.progression, kept?.locator, shown.isHeld)
            val reportedTotal = locator.locations.totalProgression
            LocatorState(
                href = href,
                type = locator.mediaType.toString(),
                title = locator.title,
                progression = progression,
                position = locator.locations.position,
                totalProgression = publication?.bookProgressFor(href, progression, reportedTotal) ?: reportedTotal,
                fragments = locator.locations.fragments,
                chapterInfo = chapterInfo,
                // Held across a reflow: the saved place stays the words the reader was reading,
                // with the element they are in (the web finds the words inside it).
                cssSelector = if (kept != null) kept.selector else cssSelector,
                textAnchor = kept?.anchor ?: textAnchor,
            )
        } ?: flowOf()
    }.onStart {
        delay(500)
    }.onEach {
        cancelPendingPageTurn()
        // A page just loaded: Readium wrote its own alignment into it (QA-BUG-0166).
        applyAlign()
    }

    private fun Locator.Text.toTextAnchor(): TextAnchor? =
        TextAnchor.of(before = before, after = listOfNotNull(highlight, after).joinToString(""))

    override fun goToNextPage() {
        pdf.value?.let { pages -> pages.next(); return }
        turnPage(forward = true)
    }

    override fun goToPreviousPage() {
        pdf.value?.let { pages -> pages.previous(); return }
        turnPage(forward = false)
    }

    /** Scroll mode scrolls a screen (ScrollPageStep) and leaves the file only at its end. */
    private fun turnPage(forward: Boolean) = withNavigator { nav ->
        shown.release()
        pageTouchGeneration++ // a non-touch turn also invalidates a deferred landing
        if (!nav.settings.value.scroll) {
            if (forward) nav.goForward() else nav.goBackward()
            return@withNavigator
        }
        controllerScope.launch {
            val top = ScrollPageStep.target(nav.evaluateJavascript(ScrollPageStep.MEASURE), forward)
            if (top != null) nav.evaluateJavascript(ScrollPageStep.scrollTo(top))
            else if (forward) nav.goForward() else nav.goBackward()
        }
    }

    /**
     * A link tapped in the page: true lets Readium follow it, false means Parrot goes there itself
     * (a link into another file, [readiumFollowsLink]).
     */
    fun followsInternalLink(link: Link): Boolean {
        val nav = navigator ?: return true
        val left = nav.currentLocator.value // the place left, read before anything moves
        _linkJumps.tryEmit(
            LocatorState(
                href = left.href.toString(), type = left.mediaType.toString(), title = left.title,
                progression = left.locations.progression, position = left.locations.position,
                totalProgression = left.locations.totalProgression, fragments = left.locations.fragments,
            ),
        )
        if (readiumFollowsLink(nav.currentLocator.value.href.resource(), link.url().resource())) return true
        goToChapter(link.url().toString())
        return false
    }

    override fun goToChapter(href: String) {
        shown.forget()
        pdf.value?.let { pages -> pages.goToHref(href); return }
        val url = Url(href) ?: return
        val link = Link(href = url)
        withNavigator { nav -> nav.goLanding(url) { nav.go(link) } }
    }

    /**
     * The reader's view changed size (the read-aloud card's reserve, rotation): a reflowable book
     * reflows and Readium keeps the page number, not the words, so the page showed other text.
     * Goes back to the words that were first on the page.
     */
    override suspend fun awaitPageLayout() {
        do {
            val pending = resizeJob
            pending?.join()
        } while (pending !== resizeJob)
    }

    @OptIn(ExperimentalReadiumApi::class)
    fun keepPlaceOnResize(nudge: Boolean = true) {
        if (spread != null) return // fixed-layout pages do not reflow
        val landing = landingJob
        val destination = landingDestination
        if (landing?.isActive == true && destination != null) {
            val nav = navigator ?: return
            val touchGeneration = pageTouchGeneration
            android.util.Log.d("ParrotReflow", "resize deferred while jump is landing")
            resizeJob?.cancel()
            resizeJob = controllerScope.launch {
                keepLandingAfterLayout(
                    landing = landing,
                    valid = {
                        (landingJob === landing && navigator === nav && pageTouchGeneration == touchGeneration).also {
                            android.util.Log.d("ParrotReflow", "deferred restore eligible=$it")
                        }
                    },
                    go = destination,
                    layout = { nav.evaluateJavascript(LAYOUT_SIZE_SCRIPT) },
                )
            }
            return
        }
        val captured = shown.place ?: run { android.util.Log.d("ParrotReflow", "resize has no captured place"); return }
        val place = captured.locator
        val current = navigator?.currentLocator?.value ?: return
        if (!canRestorePlace(place, current, shown.isHeld, releasedAt)) {
            android.util.Log.d("ParrotReflow", "resize skipped stale place=${place.locations.progression} current=${current.locations.progression}")
            return
        }
        android.util.Log.d("ParrotReflow", "resize href=${place.href} progression=${place.locations.progression} selector=${captured.selector} nudge=$nudge")
        shown.hold()
        releasedAt = null
        resizeJob?.cancel()
        resizeJob = controllerScope.launch {
            delay(SETTINGS_REPAGINATION_DELAY_MS)
            withNavigatorOrNull { nav ->
                var beforeRestore: Locator? = null
                keepPlaceAfterLayout(
                    go = {
                        val eligible = shown.isHeld && nav.currentLocator.value.href == place.href
                        android.util.Log.d("ParrotReflow", "restore eligible=$eligible current=${nav.currentLocator.value.locations.progression}")
                        if (eligible) {
                            beforeRestore = nav.currentLocator.value
                            nav.go(place)
                        }
                    },
                    layout = { nav.evaluateJavascript(LAYOUT_SIZE_SCRIPT) },
                )
                beforeRestore?.let { previous ->
                    withTimeoutOrNull(PAGE_SETTLE_TIMEOUT_MS) { nav.currentLocator.first { it != previous } }
                }
                // Readium's text search can land a page late where the words straddle a page break.
                val anchor = shown.place?.anchor
                if (nudge && anchor != null) {
                    val wanted = captured.pageAnchor ?: PageAnchor(
                        quote = anchor.after.split(" ").take(PLACE_QUOTE_WORDS).joinToString(" "),
                        before = anchor.before.takeLast(PLACE_BEFORE_CHARS),
                        progression = place.locations.progression,
                    )
                    if (captured.pageAnchor != null && shown.isHeld) {
                        val relation = SavedPageScript.parseRelation(nav.evaluateJavascript(SavedPageScript.placeRelation(wanted, captured.selector)))
                        if (relation == "before" || relation == "after") {
                            val rtl = nav.settings.value.readingProgression == ReadingProgression.RTL
                            val scroll = nav.settings.value.scroll
                            val vertical = nav.overflow.value.axis == Axis.VERTICAL
                            val page = SavedPageScript.parseProgression(nav.evaluateJavascript(SavedPageScript.placePageProgression(wanted, captured.selector, rtl, scroll, vertical)))
                            if (page != null && shown.isHeld && nav.currentLocator.value.href == place.href) {
                                val previous = nav.currentLocator.value
                                val locations = place.locations.copy(progression = page, fragments = emptyList(),
                                    otherLocations = place.locations.otherLocations - "cssSelector")
                                android.util.Log.d("ParrotReflow", "resolved page progression=$page relation=$relation")
                                nav.go(place.copy(locations = locations, text = Locator.Text()))
                                withTimeoutOrNull(PAGE_SETTLE_TIMEOUT_MS) { nav.currentLocator.first { it != previous } }
                            }
                        }
                    }
                    nudgeToPlace(
                        relation = { SavedPageScript.parseRelation(nav.evaluateJavascript(SavedPageScript.placeRelation(wanted, captured.selector))).also { android.util.Log.d("ParrotReflow", "relation=$it held=${shown.isHeld}") } },
                        held = { shown.isHeld && nav.currentLocator.value.href == place.href },
                        paginated = { !nav.settings.value.scroll },
                        edge = { SavedPageScript.parseRelation(nav.evaluateJavascript(PAGE_EDGE_SCRIPT)) },
                        move = { forward -> if (forward) nav.goForward() else nav.goBackward() },
                    )
                }
            }
        }
    }

    override fun goToLocator(locator: LocatorState) {
        pdf.value?.let { pages -> pages.goToPage(locator.position, locator.totalProgression); return }
        val androidLocator = locator.toAndroidLocator() ?: return
        // A rebuild before the jump lands opens at the jump, not at the words shown before it.
        shown.forget()
        withNavigator { it.goLanding(androidLocator) }
    }

    /**
     * Shows a fixed-layout book as two pages or one ([fixedLayoutSpread]) with [settings], the
     * reader's current ones. Readium rebuilds its pages at the place shown.
     */
    fun setSpread(spread: Spread?, settings: ReaderSettingsUiModel) {
        if (spread == this.spread) return
        this.spread = spread
        withNavigator { nav -> nav.submitPreferences(settings.toEpubPreferences(spread, columns, appDark, eink)) }
    }

    /**
     * Shows a reflowable book as two pages or one ([reflowColumns]) with [settings], the reader's
     * current ones. The text reflows, so it goes back to the words that were first on the page.
     */
    fun setColumns(columns: ColumnCount?, settings: ReaderSettingsUiModel) {
        if (columns == this.columns) return
        val first = this.columns == null
        this.columns = columns
        withNavigator { nav -> nav.submitPreferences(settings.toEpubPreferences(spread, columns, appDark, eink)) }
        if (!first) keepPlaceOnResize()
    }

    // Listen in the selection toolbar: the page script and the chapter's sentences both exist here.
    override val canReadFromSelection: Boolean get() = true

    override fun setEink(eink: Boolean) {
        if (eink == this.eink) return
        this.eink = eink
        appliedSettings?.let { settings ->
            withNavigator { nav -> nav.submitPreferences(settings.toEpubPreferences(spread, columns, appDark, eink)) }
        }
    }

    override fun setAppDark(appDark: Boolean) {
        if (appDark == this.appDark) return
        this.appDark = appDark
        appliedSettings?.let { settings ->
            withNavigator { nav -> nav.submitPreferences(settings.toEpubPreferences(spread, columns, appDark, eink)) }
        }
    }

    override fun setSettings(settings: ReaderSettingsUiModel) {
        val highlightColorChanged = highlightColorArgb != settings.highlightColor
        val underlineColorChanged = underlineColorArgb != settings.underlineColor
        val styleChanged = highlightStyle != settings.highlightStyle

        highlightColorArgb = settings.highlightColor
        underlineColorArgb = settings.underlineColor
        highlightStyle = settings.highlightStyle
        doubleTapTimeoutMs = settings.doubleTapTimeoutMs

        // Readium keeps the page number, not the words: a change that reflows goes back to them.
        val previous = appliedSettings
        val reflows = appliedSettings?.let(settings::reflowsFrom) == true
        appliedSettings = settings
        withNavigator { nav -> nav.submitPreferences(settings.toEpubPreferences(spread, columns, appDark, eink)) }
        android.util.Log.d("ParrotReflow", "settings old=${previous?.fontSize} new=${settings.fontSize} reflows=$reflows")
        if (reflows) keepPlaceOnResize(nudge = previous?.scrollMode == settings.scrollMode)
        applyAlign(SETTINGS_REPAGINATION_DELAY_MS) // Readium writes the preferences into the page a moment later

        // Refresh current decoration if highlight color, underline color, or style changed
        if ((highlightColorChanged || underlineColorChanged || styleChanged) && currentHighlightedLocator != null) {
            refreshCurrentDecoration()
        }
    }

    /** Puts the alignment the reader asked for on the page: Readium only knows Start and Justify ([alignPageScript]). */
    private fun applyAlign(afterMs: Long = 0L) {
        val align = appliedSettings?.textAlign ?: return
        controllerScope.launch {
            if (afterMs > 0) delay(afterMs)
            withNavigatorOrNull { nav -> nav.evaluateJavascript(alignPageScript(align)) }
        }
    }

    /**
     * Refreshes the current decoration with updated highlight color/style.
     */
    private fun refreshCurrentDecoration() {
        val locator = currentHighlightedLocator ?: return
        controllerScope.launch {
            withNavigatorOrNull { nav ->
                val decorableNavigator = nav as? DecorableNavigator ?: return@withNavigatorOrNull
                val decorations = createDecorations(locator)
                decorableNavigator.applyDecorations(decorations, READALOUD_DECORATION_GROUP)
            }
        }
    }

    override fun goToPosition(position: PositionUiModel) {
        pdf.value?.let { pages -> pages.goToPage(position.position, position.totalProgression); return }
        shown.forget()
        val readingOrder = publication?.readingOrderHrefs().orEmpty()
        when (val target = position.openTarget(readingOrder)) {
            ReaderOpenTarget.Locator -> {
                val locator = openingLocator(position) ?: return
                withNavigator { navigator -> navigator.goLanding(locator) }
            }
            // An href this publication doesn't have (e.g. an Audiobookshelf CFI): go by the
            // share of the book instead of staying put or jumping to the start.
            is ReaderOpenTarget.TotalProgression -> goToTotalProgressionLater(target.progression)
            ReaderOpenTarget.Start -> Unit
        }
    }

    /** [EpubNavigatorFragment.go] that also lands when [locator] is in another resource. */
    private fun EpubNavigatorFragment.goLanding(locator: Locator) = goLanding(locator.href) { go(locator) }

    /** The text of the element [selector] names on the page shown ("" when there is none); null when the page could not be asked. */
    private suspend fun EpubNavigatorFragment.selectorText(selector: String): String? {
        val raw = evaluateJavascript(selectorTextScript(selector)) ?: return null
        return parseSelectorText(runCatching { org.json.JSONTokener(raw).nextValue() as? String }.getOrNull())
    }

    /**
     * [locator] without its cssSelector when the words it looks for are not all inside that element:
     * Readium searches only inside it and would land wherever its search falls back to (QA-BUG-3497).
     * The element is read from the page shown; a jump into another chapter runs this again once the
     * chapter has arrived ([goAcrossResources] calls its go twice). Places saved since QA-BUG-3542 carry
     * no such selector: this is for the older ones, on the device and in Parrot Cloud.
     */
    private suspend fun EpubNavigatorFragment.withoutSelectorTheWordsRunPast(locator: Locator): Locator {
        val selector = locator.locations.otherLocations["cssSelector"] as? String ?: return locator
        val highlight = locator.text.highlight ?: return locator
        if (currentLocator.value.href.resource() != locator.href.resource()) return locator
        val text = selectorText(selector) ?: return locator
        if (selectorHoldsHighlight(text, highlight)) return locator
        android.util.Log.d("PlaceLocator", "selector $selector does not hold the words; searching the chapter")
        return locator.copy(locations = locator.locations.copy(otherLocations = locator.locations.otherLocations - "cssSelector"))
    }

    private fun EpubNavigatorFragment.goLanding(href: Url, go: suspend () -> Unit) {
        // A newer jump replaces one still waiting for its resource.
        landingJob?.cancel()
        resizeJob?.cancel()
        landingDestination = go
        val job = controllerScope.launch(start = CoroutineStart.LAZY) {
            val from = currentLocator.value
            android.util.Log.d("ParrotReaderPosition", "jump from=${from.href} book=${from.locations.totalProgression} to=$href")
            var before = from
            goAcrossResources(
                href.resource(), from.href.resource(), currentLocator.map { it.href.resource() },
                settle = {
                    withTimeoutOrNull(PAGE_SETTLE_TIMEOUT_MS) { currentLocator.first { it != before } }
                    android.util.Log.d("ParrotReaderPosition", "jump settled at=${currentLocator.value.href} progression=${currentLocator.value.locations.progression}")
                },
            ) {
                before = currentLocator.value
                go()
            }
        }
        landingJob = job
        job.start()
    }

    private fun Url.resource(): String = removeFragment().normalize().toString()

    /**
     * The words first on the page when this reader was last shown, while [position] is still in
     * their chapter. A rebuilt reader (the Display settings panel, a font reload) opens at them: the
     * saved locator can sit mid-page, and a new layout then starts on another spread.
     */
    internal fun lastShownAt(position: PositionUiModel): Locator? =
        shown.place?.locator?.takeIf { it.href.toString() == position.href }?.also { shown.hold() }

    /** [position] as a Readium locator, at its element when another device wrote it. */
    internal fun openingLocator(position: PositionUiModel): Locator? =
        position.toAndroidLocator(
            atElement = position.opensAtElement(installationDeviceIdentity.getOrCreate().id),
        )

    /** Moves to [progression] of the whole book once the publication's positions are ready. */
    fun goToTotalProgressionLater(progression: Double) {
        controllerScope.launch { goToTotalProgression(progression) }
    }

    /**
     * Applies a highlight decoration to the given locator and handles split sentences.
     *
     * For sentences that are split across pages, this method will:
     * 1. Navigate to the locator (ensuring the sentence is visible)
     * 2. Apply the highlight decoration
     * 3. Check if the sentence spans pages (partially visible)
     * 4. Schedule a page turn after the visible portion has been read
     */
    override suspend fun applyHighlightWithPageTurn(
        locator: LocatorState,
        sentenceDurationMs: Long,
    ) = highlightSentence(locator, sentenceDurationMs, goToSentence = true, turnWithVoice = true)

    /**
     * Highlights the sentence. [goToSentence] moves the page to it (read aloud asks only when
     * it is not on the page already, RA-13); [turnWithVoice] lets a sentence that runs past the
     * page turn it once its visible part has been read.
     */
    override suspend fun highlightSentence(
        locator: LocatorState,
        sentenceDurationMs: Long,
        goToSentence: Boolean,
        turnWithVoice: Boolean,
    ) = followSentence(locator, sentenceDurationMs, goToSentence, turnWithVoice, drawn = false)

    override suspend fun drawSentenceHighlight(locator: LocatorState) {
        // A new sentence: the last one's pending turn is not its own.
        cancelPendingPageTurn()
        withNavigatorOrNull { nav ->
            val decorableNavigator = nav as? DecorableNavigator ?: return@withNavigatorOrNull
            val androidLocator = locator.toAndroidLocator() ?: return@withNavigatorOrNull
            draw(decorableNavigator, locator, androidLocator)
        }
    }

    private suspend fun draw(navigator: DecorableNavigator, locator: LocatorState, androidLocator: Locator) {
        val fragmentId = locator.fragments?.firstOrNull()
        currentHighlightedLocator = androidLocator
        // RA-23: a sentence read in parts lights the part being read, found by its text in the element.
        val decorations = createDecorations(locator.readAloudChunk?.let { chunk -> androidLocator.forChunk(fragmentId, chunk) } ?: androidLocator)
        navigator.applyDecorations(decorations, READALOUD_DECORATION_GROUP)
        TtsTrace.log("ui.drawn", "el" to fragmentId)
    }

    override suspend fun followSentence(
        locator: LocatorState,
        sentenceDurationMs: Long,
        goToSentence: Boolean,
        turnWithVoice: Boolean,
        drawn: Boolean,
    ) {
        withNavigatorOrNull { nav ->
            val decorableNavigator =
                nav as? DecorableNavigator ?: return@withNavigatorOrNull
            val androidLocator = locator.toAndroidLocator() ?: return@withNavigatorOrNull
            val fragmentId = locator.fragments?.firstOrNull()

            // Cancel any pending page turn from a previous sentence
            cancelPendingPageTurn()

            var loadedAnotherFile = false
            if (goToSentence) {
                val before = nav.currentLocator.value
                // Read aloud's move is the reader's own: the page it lands on is the place. A sentence
                // already on the page moves nothing, and releasing then would undo a held reflow.
                val showsOnPage = fragmentId != null && checkSentenceVisibility(fragmentId).showsOnPage
                if (!showsOnPage) shown.release()
                // A2: the visibility check below must see the page the move settles on; a page that does not move has settled.
                goToSentenceAndSettle(
                    showsOnPage,
                    go = {
                        nav.go(androidLocator)
                        TtsTrace.log("ui.page", "how" to "go", "ch" to locator.href, "el" to fragmentId)
                    },
                    settle = { withTimeoutOrNull(PAGE_SETTLE_TIMEOUT_MS) { nav.currentLocator.first { it != before } } },
                )
                loadedAnotherFile = nav.currentLocator.value.href.resource() != before.href.resource()
            }

            // RA-2: one highlight per sentence; drawn again only on a page of another file.
            if (!drawn || loadedAnotherFile) draw(decorableNavigator, locator, androidLocator)

            if (!turnWithVoice || fragmentId == null) return@withNavigatorOrNull
            val visibility = checkSentenceVisibility(fragmentId)
            TtsTrace.log("ui.visible", "el" to fragmentId, "fraction" to visibility.visibleFraction, "turn" to visibility.needsPageTurn)
            // The shared rule (RA-23, A2): never past the narrated chapter's last page, and never
            // a page the reader has moved away from meanwhile.
            pendingPageTurnJob = controllerScope.launchReadAloudPageTurn(
                visibility = visibility,
                chunk = locator.readAloudChunk,
                durationMs = sentenceDurationMs,
                narratedHref = androidLocator.href.resource(),
                pageHref = { navigator?.currentLocator?.value?.href?.resource() },
                visibilityNow = { checkSentenceVisibility(fragmentId) },
                turn = {
                    // The reader's own page step: in scroll mode a screen down (Readium's goForward there is the next file).
                    turnPage(forward = true)
                    TtsTrace.log("ui.page", "how" to "turn", "el" to fragmentId)
                },
            )
        }
    }

    override suspend fun clearSentenceHighlight() {
        cancelPendingPageTurn()
        currentHighlightedLocator = null
        withNavigatorOrNull { nav ->
            val decorableNavigator = nav as? DecorableNavigator ?: return@withNavigatorOrNull
            decorableNavigator.applyDecorations(emptyList(), READALOUD_DECORATION_GROUP)
        }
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
        return withNavigatorOrNull { nav ->
            val script = SentenceVisibilityChecker.getVisibilityCheckScript(elementId)

            // Execute JS to get the element's geometry relative to the viewport
            val rawResult = nav.evaluateJavascript(script)
                ?: return@withNavigatorOrNull SentenceVisibilityResult.UNKNOWN

            val cleanJson = cleanWebViewJson(rawResult)
            SentenceVisibilityChecker.parseVisibilityResult(cleanJson, elementId)
        } ?: SentenceVisibilityResult.UNKNOWN
    }

    /**
     * The reader's test hook (debug builds show it, see EpubReaderView.android.kt): how many boxes of the read aloud
     * highlight are on the screen now, 0 when none or the page does not answer. Maestro cannot read the page's DOM.
     */
    internal suspend fun highlightBoxesOnScreen(): Int {
        val raw = withNavigatorOrNull { nav -> nav.evaluateJavascript(HIGHLIGHT_ON_SCREEN_JS) to nav.currentLocator.value.href }
        val n = raw?.first?.trim('"')?.toDoubleOrNull()?.toInt() ?: 0
        if (n != lastHighlightBoxes) android.util.Log.d("ParrotHighlightHook", "boxes $lastHighlightBoxes -> $n raw=${raw?.first} href=${raw?.second}")
        lastHighlightBoxes = n
        return n
    }
    private var lastHighlightBoxes = 0

    override suspend fun sentenceMarks(): SentenceMarks =
        SentenceMarkProbe.parse(withNavigatorOrNull { nav -> nav.evaluateJavascript(SentenceMarkProbe.getScript()) })

    override suspend fun getChapterPageInfo(): ChapterInfo? {
        // For manual refresh, we don't have the href, so we can't include cached word count
        // This is fine since this method is mainly used for page info after settings changes
        return place.chapterInfo(href = null)
    }

    override suspend fun getVisibleSentenceId(): String? {
        return withNavigatorOrNull { nav ->
            val script = VisibleSentenceDetector.getScript()
            val rawResult = nav.evaluateJavascript(script)
                ?: return@withNavigatorOrNull null

            val cleanJson = cleanWebViewJson(rawResult)
            VisibleSentenceDetector.parseResult(cleanJson)
        }
    }

    override suspend fun getVisibleTextRange(): VisibleTextRange? {
        return withNavigatorOrNull { nav ->
            val rawResult = nav.evaluateJavascript(VisibleTextRangeDetector.getScript())
                ?: return@withNavigatorOrNull null
            VisibleTextRangeDetector.parseResult(cleanWebViewJson(rawResult))
        }
    }

    override suspend fun readingOrderHrefs(): List<String> = publication.readingOrderOr(lastReadingOrder)

    /** The reading order of the last book shown: a chapter can end with the view gone (Reader settings open, QA-BUG-0689). */
    private var lastReadingOrder: List<String> = emptyList()

    override suspend fun positionCount(): Int? = publication?.positions()?.size

    override suspend fun hasReadableContent(): Boolean {
        return withNavigatorOrNull { nav ->
            val rawResult = nav.evaluateJavascript(
                ChapterSentenceExtractor.getReadableContentCheckScript(),
            ) ?: return@withNavigatorOrNull false

            rawResult.trim().removeSurrounding("\"").equals("true", ignoreCase = true)
        } ?: false
    }

    override suspend fun getChapterSentences(): List<TtsSentence> = getChapterSentencesOrNull().orEmpty()

    override suspend fun getChapterSentencesOrNull(): List<TtsSentence>? = withNavigatorOrNull { nav ->
        nav.evaluateJavascript(ChapterSentenceExtractor.getScript())
            ?.let { raw -> ChapterSentenceExtractor.parseResultOrNull(cleanWebViewJson(raw)) }
    }

    /**
     * Cleans JSON returned from WebView's evaluateJavascript.
     *
     * WebView returns strings as "\"{\\\"key\\\":\\\"val\\\"}\"".
     * We must strip the outer quotes and unescape.
     */
    private fun cleanWebViewJson(rawResult: String): String {
        return if (rawResult.startsWith("\"") && rawResult.endsWith("\"")) {
            rawResult.substring(1, rawResult.length - 1)
                .replace("\\\"", "\"")
                .replace("\\\\", "\\")
        } else {
            rawResult
        }
    }

    /**
     * Creates decorations based on the current highlight style setting.
     * Uses highlightColorArgb for highlight decorations and underlineColorArgb for underline decorations.
     */
    private fun createDecorations(locator: Locator): List<Decoration> {
        return when (highlightStyle) {
            ReadAloudHighlightStyle.HIGHLIGHT -> listOf(
                Decoration(
                    id = "readaloud-highlight",
                    locator = locator,
                    style = Decoration.Style.Highlight(
                        tint = highlightColorArgb,
                        isActive = false,
                    ),
                ),
            )

            ReadAloudHighlightStyle.UNDERLINE -> listOf(
                Decoration(
                    id = "readaloud-underline",
                    locator = locator,
                    style = Decoration.Style.Underline(
                        tint = underlineColorArgb,
                        isActive = false,
                    ),
                ),
            )

            ReadAloudHighlightStyle.HIGHLIGHT_UNDERLINE -> listOf(
                Decoration(
                    id = "readaloud-highlight",
                    locator = locator,
                    style = Decoration.Style.Highlight(
                        tint = highlightColorArgb,
                        isActive = false,
                    ),
                ),
                Decoration(
                    id = "readaloud-underline",
                    locator = locator,
                    style = Decoration.Style.Underline(
                        tint = underlineColorArgb,
                        isActive = false,
                    ),
                ),
            )
        }
    }

    // ==================== Bookmarks and highlights ====================

    private val _selectionChanges = MutableSharedFlow<Boolean>(extraBufferCapacity = 16)
    override val selectionChanges: Flow<Boolean> = _selectionChanges.asSharedFlow()

    private val _savedDecorationTaps = MutableSharedFlow<String>(extraBufferCapacity = 4)
    override val savedDecorationTaps: Flow<String> = _savedDecorationTaps.asSharedFlow()

    private var savedDecorations: List<PageMark> = emptyList()
    private val savedDecorationMutex = Mutex()

    private val _pageReloads = MutableSharedFlow<Unit>(replay = 1, extraBufferCapacity = 1)
    override val pageReloads: Flow<Unit> = _pageReloads.asSharedFlow()

    private val _pageTouches = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    override val pageTouches: Flow<Unit> = _pageTouches.asSharedFlow()

    private val _manualPageSwipes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    override val manualPageSwipes: Flow<Unit> = _manualPageSwipes.asSharedFlow()

    private val _recordedPageTurnInputs = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    override val recordedPageTurnInputs: Flow<Unit> = _recordedPageTurnInputs.asSharedFlow()

    /** The fixed locator names just one link. Use the actual visible publication WebViews. */
    override fun hasFacingRecordedResource(href: String): Boolean? {
        if (spread != Spread.ALWAYS) return false
        val root = _navigator.value?.view ?: return null
        val book = publication ?: return null
        val visible = pageWebViews(root).map(::loadedPage).filter { it.visible }
        val base = pageWebBase()
        if (pickLoadedPage(visible, base, href) != null) return true
        // Readium may put both resources in a single wrapper. Absence proves offscreen
        // only when the complete two-resource viewport has identifiable publication URLs.
        val known = book.readingOrder.asSequence()
            .map { it.href.toString() }
            .mapNotNull { pickLoadedPage(visible, base, it) }
            .distinct()
            .take(2)
            .count()
        return false.takeIf { known == 2 }
    }

    /** Initial pointer pass sees the motion before Readium reports the new page. */
    @OptIn(ExperimentalReadiumApi::class)
    fun observeRecordedPageMotion(dx: Float, dy: Float, touchSlop: Float): Boolean {
        val axis = _navigator.value?.overflow?.value?.axis ?: return false
        val along = if (axis == Axis.VERTICAL) abs(dy) else abs(dx)
        val across = if (axis == Axis.VERTICAL) abs(dx) else abs(dy)
        if (along < touchSlop || along <= across) return false
        _recordedPageTurnInputs.tryEmit(Unit)
        return true
    }

    private val _linkJumps = MutableSharedFlow<LocatorState?>(extraBufferCapacity = 1)
    override val linkJumps: Flow<LocatorState?> = _linkJumps.asSharedFlow()

    fun touchStartPage(): Locator? {
        pageTouchGeneration++
        return navigator?.currentLocator?.value
    }

    /** A touch on the page ended (EpubReaderView watches the navigator's view). */
    fun pageTouched(horizontalSwipe: Boolean, moved: Boolean, startPage: Locator?) {
        val touchedPage = touchPage(startPage, navigator?.currentLocator?.value, moved)
        if (shown.isHeld) releasedAt = touchedPage
        else if (touchedPage == null) releasedAt = null
        shown.release()
        _pageTouches.tryEmit(Unit)
        if (horizontalSwipe && _navigator.value?.settings?.value?.scroll == false) {
            _manualPageSwipes.tryEmit(Unit)
        }
    }

    private val savedDecorationListener = object : DecorableNavigator.Listener {
        override fun onDecorationActivated(event: DecorableNavigator.OnActivatedEvent): Boolean {
            _savedDecorationTaps.tryEmit(event.decoration.id)
            return true
        }
    }

    /**
     * Replaces the system text-selection menu: the menu stays empty, so no floating toolbar
     * appears, and every change to the selection is reported for the reader's own toolbar.
     */
    val selectionActionModeCallback: android.view.ActionMode.Callback =
        object : android.view.ActionMode.Callback2() {
            override fun onCreateActionMode(mode: android.view.ActionMode, menu: android.view.Menu): Boolean {
                menu.clear()
                _selectionChanges.tryEmit(true)
                return true
            }

            override fun onPrepareActionMode(mode: android.view.ActionMode, menu: android.view.Menu): Boolean {
                menu.clear()
                return false
            }

            override fun onActionItemClicked(mode: android.view.ActionMode, item: android.view.MenuItem): Boolean = false

            override fun onDestroyActionMode(mode: android.view.ActionMode) {
                _selectionChanges.tryEmit(false)
            }

            override fun onGetContentRect(mode: android.view.ActionMode, view: android.view.View, outRect: android.graphics.Rect) {
                super.onGetContentRect(mode, view, outRect)
                // Called again whenever the selection handles move.
                _selectionChanges.tryEmit(true)
            }
        }

    override fun clearSelection() {
        withNavigatorOrNull { nav -> nav.clearSelection() }
    }

    override val verifiesPagedTocAnchors: Boolean get() = true

    override suspend fun pagedTocAnchorStarts(locator: LocatorState, anchorIds: List<String>): PagedTocAnchorRead? {
        val nav = navigator ?: return PagedTocAnchorRead(isCurrent = false)
        fun isCurrent() = navigator === nav && nav.currentLocator.value.let { current ->
            current.href.toString() == locator.href && current.locations.progression == locator.progression &&
                current.locations.fragments == locator.fragments.orEmpty()
        }
        if (!isCurrent()) return PagedTocAnchorRead(isCurrent = false)
        val settings = nav.settings.value
        val viewport = nav.view ?: return null
        val width = viewport.width
        val height = viewport.height
        if (spread != null || settings.scroll || settings.readingProgression != ReadingProgression.LTR ||
            width <= 0 || height <= 0
        ) return null
        val starts = parseAnchorPageStarts(nav.evaluateJavascript(anchorPageStartsScript(anchorIds, pagedOnly = true)))
        // The locator can stay the same while a settings or window change replaces its page geometry.
        if (!isCurrent() || nav.settings.value != settings || spread != null || nav.view !== viewport ||
            viewport.width != width || viewport.height != height
        ) return PagedTocAnchorRead(isCurrent = false)
        return PagedTocAnchorRead(isCurrent = true, starts = starts)
    }

    override suspend fun runPageScript(script: String): String? =
        withNavigatorOrNull { nav -> nav.evaluateJavascript(script) }

    /** The navigator keeps the chapters beside the one shown loaded in WebViews of their own; Readium reaches only the shown one. */
    override suspend fun runPageScriptIn(href: String, script: () -> String): String? {
        val webView = withNavigatorOrNull { nav -> nav.view?.let { pageWebView(it, href) } } ?: return null
        return withContext(Dispatchers.Main.immediate) {
            suspendCancellableCoroutine { continuation ->
                webView.evaluateJavascript(script()) { value -> if (continuation.isActive) continuation.resume(value) }
            }
        }
    }

    /** The WebView of [href]'s chapter in the navigator's view tree (the visible one if there are two), by the chapter's whole path. */
    private fun pageWebView(root: android.view.View, href: String): android.webkit.WebView? {
        val views = pageWebViews(root)
        return pickLoadedPage(views.map(::loadedPage), pageWebBase(), href)?.let { views[it] }
    }

    private fun pageWebViews(view: android.view.View): List<android.webkit.WebView> = when (view) {
        is android.webkit.WebView -> listOf(view)
        is android.view.ViewGroup -> (0 until view.childCount).flatMap { pageWebViews(view.getChildAt(it)) }
        else -> emptyList()
    }

    private fun loadedPage(view: android.webkit.WebView): LoadedPage =
        LoadedPage(view.url, view.isShown && view.getGlobalVisibleRect(android.graphics.Rect()))

    /** The URL Readium serves a chapter at: the publication's own base, or its package host. */
    private fun pageWebBase(): String = publication?.baseUrl?.toString() ?: "https://readium_package/"

    override suspend fun selectionForToolbar(): PageText? = withNavigatorOrNull { nav ->
        val text = SavedPageScript.parseAnchor(nav.evaluateJavascript(SavedPageScript.selection())) ?: return@withNavigatorOrNull null
        val rect = text.rect ?: return@withNavigatorOrNull text
        val root = nav.view ?: return@withNavigatorOrNull text
        val rootLocation = IntArray(2).also(root::getLocationOnScreen)
        fun visibleWebView(view: android.view.View): android.webkit.WebView? {
            if (view is android.webkit.WebView) {
                val location = IntArray(2).also(view::getLocationOnScreen)
                if (location[0] < rootLocation[0] + root.width && location[0] + view.width > rootLocation[0]) return view
            }
            if (view is android.view.ViewGroup) {
                for (i in 0 until view.childCount) visibleWebView(view.getChildAt(i))?.let { return it }
            }
            return null
        }
        val webView = visibleWebView(root) ?: return@withNavigatorOrNull text
        val location = IntArray(2).also(webView::getLocationOnScreen)
        val density = root.resources.displayMetrics.density.toDouble()
        val scale = webView.width / (text.viewport?.width ?: (webView.width / density))
        val x = (location[0] - rootLocation[0]) / density
        val y = (location[1] - rootLocation[1]) / density
        text.copy(
            rect = PageRect(x + rect.left * scale / density, y + rect.top * scale / density,
                x + rect.right * scale / density, y + rect.bottom * scale / density),
            viewport = PageSize(root.width / density, root.height / density),
        )
    }

    /**
     * The fill each highlight blends onto the page, which also carries the taps on its detail
     * sheet. On e-ink the fill is transparent: the rules are drawn by [SavedPageScript], and the
     * decoration is there only so the range can be tapped.
     */
    override fun applySavedDecorations(marks: List<PageMark>) {
        savedDecorations = marks
        val decorations = marks.mapNotNull { mark ->
            if (!mark.tappable) return@mapNotNull null
            val locator = mark.toLocator() ?: return@mapNotNull null
            Decoration(
                id = mark.id,
                locator = locator,
                style = SavedHighlightStyle(tint = mark.fill, darkPage = mark.darkPage),
            )
        }
        controllerScope.launch {
            savedDecorationMutex.withLock {
                withNavigatorOrNull { nav ->
                    nav.applyDecorations(decorations, SAVED_DECORATION_GROUP)
                }
            }
        }
    }

    override fun close() {
        pendingPageTurnJob?.cancel()
        pendingActions.clear()
        currentHighlightedLocator = null
        sentenceDoubleTapRecognizer.reset()
        // Note: No need to call getRemoveDoubleTapDetectorScript() here.
        // The WebView and its JavaScript context will be destroyed when the
        // fragment is removed, so the event listener will be cleaned up automatically.
        controllerScope.cancel()
        landingDestination = null
        _navigator.value = null
        pdf.value = null
        publication = null
    }

    private companion object Companion {
        /** How long a move to the sentence may take to land before the page is measured. */
        private const val PAGE_SETTLE_TIMEOUT_MS = 1_000L

        /** Delay before injecting tap detection script to ensure WebView is ready */
        private const val SCRIPT_INJECTION_DELAY_MS = 500L

        /** Delay after settings change to allow WebView re-pagination before restoring position */
        private const val SETTINGS_REPAGINATION_DELAY_MS = 300L

        /** The chapter's laid out size: it changes while a reflow settles. */
        private const val LAYOUT_SIZE_SCRIPT = "(function(){var e=document.scrollingElement;return e.scrollWidth+'x'+e.scrollHeight;})()"
    }
}

/**
 * The locator a saved mark is drawn from: its text, and the element holding it when the page said which (QA-BUG-0171), so
 * Readium searches for the quote inside that element and a repeated paragraph is marked at its own place.
 */
internal fun PageMark.toLocator(): Locator? {
    val url = Url(href) ?: return null
    return Locator(
        href = url,
        mediaType = mediaType?.let { type -> MediaType(type) } ?: MediaType.XHTML,
        locations = Locator.Locations(
            progression = progression,
            otherLocations = cssSelector?.let { selector -> mapOf("cssSelector" to selector) } ?: emptyMap(),
        ),
        text = Locator.Text(
            before = before,
            highlight = quote,
            after = after,
        ),
    )
}

/** How a book-search hit is drawn over the page. */
@Suppress("UNUSED_PARAMETER") // selected and soft: a hit is drawn the same either way
internal fun searchHitStyle(selected: Boolean, accent: Int, soft: Int, eink: Boolean): Decoration.Style =
    // Readium draws decorations over the text: a fill hid the word. The selected word's own colours
    // come from SearchAnchorResolver's page script (accent behind, onAccent text).
    Decoration.Style.Underline(tint = if (eink) android.graphics.Color.BLACK else accent)

/**
 * Extension function to convert ReaderSettingsUiModel to EpubPreferences.
 * This is used for initial preferences when creating the navigator and for dynamic updates.
 */
fun ReaderSettingsUiModel.toEpubPreferences(
    spread: Spread? = null,
    columns: ColumnCount? = null,
    appDark: Boolean = false,
    eink: Boolean = false,
): EpubPreferences {
    return EpubPreferences(
        fontSize = fontSize,
        fontFamily = ReadiumChoices.fontFamily(fontFamily)?.let(::FontFamily),
        fontWeight = ReadiumChoices.fontWeight(fontWeight),
        textNormalization = textNormalization,
        scroll = scrollMode,
        theme = theme.resolved(appDark).toReadiumTheme(),
        // Match app draws the page in the app's own background (not on e-ink), as renderedPageColor says.
        backgroundColor = theme.matchAppPage(appDark, eink)
            ?.let { org.readium.r2.navigator.preferences.Color(it.toArgb()) },
        lineHeight = lineHeight.toDouble(),
        paragraphSpacing = paragraphSpacing,
        pageMargins = ReadiumChoices.pageMargins(marginHorizontal),
        textAlign = textAlign.toReadiumTextAlign(),
        publisherStyles = publisherStyles,
        spread = spread,
        columnCount = columns,
    )
}

/**
 * Readium's column count for this book in a [window], with Pages on screen [asked]: null for a
 * fixed-layout book (its spread is [fixedLayoutSpread]), else one or two by [reflowPagesOnScreen].
 */
internal fun Publication.reflowColumns(asked: Int?, window: DpSize): ColumnCount? {
    if (metadata.layout == Layout.FIXED) return null
    return if (reflowPagesOnScreen(asked, window) == 2) ColumnCount.TWO else ColumnCount.ONE
}

/**
 * Readium's page properties for a book shown in [columns]. Readium CSS 1 applies the column count
 * only from a 960 px page (60em) and, below it, keeps one column 45em wide; the web's two-page
 * rule starts at 900. Two columns take the count from the preference ([toEpubPreferences]) at
 * every width; one column keeps Readium's own properties.
 */
@OptIn(ExperimentalReadiumApi::class)
internal fun readiumCssFor(columns: ColumnCount?): RsProperties =
    if (columns != ColumnCount.TWO) RsProperties()
    else RsProperties(overrides = mapOf("--RS__colCount" to "var(--USER__colCount, 1)", "--RS__colWidth" to "auto"))

/**
 * Readium's spread for this book in a [window], with Pages on screen [asked]: null for a
 * reflowable book (its preferences stay as they were), else two pages or one by [fixedPagesOnScreen].
 * Readium Kotlin does not read the book's rendition:spread itself; its parser keeps it in
 * otherMetadata.
 */
internal fun Publication.fixedLayoutSpread(asked: Int?, window: DpSize): Spread? {
    if (metadata.layout != Layout.FIXED) return null
    val bookSpread = metadata.otherMetadata[RENDITION_SPREAD] as? String
    return if (fixedPagesOnScreen(asked, window, bookSpread) == 2) Spread.ALWAYS else Spread.NEVER
}

private const val RENDITION_SPREAD = "http://www.idpf.org/vocab/rendition/#spread"

/** Readium's Theme for a [ReaderThemeUi.resolved] theme, so SYSTEM never arrives here. */
private fun ReaderThemeUi.toReadiumTheme(): Theme? = when (this) {
    ReaderThemeUi.LIGHT -> Theme.LIGHT
    ReaderThemeUi.DARK -> Theme.DARK
    ReaderThemeUi.SEPIA -> Theme.SEPIA
    ReaderThemeUi.SYSTEM -> null
}

/**
 * Converts ReaderTextAlignUi to Readium's TextAlign.
 */
private fun ReaderTextAlignUi.toReadiumTextAlign(): TextAlign = when (this) {
    ReaderTextAlignUi.START -> TextAlign.START
    ReaderTextAlignUi.END -> TextAlign.END
    ReaderTextAlignUi.CENTER -> TextAlign.CENTER
    ReaderTextAlignUi.JUSTIFY -> TextAlign.JUSTIFY
}

/** The publication's reading-order hrefs, as its locators name them. */
internal fun Publication.readingOrderHrefs(): List<String> =
    readingOrder.map { link -> link.href.toString() }

/** The shown book's reading order, or [remembered] when no book is on screen. */
internal fun Publication?.readingOrderOr(remembered: List<String>): List<String> = this?.readingOrderHrefs() ?: remembered

/**
 * Extension function to convert PositionUiModel to Readium Locator.
 * Returns null if the URL or mediaType cannot be parsed.
 */
fun PositionUiModel.toAndroidLocator(atElement: Boolean = false): Locator? {
    val url = Url(href) ?: return null
    // A place from a server that keeps no media type (an Audiobookshelf CFI) is still a chapter of this book.
    val mediaType = MediaType(type) ?: MediaType.XHTML

    val otherLocations = mutableMapOf<String, Any>()
    cssSelector?.let { otherLocations["cssSelector"] = it }

    return Locator(
        // Readium marks the opening resource ready by matching its URL to the loaded spine file.
        href = url.removeFragment(),
        mediaType = mediaType,
        title = title,
        locations = Locator.Locations(
            fragments = listOfNotNull(url.fragment),
            progression = progression,
            position = position,
            totalProgression = totalProgression,
            otherLocations = otherLocations,
        ),
        // Readium Kotlin 3.4.0 consults the cssSelector only when text.highlight is non-null;
        // an empty highlight sends it there without a text search (R2EpubPageFragment.loadLocator).
        text = if (atElement) Locator.Text(highlight = "") else Locator.Text(),
    )
}

/** Readium finds a decoration's range by text inside the cssSelector's element when text.highlight is set. */
internal fun Locator.forChunk(elementId: String?, chunk: ReadAloudChunk): Locator {
    val text = chunk.text
    return if (elementId == null || text.isNullOrBlank()) {
        this
    } else {
        copy(
            locations = locations.copy(otherLocations = locations.otherLocations + ("cssSelector" to "#$elementId")),
            // The text around it picks this part where its words repeat in the element (RA-23 review).
            text = Locator.Text(before = chunk.before.ifEmpty { null }, highlight = text, after = chunk.after.ifEmpty { null }),
        )
    }
}

fun LocatorState.toAndroidLocator(): Locator? {
    val url = Url(href) ?: return null
    val mediaType = MediaType(type) ?: return null

    return Locator(
        href = url,
        mediaType = mediaType,
        title = title,
        locations = Locator.Locations(
            progression = progression,
            position = position,
            totalProgression = totalProgression,
            fragments = fragments ?: emptyList(),
        ),
    )
}
