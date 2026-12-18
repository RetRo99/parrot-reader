package com.retro99.reader.ui.reader.saved

import com.retro99.reader.ui.navigator.BookController
import com.retro99.reader.ui.navigator.PageMark
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Measures where marks sit in the chapter shown and, once they have loaded, in the ones kept ready beside it, and
 * hands the result to [apply] (QA-BUG-0347, QA-BUG-0348). One run at a time.
 */
internal class MarkMeasuring(private val scope: CoroutineScope, private val selectors: MarkSelectors) {
    private var job: Job? = null

    /** Stops the run in progress. */
    fun cancel() {
        job?.cancel()
        job = null
    }

    /**
     * Stops the run in progress and measures [marks]: the shown chapter first (then [afterShown], which must not wait for
     * a neighbour), then the neighbours, then, once for each shown chapter, again after short waits while a neighbour has
     * no path (it may not have loaded yet). [apply] is called when a path changed. [isCurrent] false means the marks no
     * longer matter: nothing more is applied.
     */
    fun start(
        marks: List<PageMark>,
        controller: BookController,
        shown: () -> String?,
        remeasureShown: Boolean = true,
        isCurrent: () -> Boolean = { true },
        afterShown: suspend () -> Unit = {},
        apply: () -> Unit,
    ) {
        job?.cancel()
        job = scope.launch {
            suspend fun measure(chapters: MeasuredChapters, retryUnloaded: Boolean) {
                if (selectors.measure(marks, controller, remeasureShown, chapters, retryUnloaded, shown) && isCurrent()) apply()
            }
            if (!isCurrent()) return@launch
            measure(MeasuredChapters.Shown, retryUnloaded = false)
            afterShown()
            measure(MeasuredChapters.Neighbours, retryUnloaded = false)
            if (selectors.needsLateRetry(marks, shown())) {
                measure(MeasuredChapters.Neighbours, retryUnloaded = true)
                selectors.retried(shown())
                return@launch
            }
            if (!selectors.needsRetry(marks, shown())) return@launch
            val retriedFor = shown()
            for (wait in RETRY_DELAYS_MS) {
                delay(wait)
                if (!isCurrent()) return@launch
                measure(MeasuredChapters.Neighbours, retryUnloaded = true)
                if (!selectors.hasUnmeasuredNeighbour(marks, shown())) break
            }
            selectors.retried(retriedFor)
        }
    }

    companion object {
        val RETRY_DELAYS_MS = listOf(300L, 700L, 1500L)
    }
}

/** Whether the open search's marks still matter: a search is open, it is the one these marks came from, and the reader is not closing. */
internal fun searchMeasuringCurrent(selectedIndex: Int?, sessionId: Long, openSessionId: Long, closed: Boolean): Boolean =
    !closed && selectedIndex != null && sessionId == openSessionId
