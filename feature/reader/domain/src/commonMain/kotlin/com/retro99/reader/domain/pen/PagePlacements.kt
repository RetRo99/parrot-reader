package com.retro99.reader.domain.pen

import kotlin.math.max
import kotlin.math.min

/** Where the pages drawn in the latest draw pass sit; the page under a touch is picked from these only. */
class PagePlacements {
    private val placements = HashMap<Int, PagePlacement>()
    private var fresh = true

    /** A new draw pass starts: the next [record] drops every placement of the pass before (a page that scrolled off is no longer under any touch). */
    fun beginPass() {
        fresh = true
    }

    fun record(page: Int, placement: PagePlacement) {
        if (fresh) {
            placements.clear()
            fresh = false
        }
        placements[page] = placement
    }

    fun placementOf(page: Int): PagePlacement? = placements[page]

    /** The page under (x, y): of several candidates, the one with most of it inside the view (0 until [viewHeight]). */
    fun pick(x: Float, y: Float, viewHeight: Float): Int? =
        placements.entries.filter { it.value.contains(x, y) }.maxByOrNull { visibleHeight(it.value, viewHeight) }?.key

    private fun visibleHeight(p: PagePlacement, viewHeight: Float) = max(0f, min(p.top + p.height, viewHeight) - max(p.top, 0f))
}
