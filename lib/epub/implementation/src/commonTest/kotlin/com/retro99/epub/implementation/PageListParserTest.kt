package com.retro99.epub.implementation

import com.retro99.epub.api.EpubPageTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PageListParserTest {

    @Test
    fun `reads bodymatter only from the landmarks nav and preserves its fragment`() {
        val nav = """
            <html><body>
                <nav epub:type="toc"><a href="wrong.xhtml" epub:type="bodymatter">Wrong</a></nav>
                <nav epub:type="landmarks"><ol>
                    <li><a href="front.xhtml" epub:type="frontmatter">Front matter</a></li>
                    <li><a href="../text/Chapter%201.xhtml#Chapter%20start" epub:type="bodymatter other">Chapter One</a></li>
                </ol></nav>
            </body></html>
        """.trimIndent()

        assertEquals("text/Chapter 1.xhtml#Chapter%20start", PageListParser.bodyStartHref(nav, "nav/book.xhtml"))
        assertNull(PageListParser.bodyStartHref("<nav epub:type='toc'><a epub:type='bodymatter' href='a.xhtml'/></nav>", "nav.xhtml"))
    }

    @Test
    fun `reads the epub 3 nav page-list and not the toc`() {
        // Given: the toc comes first and has links of its own.
        val nav = """
            <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
            <body>
              <nav epub:type="toc"><ol><li><a href="text/chapter-1.xhtml">Chapter 1</a></li></ol></nav>
              <nav epub:type="page-list" hidden="hidden">
                <h2>Pages</h2>
                <ol>
                  <li><a href="text/preface.xhtml#page-v">v</a></li>
                  <li><a href="text/chapter-1.xhtml">1</a></li>
                  <li><a href="text/chapter%201b.xhtml#page-2"> <span>2</span>
                  </a></li>
                </ol>
              </nav>
              <nav epub:type="landmarks"><ol><li><a href="text/cover.xhtml">Cover</a></li></ol></nav>
            </body></html>
        """.trimIndent()

        // When
        val pages = PageListParser.parseNav(nav, "OEBPS/toc.xhtml")

        // Then
        assertEquals(
            listOf(
                EpubPageTarget("v", "OEBPS/text/preface.xhtml", "page-v"),
                EpubPageTarget("1", "OEBPS/text/chapter-1.xhtml", null),
                EpubPageTarget("2", "OEBPS/text/chapter 1b.xhtml", "page-2"),
            ),
            pages,
        )
    }

    @Test
    fun `page numbers in braces or brackets lose them`() {
        // Given: Project Gutenberg style labels.
        val nav = """
            <html><body><nav epub:type="page-list"><ol>
              <li><a href="a.xhtml#Page_xii">{xii}</a></li>
              <li><a href="a.xhtml#Page_12">[ 12 ]</a></li>
              <li><a href="a.xhtml#Page_13">13</a></li>
              <li><a href="a.xhtml#empty">{}</a></li>
            </ol></nav></body></html>
        """.trimIndent()

        // When
        val labels = PageListParser.parseNav(nav, "nav.xhtml").map { it.label }

        // Then
        assertEquals(listOf("xii", "12", "13"), labels)
    }

    @Test
    fun `a nav without a page-list has no pages`() {
        val nav = """<html><body><nav epub:type="toc"><ol><li><a href="c.xhtml">C</a></li></ol></nav></body></html>"""

        assertTrue(PageListParser.parseNav(nav, "nav.xhtml").isEmpty())
    }

    @Test
    fun `reads the epub 2 ncx pageList - leaving out its own label`() {
        // Given
        val ncx = """
            <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
              <navMap><navPoint id="n1" playOrder="1"><navLabel><text>Chapter 1</text></navLabel>
                <content src="Text/ch1.html"/></navPoint></navMap>
              <pageList>
                <navLabel><text>Pages</text></navLabel>
                <pageTarget id="p1" type="normal" value="1" playOrder="2">
                  <navLabel><text>1</text></navLabel><content src="Text/ch1.html#pg1"/>
                </pageTarget>
                <pageTarget id="p2" type="normal" value="2" playOrder="3">
                  <navLabel><text>2</text></navLabel><content src="Text/ch2.html"/>
                </pageTarget>
              </pageList>
            </ncx>
        """.trimIndent()

        // When
        val pages = PageListParser.parseNcx(ncx, "OEBPS/toc.ncx")

        // Then
        assertEquals(
            listOf(
                EpubPageTarget("1", "OEBPS/Text/ch1.html", "pg1"),
                EpubPageTarget("2", "OEBPS/Text/ch2.html", null),
            ),
            pages,
        )
    }

    @Test
    fun `the package names its nav - its ncx and a fixed layout`() {
        val opf = """
            <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
              <metadata><meta property="rendition:layout">pre-paginated</meta></metadata>
              <manifest>
                <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
                <item id="c1" href="c1.xhtml" media-type="application/xhtml+xml"/>
              </manifest>
              <spine toc="ncx"><itemref idref="c1"/></spine>
            </package>
        """.trimIndent()

        val epubPackage = EpubPackage.parse(opf, "OEBPS/content.opf")

        assertEquals("OEBPS/nav.xhtml", epubPackage.navPath)
        assertEquals("OEBPS/toc.ncx", epubPackage.ncxPath)
        assertTrue(epubPackage.fixedLayout)
    }

    @Test
    fun `a reflowable package without a nav`() {
        val opf = """<package><manifest><item id="c1" href="c1.xhtml" media-type="application/xhtml+xml"/></manifest>
            <spine><itemref idref="c1"/></spine></package>"""

        val epubPackage = EpubPackage.parse(opf, "content.opf")

        assertNull(epubPackage.navPath)
        assertNull(epubPackage.ncxPath)
        assertEquals(false, epubPackage.fixedLayout)
    }
}
