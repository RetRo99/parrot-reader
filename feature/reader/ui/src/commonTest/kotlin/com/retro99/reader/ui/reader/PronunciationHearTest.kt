package com.retro99.reader.ui.reader

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** QA-BUG-0433: Hear says so when no voice can speak, instead of staying silent. */
class PronunciationHearTest {
    @Test
    fun `a voice that can speak is asked to speak`() = runTest {
        var spoken = 0
        assertTrue(speakIfPossible({ true }) { spoken++ })
        assertEquals(1, spoken)
    }

    @Test
    fun `no usable voice speaks nothing and reports it`() = runTest {
        var spoken = 0
        assertFalse(speakIfPossible({ false }) { spoken++ })
        assertEquals(0, spoken)
    }
}
