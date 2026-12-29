package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PiperOnnxTest {

    private class FakeSession(private val samplesPerRun: Int = 100) : OnnxSession {
        override val metadata: Map<String, String> = emptyMap()
        val calls = mutableListOf<List<OnnxTensorData>>()
        val outputs = mutableListOf<FloatArray>()
        override fun run(inputs: List<OnnxTensorData>): OnnxTensorData.Floats {
            calls += inputs
            val samples = FloatArray(samplesPerRun) { 0.5f }.also(outputs::add)
            return OnnxTensorData.Floats(samples, longArrayOf(1, samplesPerRun.toLong()))
        }
        override fun close() {}
    }

    // Ids: ^ 1, _ 0, $ 2, space 3, then the phonemes our rules give for "a" and "je" (a, j, ɛ).
    private val voiceJson = """
        {"audio": {"sample_rate": 22050},
         "inference": {"noise_scale": 0.667, "length_scale": 1, "noise_w": 0.8},
         "phoneme_id_map": {"_": [0], "^": [1], "${'$'}": [2], " ": [3], "a": [14], "j": [20], "ɛ": [30], ".": [10]}}
    """.trimIndent()

    private fun longs(tensor: OnnxTensorData) = (tensor as OnnxTensorData.Longs).data
    private fun floats(tensor: OnnxTensorData) = (tensor as OnnxTensorData.Floats).data

    @Test
    fun `the model gets the ids the length and the three scales in its input order`() {
        val session = FakeSession()
        val piper = PiperOnnx(session, voiceJson)
        assertEquals(22_050, piper.sampleRate)
        assertNotNull(piper.generate("a", speed = 1f))
        val inputs = session.calls.single()
        assertContentEquals(longArrayOf(1, 0, 14, 0, 2), longs(inputs[0]))
        assertContentEquals(longArrayOf(1, 5), inputs[0].shape)
        assertContentEquals(longArrayOf(5), longs(inputs[1]))
        assertContentEquals(floatArrayOf(0.667f, 1f, 0.8f), floats(inputs[2]))
    }

    @Test
    fun `a faster speed shortens the length scale`() {
        val session = FakeSession()
        PiperOnnx(session, voiceJson).generate("a", speed = 2f)
        assertEquals(0.5f, floats(session.calls.single()[2])[1])
    }

    @Test
    fun `a single sentence keeps its samples without joining`() {
        val session = FakeSession()
        val audio = PiperOnnx(session, voiceJson).generate("a.", speed = 1f)
        assertSame(session.outputs.single(), audio)
    }

    @Test
    fun `every sentence is its own run and the audio is joined`() {
        val session = FakeSession(samplesPerRun = 100)
        val audio = PiperOnnx(session, voiceJson).generate("a. a. a.", speed = 1f)
        assertEquals(3, session.calls.size)
        assertEquals(300, assertNotNull(audio).size)
    }

    @Test
    fun `a cancelled generation gives null and runs no more pieces`() {
        val session = FakeSession()
        var asked = 0
        assertNull(PiperOnnx(session, voiceJson).generate("a. a. a.", 1f) { ++asked > 3 })
        assertTrue(session.calls.size < 3)
    }

    @Test
    fun `text with nothing to say is a short silence and the model is not run`() {
        val session = FakeSession()
        val audio = assertNotNull(PiperOnnx(session, voiceJson).generate(">", 1f))
        assertEquals(0, session.calls.size)
        assertEquals(nothingToSaySilence(22_050).size, audio.size)
    }

    @Test
    fun `a missing inference block falls back to the defaults of the voice`() {
        val session = FakeSession()
        PiperOnnx(session, """{"phoneme_id_map": {"_": [0], "^": [1], "${'$'}": [2], "a": [14]}}""").generate("a", 1f)
        assertContentEquals(floatArrayOf(0.667f, 1f, 0.8f), floats(session.calls.single()[2]))
    }

    @Test
    fun `phoneme pieces are cut after a sentence end and a long one at a space`() {
        assertEquals(listOf("ab.", "cd!"), phonemePieces("ab. cd!"))
        assertEquals(listOf("ab cd", "ef gh"), phonemePieces("ab cd ef gh", limit = 6))
        assertEquals(emptyList(), phonemePieces(". ?"))
        assertEquals(listOf("a.b"), phonemePieces("a.b"))
    }
}
