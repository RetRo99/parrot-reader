package com.retro99.reader.ui.reader

import com.retro99.epub.api.EpubPageList
import com.retro99.epub.api.EpubPageTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BookPagesTest {

    private val pageList = EpubPageList(
        readingOrder = listOf("OEBPS/cover.xhtml", "OEBPS/preface.xhtml", "OEBPS/chapter 1.xhtml", "OEBPS/map.xhtml", "OEBPS/chapter2.xhtml"),
        pages = listOf(
            EpubPageTarget("v", "OEBPS/preface.xhtml", null),
            EpubPageTarget("1", "OEBPS/chapter 1.xhtml", "p1"),
            EpubPageTarget("2", "OEBPS/chapter 1.xhtml", "p2"),
            EpubPageTarget("3", "OEBPS/chapter 1.xhtml", "p3"),
            EpubPageTarget("4", "OEBPS/chapter2.xhtml", "p4"),
        ),
    )
    private val pages = BookPages(pageList, positionCount = 412)

    @Test
    fun `a chapter's page ids - matched however the locator spells the href`() {
        assertEquals(listOf("p1", "p2", "p3"), pages.ids("OEBPS/chapter%201.xhtml"))
        assertEquals(listOf("p1", "p2", "p3"), pages.ids("/OEBPS/chapter 1.xhtml#p2"))
        assertEquals(listOf(""), pages.ids("OEBPS/preface.xhtml"))
        assertTrue(pages.ids("OEBPS/map.xhtml").isEmpty())
    }

    @Test
    fun `the screen shows the page it starts on - and the last page that begins on it`() {
        assertEquals(BookPageInfo("2", total = "4"), pages.printPage("OEBPS/chapter 1.xhtml", before = 1, onScreen = 1))
        assertEquals(BookPageInfo("2", "3", "4"), pages.printPage("OEBPS/chapter 1.xhtml", before = 1, onScreen = 2))
    }

    @Test
    fun `before a chapter's first marker - the screen is still on the page before`() {
        assertEquals(BookPageInfo("v", "1", "4"), pages.printPage("OEBPS/chapter 1.xhtml", before = -1, onScreen = 0))
        // A file with no page of its own is on the last page of the files before it.
        assertEquals(BookPageInfo("3", total = "4"), pages.printPage("OEBPS/map.xhtml", before = -1, onScreen = -1))
    }

    @Test
    fun `at a file's start - its first page marker below the heading is the screen's page`() {
        assertEquals(BookPageInfo("1", total = "4"), pages.printPage("OEBPS/chapter 1.xhtml", before = -1, onScreen = 0, atFileStart = true))
        assertEquals(BookPageInfo("v", total = "4"), pages.printPage("OEBPS/preface.xhtml", before = -1, onScreen = 0))
    }

    @Test
    fun `nothing before the first print page`() {
        assertNull(pages.printPage("OEBPS/cover.xhtml", before = -1, onScreen = -1))
    }

    @Test
    fun `the total is the last page when it is a number`() {
        assertEquals("4", BookPages(pageList.copy(pages = pageList.pages + EpubPageTarget("4", "OEBPS/chapter2.xhtml", "q")), null)
            .printPage("OEBPS/chapter2.xhtml", 0, 0)?.total)
        val roman = pageList.copy(pages = pageList.pages.take(1))
        assertNull(BookPages(roman, null).printPage("OEBPS/preface.xhtml", 0, 0)?.total)
    }

    @Test
    fun `computed pages are the position of the position count`() {
        assertEquals(BookPageInfo("12", total = "412"), pages.computedPage(12))
        assertEquals(BookPageInfo("412", total = "412"), pages.computedPage(500))
        assertNull(pages.computedPage(null))
        assertNull(BookPages(null, positionCount = null).computedPage(3))
    }

    @Test
    fun `the page script's answer - as a web view or a page gives it`() {
        assertEquals(2 to 3, PrintPageScript.parse("\"2,3\""))
        assertEquals(-1 to 0, PrintPageScript.parse("-1,0"))
        assertNull(PrintPageScript.parse(null))
        assertNull(PrintPageScript.parse("null"))
        assertTrue(PrintPageScript.script(listOf("p\"1")).contains("[\"p\\\"1\"]"))
    }
}
