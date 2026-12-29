package com.retro99.reader.ui.tts

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * RA-3 (c): live reading counts as falling behind after three waits over 2 s within a
 * minute, and keeps up again after a minute of sentences with no such wait.
 */
class TtsFallingBehindTest {

    private val record = TtsSynthesisUnderrunRecord()

    @Test
    fun `three waits over two seconds within a minute is falling behind`() {
        record.noteSentence(waitMs = 2_500, atMs = 0)
        record.noteSentence(waitMs = 3_000, atMs = 20_000)
        assertFalse(record.isFallingBehind.value, "two long waits")
        record.noteSentence(waitMs = 2_100, atMs = 50_000)
        assertTrue(record.isFallingBehind.value, "three long waits in 50 s")
    }

    @Test
    fun `lookahead expands before a persistent stall makes an offer`() = runTest {
        record.noteSentence(waitMs = 2_500, atMs = 0)
        assertFalse(record.shouldExtendLookahead)
        record.noteSentence(waitMs = 2_500, atMs = 10_000)
        assertTrue(record.shouldExtendLookahead)
        assertFalse(record.shouldOfferPreparation.first())
        record.noteSentence(waitMs = 2_500, atMs = 20_000)
        assertTrue(record.shouldOfferPreparation.first())
        record.noteSentence(waitMs = 0, atMs = 81_000)
        assertFalse(record.shouldExtendLookahead)
        assertFalse(record.shouldOfferPreparation.first())
    }

    @Test
    fun `an answered offer stays dismissed until the next listening session`() = runTest {
        repeat(3) { i -> record.noteSentence(waitMs = 2_500, atMs = i * 1_000L) }
        assertTrue(record.answerPreparationOffer())
        assertFalse(record.answerPreparationOffer())
        record.resetCount()
        record.resetFallingBehind()
        repeat(3) { i -> record.noteSentence(waitMs = 2_500, atMs = 10_000L + i * 1_000L) }
        assertFalse(record.shouldOfferPreparation.first())

        record.reset()
        repeat(3) { i -> record.noteSentence(waitMs = 2_500, atMs = 20_000L + i * 1_000L) }
        assertTrue(record.shouldOfferPreparation.first())
    }

    @Test
    fun `long waits spread over more than a minute are not falling behind`() {
        record.noteSentence(waitMs = 2_500, atMs = 0)
        record.noteSentence(waitMs = 2_500, atMs = 40_000)
        record.noteSentence(waitMs = 2_500, atMs = 80_000)
        assertFalse(record.isFallingBehind.value)
    }

    @Test
    fun `short waits do not count`() {
        repeat(10) { i -> record.noteSentence(waitMs = 2_000, atMs = i * 1_000L) }
        assertFalse(record.isFallingBehind.value)
    }

    @Test
    fun `it keeps up again after a minute of sentences without a long wait`() {
        record.noteSentence(waitMs = 5_000, atMs = 0)
        record.noteSentence(waitMs = 5_000, atMs = 10_000)
        record.noteSentence(waitMs = 5_000, atMs = 20_000)
        record.noteSentence(waitMs = 0, atMs = 50_000)
        record.noteSentence(waitMs = 1_500, atMs = 70_000)
        assertTrue(record.isFallingBehind.value, "50 s after the last long wait it is still behind")
        record.noteSentence(waitMs = 0, atMs = 81_000)
        assertFalse(record.isFallingBehind.value, "61 s after the last long wait it keeps up")
    }

    @Test
    fun `a new session starts out keeping up`() {
        repeat(3) { i -> record.noteSentence(waitMs = 9_000, atMs = i * 1_000L) }
        record.reset()
        assertFalse(record.isFallingBehind.value)
    }
}
