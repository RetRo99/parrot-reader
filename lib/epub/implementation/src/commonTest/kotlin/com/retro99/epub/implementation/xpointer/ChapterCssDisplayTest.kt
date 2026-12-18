package com.retro99.epub.implementation.xpointer

import com.retro99.epub.api.parseKoXPointer
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * QA-BUG-0132: crengine decides block or inline from the display the book's style sheet gives an element, not from the element's
 * name (ldomElementWriter::_isBlock = isBlockNode(), lvtinydom.cpp: display greater than inline and not none; a block's first
 * blank text child is dropped in onText, autoboxChildren drops the blank runs between blocks). Style sources: the element's
 * `style=`, then `<style>` and linked sheets, simple selectors only.
 */
class ChapterCssDisplayTest {
    private val chapter = "OEBPS/text/c1.xhtml"

    private fun doc(head: String, body: String) =
        """<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>T</title>$head</head><body>$body</body></html>"""

    private suspend fun total(body: String, head: String = "", css: String? = null, cssPath: String = "OEBPS/css/s.css"): Int {
        val files = mapOf(chapter to doc(head, body)) + (css?.let { mapOf(cssPath to it) } ?: emptyMap())
        val engine = XPointerEngine(listOf(chapter)) { href -> files[href] }
        return assertNotNull(engine.domOf(chapter)).total
    }

    private val link = """<link rel="stylesheet" type="text/css" href="../css/s.css"/>"""

    // A blank between two spans is text while they are inline, and dropped when they are blocks: "A", " ", "B" is 3, "A", "B" is 2.
    private val twoSpans = """<div><span class="b">A</span> <span class="b">B</span></div>"""

    @Test
    fun `without any style the two spans and the blank between them are three characters`() = runTest {
        assertEquals(3, total(twoSpans))
    }

    @Test
    fun `a linked sheet that makes a span a block drops the blank between the blocks`() = runTest {
        assertEquals(2, total(twoSpans, head = link, css = ".b { display: block }"))
    }

    @Test
    fun `a style element in the head works the same`() = runTest {
        assertEquals(2, total(twoSpans, head = "<style>.b{display:block}</style>"))
    }

    @Test
    fun `the style attribute of the element itself works the same`() = runTest {
        assertEquals(2, total("""<div><span style="color: red; display:block">A</span> <span style="display : BLOCK">B</span></div>"""))
    }

    @Test
    fun `a div that the book makes inline keeps the blank it holds`() = runTest {
        // block div: first blank child dropped and the text around it autoboxed apart: 1 + 1. inline div: x, " ", y.
        val body = """<p>x<div class="i"> </div>y</p>"""
        assertEquals(2, total(body))
        assertEquals(3, total(body, head = link, css = "div.i { display: inline }"))
    }

    @Test
    fun `the more specific rule wins and the later one among equals`() = runTest {
        assertEquals(3, total(twoSpans, head = link, css = ".b { display: block } span.b { display: inline }"))
        assertEquals(2, total(twoSpans, head = link, css = "span { display: inline } .b { display: block }"), "a class beats a type")
        assertEquals(3, total(twoSpans, head = link, css = ".b { display: block } .b { display: inline }"), "the later of equals")
        assertEquals(2, total(twoSpans, head = link, css = "span.b { display: block !important } .b { display: inline }"), "important beats a later rule")
    }

    @Test
    fun `a style attribute beats the sheet and an important rule beats the attribute`() = runTest {
        val inlineBlock = """<div><span class="b" style="display:block">A</span> <span class="b" style="display:block">B</span></div>"""
        assertEquals(2, total(inlineBlock, head = link, css = ".b { display: inline }"))
        assertEquals(3, total(inlineBlock, head = link, css = ".b { display: inline !important }"))
    }

    @Test
    fun `a rule with a selector this reader cannot match is left out`() = runTest {
        assertEquals(3, total(twoSpans, head = link, css = "div > span.b { display: block } div span { display: block } span[class] { display: block } span:first-child { display: block }"))
    }

    @Test
    fun `a sheet is found from the chapter's folder and comments or at-rules in it do not stop the reading`() = runTest {
        val css = "/* x { display: block } */ @charset \"utf-8\"; @media print { .b { display: inline } } @font-face { font-family: F } .b { display: block }"
        assertEquals(2, total(twoSpans, head = link, css = css))
    }

    @Test
    fun `a sheet the archive does not hold changes nothing`() = runTest {
        assertEquals(3, total(twoSpans, head = link))
    }

    @Test
    fun `the pointer numbers follow the display the book gives`() = runTest {
        // Inline spans: the paragraph's text nodes are "x", " " (between the spans' text) ... as blocks the blank between is gone.
        val body = """<div>x<span class="b">A</span> <span class="b">B</span>y</div>"""
        val files = mapOf(chapter to doc(link, body), "OEBPS/css/s.css" to ".b { display: block }")
        val engine = XPointerEngine(listOf(chapter)) { href -> files[href] }
        val dom = assertNotNull(engine.domOf(chapter))

        // As blocks: div children = autobox run "x", span A, (blank dropped), span B, run "y": text()[2] of the div is "y".
        val located = dom.locate(parseKoXPointer("/body/DocFragment/body/div/text()[2].0")!!)

        assertEquals(3, located.char)
    }
}
