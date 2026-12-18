package com.retro99.reader.ui.tts

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class OneNeuralModelTest {

    /** A web voice's sessions as onnxruntime would hold them: [sessions] each while open. */
    private class FakeEngine(val sessions: Int, val live: IntArray) : OneNeuralModel.Engine {
        var isOpen = false
        var closeGate: CompletableDeferred<Unit>? = null

        suspend fun open(): Boolean {
            if (!isOpen) live[0] += sessions
            isOpen = true
            return true
        }

        override suspend fun close() {
            closeGate?.await()
            if (isOpen) live[0] -= sessions
            isOpen = false
        }
    }

    @Test
    fun `loading one engine closes the other first also when a sentence holds it`() = runTest {
        val live = intArrayOf(0)
        val models = OneNeuralModel()
        val supertonic = FakeEngine(4, live)
        val kokoro = FakeEngine(1, live)
        models.load(supertonic, supertonic::open)
        val sentence = CompletableDeferred<Unit>()
        launch { models.sentence { sentence.await() } } // Supertonic is making a sentence
        runCurrent()
        val preview = async { models.load(kokoro, kokoro::open) }
        runCurrent()
        assertEquals(4, live[0], "Kokoro waits for the sentence")
        assertFalse(models.isSettled, "a load is queued: what an engine says about itself is not trusted")
        sentence.complete(Unit)
        assertTrue(preview.await())
        assertEquals(1, live[0], "only Kokoro's session is live")
        assertFalse(supertonic.isOpen)
        assertTrue(models.isSettled)
    }

    @Test
    fun `closing whichever is loaded frees it`() = runTest {
        val live = intArrayOf(0)
        val models = OneNeuralModel()
        val supertonic = FakeEngine(4, live)
        models.load(supertonic, supertonic::open)
        models.closeAny()
        assertEquals(0, live[0])
    }

    @Test
    fun `a switch back while the close is queued is not settled until it is done`() = runTest {
        val live = intArrayOf(0)
        val models = OneNeuralModel()
        val kokoro = FakeEngine(1, live)
        val supertonic = FakeEngine(4, live)
        models.load(kokoro, kokoro::open)
        val sentence = CompletableDeferred<Unit>()
        launch { models.sentence { sentence.await() } }
        runCurrent()
        val toSupertonic = launch { models.load(supertonic, supertonic::open) }
        runCurrent()
        // Kokoro still says it is open, but a load that closes it is queued.
        assertTrue(kokoro.isOpen)
        assertFalse(models.isSettled)
        toSupertonic.cancel() // the reader switched back to Kokoro
        sentence.complete(Unit)
        advanceUntilIdle()
        assertTrue(models.isSettled)
        assertTrue(models.load(kokoro, kokoro::open))
        assertEquals(1, live[0])
    }

    @Test
    fun `a cancelled caller cannot stop a close half way`() = runTest {
        val live = intArrayOf(0)
        val models = OneNeuralModel()
        val supertonic = FakeEngine(4, live)
        val kokoro = FakeEngine(1, live)
        models.load(supertonic, supertonic::open)
        val gate = CompletableDeferred<Unit>().also { supertonic.closeGate = it }
        val switching = launch(start = CoroutineStart.UNDISPATCHED) { models.load(kokoro, kokoro::open) }
        switching.cancel()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(0, live[0], "Supertonic closed in full, Kokoro never opened")
        assertTrue(models.isSettled)
    }

    @Test
    fun `a cancelled delete still deletes the pack after closing`() = runTest {
        val live = intArrayOf(0)
        val models = OneNeuralModel()
        val supertonic = FakeEngine(4, live)
        models.load(supertonic, supertonic::open)
        val gate = CompletableDeferred<Unit>().also { supertonic.closeGate = it }
        var deleted = false
        val delete = launch(start = CoroutineStart.UNDISPATCHED) { models.remove(supertonic) { deleted = true; 145L } }
        delete.cancel()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(0, live[0])
        assertTrue(deleted, "the pack is gone too, not kept beside a closed engine")
    }
}
