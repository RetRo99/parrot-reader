package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.bridge.PositionLocator
import com.retro99.reader.ui.bridge.TocItem
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.PdfPosition
import com.retro99.reader.ui.model.outlineTitle

/** Readium Swift's PDF navigator in Parrot's shared [PdfPosition] terms (pages are 1-based). */
internal object IosPdfPositions {

    /** The saved place for a locator from Readium's PDF navigator, the same fields Android saves. */
    fun saved(locator: PositionLocator, pageCount: Int, toc: List<TocItem>): LocatorState {
        val page = locator.position ?: 1
        return PdfPosition.locator(page, pageCount, PdfPosition.outlineTitle(outline(toc), page))
    }

    /** Outline entries in reading order as (page, title): Readium names the page in the href (`#page=12`). */
    fun outline(toc: List<TocItem>): List<Pair<Int, String>> = toc.mapNotNull { item ->
        item.href.substringAfter("#page=", "").toIntOrNull()?.let { page -> page to item.title }
    }
}
