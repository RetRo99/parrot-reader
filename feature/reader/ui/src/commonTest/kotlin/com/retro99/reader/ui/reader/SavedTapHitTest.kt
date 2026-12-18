package com.retro99.reader.ui.reader

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** QA-BUG-2700 round 2: what a saved mark does on a tap runs after the page's answer, never inside the wait that is bounded. */
@OptIn(ExperimentalCoroutinesApi::class)
class SavedTapHitTest {
    @Test
    fun `a hit runs its action once and the tap is taken`() = runTest {
        var opened = 0
        assertTrue(savedTapHit { { opened++ } })
        assertEquals(1, opened)
    }

    @Test
    fun `a page that answers no mark leaves the tap to its zone`() = runTest {
        assertFalse(savedTapHit { null })
    }

    @Test
    fun `a page that answers after the bound opens nothing and leaves the tap to its zone`() = runTest {
        var opened = 0
        assertFalse(savedTapHit { delay(SAVED_TAP_CHECK_MS + 50); { opened++ } })
        assertEquals(0, opened)
    }

    @Test
    fun `a page that never answers leaves the tap to its zone`() = runTest {
        assertFalse(savedTapHit { awaitCancellation() })
    }

    @Test
    fun `an answer just inside the bound opens the mark and the tap is taken`() = runTest {
        var opened = 0
        assertTrue(savedTapHit { delay(SAVED_TAP_CHECK_MS - 1); { opened++ } })
        assertEquals(1, opened)
    }

    @Test
    fun `the bound is long enough for a slow E-ink phone`() {
        assertTrue(SAVED_TAP_CHECK_MS >= 600)
    }
}
