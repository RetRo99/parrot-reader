package com.retro99.books.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals

/** Two positions shown together must read differently (part 2d, fix 1). */
class PositionPercentTextsTest {
    @Test fun `66 and 66 at whole numbers become 66_1 and 66_9`() {
        assertEquals("66.1" to "66.9", positionPercentTexts(0.661, 0.669))
    }

    @Test fun `values more than 1 apart keep whole numbers`() {
        assertEquals("66" to "0", positionPercentTexts(0.6637, 0.0033))
        assertEquals("50" to "52", positionPercentTexts(0.5, 0.52))
    }

    @Test fun `values under 0_1 apart get two decimals`() {
        assertEquals("65.93" to "65.97", positionPercentTexts(0.6593, 0.6597))
    }

    @Test fun `decimals cut instead of rounding up to the other side`() {
        assertEquals("65.99" to "65.91", positionPercentTexts(0.6599, 0.6591))
    }

    @Test fun `equal positions stay whole and equal`() {
        assertEquals("30" to "30", positionPercentTexts(0.3, 0.3))
    }

    @Test fun `both sides always use the same number of decimals`() {
        assertEquals("66.0" to "66.4", positionPercentTexts(0.6600, 0.6640))
    }

    @Test fun `whole percents floor as the reader footer and the library do`() {
        assertEquals("71" to "69", positionPercentTexts(0.716, 0.695))
    }

    @Test fun `percents are the story share of the copy`() {
        val magi = com.retro99.books.domain.BookLength(words = 5_115, backMatterWords = 2_908)
        assertEquals("100" to "46", positionPercentTexts(2_207.0 / 5_115, 0.2, magi))
    }

    @Test fun `two places in the licence do not both read 100`() {
        val magi = com.retro99.books.domain.BookLength(words = 5_115, backMatterWords = 2_908)
        assertEquals("60" to "80", positionPercentTexts(0.60, 0.80, magi))
    }
}
