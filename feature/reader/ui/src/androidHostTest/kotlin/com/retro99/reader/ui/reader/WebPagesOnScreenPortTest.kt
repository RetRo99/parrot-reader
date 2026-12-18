package com.retro99.reader.ui.reader

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.TWO_PAGES_FROM
import com.retro99.base.ui.compose.fixedPagesOnScreen
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The web reader lays out its pages in reader-glue.mjs (fitSpread), which measures the page frame
 * as it changes; its numbers are a port of the Kotlin rules and must stay the same (I7).
 */
class WebPagesOnScreenPortTest {
    private val glue = File("../../../web/app/src/wasmJsMain/resources/reader-glue.mjs").readText()
    private fun number(pattern: String) = Regex(pattern).find(glue)!!.groupValues[1].toInt()

    @Test
    fun twoReflowPagesStartAtTheSameWidth() {
        assertEquals(TWO_PAGES_FROM.value.toInt(), number("""const TWO_PAGES_FROM = (\d+);"""))
    }

    @Test
    fun thePageTurnLanesAreReaderPageFramesOwn() {
        val lanesFrom = number("""const LANES_FROM = (\d+);""")
        assertEquals(number("""const BUTTON_LANE = (\d+);"""), readerPageFrame(lanesFrom.dp, panelShown = false, pinned = false).lane.value.toInt())
        assertEquals(0, readerPageFrame((lanesFrom - 1).dp, panelShown = false, pinned = false).lane.value.toInt())
    }

    @Test
    fun aFixedLayoutSpreadNeedsTheSameHeight() {
        val tallest = number("""innerHeight >= (\d+) && innerWidth > innerHeight""")
        assertEquals(2, fixedPagesOnScreen(null, DpSize(1200.dp, tallest.dp), null))
        assertEquals(1, fixedPagesOnScreen(null, DpSize(1200.dp, (tallest - 1).dp), null))
    }
}
