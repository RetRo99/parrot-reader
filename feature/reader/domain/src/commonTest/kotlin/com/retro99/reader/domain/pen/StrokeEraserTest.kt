package com.retro99.reader.domain.pen

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.measureTime

class StrokeEraserTest {

    private fun stroke(id: String, vararg xy: Float, width: Float = 0f, page: Int = 1) =
        PenStroke(id, page, 0xFF000000, width, xy, 0)

    private val aspect = 1.5f

    @Test
    fun `a touch on the line hits it and a touch far away does not`() {
        val line = stroke("line", 0.2f, 0.5f, 0.8f, 0.5f)
        assertEquals(listOf("line"), StrokeEraser.hit(listOf(line), 0.5f, 0.5f, 0.02f, aspect).map { it.id })
        assertTrue(StrokeEraser.hit(listOf(line), 0.5f, 0.9f, 0.02f, aspect).isEmpty())
    }

    @Test
    fun `the middle of a long segment counts even with no point near`() {
        // Two points 0.6 apart: the touch is 0.3 from both, only the segment is close.
        val line = stroke("line", 0.1f, 0.1f, 0.7f, 0.1f)
        assertEquals(1, StrokeEraser.hit(listOf(line), 0.4f, 0.11f, 0.02f, aspect).size)
    }

    @Test
    fun `beyond the end of a segment is measured from the endpoint`() {
        val line = stroke("line", 0.1f, 0.5f, 0.3f, 0.5f)
        assertEquals(1, StrokeEraser.hit(listOf(line), 0.31f, 0.5f, 0.02f, aspect).size)
        assertTrue(StrokeEraser.hit(listOf(line), 0.35f, 0.5f, 0.02f, aspect).isEmpty())
    }

    @Test
    fun `a distance down the page is measured in page width units`() {
        // 0.02 down a page 1.5 times as tall as wide is 0.03 page widths: outside a 0.025 radius.
        val line = stroke("line", 0.2f, 0.5f, 0.8f, 0.5f)
        assertTrue(StrokeEraser.hit(listOf(line), 0.5f, 0.52f, 0.025f, aspect).isEmpty())
        assertEquals(1, StrokeEraser.hit(listOf(line), 0.5f, 0.52f, 0.025f, 1f).size)
    }

    @Test
    fun `a single dot is hit around its point`() {
        val dot = stroke("dot", 0.5f, 0.5f)
        assertEquals(1, StrokeEraser.hit(listOf(dot), 0.51f, 0.5f, 0.02f, aspect).size)
        assertTrue(StrokeEraser.hit(listOf(dot), 0.6f, 0.5f, 0.02f, aspect).isEmpty())
    }

    @Test
    fun `a thick stroke is reached from further away than a thin one`() {
        val thin = stroke("thin", 0.2f, 0.5f, 0.8f, 0.5f, width = 0.002f)
        val thick = stroke("thick", 0.2f, 0.7f, 0.8f, 0.7f, width = 0.03f)
        val reach = 0.012f / aspect // 0.012 page widths of eraser
        assertTrue(StrokeEraser.hit(listOf(thin), 0.5f, 0.5f + reach, 0.005f, aspect).isEmpty())
        assertEquals(1, StrokeEraser.hit(listOf(thick), 0.5f, 0.7f + reach, 0.005f, aspect).size)
    }

    @Test
    fun `an empty stroke is never hit and several strokes can be hit at once`() {
        val empty = stroke("empty")
        val a = stroke("a", 0.1f, 0.5f, 0.9f, 0.5f)
        val b = stroke("b", 0.5f, 0.1f, 0.5f, 0.9f)
        val far = stroke("far", 0.1f, 0.05f, 0.2f, 0.05f)
        val hit = StrokeEraser.hit(listOf(empty, a, b, far), 0.5f, 0.5f, 0.02f, aspect)
        assertEquals(listOf("a", "b"), hit.map { it.id })
    }

    @Test
    fun `two thousand strokes are tested quickly`() {
        val strokes = (0 until 2000).map { i ->
            val x = (i % 40) / 40f
            val y = (i / 40) / 50f
            val pts = FloatArray(200) { k -> if (k % 2 == 0) x + (k / 2) * 0.0002f else y + (k / 2) * 0.0001f }
            stroke("s$i", *pts)
        }
        // warm the lazy bounds, as the first touch of a page would
        StrokeEraser.hit(strokes, 0.5f, 0.5f, 0.01f, aspect)
        val ms = measureTime { repeat(100) { StrokeEraser.hit(strokes, 0.33f, 0.41f, 0.01f, aspect) } }.inWholeMilliseconds
        assertTrue(ms < 2000, "100 touches over 2000 strokes took $ms ms")
    }
}
