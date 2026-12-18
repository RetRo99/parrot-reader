package com.retro99.reader.ui.reader.saved

import com.retro99.base.text.chapterHrefKey
import com.retro99.base.text.sameChapterHref
import com.retro99.reader.ui.navigator.BookController
import com.retro99.reader.ui.navigator.PageMark
import com.retro99.reader.ui.navigator.SavedPageScript
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeSource

private val startedAt = TimeSource.Monotonic.markNow()

/**
 * Where the saved marks sit in their chapter, as the CSS path of the element holding each one (QA-BUG-0171). A page that
 * finds a highlight by its text alone draws it on the first copy of a repeated paragraph; with this path it searches inside
 * the right element. The page script measures only the chapter shown, so what it found is kept for the next time the
 * navigator is handed the marks of a chapter it no longer shows.
 */
internal class MarkSelectors(private val now: () -> Long = { startedAt.elapsedNow().inWholeMilliseconds }) {
    private val found = mutableMapOf<Pair<String, String>, String>()
    private val notLoaded = mutableSetOf<String>()
    private var notLoadedFor: String? = null
    private var hasRetried = false
    private var retriedFor: String? = null
    private var retriedAt = 0L

    /** [marks] with the paths found so far (and none that was dropped since). */
    fun apply(marks: List<PageMark>): List<PageMark> = marks.map { mark -> mark.copy(cssSelector = found[key(mark)]) }

    /** The marks of [chapterHref] that are drawn by the navigator: the ones to measure each time the chapter is shown. */
    fun inChapter(marks: List<PageMark>, chapterHref: String): List<PageMark> =
        marks.filter { mark -> mark.tappable && sameChapterHref(mark.href, chapterHref) }

    /**
     * Replaces what is known about [measured] with what the page said just now (mark id to path); true when any path changed.
     * A chapter that was edited or downloaded again moves its paragraphs, so a path from the last measuring is dropped, and a
     * mark the page no longer finds goes back to being searched by its text alone (the old path would point Readium at an
     * element without the quote, and it then draws nothing).
     */
    fun remeasure(measured: List<PageMark>, selectors: Map<String, String>): Boolean {
        var changed = false
        for (mark in measured) {
            val selector = selectors[mark.id]?.takeIf { it.isNotBlank() }
            val before = if (selector == null) found.remove(key(mark)) else found.put(key(mark), selector)
            if (before != selector) changed = true
        }
        return changed
    }

    /** Whether a drawn mark of a chapter other than [shown] has no path yet: its chapter is kept ready but may not have loaded. */
    fun hasUnmeasuredNeighbour(marks: List<PageMark>, shown: String?): Boolean =
        marks.any { mark -> mark.tappable && key(mark) !in found && (shown == null || !sameChapterHref(mark.href, shown)) }

    /**
     * Measures [marks] in the chapters the navigator has loaded (QA-BUG-0348): the one shown, which is measured again every
     * time, and the ones it keeps ready beside it, which are measured once, so that a repeated paragraph is marked at its
     * own place in them too and not on its first copy. True when any path changed. [chapters] picks which are asked; the
     * shown one comes first. [remeasureShown] false leaves the shown chapter alone once all its marks have a path (a long
     * list of search hits).
     *
     * A neighbour that is not loaded answers nothing: that is remembered, and the chapter is not asked again (each ask walks
     * the navigator's view tree) until another chapter is shown or [retryUnloaded] says the page may have loaded since. A
     * neighbour that does not answer within [NEIGHBOUR_TIMEOUT_MS] counts as not loaded: a destroyed web view never calls back.
     */
    suspend fun measure(
        marks: List<PageMark>,
        controller: BookController,
        remeasureShown: Boolean = true,
        chapters: MeasuredChapters = MeasuredChapters.All,
        retryUnloaded: Boolean = false,
        shown: () -> String?,
    ): Boolean {
        val asked = shown()
        val askedKey = asked?.let(::chapterHrefKey)
        if (askedKey != notLoadedFor) {
            notLoaded.clear()
            notLoadedFor = askedKey
        }
        var changed = false
        val groups = marks.filter { it.tappable }.groupBy { chapterHrefKey(it.href) }.values
            .sortedBy { inChapter -> !(asked != null && sameChapterHref(inChapter.first().href, asked)) }
        for (inChapter in groups) {
            val href = inChapter.first().href
            val chapterKey = chapterHrefKey(href)
            val isShown = asked != null && sameChapterHref(href, asked)
            if (isShown && chapters == MeasuredChapters.Neighbours || !isShown && chapters == MeasuredChapters.Shown) continue
            if (inChapter.all { key(it) in found } && !(isShown && remeasureShown)) continue
            if (!isShown && chapterKey in notLoaded && !retryUnloaded) continue
            val raw = if (isShown) withTimeoutOrNull(NEIGHBOUR_TIMEOUT_MS) { controller.runPageScript(SavedPageScript.locate(inChapter)) }
            else withTimeoutOrNull(NEIGHBOUR_TIMEOUT_MS) { controller.runPageScriptIn(href) { SavedPageScript.locate(inChapter) } }
                .also { if (it == null) notLoaded += chapterKey else notLoaded -= chapterKey }
            // A chapter turned while the page was measuring answers for another chapter: every mark would read as missing.
            val answer = SavedPageScript.parseSelectors(raw)?.let { if (isShown) answerForChapter(href, shown(), it) else it } ?: continue
            if (remeasure(inChapter, answer)) changed = true
        }
        return changed
    }

    /** Whether the retries for the neighbours of [shown] are still to run: some have no path, and they did not all run for this chapter. */
    fun needsRetry(marks: List<PageMark>, shown: String?): Boolean =
        hasUnmeasuredNeighbour(marks, shown) && !(hasRetried && retriedFor == shown?.let(::chapterHrefKey))

    /**
     * Whether the retries for [shown] ran out long enough ago ([LATE_RETRY_MS]) that a neighbour with no path may have loaded
     * since; a refresh then asks once more, without waiting (QA-BUG-0348: a page can load after the retries).
     */
    fun needsLateRetry(marks: List<PageMark>, shown: String?): Boolean =
        hasUnmeasuredNeighbour(marks, shown) && hasRetried && retriedFor == shown?.let(::chapterHrefKey) && now() - retriedAt >= LATE_RETRY_MS

    /** The retries for the neighbours of [shown] ran to the end. */
    fun retried(shown: String?) {
        hasRetried = true
        retriedAt = now()
        retriedFor = shown?.let(::chapterHrefKey)
    }

    /** Forgets which chapters were not loaded and which retries ran (a new search). */
    fun forgetNotLoaded() {
        notLoaded.clear()
        notLoadedFor = null
        hasRetried = false
        retriedFor = null
    }

    // The quote is part of the key: a highlight merged with a neighbour keeps its id and covers other text.
    private fun key(mark: PageMark) = mark.id to mark.quote

    companion object {
        /** A neighbour page that has not answered by then is given up on (a destroyed WebView never calls back). */
        const val NEIGHBOUR_TIMEOUT_MS = 2000L

        /** A refresh this long after the retries ran out asks the neighbours that had not loaded once more. */
        const val LATE_RETRY_MS = 5000L
    }
}

/** Which chapters [MarkSelectors.measure] asks: the one shown, the ones kept ready beside it, or both (shown first). */
internal enum class MeasuredChapters { Shown, Neighbours, All }

/** What the page measured, only while it still shows the chapter it was asked about. */
internal fun answerForChapter(asked: String, shownNow: String?, answer: Map<String, String>?): Map<String, String>? =
    answer?.takeIf { shownNow != null && sameChapterHref(asked, shownNow) }
