package com.retro99.reader.ui.reader

import com.retro99.reader.ui.model.PositionUiModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Contents picks (RA-41). While the device voice reads, or hands over to its next chapter, a
 * pick moves only the page and the voice reads on ("Back to the voice" returns); otherwise it
 * is any jump ([jump]: the voice stops and restarts where the reader lands).
 */
internal class ContentsPick(
    private val scope: CoroutineScope,
    private val state: StateFlow<ReaderViewState>,
    private val isHandingOverChapter: () -> Boolean,
    /** The hand-over is turning the page itself (RA-57): a page move now is not the reader's. */
    private val handOverTurningPage: () -> Boolean,
    private val onUserNavigation: () -> Unit,
    private val movePage: (href: String, from: PositionUiModel?) -> Unit,
    private val jump: (href: String, from: PositionUiModel?) -> Unit,
    private val followVoice: () -> Unit,
    private val waitMs: Long,
) {
    private var waiting: Job? = null

    fun pick(href: String, from: PositionUiModel?) {
        userNavigated() // only the last pick lands
        val now = state.value
        val handingOver = isHandingOverChapter()
        if (!contentsPickMovesOnlyPage(now, handingOver)) return jump(href, from)
        onUserNavigation()
        if (!contentsPickWaitsForVoice(now, handingOver)) return movePage(href, from)
        // Between chapters the voice reads the next chapter from its page: the pick moves the page once
        // the hand-over is done and the voice speaks. The view state's isPlaying can lag the engine's
        // at the chapter's end, so the hand-over itself is asked too.
        touched?.cancel() // a touch before the pick (the tap that opened the controls) is not a move after it
        waiting = scope.launch {
            withTimeoutOrNull(waitMs) { state.first { (it.isPlaying && !isHandingOverChapter()) || !it.isListening } }
            waiting = null
            movePage(href, state.value.currentPosition ?: from)
        }
    }

    /** Back to the voice: a pick still waiting would take the page away from it again. */
    fun backToVoice() {
        userNavigated()
        followVoice()
    }

    /** The reader closes: a waiting pick must not move the page while it closes and saves. */
    fun close() = userNavigated()

    private var touched: Job? = null

    /** A touch on the page ended: a page move soon after is the reader's own swipe (RA-57). */
    fun pageTouched() {
        touched?.cancel()
        touched = scope.launch { delay(SWIPE_WINDOW_MS) }
    }

    private var shown: Pair<String, Double?>? = null

    /**
     * The page moved. Just after a touch made since the pick it is a swipe, which the view model sees
     * only here: the waiting pick is dropped. The same page reported again, and any move while the
     * hand-over turns the page (a swipe then cannot be told from its own), are not the reader's.
     */
    fun pageMoved(href: String, progression: Double?) {
        val before = shown
        shown = href to progression
        if (waiting == null || touched?.isActive != true || before == shown || handOverTurningPage()) return
        userNavigated()
    }

    /** The user moved the page themselves: a pick still waiting for the voice is dropped. */
    fun userNavigated() {
        waiting?.cancel()
        waiting = null
    }
}

/** As read aloud tells a swipe from a layout pass: a page move this soon after a touch on the page. */
private const val SWIPE_WINDOW_MS = 1_500L
