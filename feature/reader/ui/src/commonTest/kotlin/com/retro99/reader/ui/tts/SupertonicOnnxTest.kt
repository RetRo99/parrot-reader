package com.retro99.reader.ui.tts

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class SupertonicOnnxTest {

    private class FakeSession(private val answer: (List<OnnxTensorData>) -> OnnxTensorData.Floats) : OnnxSession {
        override val metadata: Map<String, String> = emptyMap()
        val calls = mutableListOf<List<OnnxTensorData>>()
        override fun run(inputs: List<OnnxTensorData>): OnnxTensorData.Floats = answer(inputs).also { calls += inputs }
        override fun close() = Unit
    }

    private val ttsJson = """{"ae": {"sample_rate": 1000, "base_chunk_size": 10},
        "ttl": {"latent_dim": 2, "chunk_compress_factor": 3}}"""

    // Two speakers; ttl rows hold 10 + speaker, dp rows 20 + speaker.
    private val voiceBin: ByteArray = run {
        val dims = longArrayOf(2, 1, 3, 2, 1, 2)
        val floats = floatArrayOf(10f, 10f, 10f, 11f, 11f, 11f, 20f, 20f, 21f, 21f)
        val out = ByteArray(48 + floats.size * 4)
        dims.forEachIndexed { i, d -> for (b in 0 until 8) out[i * 8 + b] = (d shr (8 * b)).toByte() }
        floats.forEachIndexed { i, f ->
            val bits = f.toRawBits()
            for (b in 0 until 4) out[48 + i * 4 + b] = (bits shr (8 * b)).toByte()
        }
        out
    }

    // Every code point maps to itself + 1.
    private val indexer = ByteArray(65_536 * 4).also { bytes ->
        for (c in 0 until 65_536) {
            val v = c + 1
            for (b in 0 until 4) bytes[c * 4 + b] = (v shr (8 * b)).toByte()
        }
    }

    private val durationPredictor = FakeSession { OnnxTensorData.Floats(floatArrayOf(0.5f), longArrayOf(1)) }
    private val textEncoder = FakeSession { OnnxTensorData.Floats(FloatArray(8), longArrayOf(1, 8)) }
    private val vectorEstimator = FakeSession { inputs -> inputs[0] as OnnxTensorData.Floats }
    private val vocoder = FakeSession { OnnxTensorData.Floats(FloatArray(2000) { 0.1f }, longArrayOf(1, 2000)) }

    private fun supertonic() = SupertonicOnnx(
        durationPredictor, textEncoder, vectorEstimator, vocoder, ttsJson, indexer, voiceBin,
    )

    private fun seeded() = SupertonicOnnx(
        durationPredictor, textEncoder, vectorEstimator, vocoder, ttsJson, indexer, voiceBin, Random(7),
    )

    @Test
    fun generateAsyncGivesWhatGenerateGives() = runTest {
        val long = "One two three. ".repeat(40) // more than one piece, so the joining silence is covered too
        val expected = seeded().generate(long, speakerId = 1, speed = 1.25f, steps = 3)!!
        val callsBefore = vectorEstimator.calls.size
        var asked = 0
        val audio = seeded().generateAsync(long, speakerId = 1, speed = 1.25f, steps = 3, render = { _, _ -> null }) { session, inputs ->
            asked++
            session.run(inputs)
        }
        assertContentEquals(expected, audio)
        assertEquals(callsBefore * 2, vectorEstimator.calls.size, "the same model runs")
        assertTrue(asked > vectorEstimator.calls.size - callsBefore, "the other three models go through it too")
    }

    @Test
    fun generateAsyncCanDenoiseAndVocodeInOneRuntime() = runTest {
        val called = mutableListOf<OnnxSession>()
        val audio = seeded().generateAsync(
            "Hi",
            speakerId = 1,
            speed = 1.25f,
            steps = 8,
            render = { initial, steps ->
                assertEquals(8, steps)
                assertEquals(7, initial.size)
                assertContentEquals(longArrayOf(1, 6, 14), initial[0].shape)
                assertContentEquals(floatArrayOf(11f, 11f, 11f), initial[2].data)
                assertEquals(0f, initial[5].data.single())
                assertEquals(8f, initial[6].data.single())
                OnnxTensorData.Floats(FloatArray(800) { 0.25f }, longArrayOf(1, 800))
            },
        ) { session, inputs ->
            called += session
            session.run(inputs)
        }
        assertEquals(listOf<OnnxSession>(durationPredictor, textEncoder), called)
        assertContentEquals(FloatArray(400) { 0.25f }, audio)
    }

    @Test
    fun generateAsyncRetriesBadAudioThenFails() = runTest {
        val tts = supertonic()
        var vocoderRuns = 0
        val failure = assertFails {
            tts.generateAsync("Hello there.", speakerId = 0, speed = 1f, steps = 2) { session, inputs ->
                if (session === vocoder) {
                    vocoderRuns++
                    OnnxTensorData.Floats(FloatArray(2000) { Float.NaN }, longArrayOf(1, 2000))
                } else {
                    session.run(inputs)
                }
            }
        }
        assertTrue("NaN or silence" in failure.message.orEmpty())
        assertEquals(MODEL_RUNS_PER_PIECE, vocoderRuns)
    }

    @Test
    fun generateAsyncHasNothingToSayForPunctuation() = runTest {
        var asked = 0
        val audio = supertonic().generateAsync("...", speakerId = 0, speed = 1f, steps = 2) { session, inputs ->
            asked++
            session.run(inputs)
        }
        assertEquals(0, asked)
        assertTrue(audio.all { it == 0f } && audio.isNotEmpty())
    }

    @Test
    fun `the pipeline runs duration then encoder then every step and the vocoder and keeps the predicted length`() {
        val audio = supertonic().generate("Hi", speakerId = 1, speed = 1f, steps = 4)

        val textIds = (durationPredictor.calls.single()[0] as OnnxTensorData.Longs).data
        assertContentEquals("<en>Hi.</en>".map { it.code + 1L }.toLongArray(), textIds)
        assertContentEquals(floatArrayOf(21f, 21f), (durationPredictor.calls.single()[1] as OnnxTensorData.Floats).data)
        assertContentEquals(floatArrayOf(11f, 11f, 11f), (textEncoder.calls.single()[1] as OnnxTensorData.Floats).data)
        assertEquals(listOf(0f, 1f, 2f, 3f), vectorEstimator.calls.map { (it[5] as OnnxTensorData.Floats).data.single() })
        assertTrue(vectorEstimator.calls.all { (it[6] as OnnxTensorData.Floats).data.single() == 4f })
        val firstStep = vectorEstimator.calls.first()
        for (index in listOf(1, 2, 3, 4, 6)) {
            val key = (firstStep[index] as OnnxTensorData.Floats).stagingKey
            assertTrue(key != null)
            assertTrue(vectorEstimator.calls.all { (it[index] as OnnxTensorData.Floats).stagingKey === key })
        }
        assertTrue(vectorEstimator.calls.all { (it[0] as OnnxTensorData.Floats).stagingKey == null })
        assertTrue(vectorEstimator.calls.all { (it[5] as OnnxTensorData.Floats).stagingKey == null })
        // 0.5 s at 1000 Hz = 500 samples, 30 per latent frame -> 17 frames of 6 channels.
        assertContentEquals(longArrayOf(1, 6, 17), (vocoder.calls.single()[0] as OnnxTensorData.Floats).shape)
        assertEquals(500, audio?.size)
    }

    @Test
    fun `sentences using the same speaker share their immutable style rows`() {
        val voice = supertonic()
        voice.generate("Hello.", speakerId = 1, speed = 1f, steps = 2)
        voice.generate("Good morning.", speakerId = 0, speed = 1f, steps = 2)
        voice.generate("Good night.", speakerId = 1, speed = 1f, steps = 2)

        assertSame(durationPredictor.calls[0][1], durationPredictor.calls[2][1])
        assertSame(textEncoder.calls[0][1], textEncoder.calls[2][1])
        assertSame(textEncoder.calls[1][1], vectorEstimator.calls[2][2])
        assertContentEquals(floatArrayOf(10f, 10f, 10f), (textEncoder.calls[1][1] as OnnxTensorData.Floats).data)
        assertContentEquals(floatArrayOf(11f, 11f, 11f), (textEncoder.calls[2][1] as OnnxTensorData.Floats).data)
    }

    @Test
    fun `a sentence with nothing to say becomes a short silence without running the model`() {
        for (text in listOf(">", "!?", "...", "\u201C", "\"", "\uD83D\uDE00", "#*", "  ")) {
            val audio = supertonic().generate(text, speakerId = 0, speed = 1f, steps = 2)

            assertEquals((NOTHING_TO_SAY_SILENCE_SECONDS * 1000).toInt(), audio?.size, "for '$text'")
            assertTrue(audio!!.all { it == 0f })
        }
        assertTrue(durationPredictor.calls.isEmpty())
        assertEquals(500, supertonic().generate("42", speakerId = 0, speed = 1f, steps = 2)?.size)
    }

    @Test
    fun `speed shortens the predicted duration and a cancel between steps returns null`() {
        val fast = supertonic().generate("Hi", speakerId = 0, speed = 2f, steps = 2)
        assertEquals(250, fast?.size)

        var steps = 0
        val cancelled = supertonic().generate("Hi", 0, 1f, steps = 8, isCancelled = { steps++ >= 3 })
        assertNull(cancelled)
    }

    @Test
    fun `text clean-up follows sherpa-onnx`() {
        assertEquals("Hello - world, \"quoted\" it's.", preprocessSupertonicText("Hello — world , “quoted” it’s"))
        assertEquals("Wait!", preprocessSupertonicText("  Wait !  "))
        assertEquals("a at b.", preprocessSupertonicText("a @ b"))
        assertEquals("Smile.", preprocessSupertonicText("Smile 😀"))
        assertEquals("café", nfkd("café"))
    }

    @Test
    fun `long text is cut at spaces into pieces of at most the limit`() {
        val text = List(40) { "word" }.joinToString(" ")
        val chunks = chunkText(text, 50)
        assertTrue(chunks.all { it.length <= 50 })
        assertEquals(text, chunks.joinToString(" "))
        assertEquals(listOf("short"), chunkText("short", 50))
    }
}
