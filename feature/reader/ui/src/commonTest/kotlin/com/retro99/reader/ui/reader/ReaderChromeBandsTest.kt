package com.retro99.reader.ui.reader

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** QA-BUG-2292 and 2379: sideways, the controls leave the page its room, and a tap on the page lands on the page. */
class ReaderChromeBandsTest {
    private val sideways = listOf(320.dp, 360.dp, 411.dp, 479.dp)

    @Test
    fun `a short window takes the one band chrome and an upright one does not`() {
        sideways.forEach { assertTrue(bandChrome(it), "$it") }
        assertTrue(!bandChrome(480.dp) && !bandChrome(800.dp))
    }

    @Test
    fun `the bands take about 35 percent of a short window at most`() {
        sideways.forEach { h ->
            val share = chromeBands(h).total / h
            // 120dp of bands is 37.5 percent of the shortest window (a Fold 3 outer screen sideways), 35 from 343dp up.
            val limit = if (h >= 360.dp) 0.35f else 0.375f
            assertTrue(share <= limit, "at $h the bands take ${(share * 100).toInt()} percent")
        }
    }

    @Test
    fun `a tap in the middle of a short window lands on the page`() {
        sideways.forEach { h -> assertEquals(ChromeTapTarget.PAGE, chromeTapTarget(h / 2, h), "at $h") }
    }

    @Test
    fun `an upright window keeps its stacked controls`() {
        assertEquals(ChromeBands(top = 65.dp, bottom = 280.dp), chromeBands(800.dp))
    }
}
