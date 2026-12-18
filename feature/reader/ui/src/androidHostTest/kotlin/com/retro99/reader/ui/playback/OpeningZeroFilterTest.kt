package com.retro99.reader.ui.playback

import org.junit.Test
import kotlin.test.assertEquals

/** The service's 0 before its opening seek is dropped; a later chapter start at 0 is shown. */
class OpeningZeroFilterTest {
    private fun shown(saved: Long, vararg emitted: Long): List<Long> {
        val filter = OpeningZeroFilter(saved)
        return emitted.filter(filter::accept)
    }

    @Test
    fun `the zero before the opening seek is dropped`() {
        assertEquals(listOf(7_508L), shown(7_508L, 0L, 7_508L))
    }

    @Test
    fun `a chapter start after playing is shown`() {
        // End of ch.: ch. 1 ended at 40.5 s, the next chapter is ready at its start.
        assertEquals(listOf(7_508L, 40_503L, 0L), shown(7_508L, 0L, 7_508L, 40_503L, 0L))
    }

    @Test
    fun `with no saved place every zero is shown`() {
        assertEquals(listOf(0L, 1_000L, 0L), shown(0L, 0L, 1_000L, 0L))
    }
}
