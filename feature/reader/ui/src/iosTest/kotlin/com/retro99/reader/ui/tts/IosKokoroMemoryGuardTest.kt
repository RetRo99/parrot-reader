package com.retro99.reader.ui.tts

import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.g2p.KokoroTokens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.use
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The memory guard in front of Kokoro's load: a refused or failed load is a recorded fallback, never a crash. */
class IosKokoroMemoryGuardTest {

    private val fs = FileSystem.SYSTEM
    private val directory = TtsModelDirectory()
    private val modelRoot = directory.path / TtsModelStore.MODELS_DIR_NAME / "kokoro"
    private val mb = 1024L * 1024

    private class Probe(var available: Long?) : NeuralMemoryProbe {
        override fun availableBytes() = available
        override fun footprintBytes(): Long = 300L * 1024 * 1024
    }

    private val probe = Probe(available = 4_000 * mb)
    private val guard = NeuralMemoryGuard(probe, isReading = { false })
    private var opens = 0
    private var openError: String? = null
    private var collections = 0

    private val synthesizer = IosKokoroTtsSynthesizer(
        modelManager = TtsModelManager(directory, TtsCacheDirectory(), RecordingAnalytics()),
        kokoro = IosKokoroSynthesizer(openEngine = { _ ->
            opens++
            openError?.let { error(it) }
            KokoroOnnx(
                session = object : OnnxSession {
                    override val metadata = mapOf("sample_rate" to "24000", "n_speakers" to "28", "style_dim" to "510,1,4")
                    override fun run(inputs: List<OnnxTensorData>) = OnnxTensorData.Floats(floatArrayOf(0.5f, -0.25f), longArrayOf(1, 2))
                    override fun close() = Unit
                },
                voicesBin = ByteArray(28 * 510 * 4 * 4),
                tokens = KokoroTokens("  16\nh 50\n. 4\n"),
                loadG2p = { british -> com.retro99.g2p.KokoroG2p("hello h\n", "", null, null, british) },
            )
        }),
        guard = guard,
        collector = ReleaseCollector(collect = { collections++ }, scope = CoroutineScope(Dispatchers.Unconfined)),
    )

    private fun installPack() {
        val dir = modelRoot / "v1_0-memory-guard-test"
        fs.createDirectories(dir)
        fs.write(modelRoot / ".active") { writeUtf8(dir.name) }
        fs.openReadWrite(dir / "model.int8.onnx").use { it.resize(114_203_756L) }
        fs.write(dir / "voices.bin") { writeUtf8("voices") }
        fs.write(dir / "tokens.txt") { writeUtf8("tokens") }
        KOKORO_FRONT_END_FILES.forEach { name -> fs.write(dir / name) { writeUtf8("x") } }
    }

    @AfterTest
    fun tearDown() {
        fs.deleteRecursively(modelRoot)
    }

    @Test
    fun aLoadWithTooLittleMemoryIsRefusedAndTheVoiceFallsBack() = runBlocking {
        installPack()
        probe.available = 300 * mb

        assertFalse(synthesizer.warmUp("kokoro:0"))

        assertEquals(0, opens)
        assertFalse(synthesizer.isReady())
        assertTrue(guard.hasFallenBack(KOKORO_VOICES.first().id))
    }

    @Test
    fun aLoadThatThrowsIsRecordedAsAFallbackNotACrash() = runBlocking {
        installPack()
        openError = "onnxruntime: out of memory"

        assertFalse(synthesizer.warmUp("kokoro:0"))

        assertEquals(1, opens)
        assertTrue(guard.hasFallenBack(KOKORO_VOICES.first().id))
    }

    @Test
    fun aLoadThatFitsGoesAheadAndIsReleasedOnPressureWhenIdle() = runBlocking {
        installPack()

        assertTrue(synthesizer.warmUp("kokoro:0"))
        assertTrue(synthesizer.isReady())
        assertFalse(guard.hasFallenBack(KOKORO_VOICES.first().id))

        guard.onPressure(NeuralVoiceMemoryPolicy.Pressure.BACKGROUNDED)
        assertFalse(synthesizer.isReady())
    }

    @Test
    fun aReleaseTheGuardAsksForCollectsTheHeapOnce() = runBlocking {
        // QA-BUG-0264: the guard's callback once released the model without the collection.
        installPack()
        assertTrue(synthesizer.warmUp("kokoro:0"))
        assertEquals(0, collections)

        guard.onPressure(NeuralVoiceMemoryPolicy.Pressure.BACKGROUNDED)

        assertFalse(synthesizer.isReady())
        assertEquals(1, collections)
    }

    @Test
    fun aReleaseWithNothingLoadedCollectsNothing() = runBlocking {
        synthesizer.release()
        guard.onPressure(NeuralVoiceMemoryPolicy.Pressure.BACKGROUNDED)

        assertEquals(0, collections)
    }
}
