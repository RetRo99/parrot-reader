package com.retro99.reader.ui.tts

import com.retro99.g2p.KokoroG2p
import com.retro99.g2p.KokoroTokens
import okio.Path.Companion.toOkioPath
import org.junit.Assume.assumeTrue
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The real packs on the desktop onnxruntime. Skipped unless the packs are in
 * ~/.cache/parrot-tts-pack/{kokoro,supertonic} (the published pack files, as the app
 * installs them) and lib/g2p's data in ~/.cache/parrot-g2p/v1 (tools/g2p/fetch_data.py).
 */
class NeuralPackSynthesisTest {

    private val home = File(System.getProperty("user.home"))
    private val kokoroDir = File(home, ".cache/parrot-tts-pack/kokoro")
    private val supertonicDir = File(home, ".cache/parrot-tts-pack/supertonic")
    private val g2pDir = File(home, ".cache/parrot-g2p/v1")

    private fun assertSpeech(samples: FloatArray?, sampleRate: Int, label: String) {
        val seconds = (samples?.size ?: 0) / sampleRate.toFloat()
        assertTrue(seconds in 0.8f..6f, "$label: $seconds s of audio")
        assertTrue(samples!!.maxOf { abs(it) } > 0.05f, "$label: silent")
    }

    @Test
    fun `Kokoro reads a sentence in an American and a British voice`() {
        assumeTrue(File(kokoroDir, "model.int8.onnx").isFile && File(g2pDir, "g2p_en.bin").isFile)
        val kokoro = KokoroOnnx(
            session = openOnnxSession(File(kokoroDir, "model.int8.onnx").path, numThreads = 4),
            voicesBin = File(kokoroDir, "voices.bin").readBytes(),
            tokens = KokoroTokens(File(kokoroDir, "tokens.txt").readText()),
            loadG2p = { british -> KokoroG2p.load(g2pDir.toOkioPath(), british) },
        )
        kokoro.use {
            assertEquals(24_000, kokoro.sampleRate)
            val text = "Mr. Darcy walked 3 miles to Pemberley in 1813."
            assertSpeech(kokoro.generate(text, speakerId = 3, speed = 1f, british = false), 24_000, "Heart")
            assertSpeech(kokoro.generate(text, speakerId = 21, speed = 1f, british = true), 24_000, "Emma")
            val slow = kokoro.generate(text, 3, 1f, false)!!.size
            val fast = kokoro.generate(text, 3, 1.5f, false)!!.size
            assertTrue(fast < slow * 0.85f, "speed 1.5 gave $fast samples against $slow")
            // Near-empty sentences (a stray ">" on the S24, 2026-10-16) get silence, never no audio.
            for (text in listOf(">", "...", "!?", "“", "\"", "😀", "* * *")) {
                val audio = kokoro.generate(text, 3, 1f, false)!!
                assertTrue(audio.isNotEmpty() && audio.all { it == 0f }, "'$text' gave ${audio.size} samples")
            }
            assertSpeech(kokoro.generate("1813.", 3, 1f, false), 24_000, "digits")
        }
    }

    @Test
    fun `Kokoro does not stop on text that leaves only a punctuation token or none`() {
        assumeTrue(File(kokoroDir, "model.int8.onnx").isFile && File(g2pDir, "g2p_en.bin").isFile)
        KokoroOnnx(
            session = openOnnxSession(File(kokoroDir, "model.int8.onnx").path, numThreads = 4),
            voicesBin = File(kokoroDir, "voices.bin").readBytes(),
            tokens = KokoroTokens(File(kokoroDir, "tokens.txt").readText()),
            loadG2p = { british -> KokoroG2p.load(g2pDir.toOkioPath(), british) },
        ).use { kokoro ->
            for (text in listOf("\u7B2C\u4E00\u7AE0\u3002", "\u7B2C\u4E00\u7AE0", "\u7B2C\u4E00\u7AE0.", "\u7B2C\u4E00\u7AE0!?", "x.")) {
                val audio = kokoro.generate(text, 3, 1f, false)
                assertTrue(audio != null && audio.isNotEmpty(), "'$text' gave no audio")
            }
        }
    }

    @Test
    fun `Supertonic reads a sentence`() {
        assumeTrue(File(supertonicDir, "vocoder.int8.onnx").isFile)
        fun session(name: String) = openOnnxSession(File(supertonicDir, name).path, numThreads = 4)
        SupertonicOnnx(
            durationPredictor = session("duration_predictor.int8.onnx"),
            textEncoder = session("text_encoder.int8.onnx"),
            vectorEstimator = session("vector_estimator.int8.onnx"),
            vocoder = session("vocoder.int8.onnx"),
            ttsJson = File(supertonicDir, "tts.json").readText(),
            unicodeIndexer = File(supertonicDir, "unicode_indexer.bin").readBytes(),
            voiceStyle = File(supertonicDir, "voice.bin").readBytes(),
        ).use { supertonic ->
            assertEquals(10, supertonic.numSpeakers)
            val audio = supertonic.generate("Mr. Darcy walked three miles to Pemberley.", 5, 1f, steps = 8)
            assertSpeech(audio, supertonic.sampleRate, "M1")
        }
    }
}
