package com.retro99.reader.ui.tts

import com.retro99.g2p.KokoroG2p
import com.retro99.g2p.KokoroTokens
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import okio.FileHandle

class KokoroOnnxTest {

    @Test
    fun `a single generated piece keeps its samples and needs no join`() {
        val samples = floatArrayOf(0.25f, -0.5f)
        assertSame(samples, joinPcm(listOf(samples), gapSamples = 3))
    }

    @Test
    fun `joined pieces keep their samples and add only the requested gap`() {
        val first = floatArrayOf(0.25f, -0.5f)
        val second = floatArrayOf(0.75f)
        assertContentEquals(floatArrayOf(0.25f, -0.5f, 0f, 0f, 0.75f), joinPcm(listOf(first, second), 2))
        assertContentEquals(floatArrayOf(), joinPcm(emptyList(), 2))
    }

    @Test
    fun `audio with any NaN or nothing above one 16-bit step is not playable`() {
        assertTrue(isPlayableAudio(floatArrayOf(0f, 0.2f, -0.1f)))
        assertTrue(isPlayableAudio(floatArrayOf(0f, -1f / 32767f)))
        assertEquals(false, isPlayableAudio(floatArrayOf(0.2f, Float.NaN, 0.1f)))
        assertEquals(false, isPlayableAudio(FloatArray(100)))
        assertEquals(false, isPlayableAudio(floatArrayOf(0.00001f, -0.00001f)))
        assertEquals(false, isPlayableAudio(FloatArray(0)))
    }

    /** Records every call; answers with [answers] while they last, then [samplesPerRun] samples of 0.5. */
    private class FakeSession(
        override val metadata: Map<String, String>,
        private val samplesPerRun: Int = 100,
        answers: List<FloatArray> = emptyList(),
    ) : OnnxSession {
        private val answers = ArrayDeque(answers)
        val calls = mutableListOf<List<OnnxTensorData>>()
        var closed = false
        override fun run(inputs: List<OnnxTensorData>): OnnxTensorData.Floats {
            calls += inputs
            answers.removeFirstOrNull()?.let { return OnnxTensorData.Floats(it, longArrayOf(1, it.size.toLong())) }
            return OnnxTensorData.Floats(FloatArray(samplesPerRun) { 0.5f }, longArrayOf(1, samplesPerRun.toLong()))
        }
        override fun close() {
            closed = true
        }
    }

    private val nan = FloatArray(100) { Float.NaN }

    @Test
    fun `a NaN run is run again and good audio goes on`() {
        val session = FakeSession(metadata, answers = listOf(nan, FloatArray(100)))
        val audio = KokoroOnnx(session, voicesBin, tokens, ::g2p).generate("hello", 0, 1f, british = false)
        assertEquals(3, session.calls.size)
        assertTrue(isPlayableAudio(checkNotNull(audio)))
    }

    @Test
    fun `audio that stays NaN fails after three runs and gives no silence`() {
        val session = FakeSession(metadata, answers = List(5) { nan })
        val kokoro = KokoroOnnx(session, voicesBin, tokens, ::g2p)
        assertFailsWith<IllegalStateException> { kokoro.generate("hello", 0, 1f, british = false) }
        assertEquals(MODEL_RUNS_PER_PIECE, session.calls.size)
    }

    @Test
    fun `nothing to say stays short silence without a model run`() {
        val session = FakeSession(metadata, answers = listOf(nan))
        val audio = KokoroOnnx(session, voicesBin, tokens, ::g2p).generate(">", 0, 1f, british = false)
        assertEquals(0, session.calls.size)
        assertContentEquals(FloatArray((NOTHING_TO_SAY_SILENCE_SECONDS * 24_000).toInt()), audio)
    }

    private val metadata = mapOf("sample_rate" to "24000", "n_speakers" to "3", "style_dim" to "510,1,4")

    // Each style row holds speaker * 1000 + row, so the test can see which row was taken.
    private val voicesBin: ByteArray = run {
        val floats = FloatArray(3 * 510 * 4) { i -> ((i / 4 / 510) * 1000 + (i / 4) % 510).toFloat() }
        ByteArray(floats.size * 4).also { bytes ->
            floats.forEachIndexed { i, f ->
                val bits = f.toRawBits()
                for (b in 0 until 4) bytes[i * 4 + b] = (bits shr (8 * b)).toByte()
            }
        }
    }

