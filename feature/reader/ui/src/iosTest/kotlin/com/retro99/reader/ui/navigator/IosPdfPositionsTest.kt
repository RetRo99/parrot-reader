package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.bridge.PositionLocator
import com.retro99.reader.ui.bridge.TocItem
import com.retro99.reader.ui.model.PdfPosition
import kotlin.test.Test
import kotlin.test.assertEquals

class IosPdfPositionsTest {

    private val toc = listOf(
        TocItem(href = "/book.pdf#page=1", title = "Chapter 1", level = 0),
        TocItem(href = "/book.pdf#page=40", title = "Chapter 3", level = 0),
        TocItem(href = "/book.pdf#page=45", title = "Section 3-1", level = 1),
    )

    @Test
    fun `a place Android saved on page 42 of 300 opens page 42 on iPhone`() {
        // Exactly what Android's PdfPages saves and Parrot Cloud carries.
        val android = PdfPosition.locator(42, 300, title = "Chapter 3")

        assertEquals(42, PdfPosition.page(android.position, android.totalProgression, 300))
        assertEquals(42, PdfPosition.page(null, android.totalProgression, 300))
    }

    @Test
    fun `iPhone saves page 42 with the same fields Android saves`() {
        // Readium Swift's PDF locator: the resource's own href and its page in position.
        val readium = PositionLocator(
            href = "/book.pdf",
            type = "application/pdf",
            title = null,
            progression = null,
            position = 42,
            totalProgression = 41.0 / 300,
        )

        assertEquals(PdfPosition.locator(42, 300, title = "Chapter 3"), IosPdfPositions.saved(readium, 300, toc))
    }

    @Test
    fun `every page round-trips between iPhone and Android`() {
        for (page in 1..300) {
            val readium = PositionLocator("/book.pdf", "application/pdf", null, null, page, null)
            val saved = IosPdfPositions.saved(readium, 300, emptyList())

            assertEquals(page, PdfPosition.page(saved.position, saved.totalProgression, 300))
            assertEquals(PdfPosition.locator(page, 300, title = null), saved)
        }
    }

    @Test
    fun `the outline reads its pages from Readium hrefs and skips entries without one`() {
        val outline = IosPdfPositions.outline(toc + TocItem(href = "/book.pdf", title = "No page", level = 0))

        assertEquals(listOf(1 to "Chapter 1", 40 to "Chapter 3", 45 to "Section 3-1"), outline)
    }
}
