package com.retro99.reader.ui.reader.saved

import com.retro99.reader.ui.navigator.PageMark
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** QA-BUG-0171: a highlight on a repeated paragraph carries the path of its own paragraph. */
class MarkSelectorsTest {
    private fun mark(id: String, quote: String = "twice", href: String = "ch1.xhtml", tappable: Boolean = true) =
        PageMark(id = id, href = href, quote = quote, tappable = tappable, progression = 0.7)

    @Test
    fun `a path the page found goes onto its mark and no other`() {
        val selectors = MarkSelectors()
        val marks = listOf(mark("a"), mark("b", quote = "once"))
        assertTrue(selectors.remeasure(marks, mapOf("a" to "body > p:nth-child(150)")))

        val applied = selectors.apply(marks)

        assertEquals("body > p:nth-child(150)", applied[0].cssSelector)
        assertNull(applied[1].cssSelector)
    }

    @Test
    fun `only the shown chapter's drawn marks are measured`() {
        val selectors = MarkSelectors()
        val marks = listOf(
            mark("here"), mark("elsewhere", href = "ch2.xhtml"), mark("rule only", tappable = false), mark("done"),
        )
        assertEquals(listOf("here", "done"), selectors.inChapter(marks, "ch1.xhtml#top").map { it.id })
    }

    @Test
    fun `the same answer again changes nothing and a blank one is no path`() {
        val selectors = MarkSelectors()
        val marks = listOf(mark("a"))
        assertTrue(selectors.remeasure(marks, mapOf("a" to "body > p:nth-child(3)")))
        assertFalse(selectors.remeasure(marks, mapOf("a" to "body > p:nth-child(3)")))
        assertFalse(selectors.remeasure(listOf(mark("b")), mapOf("b" to " ")))
    }

    @Test
    fun `a chapter that changed gets its new paths and keeps none of the old`() {
        val selectors = MarkSelectors()
        val marks = listOf(mark("a"), mark("b", quote = "once"))
        selectors.remeasure(marks, mapOf("a" to "body > p:nth-child(150)", "b" to "body > p:nth-child(9)"))

        // The book was downloaded again with a paragraph added at the top: "a" moved, "b" is gone from the text.
        assertTrue(selectors.remeasure(marks, mapOf("a" to "body > p:nth-child(151)")))

        val applied = selectors.apply(marks)
        assertEquals("body > p:nth-child(151)", applied[0].cssSelector)
        assertNull(applied[1].cssSelector)
    }

    @Test
    fun `measuring one chapter leaves the paths of another as they were`() {
        val selectors = MarkSelectors()
        val here = mark("here")
        val elsewhere = mark("elsewhere", href = "ch2.xhtml")
        selectors.remeasure(listOf(here, elsewhere), mapOf("here" to "body > p:nth-child(2)", "elsewhere" to "body > p:nth-child(7)"))

        selectors.remeasure(selectors.inChapter(listOf(here, elsewhere), "ch1.xhtml"), emptyMap())

        val applied = selectors.apply(listOf(here, elsewhere))
        assertNull(applied[0].cssSelector)
        assertEquals("body > p:nth-child(7)", applied[1].cssSelector)
    }

    @Test
    fun `a highlight merged with a neighbour keeps its id but not the old path`() {
        val selectors = MarkSelectors()
        selectors.remeasure(listOf(mark("a", quote = "twice")), mapOf("a" to "body > p:nth-child(150)"))

        assertNull(selectors.apply(listOf(mark("a", quote = "twice upon a time"))).single().cssSelector)
    }

    @Test
    fun `an answer from a page that changed chapter while measuring is not used`() {
        val answer = mapOf("a" to "body > p:nth-child(150)")
        assertNull(answerForChapter(asked = "ch1.xhtml", shownNow = "ch2.xhtml", answer = answer))
        assertNull(answerForChapter(asked = "ch1.xhtml", shownNow = null, answer = answer))
        assertEquals(answer, answerForChapter(asked = "ch1.xhtml", shownNow = "ch1.xhtml#p3", answer = answer))
    }
}
