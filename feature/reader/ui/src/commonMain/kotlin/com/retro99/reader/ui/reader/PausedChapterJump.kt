package com.retro99.reader.ui.reader

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * RA-50: a chapter jump made while the device voice is not playing only moves the page, and the
 * page holding a chapter that starts inside a file can begin in the chapter before it. Play then
 * starts at the jumped-to entry's first sentence while the page still shows that entry's start;
 * any other navigation forgets it.
 */
internal class PausedChapterJump {
    private var entry: String? = null
    private var waiting: Job? = null

    val isPending: Boolean get() = entry != null

    fun jumped(href: String) {
        entry = href
    }

    fun forget() {
        entry = null
    }

    /**
     * The entry Play starts at, used once; null when the page no longer shows the entry's start:
     * another file, or a swipe away within the file (Readium swipes reach the reader only as
     * locators). Asked of the page at Play, so a landing that reports several places is no matter.
     */
    suspend fun takeFor(pageHref: String?, pageProgression: Double?, isOnPage: suspend (anchorId: String) -> Boolean): String? {
        val jumped = entry ?: return null
        entry = null
        if (pageHref == null || normaliseTocHref(pageHref) != normaliseTocHref(jumped)) return null
        val anchor = tocFragment(jumped)
        val showsStart = if (anchor != null) isOnPage(anchor) else pageProgression != null && pageProgression <= 0.0
        return jumped.takeIf { showsStart }
    }

    /**
     * Runs Play's page check, then [play] with the entry to start at (null: the page shown). A
     * second tap while the check runs ([cancelWaitingStart]) drops this start, so the voice stays
     * paused as it was before the first tap; after the wait it starts only while [stillListening].
     */
    fun startWhenChecked(scope: CoroutineScope, check: suspend () -> String?, stillListening: () -> Boolean, play: suspend (entry: String?) -> Unit) {
        waiting = scope.launch {
            val jumped = check()
            waiting = null
            if (stillListening()) play(jumped)
        }
    }

    /** True when a start was waiting on the page check and is now dropped. */
    fun cancelWaitingStart(): Boolean {
        val start = waiting?.takeIf { it.isActive } ?: return false
        start.cancel()
        waiting = null
        return true
    }
}
