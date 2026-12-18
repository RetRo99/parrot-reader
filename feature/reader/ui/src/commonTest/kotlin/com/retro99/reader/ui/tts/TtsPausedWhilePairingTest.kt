package com.retro99.reader.ui.tts

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** Pairing a book with its audiobook keeps the phone busy for an hour or more: the automatic chapter preparation waits for it. */
@OptIn(ExperimentalCoroutinesApi::class)
class TtsPausedWhilePairingTest {

    @Test
    fun `the pause holds while the phone is hot or a pairing runs`() = runTest {
        val hot = MutableStateFlow(false)
        val pairing = MutableStateFlow(false)
        val paused = pausedWhile(hot, pairing, backgroundScope)
        assertEquals(false, paused.value)
        pairing.value = true
        runCurrent()
        assertEquals(true, paused.value)
        hot.value = true
        pairing.value = false
        runCurrent()
        assertEquals(true, paused.value, "still hot")
        hot.value = false
        runCurrent()
        assertEquals(false, paused.value)
    }

    @Test
    fun `a pairing that is running starts no slice until it ends and then it runs`() = runTest {
        val hot = MutableStateFlow(false)
        val pairing = MutableStateFlow(true)
        val paused = pausedWhile(hot, pairing, backgroundScope)
        var slices = 0
        val ran = CompletableDeferred<Unit>()
        val result = async {
            runAutomaticSliceWhileCool(paused, deadlineMillis = 180_000, nowMs = { testScheduler.currentTime }) {
                slices++
                ran.complete(Unit)
                TtsAutomaticSliceResult.COMPLETE
            }
        }
        advanceTimeBy(60_000)
        assertEquals(0, slices)
        pairing.value = false
        runCurrent()
        assertEquals(TtsAutomaticSliceResult.COMPLETE, result.await())
        assertEquals(1, slices)
    }
}
