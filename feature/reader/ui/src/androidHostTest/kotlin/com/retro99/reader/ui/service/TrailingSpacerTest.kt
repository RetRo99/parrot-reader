package com.retro99.reader.ui.service

import kotlin.test.Test
import kotlin.test.assertEquals

/** Empty spacers at a chapter's end make a blank last page when the text just fills the page before. */
class TrailingSpacerTest {

    @Test
    fun `the Gift of the Magi's closing spacer is dropped`() {
        // Gutenberg 7256 (epub3 images): the story's last page was blank on the Samsung S24 (2026-10-24 S3).
        val end = """<p>They are the magi.</p></div><div style="display:block; margin-top:4em"/></body></html>"""
        assertEquals("<p>They are the magi.</p></div></body></html>", dropTrailingSpacers(end))
    }

    @Test
    fun `several empty paragraphs and breaks before the body end are dropped`() {
        assertEquals("<p>End.</p>\n</body>", dropTrailingSpacers("<p>End.</p>\n<p> </p><br/><BR>\n<span></span>\n</body>"))
    }

    @Test
    fun `uppercase tags are dropped`() {
        assertEquals("<P>End.</P></BODY>", dropTrailingSpacers("""<P>End.</P><DIV STYLE='margin-top:4em'></DIV></BODY>"""))
    }

    @Test
    fun `a spacer with an id stays since a link can point at it`() {
        val end = """<p>End.</p><div id="end"/></body>"""
        assertEquals(end, dropTrailingSpacers(end))
    }

    @Test
    fun `a spacer with a class or a name or another attribute stays`() {
        for (attributes in listOf("""class="x"""", """name="end"""", """epub:type="footnotes"""", """role="doc-endnotes"""", """data-x="1"""", """style="x" class="y"""")) {
            val end = "<p>End.</p><div $attributes></div></body>"
            assertEquals(end, dropTrailingSpacers(end))
        }
    }

    @Test
    fun `a body of spacers alone stays`() {
        val body = """<body>\n<div style="height:100%"></div><br/>\n</body>"""
        assertEquals(body, dropTrailingSpacers(body))
    }

    @Test
    fun `a spacer followed by a comment stays`() {
        val end = "<p>End.</p><div></div><!-- end --></body>"
        assertEquals(end, dropTrailingSpacers(end))
    }

    @Test
    fun `a paragraph holding a no-break space stays`() {
        val end = "<p>End.</p><p>&#160;</p></body>"
        assertEquals(end, dropTrailingSpacers(end))
    }

    @Test
    fun `an image or rule at the end stays`() {
        val end = """<p>End.</p><img src="a.png"/><hr/></body>"""
        assertEquals(end, dropTrailingSpacers(end))
    }

    @Test
    fun `an empty element followed by text stays`() {
        val end = "<p>End.</p><div></div>Fin</body>"
        assertEquals(end, dropTrailingSpacers(end))
    }

    @Test
    fun `the chapter bytes reach Readium without the spacer`() {
        val chapter = """<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>t</title></head><body><p>x</p><div style="margin-top:4em"/></body></html>"""
        assertEquals(
            """<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>t</title></head><body><p>x</p></body></html>""",
            normalizeEpubChapter(chapter.toByteArray()).toString(Charsets.UTF_8),
        )
    }
}