    private val tokens = KokoroTokens("  16\nh 50\nə 83\nl 54\nˈ 156\nO 31\nw 65\nɜ 87\nɹ 123\nd 46\n. 4\n")
    private val loads = mutableListOf<Boolean>()
    private fun g2p(british: Boolean): KokoroG2p {
        loads += british
        return KokoroG2p("hello h ə l ˈ O\nworld w ˈ ɜ ɹ l d\n", "", null, null, british)
    }

    @Test
    fun `token ids get a 0 at each end and the style row matches speaker and length`() {
        val session = FakeSession(metadata)
        val kokoro = KokoroOnnx(session, voicesBin, tokens, ::g2p)

        val audio = kokoro.generate("Hello world.", speakerId = 2, speed = 1.25f, british = false)

        val ids = kokoro.tokenIds("Hello world.", british = false)
        assertTrue(ids.isNotEmpty())
        val (x, style, speed) = session.calls.single()
        x as OnnxTensorData.Longs
        assertContentEquals(longArrayOf(0) + ids.map { it.toLong() } + longArrayOf(0), x.data)
        assertContentEquals(longArrayOf(1, ids.size + 2L), x.shape)
        style as OnnxTensorData.Floats
        assertContentEquals(FloatArray(4) { 2000f + ids.size }, style.data)
        assertContentEquals(longArrayOf(1, 4), style.shape)
        assertContentEquals(floatArrayOf(1.25f), (speed as OnnxTensorData.Floats).data)
        assertEquals(100, audio?.size)
        assertEquals(24_000, kokoro.sampleRate)
    }

    @Test
    fun `file backed styles select the same row for each speaker and token length`() {
        val file = StyleFile(voicesBin)
        val memorySession = FakeSession(metadata)
        val fileSession = FakeSession(metadata)
        KokoroOnnx(memorySession, voicesBin, tokens, ::g2p).use { memory ->
            KokoroOnnx.withStyleFile(fileSession, file, tokens, ::g2p).use { disk ->
                assertTrue(file.reads.isEmpty())
                for ((speaker, text) in listOf(2 to "Hello world.", 0 to "Hello.", 1 to "World.")) {
                    assertContentEquals(memory.generate(text, speaker, 1f, false), disk.generate(text, speaker, 1f, false))
                    val memoryStyle = memorySession.calls.last()[1] as OnnxTensorData.Floats
                    val diskStyle = fileSession.calls.last()[1] as OnnxTensorData.Floats
                    assertContentEquals(memoryStyle.data.map(Float::toRawBits), diskStyle.data.map(Float::toRawBits))
                    val tokens = memory.tokenIds(text, british = false).size
                    assertEquals((speaker * 510 + tokens) * 16L to 16, file.reads.last())
                }
            }
        }
        assertEquals(3, file.reads.size)
        assertTrue(fileSession.closed)
        assertFailsWith<IllegalStateException> { file.size() }
    }

    @Test
    fun `a rejected style table closes its file`() {
        val file = StyleFile(ByteArray(4))
        assertFailsWith<IllegalArgumentException> { KokoroOnnx.withStyleFile(FakeSession(metadata), file, tokens, ::g2p) }
        assertFailsWith<IllegalStateException> { file.size() }
    }

    private class StyleFile(private val bytes: ByteArray) : FileHandle(false) {
        val reads = mutableListOf<Pair<Long, Int>>()

        override fun protectedRead(fileOffset: Long, array: ByteArray, arrayOffset: Int, byteCount: Int): Int {
            reads += fileOffset to byteCount
            val start = fileOffset.toInt()
            bytes.copyInto(array, arrayOffset, start, start + byteCount)
            return byteCount
        }

        override fun protectedSize(): Long = bytes.size.toLong()
        override fun protectedClose() = Unit
        override fun protectedWrite(fileOffset: Long, array: ByteArray, arrayOffset: Int, byteCount: Int) = error("Read only")
        override fun protectedResize(size: Long) = error("Read only")
        override fun protectedFlush() = Unit
    }

