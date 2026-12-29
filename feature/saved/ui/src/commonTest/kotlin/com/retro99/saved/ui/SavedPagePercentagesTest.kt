package com.retro99.saved.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SavedPagePercentagesTest {
    @Test
    fun openingReaderInvalidatesMeasurementsFromThePreviousViewport() {
        val pages = SavedPagePercentages()
        pages.window(840, 2289)
        pages.record("word", "anchor", 16.0 / 83, pages.generation)
        pages.readerClosed()
        pages.readerOpened()
        assertNull(pages.get("word", "anchor"))
    }

    @Test
    fun measurementBelongsToTheCurrentLayoutAndRejectsLateResults() {
        val pages = SavedPagePercentages()
        pages.window(100, 200)
        val generation = pages.generation
        pages.record("word", "anchor", 16.0 / 83, generation)
        assertEquals(16.0 / 83, pages.get("word", "anchor"))
        assertNull(pages.get("word", "different anchor"))
        pages.window(200, 100)
        assertNull(pages.get("word", "anchor"))
        pages.record("word", "anchor", 16.0 / 83, generation)
        assertNull(pages.get("word", "anchor"))
        pages.record("word", "anchor", 17.0 / 83, pages.generation)
        assertEquals(17.0 / 83, pages.get("word", "anchor"))
        pages.record("other word", "other anchor", 17.0 / 83, pages.generation)
        assertEquals(pages.get("word", "anchor"), pages.get("other word", "other anchor"))
        pages.reflow()
        assertNull(pages.get("word", "anchor"))
        val next = pages.generation
        pages.record("word", "anchor", 16.0 / 83, next)
        assertNull(pages.get("word", "anchor"))
        pages.settled(next)
        pages.record("word", "anchor", 16.0 / 83, next)
        assertEquals(16.0 / 83, pages.get("word", "anchor"))
        pages.readerClosed()
        pages.viewportChanged()
        pages.record("word", "anchor", 17.0 / 83, pages.generation)
        assertEquals(16.0 / 83, pages.get("word", "anchor"))
        pages.readerOpened()
        pages.viewportChanged()
        assertNull(pages.get("word", "anchor"))
        pages.settled(pages.generation)
        pages.record("word", "anchor", 16.0 / 83, pages.generation)
        pages.settings("old settings")
        assertEquals(16.0 / 83, pages.get("word", "anchor"))
        pages.settings("new settings")
        assertNull(pages.get("word", "anchor"))
    }
}
