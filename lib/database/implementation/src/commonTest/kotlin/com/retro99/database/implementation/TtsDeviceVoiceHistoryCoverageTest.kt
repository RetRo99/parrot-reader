package com.retro99.database.implementation

import kotlin.test.Test
import kotlin.test.assertEquals

class TtsDeviceVoiceHistoryCoverageTest {
    @Test
    fun `finished indexes accumulate uniquely and prove heard only with full canonical coverage`() {
        val first = mergeTtsHeardSentenceIndices(emptyList(), "fingerprint", "fingerprint", 2, 3)
        val second = mergeTtsHeardSentenceIndices(first, "fingerprint", "fingerprint", 0, 3)
        val all = mergeTtsHeardSentenceIndices(second, "fingerprint", "fingerprint", 1, 3)
        val repeated = mergeTtsHeardSentenceIndices(all, "fingerprint", "fingerprint", 1, 3)

        assertEquals(listOf(2), first)
        assertEquals(listOf(0, 2), second)
        assertEquals(listOf(0, 1, 2), all)
        assertEquals(all, repeated)
        assertEquals(false, first.isTtsChapterFullyHeard(3))
        assertEquals(true, all.isTtsChapterFullyHeard(3))
    }

    @Test
    fun `new fingerprint resets old coverage and invalid indexes are ignored`() {
        assertEquals(
            listOf(0),
            mergeTtsHeardSentenceIndices(listOf(0, 1), "old", "new", 0, 3),
        )
        assertEquals(
            emptyList(),
            mergeTtsHeardSentenceIndices(listOf(0), "same", "same", 3, 3),
        )
    }
}
