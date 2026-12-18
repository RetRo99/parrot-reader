package com.retro99.books.ui

import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.books.ui.detail.BookPageLayout
import com.retro99.books.ui.detail.bookPageLayoutFor
import org.junit.Assert.assertEquals
import org.junit.Test

/** QA-BUG-0830: the web book page needs a pane wide enough to leave the title room. */
class BookPageLayoutTest {
    private fun web(width: Int) = bookPageLayoutFor(true, WindowWidthClass.Expanded, true, width.dp)

    @Test
    fun `a web side panel of 860 dp is not the web page`() = assertEquals(BookPageLayout.TwoColumn, web(860))

    @Test
    fun `a web window of 1024 dp keeps the web page`() = assertEquals(BookPageLayout.Web, web(1024))

    @Test
    fun `a pane of exactly 1000 dp is the web page`() = assertEquals(BookPageLayout.Web, web(1000))

    @Test
    fun `a pane just under 1000 dp is not the web page`() = assertEquals(BookPageLayout.TwoColumn, web(999))

    @Test
    fun `phone and Android keep one column`() {
        assertEquals(BookPageLayout.One, bookPageLayoutFor(false, WindowWidthClass.Expanded, false, 1280.dp))
        assertEquals(BookPageLayout.One, bookPageLayoutFor(true, WindowWidthClass.Medium, true, 700.dp))
    }
}
