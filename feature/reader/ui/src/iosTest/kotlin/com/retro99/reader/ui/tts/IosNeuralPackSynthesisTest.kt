@file:OptIn(ExperimentalForeignApi::class)

package com.retro99.reader.ui.tts

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import okio.FileSystem
import okio.Path.Companion.toPath
import platform.posix.getenv
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The real packs on onnxruntime's C API, as Android's NeuralPackSynthesisTest: from the Mac's
 * ~/.cache/parrot-tts-pack (models) and ~/.cache/parrot-g2p/v1 (front end), never committed.
 * Passes without running when they are not there.
 */
class IosNeuralPackSynthesisTest {

    private val home = getenv("SIMULATOR_HOST_HOME")?.toKString()?.toPath()
    private val fs = FileSystem.SYSTEM

    @Test
    fun kokoroSpeaksASentence() {
        val kokoro = home?.resolve(".cache/parrot-tts-pack/kokoro") ?: return
        val g2p = home.resolve(".cache/parrot-g2p/v1")
        if (!fs.exists(kokoro / "model.int8.onnx") || !fs.exists(g2p / "g2p_en.bin")) return println("skipped: no Kokoro pack")
        val session = openOnnxSession((kokoro / "model.int8.onnx").toString(), numThreads = 4)
        assertEquals("24000", session.metadata["sample_rate"])
        KokoroOnnx(
            session = session,
            voicesBin = fs.read(kokoro / "voices.bin") { readByteArray() },
            tokens = com.retro99.g2p.KokoroTokens(fs.read(kokoro / "tokens.txt") { readUtf8() }),
            loadG2p = { british -> com.retro99.g2p.KokoroG2p.load(g2p, british) },
        ).use { engine ->
            val audio = engine.generate("Hello from the parrot.", KOKORO_DEFAULT_SPEAKER_ID, 1f, british = false)!!
            val seconds = audio.size.toDouble() / engine.sampleRate
            assertTrue(seconds in 0.8..4.0, "duration $seconds s")
            assertTrue(audio.maxOf { abs(it) } > 0.05f, "audible")
        }
    }

    @Test
    fun supertonicSpeaksASentence() {
        val dir = home?.resolve(".cache/parrot-tts-pack/supertonic") ?: return
        if (!fs.exists(dir / "vocoder.int8.onnx")) return println("skipped: no Supertonic pack")
        openSupertonicOnnx(dir).use { engine ->
            val audio = engine.generate("Hello from the parrot.", 0, 1f, steps = 8)!!
            val seconds = audio.size.toDouble() / engine.sampleRate
            assertTrue(seconds in 0.8..4.0, "duration $seconds s")
            assertTrue(audio.maxOf { abs(it) } > 0.05f, "audible")
        }
    }

    @Test
    fun aMissingModelIsAnErrorNotACrash() {
        val error = assertFailsWith<IllegalStateException> { openOnnxSession("/nonexistent/model.onnx", 1) }
        assertTrue(error.message!!.startsWith("onnxruntime:"), error.message)
    }
}
