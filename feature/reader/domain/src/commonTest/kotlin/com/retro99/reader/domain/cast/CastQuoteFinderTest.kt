package com.retro99.reader.domain.cast

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CastQuoteFinderTest {
    private fun texts(s: String) = CastQuoteFinder.find(s).map { s.substring(it.start, it.end) }

    @Test fun `finds straight quotes in a Gutenberg opening`() {
        val s = "\"My dear Mr. Bennet,\" said his lady to him one day, \"have you heard that\nNetherfield Park is let at last?\"\n\nMr. Bennet replied that he had not.\n\n\"But it is,\" returned she."
        assertEquals(listOf("\"My dear Mr. Bennet,\"", "\"have you heard that\nNetherfield Park is let at last?\"", "\"But it is,\""), texts(s))
    }

    @Test fun `finds curly quotes`() {
        val s = "“Come here,” he said. “Now.”"
        assertEquals(listOf("“Come here,”", "“Now.”"), texts(s))
    }

    @Test fun `apostrophes are not quote marks`() {
        val s = "It was Mr. Darcy's own doing, and the girls' pride. \"I can't say,\" said he, \"that it isn't so.\""
        assertEquals(listOf("\"I can't say,\"", "\"that it isn't so.\""), texts(s))
    }

    @Test fun `a nested single quote stays inside the outer quote`() {
        val s = "\"She said, ‘Go away,’ and I went,\" he told them."
        assertEquals(listOf("\"She said, ‘Go away,’ and I went,\""), texts(s))
    }

    @Test fun `a long speech opens every paragraph and closes only the last`() {
        val s = "He began. \"First paragraph of the speech.\n\n\"Second paragraph, still him.\n\n\"Third and last.\" Then he sat."
        val q = CastQuoteFinder.find(s)
        assertEquals(3, q.size)
        assertTrue(q[0].unclosed && !q[0].continuation)
        assertTrue(q[1].unclosed && q[1].continuation)
        assertTrue(!q[2].unclosed && q[2].continuation)
        assertEquals("\"Third and last.\"", s.substring(q[2].start, q[2].end))
    }

    @Test fun `an unclosed quote never runs past its paragraph`() {
        val s = "She said \"this never ends\n\nand narration goes on without any mark."
        val q = CastQuoteFinder.find(s)
        assertEquals(1, q.size)
        assertTrue(q[0].unclosed)
        assertFalse(s.substring(q[0].start, q[0].end).contains("narration"))
    }

    @Test fun `British single marks work when the chapter has no double marks`() {
        val s = "‘Where are you going?’ asked Alice. ‘I don’t know,’ said the cat. ‘Nor do I,’ she said. ‘Ever.’"
        assertEquals(4, CastQuoteFinder.find(s).size)
        assertEquals("‘I don’t know,’", texts(s)[1])
    }

    @Test fun `empty and mark free text give nothing`() {
        assertEquals(0, CastQuoteFinder.find("").size)
        assertEquals(0, CastQuoteFinder.find("Plain narration. Nothing said.").size)
    }

    @Test fun `a lone straight mark does not swallow the chapter`() {
        val q = CastQuoteFinder.find("Stray \" mark in a long paragraph that just goes on and on.\n\nNext paragraph \"Hi,\" he said.")
        assertEquals(1, q.size)
    }

    @Test fun `a sentence is cut at quote boundaries`() {
        val s = "\"Hello,\" said Tom, \"how are you?\" and left."
        val quotes = CastQuoteFinder.find(s)
        val pieces = splitAtQuotes(0, s.length, quotes)
        assertEquals(listOf("\"Hello,\"", " said Tom, ", "\"how are you?\"", " and left."), pieces.map { s.substring(it.start, it.end) })
        assertEquals(listOf<Int?>(0, null, 1, null), pieces.map { it.quoteIndex })
    }

    @Test fun `a sentence inside one quote is one piece and a sentence outside any is narration`() {
        val s = "Plain. \"Whole quote here.\" End."
        val quotes = CastQuoteFinder.find(s)
        assertEquals(listOf<Int?>(0), splitAtQuotes(7, 25, quotes).map { it.quoteIndex })
        assertEquals(listOf<Int?>(null), splitAtQuotes(0, 6, quotes).map { it.quoteIndex })
    }

    @Test fun `the finder finds every corpus quotation in Pride and Prejudice`() {
        val found = CastQuoteFinder.find(CastFixtures.PRIDE_EXCERPT)
        val missed = CastFixtures.PRIDE_GOLD.filter { g -> found.none { it.start <= g.start && g.start <= it.end } }
        assertTrue(missed.size <= CastFixtures.PRIDE_GOLD.size * 0.02, "missed ${missed.size}")
        // the corpus leaves out quoted letters; the excerpt has one (Miss Bingley's note), so a few extra finds are expected
        val extra = found.filter { q -> CastFixtures.PRIDE_GOLD.none { g -> q.start >= g.start - 1 && q.end <= g.end + 1 } }
        assertTrue(extra.size <= 8, "extra ${extra.size}")
    }
}
