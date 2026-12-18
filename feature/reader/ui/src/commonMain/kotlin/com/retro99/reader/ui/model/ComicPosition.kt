package com.retro99.reader.ui.model

/**
 * A comic (CBZ) place as Parrot saves and syncs it, the same on every platform
 * (docs/pdf-comics-plan.md, "Progress, bookmarks, statistics"): the page's entry path in
 * `href`, its picture type, and the 1-based page in `position`.
 */
object ComicPosition {
    /** The saved locator for 0-based page [index] of [pages] (entry paths in natural order). */
    fun locator(pages: List<String>, index: Int): LocatorState {
        val shown = index.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        val href = pages.getOrElse(shown) { "" }
        return LocatorState(
            href = href,
            type = imageType(href),
            title = null,
            progression = 0.0,
            position = shown + 1,
            totalProgression = if (pages.size <= 1) 0.0 else shown.toDouble() / (pages.size - 1),
            fragments = null,
        )
    }

    /** The 0-based page to open: by [href] first, then [position], then [totalProgression]; 0 when none. */
    fun pageIndex(href: String?, position: Int?, totalProgression: Double?, pages: List<String>): Int {
        if (pages.isEmpty()) return 0
        val byHref = href?.let { saved -> pages.indexOf(saved.substringBefore('#')) } ?: -1
        val index = when {
            byHref >= 0 -> byHref
            position != null -> position - 1
            totalProgression != null -> kotlin.math.round(totalProgression * (pages.size - 1)).toInt()
            else -> 0
        }
        return index.coerceIn(0, pages.size - 1)
    }

    fun imageType(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "avif" -> "image/avif"
        else -> "image/jpeg"
    }
}

/** A comic page or a PDF page: one place per page, no text layer to mark. */
fun PositionUiModel.isFixedPage(): Boolean = href == PdfPosition.HREF || type.startsWith("image/")

/**
 * The spreads of a comic of [pageCount] pages, each a list of 0-based pages in reading order.
 * With [twoPages] the first page (the cover) is alone, then 2-3, 4-5, and an odd last page is
 * alone. A page in [widePages] (a landscape picture, often a double-page scan) is alone too,
 * and pairing starts again after it. Otherwise the pairing comes from page numbers only, so it
 * never shifts when the window resizes.
 */
fun comicSpreads(pageCount: Int, twoPages: Boolean, widePages: Set<Int> = emptySet()): List<List<Int>> {
    if (pageCount <= 0) return emptyList()
    if (!twoPages) return List(pageCount) { listOf(it) }
    val spreads = mutableListOf(listOf(0))
    var page = 1
    while (page < pageCount) {
        val pair = page + 1 < pageCount && page !in widePages && page + 1 !in widePages
        spreads += if (pair) listOf(page, page + 1) else listOf(page)
        page += if (pair) 2 else 1
    }
    return spreads
}

/** The index in [spreads] of the spread that holds 0-based [page]; 0 when none does. */
fun comicSpreadOf(page: Int, spreads: List<List<Int>>): Int = spreads.indexOfFirst { spread -> page in spread }.coerceAtLeast(0)

/** [spread] left to right on screen: right to left puts the lower page on the right. */
fun comicSpreadOnScreen(spread: List<Int>, rightToLeft: Boolean): List<Int> = if (rightToLeft) spread.reversed() else spread
