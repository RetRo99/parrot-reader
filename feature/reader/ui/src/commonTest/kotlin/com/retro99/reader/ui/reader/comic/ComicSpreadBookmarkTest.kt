package com.retro99.reader.ui.reader.comic

import com.retro99.epub.api.OpenComic
import com.retro99.reader.ui.model.PdfPosition
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.reader.saved.fixedPageBookmarkShown
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ComicSpreadBookmarkTest {
    private val comic = object : OpenComic {
        override val pages = List(6) { "p${it + 1}.png" }
        override val rightToLeft = false
        override suspend fun page(index: Int): ByteArray? = null
        override fun close() = Unit
    }

    private fun position(href: String, page: Int) = PositionUiModel(
        createdAt = null, href = href, type = "image/png", title = null, progression = 0.0,
        position = page, totalProgression = null, chapterIndex = null, totalChapters = null,
    )

    @Test
    fun `a spread shows either page's bookmark`() {
        val controller = ComicBookController(comic, startPage = 1).apply { twoPagesShown = true }
        val shown = controller.shownPages().map { it + 1 }

        assertEquals(listOf(2, 3), shown)
        assertTrue(fixedPageBookmarkShown("p3.png", 3, position("p2.png", 2), shown))
        assertTrue(fixedPageBookmarkShown("p2.png", 2, position("p2.png", 2), shown))
        assertFalse(fixedPageBookmarkShown("p4.png", 4, position("p2.png", 2), shown))
    }

    @Test
    fun `one page at a time shows only that page's bookmark`() {
        val controller = ComicBookController(comic, startPage = 1)

        assertEquals(listOf(1), controller.shownPages())
        assertFalse(fixedPageBookmarkShown("p3.png", 3, position("p2.png", 2), listOf(2)))
    }

    @Test
    fun `a PDF page matches its own page only`() {
        val pdf = position(PdfPosition.HREF, 4)

        assertTrue(fixedPageBookmarkShown(PdfPosition.HREF, 4, pdf, null))
        assertFalse(fixedPageBookmarkShown(PdfPosition.HREF, 5, pdf, null))
    }

    @Test
    fun `a wide page found by the view turns alone`() {
        val controller = ComicBookController(comic, startPage = 1).apply { twoPagesShown = true }
        controller.onPageSize(2, width = 300f, height = 200f)
        controller.onPageSize(3, width = 200f, height = 300f)

        assertEquals(setOf(2), controller.widePages.value)
        assertEquals(listOf(1), controller.shownPages())
        controller.goToNextPage()
        assertEquals(listOf(2), controller.shownPages())
        controller.goToNextPage()
        assertEquals(listOf(3, 4), controller.shownPages())
    }
}
