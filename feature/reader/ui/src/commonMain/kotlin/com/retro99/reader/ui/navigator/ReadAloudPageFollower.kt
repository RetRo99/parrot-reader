package com.retro99.reader.ui.navigator

import co.touchlab.kermit.Logger
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.ReadAloudChunk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Whether the page follows the voice (RA-13). A sentence start moves the page only while
 * following and only when the sentence is not on the page already. A page shown by hand that
 * does not hold the voice's sentence, or is another chapter, stops following; coming back to
 * the page that holds it, or [backToVoice], starts it again.
 */
internal class ReadAloudPageFollower(
    /** Whether the element is on the page shown now (any of its lines). */
    private val isOnPage: suspend (elementId: String) -> Boolean,
    /** Draws the sentence's highlight on the page shown, nothing else (RA-2: before the page check). */
    private val draw: suspend (locator: LocatorState) -> Unit = {},
    /** Takes the highlight off the page, so [redraw] draws it anew: the platform draws the one it was last given once. */
    private val clear: suspend () -> Unit = {},
    /**
     * Highlights; [goToSentence] moves the page to it, [turnWithVoice] lets a long one turn.
     * With drawn true the highlight is already there: drawn again only if the move loads
     * another file.
     */
    private val highlight: suspend (
        locator: LocatorState,
        durationMs: Long,
        goToSentence: Boolean,
        turnWithVoice: Boolean,
        drawn: Boolean,
    ) -> Unit,
    /** How long after a viewport change a page that does not hold the sentence is taken for its re-cut, not for the reader's hand. */
    private val reflowWindow: kotlin.time.Duration = kotlin.time.Duration.parse("5s"),
) {
    private val _isFollowing = MutableStateFlow(true)
    val isFollowing: StateFlow<Boolean> = _isFollowing.asStateFlow()

    /** Every change of following goes through here, with its reason: the one place that says why a page stopped following. */
    private fun setFollowing(value: Boolean, reason: String) {
        if (_isFollowing.value != value) {
            runCatching { Logger.d(tag = FOLLOW_TAG) { "following ${_isFollowing.value} -> $value: $reason" } }
        }
        _isFollowing.value = value
    }

    /** The sentence last highlighted, and its length: what the page is compared with. */
    private var shown: Pair<LocatorState, Long>? = null

    /** One highlight at a time: a redraw of an older sentence never lands after a newer sentence's. */
    private val drawing = Mutex()

    /**
     * Counts early lights. One takes no part in [drawing]: it must not wait for a page check that can last seconds on a busy
     * phone. A draw that was waiting on one finds the count changed and leaves the page to the early light.
     */
    private val earlyLights = MutableStateFlow(0)

    /** True while [shown] is an early light; [heldBeforeEarly] is what the voice held before the first one. */
    private var earlyOn = false
    private var heldBeforeEarly: Pair<LocatorState, Long>? = null

    suspend fun onSentence(
        sentence: LocatorState,
        pageHref: String?,
        durationMs: Long,
        keepReaderPage: Boolean = false,
    ) = drawing.withLock {
        val earlyAtStart = earlyLights.value
        shown = sentence to durationMs
        earlyOn = false
        // RA-2: drawn at once, and once; the check below waits on the page's script, seconds on a busy phone.
        val drawn = pageHref == sentence.href
        if (drawn) {
            runCatching { Logger.d(tag = FOLLOW_TAG) { "draw ${sentence.href}#${sentence.elementId()}" } }
            draw(sentence)
        }
        val visible = drawn && isOnPage(sentence.elementId())
        // Back on the page that holds the voice's sentence: following again.
        if (visible) setFollowing(true, "onSentence: sentence ${sentence.href}#${sentence.elementId()} is on the page")
        else if (keepReaderPage) setFollowing(false, "onSentence: reader chose another place before this sentence")
        val following = _isFollowing.value
        runCatching {
            Logger.d(tag = FOLLOW_TAG) {
                "onSentence ${sentence.href}#${sentence.elementId()} page=$pageHref drawn=$drawn visible=$visible following=$following"
            }
        }
        // An early light came while the page was asked: it is newer than this sentence, which must not be drawn over it.
        if (earlyLights.value != earlyAtStart) return@withLock
        traceHighlight(sentence, following && !visible, following, drawn)
        highlight(sentence, durationMs, following && !visible, following, drawn)
    }

    /**
     * A double-tapped sentence lit before the voice speaks, or null: the light taken off. It is the sentence [shown] now, so a
     * page built again while the voice loads draws it, not the sentence before it. Not in turn with [drawing]: it is drawn at
     * once, and a draw that was waiting for the page finds [earlyLights] changed and does not land after it.
     */
    suspend fun showEarly(sentence: LocatorState?, restoreHeld: Boolean = false) {
        // A late tap: the voice already shows this sentence with its real duration, which an early light must not replace.
        // QA-BUG-1134: the same part too; a tap on part 1 while part 2 plays restarts the voice at part 1.
        // A tap whose chunk is not known yet (null: the chapter's sentences were not loaded at the tap) names the element only;
        // the part follows through `refined`, so it never replaces the voice's real duration with 0 ms.
        if (sentence != null && !earlyOn && shown?.first?.let { it.href == sentence.href && it.elementId() == sentence.elementId() && (sentence.readAloudChunk == null || it.readAloudChunk == sentence.readAloudChunk) } == true) return
        earlyLights.update { it + 1 }
        // QA-BUG-1135: a cancel or failure gives the voice's held sentence back; it keeps the duration the voice had, not 0 ms.
        val held = heldBeforeEarly
        // A restore can name the whole sentence or its held part. A fresh tap must resolve its own part.
        if (restoreHeld && sentence != null && earlyOn && held != null && held.first.href == sentence.href && held.first.elementId() == sentence.elementId() &&
            (sentence.readAloudChunk == null || sentence.readAloudChunk == held.first.readAloudChunk)
        ) {
            earlyOn = false
            shown = held
            // Drawn as it is held (with its part), so what is shown and what is lit agree.
            highlight(held.first, held.second, false, false, false)
            return
        }
        if (sentence == null) {
            // QA-BUG-0947: the light comes off, but what the voice held before it stays held, for "Back to the voice".
            if (earlyOn) shown = heldBeforeEarly
            earlyOn = false
            clear()
        } else {
            if (!earlyOn) heldBeforeEarly = shown
            earlyOn = true
            shown = sentence to 0L
            highlight(sentence, 0L, false, false, false)
        }
    }

    /**
     * A page was shown, by the reader's hand or by a turn read aloud made. In turn with the rest: its answer is never
     * stale. [isNewest] is asked once the lock is held: a page shown since is that page's report to make.
     */
    suspend fun onPageShown(pageHref: String, narratedHref: String?, isNewest: () -> Boolean = { true }) = drawing.withLock {
        if (!isNewest()) return@withLock
        val sentence = shown?.first ?: return@withLock
        val holds = pageHref == narratedHref && pageHref == sentence.href && isOnPage(sentence.elementId())
        runCatching {
            Logger.d(tag = FOLLOW_TAG) {
                "onPageShown page=$pageHref narrated=$narratedHref sentence=${sentence.href}#${sentence.elementId()} holds=$holds"
            }
        }
        val reflow = !holds && _isFollowing.value && reflowUntil?.hasPassedNow() == false &&
            pageHref == narratedHref && pageHref == sentence.href
        if (reflow) {
            // The page was cut again (QA-BUG-2733): go to the sentence, still following.
            reflowUntil = null
            runCatching { Logger.d(tag = FOLLOW_TAG) { "onPageShown: page $pageHref was cut again, back to ${sentence.href}#${sentence.elementId()}" } }
            val (_, durationMs) = shown ?: return@withLock
            traceHighlight(sentence, true, true, false)
            highlight(sentence, durationMs, true, true, false)
            return@withLock
        }
        setFollowing(holds, "onPageShown: page $pageHref ${if (holds) "holds" else "does not hold"} the sentence")
    }

    /** Until when a page that does not hold the sentence is the reflow of a new viewport height (QA-BUG-2733), or null. */
    private var reflowUntil: kotlin.time.TimeMark? = null

    /**
     * The page's viewport changed height, so it is cut again some time later and the sentence may land on the next page: that
     * page report is not the reader turning a page. Only a follower that follows is given the window.
     */
    fun viewportResized() {
        if (_isFollowing.value) reflowUntil = kotlin.time.TimeSource.Monotonic.markNow() + reflowWindow
    }

    /** The reader touched or turned the page: a page that does not hold the sentence from now on is theirs, not a re-cut. */
    fun readerTouchedPage() {
        reflowUntil = null
    }

    /** Seed the paused sentence for Play or Back to listening without turning the saved reading page. */
    fun reopenAwayFromVoice(sentence: LocatorState, durationMs: Long) {
        shown = sentence to durationMs
        setFollowing(false, "reopened on the page chosen before Pause")
    }

    /**
     * A reopen on reading paused or stopped: go to [sentence] with its highlight and follow it
     * from there. No turn of its own: nothing is reading to time one.
     */
    suspend fun landOn(sentence: LocatorState, durationMs: Long) = drawing.withLock {
        shown = sentence to durationMs
        earlyOn = false
        setFollowing(true, "landOn ${sentence.href}#${sentence.elementId()}")
        traceHighlight(sentence, true, false, false)
        highlight(sentence, durationMs, true, false, false)
    }

    /**
     * The landing's light comes off and nothing is held to draw again (QA-BUG-1186): a reopen after a Stop goes to the stopped sentence's page,
     * but nothing reads there, so no sentence is lit.
     */
    suspend fun unlight() = drawing.withLock {
        shown = null
        earlyOn = false
        clear()
    }

    /**
     * The page lost its highlight (its document was built again): drawn again where it is. A reading voice ([reading],
     * asked once the lock is held: a pause while waiting arms nothing) has the turn of a long sentence armed again:
     * drawing cancels the one pending. A reload the reader did not make
     * (a rotation, a font change: [refollow]) is not a page turned by hand: the voice is followed again, and the page
     * goes to the sentence if the new layout left it off the page.
     */
    suspend fun redraw(refollow: Boolean = false, reading: () -> Boolean) = drawing.withLock {
        val (sentence, durationMs) = shown ?: return@withLock
        if (refollow) setFollowing(true, "redraw(refollow)")
        val earlyAtStart = earlyLights.value
        val move = refollow && !isOnPage(sentence.elementId())
        if (earlyLights.value != earlyAtStart) return@withLock // an early light came while the page was asked
        runCatching {
            Logger.d(tag = FOLLOW_TAG) {
                "redraw ${sentence.href}#${sentence.elementId()} refollow=$refollow move=$move following=${_isFollowing.value}"
            }
        }
        // Taken off with the lock held and right before the drawing, so a cancelled redraw never leaves the page bare.
        runCatching { Logger.d(tag = FOLLOW_TAG) { "clear highlight" } }
        clear()
        traceHighlight(sentence, move, reading() && _isFollowing.value, false)
        highlight(sentence, durationMs, move, reading() && _isFollowing.value, false)
    }

    /** "Back to the voice": follow again, from the sentence being read. */
    suspend fun backToVoice() = drawing.withLock {
        setFollowing(true, "backToVoice")
        val (sentence, durationMs) = shown ?: return@withLock
        runCatching { Logger.d(tag = FOLLOW_TAG) { "backToVoice ${sentence.href}#${sentence.elementId()}" } }
        traceHighlight(sentence, true, true, false)
        highlight(sentence, durationMs, true, true, false)
    }

    private fun traceHighlight(sentence: LocatorState, goToSentence: Boolean, turnWithVoice: Boolean, drawn: Boolean) {
        runCatching {
            Logger.d(tag = FOLLOW_TAG) {
                "highlight ${sentence.href}#${sentence.elementId()} goTo=$goToSentence turn=$turnWithVoice drawn=$drawn"
            }
        }
    }

    private fun LocatorState.elementId(): String = fragments?.firstOrNull().orEmpty()
}

