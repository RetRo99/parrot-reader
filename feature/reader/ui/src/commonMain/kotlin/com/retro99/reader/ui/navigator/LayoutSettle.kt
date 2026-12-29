package com.retro99.reader.ui.navigator

import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Goes back to a place after a reflow. A long chapter is laid out again for longer than the first
 * [go] waits, and Readium then keeps the page number, not the words (QA-BUG-0165): so [go] runs
 * again once [layout], a reading of the chapter's size, has changed from what it was and stopped
 * changing (or [MIN_WAIT_MS] have passed, for a reflow that does not change the size).
 */
internal suspend fun keepPlaceAfterLayout(go: suspend () -> Unit, layout: suspend () -> String?) {
    val before = layout()
    go()
    awaitStill(layout, before)
    go()
}

internal suspend fun keepLandingAfterLayout(landing: Job, valid: () -> Boolean, go: suspend () -> Unit, layout: suspend () -> String?) {
    landing.join()
    if (landing.isCancelled || !valid()) return
    keepPlaceAfterLayout(go = { if (!landing.isCancelled && valid()) go() }, layout = layout)
}

private const val POLL_MS = 150L
private const val STEADY = 3
private const val MIN_WAIT_MS = 1_000L
private const val TIMEOUT_MS = 3_000L

private suspend fun awaitStill(read: suspend () -> String?, before: String?) {
    var last: String? = null
    var steady = 0
    var waited = 0L
    withTimeoutOrNull(TIMEOUT_MS) {
        while (true) {
            delay(POLL_MS)
            waited += POLL_MS
            val now = read()
            if (now != null && now == last) steady++ else { steady = 0; last = now }
            if (steady >= STEADY && (now != before || waited >= MIN_WAIT_MS)) return@withTimeoutOrNull
        }
    }
}

/**
 * Moves a page at a time until the place's first words are on the page: [relation] says "before"
 * when they started on an earlier page (the page shown is late), "after" when on a later one,
 * "on" or null when they are here. At most [NUDGES] pages. Stops the moment the reader has moved
 * ([held] false: a touch or a turn), never moves in scroll mode ([paginated] false), and never
 * leaves the chapter: [edge] says "first", "last", "only" or "mid" for the page shown. [move] is
 * in reading order (Readium's goForward and goBackward), so a right-to-left book steps the same way.
 * When the [NUDGES] pages were not enough and the place is still off the page, [lost] runs once: the text
 * search landed far away (QA-BUG-3494: four pages late), so the caller goes there by position instead.
 */
internal suspend fun nudgeToPlace(
    relation: suspend () -> String?,
    held: () -> Boolean,
    paginated: () -> Boolean,
    edge: suspend () -> String?,
    move: (forward: Boolean) -> Unit,
    lost: (suspend () -> Unit)? = null,
) {
    repeat(NUDGES) {
        if (!held() || !paginated()) return
        val wanted = relation()
        // The reader may have touched the page while the script ran.
        if (!held() || !paginated()) return
        val forward = when (wanted) {
            "before" -> false
            "after" -> true
            else -> return
        }
        val at = edge()
        if (!held()) return
        // Never into the next or the previous chapter: Readium's goForward and goBackward cross files.
        if (at == "only" || (forward && at == "last") || (!forward && at == "first")) return
        move(forward)
        delay(NUDGE_SETTLE_MS)
    }
    if (lost == null || !held() || !paginated()) return
    if (relation().let { it == "before" || it == "after" } && held()) lost()
}

private const val NUDGES = 3
private const val NUDGE_SETTLE_MS = 350L
