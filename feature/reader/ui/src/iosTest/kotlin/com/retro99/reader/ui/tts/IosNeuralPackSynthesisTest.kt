@file:OptIn(ExperimentalForeignApi::class)

package com.retro99.reader.ui.tts

import com.retro99.g2p.KokoroTokens
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.FileSystem
import okio.ForwardingFileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.Source
import platform.posix.getenv
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.measureTime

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
    fun kokoroOpensThePublishedPackWithoutStreamingTheWholeStyleTable() {
        val directory = home?.resolve(".cache/parrot-tts-pack/kokoro") ?: return
        if (!fs.exists(directory / "model.int8.onnx")) return println("skipped: no Kokoro pack")
        val voices = directory / "voices.bin"
        val guarded = object : ForwardingFileSystem(fs) {
            override fun source(file: Path): Source {
                assertTrue(file != voices, "Kokoro should read a style row by offset")
                return super.source(file)
            }
        }
        val tokens = KokoroTokens(fs.read(directory / "tokens.txt") { readUtf8() })
        openKokoroOnnx(directory, guarded).use { engine ->
            assertTrue(isPlayableAudio(engine.run(tokens.ids("hələʊ."), KOKORO_DEFAULT_SPEAKER_ID, 1f)))
        }
    }

    @Test
    fun kokoroNativeRunCanBeTerminatedAndTheSessionReused() = runBlocking {
        val dir = home?.resolve(".cache/parrot-tts-pack/kokoro") ?: return@runBlocking
        if (!fs.exists(dir / "model.int8.onnx")) return@runBlocking println("skipped: no Kokoro pack")
        val session = openOnnxSession((dir / "model.int8.onnx").toString(), numThreads = 4)
        val tokens = KokoroTokens(fs.read(dir / "tokens.txt") { readUtf8() })
        KokoroOnnx(session, fs.read(dir / "voices.bin") { readByteArray() }, tokens, loadG2p = { error("raw token run") }).use { engine ->
            val short = tokens.ids("hələʊ.")
            val long = IntArray(420) { short[it % short.size] }
            val completeTime = measureTime { assertTrue(isPlayableAudio(engine.run(long, KOKORO_DEFAULT_SPEAKER_ID, 1f))) }
            val started = CompletableDeferred<Unit>()
            val pending = async(Dispatchers.Default) {
                started.complete(Unit)
                runCatching { engine.run(long, KOKORO_DEFAULT_SPEAKER_ID, 1f) }
            }
            started.await()
            delay(100)
            assertFalse(pending.isCompleted)
            val cancelTime = measureTime {
                engine.terminate()
                val error = assertIs<IllegalStateException>(withTimeout(5_000) { pending.await() }.exceptionOrNull())
                assertTrue(error.message.orEmpty().contains("terminate", ignoreCase = true), error.message)
            }
            assertTrue(isPlayableAudio(engine.run(short, KOKORO_DEFAULT_SPEAKER_ID, 1f)))
            println("Kokoro native inference completed in $completeTime and returned in $cancelTime after termination")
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
