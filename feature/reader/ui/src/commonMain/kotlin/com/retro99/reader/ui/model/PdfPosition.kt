package com.retro99.reader.ui.model

/**
 * A PDF place as Parrot saves and syncs it, the same on every platform
 * (docs/pdf-comics-plan.md, "Positions and sync"): the page travels in `position`.
 */
object PdfPosition {
    /** Constant, because each platform names the PDF's single resource differently. */
    const val HREF = "pdf"
    const val TYPE = "application/pdf"

    /** The saved locator for 1-based [page] of [pageCount]; [progression] is the scroll within the page. */
    fun locator(page: Int, pageCount: Int, title: String?, progression: Double = 0.0): LocatorState {
        val count = pageCount.coerceAtLeast(1)
        val shown = page.coerceIn(1, count)
        return LocatorState(
            href = HREF,
            type = TYPE,
            title = title,
            progression = progression,
            position = shown,
            totalProgression = (shown - 1).toDouble() / count,
            fragments = null,
        )
    }

    /**
     * The page count a saved place gives back: [locator] saves totalProgression = (page - 1) / count.
     * Null on page 1 (0 whatever the count) or without both values.
     */
    fun pageCount(position: Int?, totalProgression: Double?): Int? {
        if (position == null || position < 2 || totalProgression == null || totalProgression <= 0.0) return null
        return kotlin.math.round((position - 1) / totalProgression).toInt().takeIf { it >= position }
    }

    /** The 1-based page to open: [position] when saved, else from [totalProgression]; page 1 when neither. */
    fun page(position: Int?, totalProgression: Double?, pageCount: Int): Int {
        val count = pageCount.coerceAtLeast(1)
        val page = position ?: totalProgression?.let { (it * count + 1e-6).toInt() + 1 } ?: 1
        return page.coerceIn(1, count)
    }
}

/**
 * The title of the deepest outline entry at or before [page], from [outline] entries in
 * reading order as (1-based page, title); null when none starts that early.
 */
fun PdfPosition.outlineTitle(outline: List<Pair<Int, String>>, page: Int): String? =
    outline.lastOrNull { (start, _) -> start <= page }?.second

/**
 * Contents entries as (href, title) whose href names a page Readium's way (`#page=12`), as
 * (1-based page, title) for [outlineTitle]; entries without a page are left out.
 */
fun PdfPosition.outlinePages(entries: List<Pair<String, String>>): List<Pair<Int, String>> =
    entries.mapNotNull { (href, title) -> href.substringAfter("#page=", "").toIntOrNull()?.let { it to title } }