    @Test
    fun `text longer than the style table is cut at spaces into pieces Kokoro can take`() {
        val session = FakeSession(metadata)
        val kokoro = KokoroOnnx(session, voicesBin, tokens, ::g2p)
        val text = List(120) { "hello world" }.joinToString(" ")

        val audio = kokoro.generate(text, speakerId = 0, speed = 1f, british = false)

        assertTrue(session.calls.size > 1, "one run for ${kokoro.tokenIds(text, false).size} tokens")
        session.calls.forEach { call ->
            val x = (call[0] as OnnxTensorData.Longs).data
            assertTrue(x.size <= 510)
            assertEquals(0L, x.first())
            assertEquals(0L, x.last())
            assertTrue(x[x.size - 2] == 16L || call === session.calls.last(), "cut after a space")
        }
        assertEquals(session.calls.size * 100, audio?.size)
    }

    @Test
    fun `an unknown speaker falls back to the first and a cancel between pieces returns null`() {
        val session = FakeSession(metadata)
        val kokoro = KokoroOnnx(session, voicesBin, tokens, ::g2p)

        kokoro.generate("hello", speakerId = 7, speed = 1f, british = false)
        val style = session.calls.single()[1] as OnnxTensorData.Floats
        assertTrue(style.data.all { it < 1000f })

        assertNull(kokoro.generate("hello", 0, 1f, british = false, isCancelled = { true }))
        kokoro.close()
        assertTrue(session.closed)
    }

    @Test
    fun `the asynchronous pipeline runs the same pieces and gives the same audio as generate`() = runTest {
        val text = List(120) { "hello world" }.joinToString(" ")
        val blocking = FakeSession(metadata)
        val expected = KokoroOnnx(blocking, voicesBin, tokens, ::g2p).generate(text, speakerId = 2, speed = 0.9f, british = false)
        // The browser's session answers later: generateAsync waits for each piece.
        val asked = mutableListOf<List<OnnxTensorData>>()
        val web = KokoroOnnx(FakeSession(metadata), voicesBin, tokens, ::g2p)

        val audio = web.generateAsync(text, speakerId = 2, speed = 0.9f, british = false) { inputs ->
            asked += inputs
            kotlinx.coroutines.yield()
            FloatArray(100) { 0.5f }
        }

        assertEquals(blocking.calls.size, asked.size)
        blocking.calls.zip(asked).forEach { (a, b) ->
            assertContentEquals((a[0] as OnnxTensorData.Longs).data, (b[0] as OnnxTensorData.Longs).data)
            assertContentEquals((a[1] as OnnxTensorData.Floats).data, (b[1] as OnnxTensorData.Floats).data)
            assertContentEquals((a[2] as OnnxTensorData.Floats).data, (b[2] as OnnxTensorData.Floats).data)
        }
        assertContentEquals(expected, audio)
    }

    @Test
    fun `the asynchronous pipeline keeps the short silence and runs nothing when there is nothing to say`() = runTest {
        val kokoro = KokoroOnnx(FakeSession(metadata), voicesBin, tokens, ::g2p)
        var runs = 0

        val audio = kokoro.generateAsync(">", speakerId = 0, speed = 1f, british = false) { runs++; FloatArray(1) }

        assertEquals(0, runs)
        assertEquals((NOTHING_TO_SAY_SILENCE_SECONDS * 24_000).toInt(), audio.size)
    }

    @Test
    fun `the front end loads once per accent and switches when the accent does`() {
        val kokoro = KokoroOnnx(FakeSession(metadata), voicesBin, tokens, ::g2p)

        kokoro.generate("hello", 0, 1f, british = false)
        kokoro.generate("world", 0, 1f, british = false)
        kokoro.generate("hello", 0, 1f, british = true)
        kokoro.generate("hello", 0, 1f, british = true)

        assertEquals(listOf(false, true), loads)
    }

