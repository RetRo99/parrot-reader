@file:OptIn(ExperimentalAtomicApi::class)

package com.retro99.reader.ui.tts

import com.retro99.g2p.KokoroG2p
import com.retro99.g2p.KokoroTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import platform.posix.usleep
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IosKokoroSynthesizerTest {

    /** A Kokoro model stand-in: records the speed input and answers four samples. */
    private class FakeSession : OnnxSession {
        override val metadata = mapOf("sample_rate" to "24000", "n_speakers" to "28", "style_dim" to "510,1,4")
        val speeds = mutableListOf<Float>()
        var error: String? = null
        var blockUntilReleased = false
        val started = CompletableDeferred<Unit>()
        val terminated = CompletableDeferred<Unit>()
        val released = AtomicInt(0)
        var closed = false

        override fun run(inputs: List<OnnxTensorData>): OnnxTensorData.Floats {
            val speed = (inputs[2] as OnnxTensorData.Floats).data.single()
            if (blockUntilReleased && speed != WARMUP_SPEED_MARK) {
                started.complete(Unit)
                var waited = 0
                while (released.load() == 0 && waited++ < 5_000) usleep(1_000u)
            }
            error?.let { throw IllegalStateException(it) }
            speeds += speed
            return OnnxTensorData.Floats(floatArrayOf(0.5f, -0.25f, 0f, 1f), longArrayOf(1, 4))
        }

        override fun terminate() {
            released.store(1)
            terminated.complete(Unit)
        }

        override fun close() {
            closed = true
        }
    }

    private val g2pLoads = mutableListOf<Boolean>()
    private val opened = mutableListOf<String>()

    private fun engine(session: FakeSession): (String) -> KokoroOnnx = { dir ->
        opened += dir
        KokoroOnnx(
            session = session,
            voicesBin = ByteArray(28 * 510 * 4 * 4),
            tokens = KokoroTokens("  16\nh 50\nə 83\nl 54\nˈ 156\nO 31\na 43\n. 4\n"),
            loadG2p = { british ->
                g2pLoads += british
                KokoroG2p("hello h ə l ˈ O\na ə\n", "", null, null, british)
            },
        )
    }

    @Test
    fun synthesizesWithTheVoiceAccentAndClampedSpeed() = runBlocking {
        val session = FakeSession()
        val synthesizer = IosKokoroSynthesizer(engine(session))
        synthesizer.load("/pack")
        assertEquals(listOf(false), g2pLoads, "the warm-up loads the American front end")

        val audio = synthesizer.synthesize("Hello.", "kokoro:21", 9f)
        assertEquals(24_000, audio.sampleRate)
        assertContentEquals(floatArrayOf(0.5f, -0.25f, 0f, 1f), audio.samples)
        assertEquals(TtsSpeechRate.MAX, session.speeds.last())
        assertEquals(listOf(false, true), g2pLoads, "a UK voice reads with the British front end")

        synthesizer.synthesize("Hello.", null, 1f)
        assertEquals(1f, session.speeds.last())
        synthesizer.load("/pack")
        assertEquals(listOf("/pack"), opened)
    }

    @Test
    fun coldPlaybackStartsWithTheRequestedSentenceAndAccent() = runBlocking {
        val session = FakeSession()
        val synthesizer = IosKokoroSynthesizer(engine(session))

        synthesizer.load("/pack", warmUp = false)
        assertTrue(session.speeds.isEmpty())
        val audio = synthesizer.synthesize("Hello.", "kokoro:21", 1.5f)

        assertEquals(listOf(1.5f), session.speeds)
        assertEquals(listOf(true), g2pLoads)
        assertContentEquals(floatArrayOf(0.5f, -0.25f, 0f, 1f), audio.samples)
    }

    @Test
    fun cancellingColdLoadClosesKokoroBeforeTheNextRequest() = runBlocking {
        val abandoned = FakeSession()
        val next = FakeSession()
        lateinit var request: Deferred<Unit>
        val synthesizer = IosKokoroSynthesizer(openEngine = { pack ->
            if (opened.isEmpty()) engine(abandoned)(pack).also { request.cancel() } else engine(next)(pack)
        })

        request = async(start = CoroutineStart.LAZY) { synthesizer.load("/pack", warmUp = false) }
        assertFailsWith<CancellationException> { request.await() }
        assertTrue(abandoned.closed, "the completed model open belongs to the cancelled request")
        assertFalse(synthesizer.isReady())
        assertTrue(abandoned.speeds.isEmpty())

        synthesizer.load("/pack", warmUp = false)
        assertContentEquals(floatArrayOf(0.5f, -0.25f, 0f, 1f), synthesizer.synthesize("Hello.", null, 1f).samples)
        synthesizer.release()
    }

    @Test
    fun loadErrorPropagates() = runBlocking {
        val synthesizer = IosKokoroSynthesizer({ throw IllegalStateException("model.int8.onnx missing") })
        val error = assertFailsWith<KokoroSynthesisException> { synthesizer.load("/pack") }
        assertTrue(error.message!!.contains("model.int8.onnx missing"))
        assertFalse(synthesizer.isReady())
    }

    @Test
    fun synthesisErrorPropagates() = runBlocking {
        val session = FakeSession()
        val synthesizer = IosKokoroSynthesizer(engine(session))
        synthesizer.load("/pack")
        session.error = "onnxruntime: bad input"
        val error = assertFailsWith<KokoroSynthesisException> { synthesizer.synthesize("Hello.", null, 1f) }
        assertEquals("onnxruntime: bad input", error.message)
    }

    @Test
    fun synthesisBeforeLoadIsAnError() = runBlocking {
        assertFailsWith<KokoroSynthesisException> {
            IosKokoroSynthesizer(engine(FakeSession())).synthesize("Hello.", null, 1f)
        }
        Unit
    }

    @Test
    fun cancellationStopsTheSynthesisAndReleaseClosesTheSession() = runBlocking {
        val session = FakeSession()
        val synthesizer = IosKokoroSynthesizer(engine(session), Dispatchers.Default)
        synthesizer.load("/pack")
        session.blockUntilReleased = true
        val request = async(Dispatchers.Default) { synthesizer.synthesize("Hello.", null, 1.5f) }
        withTimeout(5_000) { session.started.await() }
        request.cancel()
        try {
            withTimeout(1_000) { session.terminated.await() }
        } finally {
            session.released.store(1)
        }
        assertFailsWith<CancellationException> { request.await() }
        withTimeout(5_000) { synthesizer.release() }
        assertTrue(session.closed)
        assertFalse(synthesizer.isReady())
    }

    @Test
    fun stopEndsSynthesisInProgress() = runBlocking {
        val session = FakeSession()
        val synthesizer = IosKokoroSynthesizer(engine(session), Dispatchers.Default)
        synthesizer.load("/pack")
        session.blockUntilReleased = true
        val request = async(Dispatchers.Default) { runCatching { synthesizer.synthesize("Hello.", null, 1.5f) } }
        withTimeout(5_000) { session.started.await() }
        synthesizer.stop()
        session.released.store(1)
        assertTrue(request.await().exceptionOrNull() is CancellationException)
    }

    private companion object {
        // The warm-up runs at speed 1; the blocking tests synthesize at another speed.
        const val WARMUP_SPEED_MARK = 1f
    }
}
