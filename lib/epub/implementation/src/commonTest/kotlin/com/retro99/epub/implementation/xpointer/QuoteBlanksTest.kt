package com.retro99.epub.implementation.xpointer

import com.retro99.epub.api.TextQuote
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * QA-BUG-0134: a quote is looked for with its blanks first (the text KOReader holds has them: crengine collapses runs of blanks to
 * one and keeps no blank between two blocks), and only when nothing is found that way with every blank ignored.
 */
class QuoteBlanksTest {
    private fun charOf(body: String, highlight: String, before: String = "", hint: Double? = null) =
        buildChapterDom(page(body)).charOfQuote(TextQuote(before, highlight, ""), hint)

    @Test
    fun `a quote with a blank finds the words and not the same letters run together`() {
        // "ab then a b end": "a b" is at 8; with blanks ignored "ab" at 0 matched first.
        assertEquals(8, charOf("<p>ab then a b end</p>", "a b"))
    }

    @Test
    fun `a quote without a blank finds the letters run together and not the words apart`() {
        // "a b c abc": "abc" is at 6; with blanks ignored "a b c" at 0 matched first.
        assertEquals(6, charOf("<p>a b c abc</p>", "abc"))
    }

    @Test
    fun `a quote made of collapsed words still matches text that has a longer run of blanks or a line break`() {
        assertEquals(4, charOf("<p>one\n   two   three four</p>", "two three four"))
        assertEquals(0, charOf("<p>one two</p>", "one\n\ntwo"))
    }

    @Test
    fun `a quote may run over the end of one block into the next`() {
        assertEquals(0, charOf("<p>one</p><p>two</p>", "one two"))
        assertEquals(0, charOf("<p>one</p><p>two</p>", "one\n\ntwo"))
        assertEquals(0, charOf("<p>one</p><p>two</p>", "onetwo"))
    }

    @Test
    fun `a blank the text has no place for is still ignored when nothing matches with it`() {
        // <br/> leaves no blank in KOReader's text, but Readium's text has a line break there.
        assertEquals(0, charOf("<p>foo<br/>bar</p>", "foo bar"))
    }

    @Test
    fun `the text before the quote still tells repeats apart`() {
        assertEquals(14, charOf("<p>Go on. Go on. Go on.</p>", "Go on", before = "Go on. Go on. "))
    }

    @Test
    fun `a repeated quote with equal blanks resolves as before by context then by the closest to the hint`() {
        // QA-BUG-0352: among matches that agree on blanks the pick is the old one (best context, then nearest the hint).
        val body = "<p>Go on. Go on. Go on.</p>"
        assertEquals(0, charOf(body, "Go on", hint = 0.0))
        assertEquals(7, charOf(body, "Go on", hint = 0.35))
        assertEquals(14, charOf(body, "Go on", hint = 1.0))
        assertEquals(7, charOf(body, "Go on", before = "Go on. ", hint = 0.0), "the first has no context, so only the later two compete")
    }

    @Test
    fun `a repeated phrase picks the occurrence with the same blanks even when one without blanks is nearer the hint`() {
        // Decided (QA-BUG-0352): the occurrence whose blanks match is the quote's own; the old pick could take "ab" for "a b".
        assertEquals(14, charOf("<p>ab one ab two a b end</p>", "a b", hint = 0.0))
    }
}
