package com.retro99.reader.ui.navigator

import kotlin.test.Test
import kotlin.test.assertEquals

/** Play with no player yet starts at the saved position only in the chapter it was saved for. */
class IdlePlayStartTest {

    @Test
    fun `the saved position starts the chapter the reader opened on`() {
        assertEquals(35_446L, idlePlayStart(0L, 35_446L, "OEBPS/Text/ch1.xhtml", "OEBPS/Text/ch1.xhtml", false))
    }

    @Test
    fun `another chapter starts at its shown position not at the saved one`() {
        // Previous at the book's end: ch1's 35 s ran past ch2's end and bounced back to ch3.
        assertEquals(0L, idlePlayStart(0L, 35_446L, "OEBPS/Text/ch1.xhtml", "OEBPS/Text/ch2.xhtml", false))
    }

    @Test
    fun `a fragment in either href does not hide the same chapter`() {
        assertEquals(35_446L, idlePlayStart(0L, 35_446L, "OEBPS/Text/ch1.xhtml#s3", "OEBPS/Text/ch1.xhtml", false))
    }

    @Test
    fun `no page location yet keeps the saved position`() {
        assertEquals(35_446L, idlePlayStart(0L, 35_446L, "OEBPS/Text/ch1.xhtml", null, false))
    }

    @Test
    fun `a chosen or shown position wins`() {
        assertEquals(0L, idlePlayStart(0L, 35_446L, "OEBPS/Text/ch1.xhtml", "OEBPS/Text/ch1.xhtml", true))
        assertEquals(7_000L, idlePlayStart(7_000L, 35_446L, "OEBPS/Text/ch1.xhtml", "OEBPS/Text/ch1.xhtml", false))
    }

    @Test
    fun `Previous back into the opening chapter starts at its shown position not the old saved one`() {
        // QA-BUG-0109: opened in ch2 at 3 s, went on to ch3, Previous: ch2 played from 0:03.
        assertEquals(0L, idlePlayStart(0L, 3_015L, "OEBPS/Text/ch2.xhtml", "OEBPS/Text/ch2.xhtml", false, leftSavedChapter = true))
    }
}
