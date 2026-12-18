package com.retro99.reader.ui.audiobook

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NaturalEndTest {
    private var clock = 100_000L
    private val end = NaturalEnd(now = { clock })

    @Test
    fun `an end with no seek is natural`() {
        assertTrue(end.isNatural())
    }

    @Test
    fun `an end right after a seek to the end is not natural`() {
        end.onSeek()
        clock += 300
        assertFalse(end.isNatural())
    }

    @Test
    fun `an end just inside the window after a seek is not natural`() {
        end.onSeek()
        clock += NaturalEnd.SEEK_WINDOW_MS - 1
        assertFalse(end.isNatural())
    }

    @Test
    fun `a seek followed by playing on to the end is natural`() {
        end.onSeek()
        clock += NaturalEnd.SEEK_WINDOW_MS + 1
        assertTrue(end.isNatural())
    }

    @Test
    fun `the latest seek counts`() {
        end.onSeek()
        clock += 10_000
        end.onSeek()
        clock += 100
        assertFalse(end.isNatural())
    }

    @Test
    fun `a clock that moved back does not make an end unnatural for ever`() {
        end.onSeek()
        clock -= 60_000
        assertTrue(end.isNatural())
    }

    @Test
    fun `an end right after a late seek that left a second to play is natural`() {
        end.onSeek(remainingMs = 1_000)
        clock += 1_200
        assertTrue(end.isNatural())
    }

    @Test
    fun `an end right after a seek that left nothing to play is not natural`() {
        end.onSeek(remainingMs = 0)
        clock += 100
        assertFalse(end.isNatural())
    }
}
