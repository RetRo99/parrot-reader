package com.retro99.saved.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class EqualWidthFlowRowTest {

    @Test
    fun `three items share a line when the widest fits a third`() {
        assertEquals(3, equalItemsPerRow(count = 3, widestItem = 100f, spacing = 8f, maxWidth = 316f))
    }

    @Test
    fun `the Fold outer screen wraps when the widest label would be cut`() {
        // Thirds of 288 are about 90 wide; a 100-wide "Ember" pill no longer fits, so two per line.
        assertEquals(2, equalItemsPerRow(count = 3, widestItem = 100f, spacing = 8f, maxWidth = 288f))
    }

    @Test
    fun `at least one item per line however wide the label`() {
        assertEquals(1, equalItemsPerRow(count = 3, widestItem = 500f, spacing = 8f, maxWidth = 288f))
    }

    @Test
    fun `four items that fit three at a time go two and two`() {
        assertEquals(2, equalItemsPerRow(count = 4, widestItem = 100f, spacing = 8f, maxWidth = 340f))
        assertEquals(4, equalItemsPerRow(count = 4, widestItem = 80f, spacing = 8f, maxWidth = 400f))
        assertEquals(3, equalItemsPerRow(count = 5, widestItem = 80f, spacing = 8f, maxWidth = 340f))
    }
}
