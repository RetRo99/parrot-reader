package com.retro99.books.ui.list

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

class LibraryGridWidthTest {
    @Test
    fun `the 402 point iPhone grid has two columns`() {
        val sidePadding = 24f
        val gap = 16f
        val available = 402f - sidePadding * 2
        val minimum = libraryGridCoverMinSize(wide = false, iosPhone = true).value
        assertEquals(2, ((available + gap) / (minimum + gap)).toInt())
    }

    @Test
    fun `web and Android retain their adaptive minimums`() {
        assertEquals(140.dp, libraryGridCoverMinSize(wide = true, iosPhone = false))
        assertEquals(100.dp, libraryGridCoverMinSize(wide = false, iosPhone = false))
    }
}
