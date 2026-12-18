package com.retro99.reader.ui.tts

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * RA-3 (b): charging-time preparation pauses while the phone is moderately hot or worse and
 * goes on when it is back to light or none, so a night of preparing does not leave a hot phone.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TtsAutomaticThermalPauseTest {

    @Test
    fun `a hot phone starts nothing until it cools`() = runTest {
        val hot = MutableStateFlow(true)
        var slices = 0
        val result = async {
            runAutomaticSliceWhileCool(hot, deadlineMillis = 180_000, nowMs = { testScheduler.currentTime }) {
                slices++
                TtsAutomaticSliceResult.COMPLETE
            }
        }
        advanceTimeBy(60_000)
        assertEquals(0, slices, "nothing prepared while hot")
        hot.value = false
        runCurrent()
        assertEquals(TtsAutomaticSliceResult.COMPLETE, result.await())
        assertEquals(1, slices)
    }

    @Test
    fun `heat pauses a running slice and it goes on once cool`() = runTest {
        val hot = MutableStateFlow(false)
        var slices = 0
        val firstCancelled = CompletableDeferred<Unit>()
        val result = async {
            runAutomaticSliceWhileCool(hot, deadlineMillis = 180_000, nowMs = { testScheduler.currentTime }) {
                slices++
                if (slices == 1) {
                    try {
                        awaitCancellation()
                    } finally {
                        firstCancelled.complete(Unit)
                    }
                }
                TtsAutomaticSliceResult.OUT_OF_TIME
            }
        }
        advanceTimeBy(10_000)
        hot.value = true
        runCurrent()
        assertTrue(firstCancelled.isCompleted, "the slice stopped at moderate")
        advanceTimeBy(30_000)
        assertEquals(1, slices, "no new slice while hot")
        hot.value = false
        runCurrent()
        assertEquals(TtsAutomaticSliceResult.OUT_OF_TIME, result.await())
        assertEquals(2, slices, "preparation resumed when cool")
    }

    @Test
    fun `still hot at the deadline ends the slice so the next one checks again`() = runTest {
        val hot = MutableStateFlow(true)
        var slices = 0
        val result = runAutomaticSliceWhileCool(hot, deadlineMillis = 180_000, nowMs = { testScheduler.currentTime }) {
            slices++
            TtsAutomaticSliceResult.COMPLETE
        }
        assertEquals(TtsAutomaticSliceResult.OUT_OF_TIME, result)
        assertEquals(0, slices)
    }
}
