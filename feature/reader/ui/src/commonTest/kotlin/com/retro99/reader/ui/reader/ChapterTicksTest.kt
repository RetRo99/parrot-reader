package com.retro99.reader.ui.reader

import com.retro99.reader.ui.model.TocItemUiModel
import kotlin.test.Test
import kotlin.test.assertEquals

class ChapterTicksTest {
    private val few = listOf(0.2, 0.4, 0.6, 0.8)
    private val many = List(150) { (it + 1) / 151.0 }
    private val parts = listOf(0.25, 0.5, 0.75)

    @Test
    fun `every chapter is drawn when they are spaced`() {
        assertEquals(few, visibleChapterTicks(few, parts, 300f))
    }

    @Test
    fun `parts are drawn when chapters crowd the track`() {
        assertEquals(parts, visibleChapterTicks(many, parts, 300f))
    }

    @Test
    fun `nothing is drawn when parts crowd too`() {
        assertEquals(emptyList(), visibleChapterTicks(many, many.filterIndexed { i, _ -> i % 2 == 0 }, 300f))
        assertEquals(emptyList(), visibleChapterTicks(many, emptyList(), 300f))
    }

    @Test
    fun `ticks near either end are dropped`() {
        assertEquals(listOf(0.5), visibleChapterTicks(listOf(0.01, 0.5, 0.99), emptyList(), 300f))
    }

    @Test
    fun `top level entries map to their chapter starts`() {
        val toc = listOf(
            TocItemUiModel("a.xhtml", "Book One", level = 0),
            TocItemUiModel("a.xhtml#c1", "I", level = 1),
            TocItemUiModel("c.xhtml", "Book Two", level = 0),
        )
        val order = listOf("a.xhtml", "b.xhtml", "c.xhtml")
        assertEquals(listOf(0.6), topLevelTickProgressions(toc, order, listOf(0.0, 0.3, 0.6)))
        assertEquals(emptyList(), topLevelTickProgressions(toc, order, listOf(0.0)))
    }
}
