package com.retro99.epub.implementation

import com.retro99.epub.api.EpubTocEntry
import kotlin.test.Test
import kotlin.test.assertEquals

/** RA-19: chapters the iPhone prepares by itself are named from the book's Contents. */
class TocParserTest {

    @Test
    fun `reads the epub 3 nav toc with nested entries flattened and not the page list`() {
        val nav = """
            <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
            <body>
              <nav epub:type="toc"><h2>Contents</h2><ol>
                <li><a href="text/chapter-1.xhtml">Chapter
                    1</a></li>
                <li><span>Part Two</span><ol>
                  <li><a href="text/part2.xhtml#ch2">Chapter 2 &amp; more</a></li>
                  <li><a href="text/part2.xhtml#ch3"><span>Chapter 3</span></a></li>
                </ol></li>
              </ol></nav>
              <nav epub:type="page-list"><ol><li><a href="text/chapter-1.xhtml#p1">1</a></li></ol></nav>
            </body></html>
        """.trimIndent()

        assertEquals(
            listOf(
                EpubTocEntry("OEBPS/text/chapter-1.xhtml", "Chapter 1"),
                EpubTocEntry("OEBPS/text/part2.xhtml", "Chapter 2 & more"),
                EpubTocEntry("OEBPS/text/part2.xhtml", "Chapter 3"),
            ),
            TocParser.parseNav(nav, "OEBPS/nav.xhtml"),
        )
    }

    @Test
    fun `reads the epub 2 ncx navMap with nested points in book order and not the page list`() {
        val ncx = """
            <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/"><navMap>
              <navPoint id="a"><navLabel><text>Book One</text></navLabel><content src="text/one.xhtml"/>
                <navPoint id="b"><navLabel><text> Chapter I </text></navLabel><content src="text/one.xhtml#c1"/></navPoint>
              </navPoint>
              <navPoint id="c"><navLabel><text>Chapter II</text></navLabel><content src="text/two.xhtml"/></navPoint>
            </navMap>
            <pageList><pageTarget><navLabel><text>1</text></navLabel><content src="text/one.xhtml#p1"/></pageTarget></pageList>
            </ncx>
        """.trimIndent()

        assertEquals(
            listOf(
                EpubTocEntry("OEBPS/text/one.xhtml", "Book One"),
                EpubTocEntry("OEBPS/text/one.xhtml", "Chapter I"),
                EpubTocEntry("OEBPS/text/two.xhtml", "Chapter II"),
            ),
            TocParser.parseNcx(ncx, "OEBPS/toc.ncx"),
        )
    }

    @Test
    fun `a prefixed ncx and a nav type with another prefix still give titles`() {
        val ncx = """
            <ncx:ncx xmlns:ncx="http://www.daisy.org/z3986/2005/ncx/"><ncx:navMap>
              <ncx:navPoint id="a"><ncx:navLabel><ncx:text>One</ncx:text></ncx:navLabel><ncx:content src="one.xhtml"/></ncx:navPoint>
            </ncx:navMap></ncx:ncx>
        """.trimIndent()
        val nav = """
            <html xmlns:ops="http://www.idpf.org/2007/ops"><body>
              <nav ops:type="toc"><ol><li><a href="one.xhtml">One</a></li></ol></nav>
            </body></html>
        """.trimIndent()

        assertEquals(listOf(EpubTocEntry("OEBPS/one.xhtml", "One")), TocParser.parseNcx(ncx, "OEBPS/toc.ncx"))
        assertEquals(listOf(EpubTocEntry("OEBPS/one.xhtml", "One")), TocParser.parseNav(nav, "OEBPS/nav.xhtml"))
    }

    @Test
    fun `a missing or malformed toc gives no titles and does not throw`() {
        val navWithoutToc = """<html><body><nav epub:type="landmarks"><a href="one.xhtml">Start</a></nav></body></html>"""

        assertEquals(emptyList(), TocParser.parseNav("", "nav.xhtml"))
        assertEquals(emptyList(), TocParser.parseNav(navWithoutToc, "nav.xhtml"))
        assertEquals(emptyList(), TocParser.parseNcx("", "toc.ncx"))
        assertEquals(emptyList(), TocParser.parseNcx("<ncx><navMap><navPoint><navLabel><text>Cut", "toc.ncx"))
        assertEquals(emptyList(), TocParser.parseNav("<nav epub:type=\"toc\"><a href=\"one.xhtml\">One", "nav.xhtml"))
    }

    @Test
    fun `percent-encoded hrefs and parent paths resolve against the toc file`() {
        val nav = """
            <html><body><nav epub:type="toc"><ol>
              <li><a href="../Text/Chapter%201.xhtml#start">Chapter 1</a></li>
              <li><a href="../../Caf%C3%A9.xhtml">Café</a></li>
            </ol></nav></body></html>
        """.trimIndent()

        assertEquals(
            listOf(
                EpubTocEntry("OEBPS/Text/Chapter 1.xhtml", "Chapter 1"),
                EpubTocEntry("Café.xhtml", "Café"),
            ),
            TocParser.parseNav(nav, "OEBPS/Nav/nav.xhtml"),
        )
    }
}
