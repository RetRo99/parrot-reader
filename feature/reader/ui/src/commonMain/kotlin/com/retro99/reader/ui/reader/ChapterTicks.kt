package com.retro99.reader.ui.reader

import com.retro99.reader.ui.model.TocItemUiModel

/** The least space between two ticks on the scrubber; closer than this they read as a barcode. */
internal const val TICK_MIN_GAP_DP = 8f

/**
 * Which ticks the scrubber draws on a track [trackDp] wide: every chapter start when each is at least
 * [TICK_MIN_GAP_DP] from the next, otherwise only the top-level contents entries (Parts, Books) when those are,
 * otherwise none. Ticks within the gap of either end of the track are dropped.
 */
internal fun visibleChapterTicks(chapters: List<Double>, parts: List<Double>, trackDp: Float): List<Double> {
    fun spaced(ticks: List<Double>): List<Double>? {
        val inside = ticks.filter { it * trackDp >= TICK_MIN_GAP_DP && (1.0 - it) * trackDp >= TICK_MIN_GAP_DP }.distinct().sorted()
        return inside.takeIf { list -> list.zipWithNext().all { (a, b) -> (b - a) * trackDp >= TICK_MIN_GAP_DP } }
    }
    return spaced(chapters) ?: spaced(parts) ?: emptyList()
}

/** Where the top-level contents entries start in the book, from the reading order and its chapter starts. */
internal fun topLevelTickProgressions(toc: List<TocItemUiModel>, readingOrder: List<String>, starts: List<Double>): List<Double> {
    if (readingOrder.size != starts.size) return emptyList()
    val index = readingOrder.withIndex().associate { (i, href) -> normaliseTocHref(href) to i }
    return toc.filter { it.level == 0 }.mapNotNull { index[normaliseTocHref(it.href)]?.let(starts::get) }
        .filter { it > 0.0 && it < 1.0 }.distinct()
}