/** Log tag of every decision that starts or stops the page following the voice (QA-BUG-0723: never read this blind again). */
internal const val FOLLOW_TAG = "ReadAloudFollow"

/**
 * When the delayed turn of a sentence that runs past the page comes, after the sentence (or
 * this part of it) started: once the voice has read the page's share of it. Null: no turn.
 */
internal fun readAloudPageTurnDelayMs(visibleFraction: Double, chunk: ReadAloudChunk?, durationMs: Long): Long? {
    if (chunk == null) return (visibleFraction * durationMs).toLong()
    // A part read before the page's end turns nothing; a later part turns once the voice reaches it (RA-23).
    if (visibleFraction >= chunk.end) return null
    val span = (chunk.end - chunk.start).takeIf { it > 0.0 } ?: return 0L
    return (((visibleFraction - chunk.start) / span).coerceIn(0.0, 1.0) * durationMs).toLong()
}

/**
 * The delayed turn of a sentence that runs past the page (A2): only while the page is still
 * in the narrated chapter and the sentence goes on to a later page of that chapter.
 */
internal fun pendingPageTurnAllowed(
    pageHref: String?,
    narratedHref: String?,
    visibility: SentenceVisibilityResult,
): Boolean = pageHref != null &&
    pageHref == narratedHref &&
    visibility.needsPageTurn &&
    visibility.continuesOnLaterPage

/** Shortest wait before a read-aloud page turn, so a turn never jars. */
internal const val MIN_PAGE_TURN_DELAY_MS = 200L

/**
 * The delayed turn of a sentence (or part) that runs past the page shown, [visibility] measured
 * on it: [turn] once the voice reaches the page's end ([readAloudPageTurnDelayMs]), if
 * [pendingPageTurnAllowed] still holds then. Null when no turn is due.
 */
internal fun CoroutineScope.launchReadAloudPageTurn(
    visibility: SentenceVisibilityResult,
    chunk: ReadAloudChunk?,
    durationMs: Long,
    narratedHref: String?,
    pageHref: () -> String?,
    visibilityNow: suspend () -> SentenceVisibilityResult,
    turn: suspend () -> Unit,
): Job? {
    if (!visibility.needsPageTurn) return null
    val delayMs = (readAloudPageTurnDelayMs(visibility.visibleFraction, chunk, durationMs) ?: return null)
        .coerceAtLeast(MIN_PAGE_TURN_DELAY_MS)
    return launch {
        delay(delayMs)
        if (pendingPageTurnAllowed(pageHref(), narratedHref, visibilityNow())) turn()
    }
}
