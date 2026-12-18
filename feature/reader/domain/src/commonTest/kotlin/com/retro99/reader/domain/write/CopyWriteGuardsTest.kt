package com.retro99.reader.domain.write

import com.retro99.books.domain.BookLength
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CopyWriteGuardsTest {
    // 10000 words with no back matter: finished with at most 1500 words left, at 85%.
    private val novel = BookLength(words = 10_000)

    @Test
    fun `a target the shared rule calls finished collapses to the end`() {
        assertTrue(CopyWriteGuards.collapsesToEnd(0.60, 0.85, sourceLength = null, targetLength = novel))
    }

    @Test
    fun `without a length the target needs the shared 98 percent`() {
        assertFalse(CopyWriteGuards.collapsesToEnd(0.60, 0.85, sourceLength = null, targetLength = null))
        assertTrue(CopyWriteGuards.collapsesToEnd(0.60, 0.98, sourceLength = null, targetLength = null))
    }

    @Test
    fun `a source that is finished itself does not collapse`() {
        assertFalse(CopyWriteGuards.collapsesToEnd(0.86, 0.99, sourceLength = novel, targetLength = null))
    }

    @Test
    fun `a jump within the end gap does not collapse`() {
        assertFalse(CopyWriteGuards.collapsesToEnd(0.82, 0.86, sourceLength = null, targetLength = novel))
    }
}
