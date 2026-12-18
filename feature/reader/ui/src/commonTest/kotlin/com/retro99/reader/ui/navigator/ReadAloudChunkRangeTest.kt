package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.model.ReadAloudChunk
import com.retro99.reader.ui.tts.TtsSentence
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** iPhone and web find the part being read in its element's page text, or light the whole element (RA-59). */
class ReadAloudChunkRangeTest {

    private val parts = listOf(
        TtsSentence(index = 0, elementId = "e", text = "The first part of a long sentence,", rawText = "The first part of a long sentence,"),
        TtsSentence(index = 1, elementId = "e", text = "and its second part.", rawText = "and its second part."),
    )
    private val page = "The first part of a long sentence, and its second part."

    private fun IntRange?.on(text: String) = this?.let { text.substring(it.first, it.last + 1) }

    @Test
    fun `RA-59 - the second part is found after the first`() {
        val chunk = readAloudChunkOf(parts, parts[1])!!
        assertEquals("and its second part.", chunk.rangeIn(page).on(page))
        assertEquals("The first part of a long sentence,", readAloudChunkOf(parts, parts[0])!!.rangeIn(page).on(page))
    }

    @Test
    fun `RA-59 - line breaks and runs of spaces in the page text still find the part in the page offsets`() {
        val spaced = "\n  The first part of a long\n sentence,\n   and its   second part.\n"
        assertEquals("and its   second part.", readAloudChunkOf(parts, parts[1])!!.rangeIn(spaced).on(spaced))
    }

    @Test
    fun `RA-59 - a repeated phrase is told apart by the text around it`() {
        val text = "Go on, go on, he said."
        val first = ReadAloudChunk("go on,", 0.0, 0.5, before = "", after = "go on, he said.")
        val second = ReadAloudChunk("go on,", 0.5, 1.0, before = "Go on, go on,", after = "he said.")
        val elementText = "Go on, go on, go on, he said."
        assertEquals(7, first.rangeIn(elementText)?.first)
        assertEquals(14, second.rangeIn(elementText)?.first)
        assertEquals("go on,", ReadAloudChunk("go on,", 0.5, 1.0).rangeIn(text).on(text), "found once: no context needed")
    }

    @Test
    fun `RA-59 - a repeated phrase without context to tell it lights the whole element`() {
        assertNull(ReadAloudChunk("go on,", 0.5, 1.0).rangeIn("go on, go on, go on, he said."))
    }

    @Test
    fun `RA-59 - missing text or no match or a soft hyphen the page has lights the whole element`() {
        assertNull(ReadAloudChunk(null, 0.0, 0.5).rangeIn(page))
        assertNull(ReadAloudChunk("  ", 0.0, 0.5).rangeIn(page))
        assertNull(ReadAloudChunk("not on this page", 0.0, 0.5).rangeIn(page))
        assertNull(ReadAloudChunk("hyphenated words", 0.0, 0.5).rangeIn("hyphen\u00ADated words"))
        assertNull(ReadAloudChunk("Tom & Jerry", 0.0, 0.5).rangeIn("Tom &amp; Jerry"))
    }

    @Test
    fun `RA-59 - the element text script answer is read back and a missing element gives null`() {
        assertEquals("a \"b\"\nc", parseElementText("\"a \\\"b\\\"\\nc\""))
        assertNull(parseElementText("null"))
        assertNull(parseElementText(null))
        assertNull(parseElementText("not json"))
    }
}
