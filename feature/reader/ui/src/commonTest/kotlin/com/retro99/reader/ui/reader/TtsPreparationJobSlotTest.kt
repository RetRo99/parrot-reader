package com.retro99.reader.ui.reader

import kotlinx.coroutines.Job
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.fail

/**
 * RA-3 round 1 (Lenovo, 2026-10-18): a Supertonic download started by picking the voice sat on
 * "Finishing neural voice setup..." until a restart. The finished download selected the voice,
 * which started the next preparation, and the ending job then cleared it out of the slot.
 */
class TtsPreparationJobSlotTest {

    @Test
    fun `a job started while the last one ends stays in the slot`() {
        val slot = TtsPreparationJobSlot()
        val ending = Job()
        val next = Job()
        slot.job = ending

        slot.endIfCurrent(ending) { slot.job = next }

        assertSame(next, slot.job, "The preparation started by the end was dropped; its own end would never apply")
    }

    @Test
    fun `an end with nothing started frees the slot`() {
        val slot = TtsPreparationJobSlot()
        val ending = Job()
        slot.job = ending

        slot.endIfCurrent(ending) {}

        assertNull(slot.job)
    }

    @Test
    fun `a job that is no longer the slot's ends without touching it`() {
        val slot = TtsPreparationJobSlot()
        val current = Job()
        slot.job = current

        slot.endIfCurrent(Job()) { fail("A replaced job applied its end") }

        assertSame(current, slot.job)
    }
}
