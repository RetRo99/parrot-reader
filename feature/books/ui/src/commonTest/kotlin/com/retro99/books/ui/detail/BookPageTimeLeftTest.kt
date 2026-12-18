package com.retro99.books.ui.detail

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BookPageTimeLeftTest {
    @Test
    fun `the estimate divides what is left by the listening speed`() {
        // When: 1 h 46 min book, 40 min listened, at 1.5x
        val left = bookPageTimeLeftMs(durationMs = 106 * MINUTE, bookTimeMs = 40 * MINUTE, fraction = 0.0, speed = 1.5f)

        // Then
        assertEquals(44 * MINUTE, left)
    }

    @Test
    fun `without a book time the progress fraction stands in for it`() {
        // When
        val left = bookPageTimeLeftMs(durationMs = 100 * MINUTE, bookTimeMs = null, fraction = 0.25, speed = 1.5f)

        // Then
        assertEquals(50 * MINUTE, left)
    }

    @Test
    fun `no length means no estimate`() {
        assertNull(bookPageTimeLeftMs(durationMs = null, bookTimeMs = 0, fraction = 0.5, speed = 1f))
        assertNull(bookPageTimeLeftMs(durationMs = 0, bookTimeMs = 0, fraction = 0.5, speed = 1f))
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
