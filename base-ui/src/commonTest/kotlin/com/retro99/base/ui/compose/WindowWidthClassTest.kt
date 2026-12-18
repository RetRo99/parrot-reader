package com.retro99.base.ui.compose

import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

class WindowWidthClassTest {
    @Test
    fun compactBelow600() {
        listOf(0f, 360f, 430f, 599f, 599.9f).forEach {
            assertEquals(WindowWidthClass.Compact, widthClassFor(it.dp), "$it dp")
        }
    }

    @Test
    fun mediumFrom600Below840() {
        listOf(600f, 839f, 839.9f).forEach {
            assertEquals(WindowWidthClass.Medium, widthClassFor(it.dp), "$it dp")
        }
    }

    @Test
    fun expandedFrom840() {
        listOf(840f, 1440f).forEach {
            assertEquals(WindowWidthClass.Expanded, widthClassFor(it.dp), "$it dp")
        }
    }

    @Test
    fun siteColumnPutsContentAtTheColumnStart() {
        val site = SiteColumnAlignment(widthPx = 1248)
        assertEquals(96, site.align(720, 1440, LayoutDirection.Ltr)) // the column starts at (1440 - 1248) / 2
        assertEquals(96, site.align(1200, 1440, LayoutDirection.Ltr))
        assertEquals(70, site.align(1300, 1440, LayoutDirection.Ltr)) // wider than the column: centred
        assertEquals(0, site.align(720, 1000, LayoutDirection.Ltr)) // a narrower window is the column
        assertEquals(624, site.align(720, 1440, LayoutDirection.Rtl)) // right to left: the column's right edge
    }
}