    @Test
    fun `a sentence with nothing to say becomes a short silence without running the model`() {
        for (text in listOf(">", "!?", "...", "\u201C", "\"", "\uD83D\uDE00", "#*", "  ")) {
            val session = FakeSession(metadata)
            val kokoro = KokoroOnnx(session, voicesBin, tokens, ::g2p)

            val audio = kokoro.generate(text, speakerId = 0, speed = 1f, british = false)

            assertEquals((NOTHING_TO_SAY_SILENCE_SECONDS * 24_000).toInt(), audio?.size, "for '$text'")
            assertTrue(audio!!.all { it == 0f })
            assertTrue(session.calls.isEmpty(), "model ran for '$text'")
        }
    }

    @Test
    fun `digits still go to the model`() {
        val session = FakeSession(metadata)
        val kokoro = KokoroOnnx(session, voicesBin, tokens, ::g2p)

        val audio = kokoro.generate("hello 42", speakerId = 0, speed = 1f, british = false)

        assertEquals(1, session.calls.size)
        assertEquals(100, audio?.size)
    }

    @Test
    fun `chunks never exceed the limit even without a space to cut at`() {
        val ids = IntArray(1200) { 7 }
        val chunks = chunkIds(ids, limit = 508, spaceId = 16)
        assertEquals(listOf(508, 508, 184), chunks.map { it.size })
        assertEquals(emptyList(), chunkIds(IntArray(0), 508, 16))
    }

    @Test
    fun `pauses longer than 0_2 s shrink to a fifth while short ones stay`() {
        val rate = 1000
        val tone = FloatArray(100) { 0.5f }
        val audio = tone + FloatArray(1000) + tone + FloatArray(100) + tone

        val scaled = scaleSilence(audio, rate)

        assertEquals(100 + 200 + 100 + 100 + 100, scaled.size)
    }

    @Test
    fun `shortened pauses keep the same samples through both ends of a clip`() {
        val quiet = FloatArray(203) { (it % 9 - 4) * 0.001f }
        val first = floatArrayOf(0.5f, -0.5f)
        val second = floatArrayOf(-0.2f, 0.2f)
        val third = floatArrayOf(0.7f)
        val short = quiet.copyOf(199)
        val boundary = quiet.copyOf(200)
        val audio = quiet + first + boundary + second + short + third + quiet

        assertContentEquals(
            quiet.copyOf(40) + first + boundary.copyOf(40) + second + short + third + quiet.copyOf(40),
            scaleSilence(audio, sampleRate = 1_000),
        )
        assertContentEquals(first + boundary, scaleSilence(first + boundary, sampleRate = 1_000))
    }

    @Test
    fun `the WAV writer gives 16-bit mono PCM the silence trimmer can read`() {
        val dir = createTestDirectory("kokoro-wav")
        try {
            val file = dir / "s.wav"
            writePcm16Wav(file, floatArrayOf(0f, 1f, -1f, 2f, 0.5f), sampleRate = 24_000)

            val bytes = file.readBytes()
            assertEquals("RIFF", bytes.decodeToString(0, 4))
            assertEquals(44 + 10, bytes.size)
            assertContentEquals(24_000.littleEndianInt(), bytes.copyOfRange(24, 28))
            // 1 and 2 clip to 32767, -1 to -32767, 0.5 to 16383.
            assertContentEquals(
                byteArrayOf(0, 0, -1, 127, 1, -128, -1, 127, -1, 63),
                bytes.copyOfRange(44, 54),
            )
            assertEquals(file, trimWavSilence(file))
        } finally {
            dir.deleteTestTree()
        }
    }

    @Test
    fun `a long WAV keeps every sample and the same header across buffer boundaries`() {
        val values = floatArrayOf(0f, 0.125f, -0.5f, 1f, -1f, 2f, -2f, Float.NaN)
        val samples = FloatArray(10_003) { values[it % values.size] }
        val expected = pcm16WavHeader(44_100, samples.size * 2L)
        for (sample in samples) expected.writeShortLe((sample * 32767f).toInt().coerceIn(-32768, 32767))

        val actual = pcm16Wav(samples, 44_100)

        assertContentEquals(expected.readByteArray(), actual.readByteArray())
    }
}
