package com.retro99.reader.ui.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PdfPositionTest {

    @Test
    fun `every page survives a save and restore by position and by total progression alone`() {
        for (count in listOf(1, 2, 7, 300, 502)) {
            for (page in 1..count) {
                val saved = PdfPosition.locator(page, count, title = null)

                assertEquals(page, PdfPosition.page(saved.position, saved.totalProgression, count))
                assertEquals(page, PdfPosition.page(null, saved.totalProgression, count))
            }
        }
    }

    @Test
    fun `page 42 of 300 saves the plan's fields`() {
        val saved = PdfPosition.locator(42, 300, title = "Chapter 3")

        assertEquals("pdf", saved.href)
        assertEquals("application/pdf", saved.type)
        assertEquals(42, saved.position)
        assertEquals(0.0, saved.progression)
        assertEquals(41.0 / 300, saved.totalProgression)
        assertEquals("Chapter 3", saved.title)
    }

    @Test
    fun `out of range places open inside the book and nothing saved opens page 1`() {
        assertEquals(300, PdfPosition.page(999, null, 300))
        assertEquals(1, PdfPosition.page(0, null, 300))
        assertEquals(300, PdfPosition.page(null, 1.0, 300))
        assertEquals(1, PdfPosition.page(null, null, 300))
    }

    @Test
    fun `the outline title is the last entry starting at or before the page`() {
        val outline = listOf(1 to "Chapter 1", 6 to "Section 1.1", 13 to "Section 1.2", 21 to "Chapter 2")

        assertEquals("Section 1.1", PdfPosition.outlineTitle(outline, 12))
        assertEquals("Chapter 2", PdfPosition.outlineTitle(outline, 21))
        assertNull(PdfPosition.outlineTitle(listOf(5 to "Late"), 4))
    }

    @Test
    fun `web contents entries give their pages and the title shown on a page`() {
        val contents = listOf("pdf#page=1" to "Chapter 1", "pdf#page=6" to "Section 1.1", "pdf" to "No page", "pdf#page=21" to "Chapter 2")
        val outline = PdfPosition.outlinePages(contents)

        assertEquals(listOf(1 to "Chapter 1", 6 to "Section 1.1", 21 to "Chapter 2"), outline)
        assertEquals("Section 1.1", PdfPosition.outlineTitle(outline, 20))
        assertEquals("Section 1.1", PdfPosition.locator(20, 300, PdfPosition.outlineTitle(outline, 20)).title)
    }
}
