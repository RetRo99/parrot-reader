package com.retro99.reader.ui.tts

import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.g2p.KokoroTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.FileSystem
import okio.use
import platform.posix.usleep
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The memory guard in front of Supertonic's load, on a fake pack and a fake engine (as [IosKokoroMemoryGuardTest] for Kokoro),
 * and Kokoro and Supertonic asking the one guard at once.
 */
@OptIn(ExperimentalAtomicApi::class, kotlinx.cinterop.ExperimentalForeignApi::class)
class IosSupertonicMemoryGuardTest {

    private val fs = FileSystem.SYSTEM
    private val directory = TtsModelDirectory()
    private val supertonicRoot = directory.path / TtsModelStore.MODELS_DIR_NAME / TtsModelStore.SUPERTONIC_MODEL_ID
    private val kokoroRoot = directory.path / TtsModelStore.MODELS_DIR_NAME / "kokoro"
    private val mb = 1024L * 1024

    private class Probe(var available: Long?) : NeuralMemoryProbe {
        override fun availableBytes() = available
        override fun footprintBytes(): Long = 300L * 1024 * 1024
    }

    private val probe = Probe(available = 4_000 * mb)
    private var reading = false
    private val guard = NeuralMemoryGuard(probe, isReading = { reading })
    private val terms = object : SupertonicTermsStore {
        override fun hasAcceptedCurrentTerms() = true
        override fun acceptCurrentTerms() = Unit
    }
    private var supertonicOpens = 0
    private var supertonicUtterances = 0
    private var supertonicOpenError: String? = null
    private val modelManager = TtsModelManager(directory, TtsCacheDirectory(), RecordingAnalytics())

    private var collections = 0

    private val supertonic = IosSupertonicTtsSynthesizer(
        modelManager = modelManager,
        termsStore = terms,
        openEngine = { _ ->
            supertonicOpens++
            supertonicOpenError?.let { error(it) }
            FakeSupertonic(onVocoder = { supertonicUtterances++ }).tts
        },
        guard = guard,
        collector = ReleaseCollector(collect = { collections++ }, scope = CoroutineScope(Dispatchers.Unconfined)),
    )

