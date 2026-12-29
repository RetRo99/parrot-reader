package com.retro99.reader.ui.tts

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The 63 MB artur model must never be left open without an owner when a load is cancelled (round 2 review). */
class PiperEngineHolderTest {

    private class FakeSession(val gate: CountDownLatch? = null, val entered: CountDownLatch? = null) : OnnxSession {
        override val metadata: Map<String, String> = emptyMap()
        @Volatile var closed = false
        override fun run(inputs: List<OnnxTensorData>): OnnxTensorData.Floats {
            entered?.countDown()
            gate?.await(10, TimeUnit.SECONDS)
            return OnnxTensorData.Floats(FloatArray(100) { 0.5f }, longArrayOf(1, 100))
        }
        override fun close() { closed = true }
    }

    private val voiceJson = """
        {"audio": {"sample_rate": 22050},
         "phoneme_id_map": {"_": [0], "^": [1], "${'$'}": [2], " ": [3], "a": [14], "j": [20], "ɛ": [30], ".": [10]}}
    """.trimIndent()

    private val sessions = mutableListOf<FakeSession>()

    /** Every opened session is either the stored engine's or closed. */
    private fun assertNoLeak(holder: PiperEngineHolder, stored: FakeSession?) {
        val leaked = sessions.filter { !it.closed && it !== stored }
        assertTrue(leaked.isEmpty(), "leaked ${leaked.size} open session(s), engine stored: ${holder.engine != null}")
    }

    @Test
    fun `a load cancelled during the warm-up leaves one stored session and the retry reuses it`() = runBlocking {
        val gate = CountDownLatch(1)
        val entered = CountDownLatch(1)
        val holder = PiperEngineHolder { FakeSession(gate, entered).also(sessions::add) }

        val load = launch(Dispatchers.Default) { holder.load("m") { voiceJson } }
        withContext(Dispatchers.IO) { entered.await(10, TimeUnit.SECONDS) }
        load.cancel()
        gate.countDown()
        load.join()

        val retried = holder.load("m") { voiceJson }
        assertEquals(1, sessions.size, "a second session was opened")
        assertSame(retried, holder.engine)
        assertNoLeak(holder, sessions.single())
    }

    @Test
    fun `a load cancelled while the model opens leaves no open session without an owner`() = runBlocking {
        val gate = CountDownLatch(1)
        val entered = CountDownLatch(1)
        val holder = PiperEngineHolder {
            entered.countDown()
            gate.await(10, TimeUnit.SECONDS)
            FakeSession().also(sessions::add)
        }

        val load = launch(Dispatchers.Default) { holder.load("m") { voiceJson } }
        withContext(Dispatchers.IO) { entered.await(10, TimeUnit.SECONDS) }
        load.cancel()
        gate.countDown()
        load.join()

        holder.load("m") { voiceJson }
        assertEquals(1, sessions.size)
        assertNoLeak(holder, sessions.single())
    }

    @Test
    fun `two loads at once open one session`() = runBlocking {
        val holder = PiperEngineHolder { FakeSession().also(sessions::add) }
        val a = async(Dispatchers.Default) { holder.load("m") { voiceJson } }
        val b = async(Dispatchers.Default) { holder.load("m") { voiceJson } }
        assertSame(a.await(), b.await())
        assertEquals(1, sessions.size)
    }

    @Test
    fun `cold playback uses the first inference for its sentence`() = runBlocking {
        val entered = CountDownLatch(1)
        val holder = PiperEngineHolder { FakeSession(entered = entered).also(sessions::add) }
        try {
            val engine = holder.load("m", warmUp = false) { voiceJson }
            assertEquals(1L, entered.count)

            assertTrue(engine.generate("a", 1f)!!.isNotEmpty())
            assertEquals(0L, entered.count)
        } finally {
            holder.close()
        }
    }

    @Test
    fun `a voice file that cannot be read closes the session`() = runBlocking {
        val holder = PiperEngineHolder { FakeSession().also(sessions::add) }
        assertFailsWith<IllegalStateException> { holder.load("m") { error("no json") } }
        assertNull(holder.engine)
        assertNoLeak(holder, null)
    }

    @Test
    fun `close releases the stored session`() = runBlocking {
        val holder = PiperEngineHolder { FakeSession().also(sessions::add) }
        holder.load("m") { voiceJson }
        holder.close()
        assertNull(holder.engine)
        assertNoLeak(holder, null)
    }
}
