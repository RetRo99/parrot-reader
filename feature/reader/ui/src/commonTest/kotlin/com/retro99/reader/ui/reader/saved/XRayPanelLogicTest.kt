package com.retro99.reader.ui.reader.saved

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class XRayPanelLogicTest {
    @Test
    fun `two previews show before Show all`() {
        assertEquals(0, xrayVisibleQuotes(0, expanded = false))
        assertEquals(1, xrayVisibleQuotes(1, expanded = false))
        assertEquals(2, xrayVisibleQuotes(3, expanded = false))
    }

    @Test
    fun `expanding shows every quote`() {
        assertEquals(3, xrayVisibleQuotes(3, expanded = true))
    }

    @Test
    fun `Show all exists only past the two previews`() {
        assertFalse(xrayCanExpand(2))
        assertTrue(xrayCanExpand(3))
    }

    @Test
    fun `the link says mentions only when the quotes are every mention`() {
        assertTrue(xrayQuotesAreAllMentions(count = 3, quotes = 3))
        assertFalse(xrayQuotesAreAllMentions(count = 40, quotes = 3))
    }
}
