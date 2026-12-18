package com.retro99.home.ui.navigation

import kotlin.test.Test
import kotlin.test.assertEquals

class TabLabelModeTest {
    // A cell of 80 px with 4 px of padding each side leaves 72 px for the label.
    private fun mode(whole: Int, longestWord: Int, cell: Int = 80) = tabLabelMode(whole, longestWord, cell, paddingPx = 4)

    @Test
    fun aLabelThatFitsOneLineStaysOnOne() {
        assertEquals(TabLabelMode.OneLine, mode(whole = 72, longestWord = 72))
    }

    @Test
    fun oneLineAtTheBoundaryJustFitsAndOnePixelMoreWraps() {
        assertEquals(TabLabelMode.OneLine, mode(whole = 72, longestWord = 40))
        assertEquals(TabLabelMode.TwoLines, mode(whole = 73, longestWord = 40))
    }

    @Test
    fun twoLinesNeedEveryWordToFitAndTheWholeToFitTwice() {
        assertEquals(TabLabelMode.TwoLines, mode(whole = 144, longestWord = 72))
        assertEquals(TabLabelMode.IconsOnly, mode(whole = 145, longestWord = 72))
        // One long word cannot wrap: icons only.
        assertEquals(TabLabelMode.IconsOnly, mode(whole = 110, longestWord = 110))
    }

    @Test
    fun theWorstLabelDecidesForTheWholeBar() {
        assertEquals(TabLabelMode.IconsOnly, worstTabLabelMode(listOf(TabLabelMode.OneLine, TabLabelMode.IconsOnly, TabLabelMode.TwoLines)))
        assertEquals(TabLabelMode.TwoLines, worstTabLabelMode(listOf(TabLabelMode.OneLine, TabLabelMode.TwoLines)))
        assertEquals(TabLabelMode.OneLine, worstTabLabelMode(listOf(TabLabelMode.OneLine)))
    }
}
