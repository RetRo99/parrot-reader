package com.retro99.reader.ui.navigator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** QA-BUG-0107: Play's start is chapter time; a chapter inside a shared audio file starts later than file 0. */
class PlayStartInFileTest {

    @Test
    fun `the chapter start lets the page choose instead of seeking file 0`() {
        // ch2 starts 38019 ms into the shared file: 0 would play ch1's audio under ch2's text.
        assertNull(playStartInFile(0L, 38_019L))
    }

    @Test
    fun `a position inside a chapter is moved by the chapter's start in the file`() {
        assertEquals(64_655L, playStartInFile(26_636L, 38_019L))
    }

    @Test
    fun `a chapter at the start of its file keeps its position`() {
        assertEquals(26_636L, playStartInFile(26_636L, 0L))
    }
}
