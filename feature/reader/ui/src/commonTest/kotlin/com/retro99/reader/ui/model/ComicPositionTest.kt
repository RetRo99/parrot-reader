package com.retro99.reader.ui.model

import kotlin.test.Test
import kotlin.test.assertEquals

class ComicPositionTest {
    private val pages = listOf("p/1.jpg", "p/2.png", "p/10.webp", "p/11.jpg", "p/12.jpg")

    @Test
    fun `a page saves its entry path type and 1-based position`() {
        val locator = ComicPosition.locator(pages, 2)
        assertEquals("p/10.webp", locator.href)
        assertEquals("image/webp", locator.type)
        assertEquals(3, locator.position)
        assertEquals(0.0, locator.progression)
        assertEquals(0.5, locator.totalProgression)
    }

    @Test
    fun `the locator round trips through href first`() {
        pages.indices.forEach { index ->
            val locator = ComicPosition.locator(pages, index)
            assertEquals(index, ComicPosition.pageIndex(locator.href, locator.position, locator.totalProgression, pages))
        }
    }

    @Test
    fun `href wins over position when both are saved`() {
        assertEquals(3, ComicPosition.pageIndex("p/11.jpg", 1, 0.0, pages))
    }

    @Test
    fun `an unknown href falls back to position then total progression`() {
        assertEquals(1, ComicPosition.pageIndex("other.jpg", 2, 1.0, pages))
        assertEquals(4, ComicPosition.pageIndex("other.jpg", null, 1.0, pages))
        assertEquals(0, ComicPosition.pageIndex(null, null, null, pages))
    }

    @Test
    fun `page index is clamped to the comic`() {
        assertEquals(4, ComicPosition.pageIndex(null, 99, null, pages))
        assertEquals(0, ComicPosition.pageIndex(null, -3, null, pages))
        assertEquals(4, ComicPosition.locator(pages, 12).position!! - 1)
        assertEquals(0, ComicPosition.pageIndex(null, 5, null, emptyList()))
    }

    @Test
    fun `a one page comic is at the start`() {
        assertEquals(0.0, ComicPosition.locator(listOf("1.jpg"), 0).totalProgression)
    }

    @Test
    fun `two pages keep the cover alone and pair the rest`() {
        assertEquals(listOf(listOf(0), listOf(1, 2), listOf(3, 4)), comicSpreads(5, twoPages = true))
    }

    @Test
    fun `an odd last page shows alone`() {
        assertEquals(listOf(listOf(0), listOf(1, 2), listOf(3)), comicSpreads(4, twoPages = true))
        assertEquals(listOf(listOf(0)), comicSpreads(1, twoPages = true))
        assertEquals(emptyList(), comicSpreads(0, twoPages = true))
    }

    @Test
    fun `one page at a time is a spread per page`() {
        assertEquals(listOf(listOf(0), listOf(1), listOf(2)), comicSpreads(3, twoPages = false))
    }

    @Test
    fun `every page finds its spread`() {
        listOf(true, false).forEach { two ->
            val spreads = comicSpreads(7, two, widePages = setOf(4))
            spreads.forEachIndexed { spread, spreadPages ->
                spreadPages.forEach { page -> assertEquals(spread, comicSpreadOf(page, spreads)) }
            }
        }
    }

    @Test
    fun `a wide page shows alone and pairing starts again after it`() {
        assertEquals(
            listOf(listOf(0), listOf(1, 2), listOf(3), listOf(4, 5), listOf(6)),
            comicSpreads(7, twoPages = true, widePages = setOf(3)),
        )
        assertEquals(
            listOf(listOf(0), listOf(1), listOf(2), listOf(3, 4)),
            comicSpreads(5, twoPages = true, widePages = setOf(2)),
        )
    }

    @Test
    fun `wide pages change nothing with one page at a time`() {
        assertEquals(comicSpreads(4, twoPages = false), comicSpreads(4, twoPages = false, widePages = setOf(1)))
    }

    @Test
    fun `right to left puts the lower page on the right`() {
        assertEquals(listOf(2, 1), comicSpreadOnScreen(listOf(1, 2), rightToLeft = true))
        assertEquals(listOf(1, 2), comicSpreadOnScreen(listOf(1, 2), rightToLeft = false))
    }

    @Test
    fun `comic and PDF places are fixed pages and EPUB places are not`() {
        fun place(href: String, type: String) = PositionUiModel(
            createdAt = null, href = href, type = type, title = null, progression = 0.0,
            position = 1, totalProgression = 0.0, chapterIndex = null, totalChapters = null,
        )
        assertEquals(true, place("p/1.jpg", "image/jpeg").isFixedPage())
        assertEquals(true, place(PdfPosition.HREF, PdfPosition.TYPE).isFixedPage())
        assertEquals(false, place("ch1.xhtml", "application/xhtml+xml").isFixedPage())
    }
}