    private val kokoro = IosKokoroTtsSynthesizer(
        modelManager = modelManager,
        kokoro = IosKokoroSynthesizer(openEngine = { _ ->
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
    )

    private fun installSupertonicPack() {
        val dir = supertonicRoot / "v1-memory-guard-test"
        fs.createDirectories(dir)
        fs.write(supertonicRoot / ".active") { writeUtf8(dir.name) }
        fun big(name: String, bytes: Long) = fs.openReadWrite(dir / name).use { it.resize(bytes) }
        big("duration_predictor.int8.onnx", 4 * mb)
        big("text_encoder.int8.onnx", 31 * mb)
        big("vector_estimator.int8.onnx", 71 * mb)
        big("vocoder.int8.onnx", 21 * mb)
        listOf("tts.json", "unicode_indexer.bin", "voice.bin").forEach { fs.write(dir / it) { writeUtf8("x") } }
    }

    private fun installKokoroPack() {
        val dir = kokoroRoot / "v1_0-memory-guard-test"
        fs.createDirectories(dir)
        fs.write(kokoroRoot / ".active") { writeUtf8(dir.name) }
        fs.openReadWrite(dir / "model.int8.onnx").use { it.resize(114_203_756L) }
        fs.write(dir / "voices.bin") { writeUtf8("voices") }
        fs.write(dir / "tokens.txt") { writeUtf8("tokens") }
        KOKORO_FRONT_END_FILES.forEach { name -> fs.write(dir / name) { writeUtf8("x") } }
    }

    @AfterTest
    fun tearDown() {
        fs.deleteRecursively(supertonicRoot)
        fs.deleteRecursively(kokoroRoot)
    }

    @Test
    fun coldPlaybackSynthesizesOnceAndExplicitWarmUpStillRuns() = runBlocking {
        installSupertonicPack()
        val output = directory.path / "cold-supertonic.wav"
        try {
            val result = supertonic.synthesize("Hello.", "supertonic:0", 1f, 1f, output, null)
            assertEquals(TtsSynthesisStatus.SUCCESS, result.status)
            assertEquals(1, supertonicUtterances)
            assertTrue(fs.exists(output))

            supertonic.release()
            assertTrue(supertonic.warmUp("supertonic:0"))
            assertEquals(2, supertonicUtterances)
        } finally {
            supertonic.release()
            fs.delete(output, mustExist = false)
        }
    }

    @Test
    fun cancellingWarmUpClosesAllSupertonicSessionsBeforeTheNextLoad() = runBlocking {
        installSupertonicPack()
        lateinit var request: Deferred<Boolean>
        val abandoned = FakeSupertonic(onVocoder = { request.cancel() })
        val next = FakeSupertonic()
        val synth = IosSupertonicTtsSynthesizer(
            modelManager = modelManager,
            termsStore = terms,
            openEngine = { if (abandoned.ids.isEmpty()) abandoned.tts else next.tts },
            guard = guard,
        )

        request = async(start = CoroutineStart.LAZY) { synth.warmUp("supertonic:0") }
        assertFailsWith<CancellationException> { request.await() }
        assertEquals(4, abandoned.closedSessions)
        assertFalse(synth.isReady())

        assertTrue(synth.warmUp("supertonic:0"))
        assertTrue(synth.isReady())
        synth.release()
        assertEquals(4, next.closedSessions)
    }

    @Test
    fun aLoadWithTooLittleMemoryIsRefusedAndTheVoiceFallsBack() = runBlocking {
        installSupertonicPack()
        probe.available = 500 * mb

        assertFalse(supertonic.warmUp("supertonic:0"))

        assertEquals(0, supertonicOpens)
        assertFalse(supertonic.isReady())
        assertTrue(guard.hasFallenBack(SUPERTONIC_VOICES.first().id))
        assertTrue(guard.refusedForMemory(NeuralVoicePackage.SUPERTONIC))
    }

    @Test
    fun aLoadThatThrowsIsRecordedAsAFallbackNotACrashAndIsNotAMemoryRefusal() = runBlocking {
        installSupertonicPack()
        supertonicOpenError = "onnxruntime: bad model"

        assertFalse(supertonic.warmUp("supertonic:0"))

        assertEquals(1, supertonicOpens)
        assertTrue(guard.hasFallenBack(SUPERTONIC_VOICES.first().id))
        assertFalse(guard.refusedForMemory(NeuralVoicePackage.SUPERTONIC))
    }

    @Test
    fun aLoadThatFitsGoesAheadAndIsReleasedOnPressureWhenIdle() = runBlocking {
        installSupertonicPack()

        assertTrue(supertonic.warmUp("supertonic:0"))
        assertTrue(supertonic.isReady())
        assertFalse(guard.hasFallenBack(SUPERTONIC_VOICES.first().id))

        guard.onPressure(NeuralVoiceMemoryPolicy.Pressure.BACKGROUNDED)
        assertFalse(supertonic.isReady())
    }

    @Test
    fun aLoadIsRefusedWhileKokoroIsReadingAndKokoroStaysLoaded() = runBlocking {
        installSupertonicPack()
        installKokoroPack()
        assertTrue(kokoro.warmUp("kokoro:0"))
        reading = true

        assertFalse(supertonic.warmUp("supertonic:0"))

        assertTrue(kokoro.isReady(), "A voice preview cut the voice that is reading")
        assertEquals(0, supertonicOpens)
    }

    @Test
    fun aLoadFreesAnIdleKokoroFirst() = runBlocking {
        installSupertonicPack()
        installKokoroPack()
        assertTrue(kokoro.warmUp("kokoro:0"))

        assertTrue(supertonic.warmUp("supertonic:0"))

        assertFalse(kokoro.isReady())
        assertTrue(supertonic.isReady())
    }

    /** Lock order guard -> engine: loads of both engines at once finish (no deadlock) and never leave two models resident. */
    @Test
    fun bothEnginesAskingAtOnceNeitherHangsNorLeavesTwoResident() = runBlocking {
        installSupertonicPack()
        installKokoroPack()

        repeat(20) {
            withTimeout(60_000) {
                val start = CompletableDeferred<Unit>()
                val calls = listOf(
                    async(Dispatchers.Default) { start.await(); kokoro.warmUp("kokoro:0") },
                    async(Dispatchers.Default) { start.await(); supertonic.warmUp("supertonic:0") },
                    async(Dispatchers.Default) { start.await(); guard.onPressure(NeuralVoiceMemoryPolicy.Pressure.MEMORY_WARNING) },
                )
                start.complete(Unit)
                calls.awaitAll()
            }
            assertTrue(listOf(kokoro.isReady(), supertonic.isReady()).count { it } <= 1, "Two models were resident")
            kokoro.release()
            supertonic.release()
            guard.clearFallback(NeuralVoicePackage.KOKORO)
            guard.clearFallback(NeuralVoicePackage.SUPERTONIC)
        }
    }

    // ---- Round 5, items B and P ----

    /**
     * A synthesis (a sentence, a preview, a word) and a memory warning at the same moment, nothing reading: the synthesis is in use
     * while it runs, and one that finds its model let go of loads it again. Every one speaks; none ends silently (cancelled, or
     * "Supertonic engine released") or with an error.
     */
    @Test
    fun aSupertonicSynthesisRacingAMemoryWarningAlwaysSpeaks() = runBlocking {
        installSupertonicPack()
        raceSynthesisWithWarnings { supertonic.synthesize("Hello.", "supertonic:0", 1f, 1f, directory.path / "race-supertonic.wav", null) }
    }

    @Test
    fun aKokoroSynthesisRacingAMemoryWarningAlwaysSpeaks() = runBlocking {
        installKokoroPack()
        raceSynthesisWithWarnings { kokoro.synthesize("hello", "kokoro:0", 1f, 1f, directory.path / "race-kokoro.wav", null) }
    }

    private suspend fun raceSynthesisWithWarnings(synthesize: suspend () -> TtsSynthesisResult) {
        repeat(200) { round ->
            withTimeout(60_000) {
                val start = CompletableDeferred<Unit>()
                val synthesis = async(Dispatchers.Default) { start.await(); runCatching { synthesize() } }
                val warning = async(Dispatchers.Default) { start.await(); guard.onPressure(NeuralVoiceMemoryPolicy.Pressure.MEMORY_WARNING) }
                start.complete(Unit)
                warning.await()
                val result = synthesis.await()
                assertEquals(TtsSynthesisStatus.SUCCESS, result.getOrNull()?.status, "Round $round ended without speech: $result")
            }
        }
    }

    // ---- Round 6, item (c): a reader's switch releases the engine a preview or a spoken word is generating with ----

    private val slow = AtomicInt(0)
    private val generating = CompletableDeferred<Unit>()

    /** Holds the generation ~300 ms while [slow] is set, so the switch lands in the middle of it. */
    private fun slowStep() {
        if (slow.load() == 0) return
        generating.complete(Unit)
        usleep(300_000u)
    }

    @Test
    fun aReaderSwitchThatReleasesKokoroMidSynthesisNeverEndsThePreviewSilently() = runBlocking {
        installKokoroPack()
        installSupertonicPack()
        val slowKokoro = IosKokoroTtsSynthesizer(
            modelManager = modelManager,
            kokoro = IosKokoroSynthesizer(openEngine = { _ ->
                KokoroOnnx(
                    session = object : OnnxSession {
                        override val metadata = mapOf("sample_rate" to "24000", "n_speakers" to "28", "style_dim" to "510,1,4")
                        override fun run(inputs: List<OnnxTensorData>): OnnxTensorData.Floats {
                            slowStep()
                            return OnnxTensorData.Floats(floatArrayOf(0.5f, -0.25f), longArrayOf(1, 2))
                        }
                        override fun close() = Unit
                    },
                    voicesBin = ByteArray(28 * 510 * 4 * 4),
                    tokens = KokoroTokens("  16\nh 50\n. 4\n"),
                    loadG2p = { british -> com.retro99.g2p.KokoroG2p("hello h\n", "", null, null, british) },
                )
            }),
            guard = guard,
        )
        assertTrue(slowKokoro.warmUp("kokoro:0"))
        slow.store(1)
        val preview = async(Dispatchers.Default) { runCatching { slowKokoro.synthesize("hello", "kokoro:0", 1f, 1f, directory.path / "switch-kokoro.wav", null) } }
        withTimeout(10_000) { generating.await() }
        slow.store(0)

        assertTrue(guard.forReader { supertonic.warmUp("supertonic:0") }, "The reader's switch was refused")

        val result = withTimeout(30_000) { preview.await() }
        assertTrue(result.isSuccess, "The preview ended in an exception: $result")
        assertTrue(result.getOrThrow().status in setOf(TtsSynthesisStatus.SUCCESS, TtsSynthesisStatus.ERROR), "The preview ended silently: $result")
    }

    @Test
    fun aReaderSwitchThatReleasesSupertonicMidSynthesisNeverEndsThePreviewSilently() = runBlocking {
        installSupertonicPack()
        installKokoroPack()
        val slowSupertonic = IosSupertonicTtsSynthesizer(
            modelManager = modelManager,
            termsStore = terms,
            openEngine = { _ -> FakeSupertonic(onVocoder = ::slowStep).tts },
            guard = guard,
        )
        assertTrue(slowSupertonic.warmUp("supertonic:0"))
        slow.store(1)
        val preview = async(Dispatchers.Default) { runCatching { slowSupertonic.synthesize("Hello.", "supertonic:0", 1f, 1f, directory.path / "switch-supertonic.wav", null) } }
        withTimeout(10_000) { generating.await() }
        slow.store(0)

        assertTrue(guard.forReader { kokoro.warmUp("kokoro:0") }, "The reader's switch was refused")

        val result = withTimeout(30_000) { preview.await() }
        assertTrue(result.isSuccess, "The preview ended in an exception: $result")
        assertTrue(result.getOrThrow().status in setOf(TtsSynthesisStatus.SUCCESS, TtsSynthesisStatus.ERROR), "The preview ended silently: $result")
    }

    @Test
    fun aReleaseTheGuardAsksForCollectsTheHeapOnce() = runBlocking {
        // QA-BUG-0338: Supertonic's release path asks for the collection, as Kokoro's does (QA-BUG-0264).
        installSupertonicPack()
        assertTrue(supertonic.warmUp("supertonic:0"))
        assertEquals(0, collections)

        guard.onPressure(NeuralVoiceMemoryPolicy.Pressure.BACKGROUNDED)

        assertFalse(supertonic.isReady())
        assertEquals(1, collections)
    }

    @Test
    fun aReleaseWithNothingLoadedCollectsNothing() = runBlocking {
        supertonic.release()
        guard.onPressure(NeuralVoiceMemoryPolicy.Pressure.BACKGROUNDED)

        assertEquals(0, collections)
    }

    @Test
    fun theCollectionRunsInTheBackgroundAndDoesNotHoldUpTheNextLoad() = runBlocking {
        // QA-BUG-0338: on the real background dispatcher a slow collection neither blocks the release nor the load after it.
        installSupertonicPack()
        val finished = AtomicInt(0)
        val collectionThread = AtomicInt(0)
        val callerThread = platform.Foundation.NSThread.currentThread
        val slow = IosSupertonicTtsSynthesizer(
            modelManager = modelManager,
            termsStore = terms,
            openEngine = { _ -> supertonicOpens++; FakeSupertonic().tts },
            guard = null,
            collector = ReleaseCollector(
                collect = {
                    if (platform.Foundation.NSThread.currentThread != callerThread) collectionThread.store(1)
                    usleep(400_000u)
                    finished.store(1)
                },
                scope = CoroutineScope(Dispatchers.Default),
            ),
        )
        assertTrue(slow.warmUp("supertonic:0"))

        slow.release()
        assertEquals(0, finished.load(), "release waited for the collection")
        assertTrue(slow.warmUp("supertonic:0"), "the load after a release must not wait for the collection")
        assertEquals(0, finished.load(), "the next load waited for the collection")
        withTimeout(5_000) { while (finished.load() == 0) kotlinx.coroutines.delay(10) }
        assertEquals(1, collectionThread.load(), "the collection ran on the caller's thread")
    }
}
