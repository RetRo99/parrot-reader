package com.retro99.reader.ui.reader

import com.retro99.reader.ui.model.TocItemUiModel

/** Where the held thumb would land: the chapter and part captions there and the book percent. */
internal data class ScrubDestination(val chapter: String?, val part: String?, val percent: Int)

/** The chapter and part caption of each reading-order file, with where each file starts in the book. */
internal class ScrubIndex(val starts: List<Double>, val chapters: List<String?>, val parts: List<String?>)

internal fun buildScrubIndex(toc: List<TocItemUiModel>, readingOrder: List<String>, starts: List<Double>): ScrubIndex {
    if (readingOrder.size != starts.size) return ScrubIndex(emptyList(), emptyList(), emptyList())
    // A top-level entry is a part only while entries nested under it follow; the first entry per file names that file.
    val byFile = HashMap<String, Pair<String, String?>>()
    var part: String? = null
    toc.forEachIndexed { i, entry ->
        if (entry.level == 0) part = entry.title.takeIf { toc.getOrNull(i + 1)?.let { next -> next.level > 0 } == true }
        byFile.getOrPut(normaliseTocHref(entry.href)) { entry.title to part.takeIf { entry.level > 0 } }
    }
    var last: Pair<String, String?>? = null
    val named = readingOrder.map { href -> (byFile[normaliseTocHref(href)] ?: last).also { last = it } }
    return ScrubIndex(starts, named.map { it?.first?.takeIf(String::isNotBlank) }, named.map { it?.second?.takeIf(String::isNotBlank) })
}

internal fun scrubDestination(progress: Float, index: ScrubIndex): ScrubDestination {
    val p = progress.coerceIn(0f, 1f)
    val i = index.starts.indexOfLast { it.toFloat() <= p }
    return ScrubDestination(index.chapters.getOrNull(i), index.parts.getOrNull(i), (p * 100).toInt())
}

internal const val SPOKEN_WORDS_PER_MINUTE = 150

/** The book's audio length at [speed], from its word count; null when the words are not known. */
internal fun audioTotalMs(words: Long?, speed: Float): Long? =
    words?.takeIf { it > 0 }?.let { (it * 60_000.0 / (SPOKEN_WORDS_PER_MINUTE * speed.coerceAtLeast(0.1f))).toLong() }

/** Elapsed and remaining audio at [progress] of the book; null without a total. */
internal fun audioTimes(progress: Float, totalMs: Long?): Pair<Long, Long>? = totalMs?.let {
    val elapsed = (it * progress.coerceIn(0f, 1f).toDouble()).toLong()
    elapsed to it - elapsed
}

/** [ms] as whole hours and the minutes left over. */
internal fun hoursAndMinutes(ms: Long): Pair<Int, Int> = (ms / 3_600_000).toInt() to (ms / 60_000 % 60).toInt()

internal data class BubbleSpot(val left: Float, val caret: Float)

/**
 * The popup's top y (window px). With the mini player showing it sits [gapToPlayer] above the player's top (caret tip to card);
 * without, [gapToScrubber] above the scrubber's top, as before.
 */
internal fun bubbleTop(scrubberTop: Float, playerTop: Float?, bubbleHeight: Float, gapToScrubber: Float, gapToPlayer: Float): Float =
    (playerTop?.minus(gapToPlayer) ?: (scrubberTop - gapToScrubber)) - bubbleHeight

/** Where the bubble's left edge goes (window x) so it stays [margin] inside the window; the caret stays under the thumb. */
internal fun bubbleSpot(thumbX: Float, bubbleWidth: Float, windowWidth: Float, margin: Float = 12f): BubbleSpot {
    val left = (thumbX - bubbleWidth / 2).coerceIn(margin, (windowWidth - margin - bubbleWidth).coerceAtLeast(margin))
    return BubbleSpot(left, thumbX - left)
}

/** The place [delta] steps from [progress]: later, the next file start; earlier, the start of this file first, then the ones before. */
internal fun ScrubIndex.stepChapter(progress: Float, delta: Int): Float? {
    val i = starts.indexOfLast { it.toFloat() <= progress }.coerceAtLeast(0)
    val here = starts.getOrNull(i)?.toFloat()
    if (delta < 0 && here != null && progress > here) return here
    return starts.getOrNull(i + delta)?.toFloat()
}

/** [caption] cut with an ellipsis so it is at most [room] wide by [widthOf]; null when not even one letter and the dots fit. */
internal fun fitCaption(caption: String?, room: Int, widthOf: (String) -> Int): String? {
    if (caption == null) return null
    if (widthOf(caption) <= room) return caption
    fun cut(n: Int) = caption.take(n).trimEnd() + "…"
    var lo = 0
    var hi = caption.length - 1 // widths grow with length, so the longest cut that fits can be found by halving
    while (lo < hi) {
        val mid = (lo + hi + 1) / 2
        if (widthOf(cut(mid)) <= room) lo = mid else hi = mid - 1
    }
    return if (lo >= 1) cut(lo) else null
}
