package com.retro99.reader.ui.navigator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertNull

class SavedPageScriptTest {
    @Test
    fun savedTapDecodesBothWebViewResultFormats() {
        val answer = "{\"press\":1,\"mark\":\"highlight-id\"}"
        assertEquals("highlight-id", SavedPageScript.SavedTapReader().mark(answer))
        assertEquals("highlight-id", SavedPageScript.SavedTapReader().mark("\"" + answer.replace("\"", "\\\"") + "\""))
    }

    private fun answer(press: Int, mark: String?) =
        "{\"press\":$press" + (mark?.let { ",\"mark\":\"$it\"" } ?: "") + "}"

    @Test
    fun `a saved tap is the mark of a press the reader has not yet read`() {
        val reader = SavedPageScript.SavedTapReader()
        assertEquals("a", reader.mark(answer(1, "a")))
        assertNull(reader.mark(answer(1, "a"))) // the press never reached the page again: the old mark is not this tap's
        assertNull(reader.mark(answer(2, null)))
        assertNull(reader.mark(answer(2, "b")))
        assertEquals("c", reader.mark("\"" + answer(3, "c").replace("\"", "\\\"") + "\"")) // the other WebView result format
        assertNull(reader.mark(answer(2, "old"))) // an older press
        assertNull(reader.mark(null))
    }

    @Test
    fun `a press number that restarts in another document is a new press`() {
        fun a(doc: String, press: Int, mark: String) = "{\"doc\":\"$doc\",\"press\":$press,\"mark\":\"$mark\"}"
        val reader = SavedPageScript.SavedTapReader()
        for (n in 1..3) assertEquals("a$n", reader.mark(a("A", n, "a$n")))
        assertEquals("b1", reader.mark(a("B", 1, "b1"))) // the next chapter's page counts from 1 again
        assertNull(reader.mark(a("B", 1, "b1"))) // the same press read twice
    }

    @Test
    fun `the page numbers every press and answers with the number of the last one`() {
        val script = SavedPageScript.selection()
        assertTrue(script.substringAfter("P.takeSavedTap = function").substringBefore("};").contains("doc: docId, press: pressId"))
        assertTrue(script.substringAfter("addEventListener('touchstart'").substringBefore("addEventListener('mousedown'").contains("pressId++"))
    }

    @Test
    fun locatedPathsDecodeInBothWebViewResultFormats() {
        val paths = mapOf("a" to "body > p:nth-child(150)", "b" to "#note-2")
        assertEquals(paths, SavedPageScript.parseSelectors("{\"a\":\"body > p:nth-child(150)\",\"b\":\"#note-2\"}"))
        assertEquals(paths, SavedPageScript.parseSelectors("\"{\\\"a\\\":\\\"body > p:nth-child(150)\\\",\\\"b\\\":\\\"#note-2\\\"}\""))
        assertEquals(emptyMap(), SavedPageScript.parseSelectors("{}")) // measured: nothing found
        for (raw in listOf(null, "null", "\"\"", "undefined", "[1]")) assertNull(SavedPageScript.parseSelectors(raw)) // no answer
    }

    @Test
    fun emptyOrInvalidTapHasNoTarget() {
        for (raw in listOf(null, "null", "\"null\"", "\"\"", "undefined", "{}", "{\"press\":1,\"mark\":null}", "{\"press\":1,\"mark\":\"\"}")) {
            assertNull(SavedPageScript.SavedTapReader().mark(raw), raw.toString())
        }
    }

    /**
     * A note's margin bar has a wider tap target than the bar. Widened on both sides it stuck
     * out past the page, and on a chapter's last page that made one more (empty) page.
     */
    @Test
    fun anEdgeBarsTapTargetGrowsOnlyTowardTheText() {
        val markBox = SavedPageScript.selection()
            .substringAfter("function markBox(")
            .substringBefore("function pages(")
        assertFalse("pad * 2" in markBox, "the tap target must not grow past the page's outer edge")
    }

    @Test
    fun pagesAreMeasuredFromTheRootNotTheRoundedViewport() {
        val pages = SavedPageScript.selection()
            .substringAfter("function pages(")
            .substringBefore("function metrics(")
        assertTrue(
            "document.documentElement.getBoundingClientRect().width" in pages,
            "innerWidth is rounded; a bar then drifts a fraction of a px per page",
        )
    }

    /** A bookmark's quote ends where the reader's sentence ends: "Mr. Bennet ..." stays whole. */
    @Test
    fun bookmarkQuotesUseTheReadersSentenceSplitter() {
        val script = SavedPageScript.firstSentence()
        assertTrue(SENTENCE_SPLITTER_JS in script, "the page script carries the reader's splitter")
        assertFalse("Intl.Segmenter" in script, "no second sentence rule")
    }

    @Test
    fun placeRelationCarriesTheAnchorAndAnswersByWhatIsVisible() {
        val script = SavedPageScript.placeRelation(PageAnchor(quote = "book her sister", before = "peeped into the", progression = 0.65))
        assertTrue("parrotSaved.placeRelation(" in script && "book her sister" in script)
        assertEquals("before", SavedPageScript.parseRelation("\"before\""))
        assertEquals("on", SavedPageScript.parseRelation("\"\\\"on\\\"\""))
        assertNull(SavedPageScript.parseRelation("null"))
    }
}
