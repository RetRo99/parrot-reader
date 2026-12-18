package com.retro99.reader.ui.service

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** QA-BUG-0174: a Hebrew chapter inside an English book was laid out left to right. */
class EpubChapterDirectionTest {
    private fun page(htmlAttrs: String, bodyAttrs: String = "") =
        """<?xml version="1.0"?><html xmlns="http://www.w3.org/1999/xhtml" $htmlAttrs><head><title>t</title></head><body $bodyAttrs><p>x</p></body></html>"""

    @Test
    fun `the dir attribute of the root is the chapters direction`() {
        assertEquals("rtl", chapterDirection(page("""dir="rtl" xml:lang="he"""")))
        assertEquals("rtl", chapterDirection(page("""DIR='RTL'""")))
    }

    @Test
    fun `the dir attribute of the body counts too`() {
        assertEquals("rtl", chapterDirection(page("", """dir="rtl"""")))
    }

    @Test
    fun `a right to left language without a dir attribute is right to left`() {
        assertEquals("rtl", chapterDirection(page("""xml:lang="he"""")))
        assertEquals("rtl", chapterDirection(page("""lang="ar-EG"""")))
    }

    @Test
    fun `a chapter that says nothing is left to the book`() {
        assertNull(chapterDirection(page("""xml:lang="en"""")))
        assertNull(chapterDirection(page("")))
    }

    @Test
    fun `an explicit left to right wins over the language`() {
        assertEquals("ltr", chapterDirection(page("""dir="ltr" lang="he"""")))
    }

    @Test
    fun `the direction is put on the content and not on the root`() {
        val out = withChapterDirection(page("""dir="rtl" xml:lang="he""""))
        assertTrue(":where(body > :not([dir])) { direction: rtl; }" in out, out)
        assertFalse(out.indexOf("parrot-chapter-direction") > out.indexOf("</head>"), "the style sits in the head")
    }

    @Test
    fun `a chapter without a direction comes back unchanged`() {
        val html = page("""xml:lang="en"""")
        assertEquals(html, withChapterDirection(html))
    }

    @Test
    fun `an element's own dir still wins over the chapters direction`() {
        val out = withChapterDirection(page("""dir="rtl""""))
        // zero specificity, and never on an element that has its own dir attribute
        assertTrue(":where(" in out && ":not([dir])" in out, out)
    }

    @Test
    fun `data-dir and data-lang are not dir and lang`() {
        assertNull(chapterDirection(page("""data-dir="rtl" data-lang="he"""")))
        assertNull(chapterDirection(page("", """data-dir="rtl"""")))
        assertNull(chapterDirection(page("""hreflang="he"""")))
    }

    @Test
    fun `a quoted element in another language does not turn the chapter`() {
        val html = """<html xmlns="http://www.w3.org/1999/xhtml" xml:lang="en"><head><title>t</title></head><body><p>He said <q lang="he" dir="rtl">shalom</q>.</p></body></html>"""
        assertNull(chapterDirection(html))
        assertEquals(html, withChapterDirection(html))
    }

    @Test
    fun `a left to right chapter in a right to left book is kept left to right`() {
        val out = withChapterDirection(page("""dir="ltr" xml:lang="en""""))
        assertTrue(":where(body > :not([dir])) { direction: ltr; }" in out, out)
    }

    @Test
    fun `vertical writing mode is left alone`() {
        assertNull(chapterDirection(page("""xml:lang="he" style="writing-mode: vertical-rl"""")))
        val styled = """<html xmlns="http://www.w3.org/1999/xhtml" dir="rtl"><head><style>body { -epub-writing-mode: vertical-rl; }</style></head><body><p>x</p></body></html>"""
        assertNull(chapterDirection(styled))
        assertEquals(styled, withChapterDirection(styled))
    }
}
