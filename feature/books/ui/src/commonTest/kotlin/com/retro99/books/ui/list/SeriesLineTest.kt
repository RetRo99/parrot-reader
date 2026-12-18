package com.retro99.books.ui.list

import kotlin.test.Test
import kotlin.test.assertEquals

class SeriesLineTest {
    @Test
    fun `a whole series number has no decimal part`() {
        assertEquals(listOf("Queue Saga", "1"), seriesLineArgs("Queue Saga", 1.0))
        assertEquals(listOf("Queue Saga", "12"), seriesLineArgs("Queue Saga", 12.0))
    }

    @Test
    fun `a fractional series number keeps its fraction`() {
        assertEquals(listOf("Queue Saga", "2.5"), seriesLineArgs("Queue Saga", 2.5))
    }

    @Test
    fun `a series with no number is just its name`() {
        assertEquals(listOf("Queue Saga"), seriesLineArgs("Queue Saga", null))
    }
}
