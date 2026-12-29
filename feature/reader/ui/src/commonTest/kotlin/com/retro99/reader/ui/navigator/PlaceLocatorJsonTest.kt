package com.retro99.reader.ui.navigator

import com.retro99.server.api.TextAnchor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** QA-BUG-0165 on iPhone: the place sent back after a reflow kept its words but not its element. */
class PlaceLocatorJsonTest {
    private val anchor = TextAnchor.of(before = "peeped into the", after = (1..20).joinToString(" ") { "w$it" })!!

    @Test
    fun `the element the page starts in goes with the words`() {
        val json = placeLocatorJson("OEBPS/c1.xhtml", "application/xhtml+xml", 0.65, ":root > :nth-child(2) > :nth-child(94)", anchor)
        assertTrue("\"cssSelector\":\":root > :nth-child(2) > :nth-child(94)\"" in json, json)
        assertTrue("\"before\":\"peeped into the\"" in json, json)
    }

    @Test
    fun `without an element the locator has none`() {
        assertFalse("cssSelector" in placeLocatorJson("c1.xhtml", "application/xhtml+xml", null, null, anchor))
    }

    @Test
    fun `the place keeps twelve words`() {
        val json = placeLocatorJson("c1.xhtml", "application/xhtml+xml", 0.5, null, anchor)
        assertEquals(true, "\"highlight\":\"${(1..12).joinToString(" ") { "w$it" }}\"" in json, json)
    }

    /** QA-BUG-3497: the anchor of page 1 is the heading plus the first paragraph; the element is the heading. */
    @Test
    fun `a highlight that runs past the element is not held by it`() {
        val highlight = "The Window Ledge Chapter 1, paragraph 1. On morning 1 the parrot"
        assertFalse(selectorHoldsHighlight("The Window Ledge", highlight))
    }

    @Test
    fun `a highlight inside the element is held by it`() {
        val highlight = "Chapter 1, paragraph 1. On morning 1 the parrot"
        assertTrue(selectorHoldsHighlight("Chapter 1, paragraph 1. On morning 1 the parrot sat on the ledge.", highlight))
    }

    @Test
    fun `spaces and line breaks between nodes do not matter`() {
        assertTrue(selectorHoldsHighlight("He said\n  hello to the\nparrot", "He said hello to the parrot"))
        assertTrue(selectorHoldsHighlight("Sheis here", "She is here"))
    }

    @Test
    fun `an element with no text holds nothing`() {
        assertFalse(selectorHoldsHighlight("", "any words"))
    }

    private val headingAnchor = TextAnchor.of(before = "", after = "The Window Ledge Chapter 1, paragraph 1. On morning 1 the parrot sat on the ledge and looked out")!!

    /** QA-BUG-3542: the saved selector names the heading, the words run into the paragraph. */
    @Test
    fun `a heading selector is not saved with words that run into the next paragraph`() {
        assertEquals(null, selectorForPlace("h1", "The Window Ledge", headingAnchor))
    }

    @Test
    fun `a selector whose element holds the words is saved`() {
        val text = "The Window Ledge Chapter 1, paragraph 1. On morning 1 the parrot sat on the ledge and looked out the window."
        assertEquals("p:nth-child(2)", selectorForPlace("p:nth-child(2)", text, headingAnchor))
    }

    @Test
    fun `a selector stays when the element could not be read`() {
        assertEquals("h1", selectorForPlace("h1", null, headingAnchor))
    }

    @Test
    fun `a saved place with a heading selector loses it before the jump`() {
        val saved = placeLocatorJson("c1.xhtml", "application/xhtml+xml", 0.0, "h1", headingAnchor)
        val json = placeJsonWithoutBadSelector(saved, "The Window Ledge")
        assertFalse("cssSelector" in json, json)
        assertTrue("\"highlight\":\"The Window Ledge Chapter" in json, json)
    }

    @Test
    fun `a saved place whose element holds the words keeps its selector`() {
        val saved = placeLocatorJson("c1.xhtml", "application/xhtml+xml", 0.5, "p", anchor)
        assertEquals(saved, placeJsonWithoutBadSelector(saved, (1..20).joinToString(" ") { "w$it" }))
    }

    @Test
    fun `a place is left alone when the element was not read`() {
        val saved = placeLocatorJson("c1.xhtml", "application/xhtml+xml", 0.0, "h1", headingAnchor)
        assertEquals(saved, placeJsonWithoutBadSelector(saved, null))
    }

    @Test
    fun `the element text is read from the script result`() {
        assertEquals("a b", parseSelectorText("{\"text\":\"a b\"}"))
        assertEquals(null, parseSelectorText(null))
        assertEquals(null, parseSelectorText("nope"))
    }
}
