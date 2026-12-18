package com.retro99.reader.ui.navigator

import kotlin.test.Test
import kotlin.test.assertEquals

class SentenceMarkProbeTest {
    @Test
    fun `a page that answers is present or missing`() {
        assertEquals(SentenceMarks.PRESENT, SentenceMarkProbe.parse("\"present\""))
        assertEquals(SentenceMarks.MISSING, SentenceMarkProbe.parse("\"missing\""))
        assertEquals(SentenceMarks.PRESENT, SentenceMarkProbe.parse("present"))
    }

    @Test
    fun `a page that did not answer is unknown and never missing`() {
        assertEquals(SentenceMarks.UNKNOWN, SentenceMarkProbe.parse(null))
        assertEquals(SentenceMarks.UNKNOWN, SentenceMarkProbe.parse("null"))
        assertEquals(SentenceMarks.UNKNOWN, SentenceMarkProbe.parse(""))
        assertEquals(SentenceMarks.UNKNOWN, SentenceMarkProbe.parse("\"Uncaught TypeError\""))
    }
}
