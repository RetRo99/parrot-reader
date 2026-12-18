package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TtsAutomaticSuppressionTest {
    @Test
    fun `removing a While charging entry skips that chapter until its checkpoint advances`() {
        assertTrue(shouldSuppressAutomaticCandidate(candidateCheckpointAt = 100L, removedAtCheckpoint = 100L))
        assertTrue(shouldSuppressAutomaticCandidate(candidateCheckpointAt = 99L, removedAtCheckpoint = 100L))
        assertFalse(shouldSuppressAutomaticCandidate(candidateCheckpointAt = 101L, removedAtCheckpoint = 100L))
    }
}
