@file:OptIn(ExperimentalAtomicApi::class)

package com.retro99.reader.ui.tts

import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch

/**
 * Supertonic on iPhone (R10): the shared [SupertonicOnnx] pipeline on onnxruntime, on the pack
 * [TtsModelManager] installs through R9's path, as [IosKokoroTtsSynthesizer] does for Kokoro.
 * Nothing is downloaded, loaded or spoken before the OpenRAIL-M terms are accepted: the reader
 * asks first, and this holds even if a caller forgets to.
 */
class IosSupertonicTtsSynthesizer(
    private val modelManager: TtsModelManager,
    private val termsStore: SupertonicTermsStore,
    private val openEngine: (Path) -> SupertonicOnnx = { dir -> openSupertonicOnnx(dir) },
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val guard: NeuralMemoryGuard? = null,
    private val collector: ReleaseCollector = ReleaseCollector(),
) : NeuralTtsSynthesizer {

    init {
        guard?.register(NeuralVoicePackage.SUPERTONIC, isLoaded = { engine != null }, release = { release() })
    }

    private val mutex = Mutex()
    private val stopGeneration = AtomicInt(0)

    /** Bumped by [release]: a generation stopped by a release (another voice's switch) is loaded again, not reported as cancelled. */
    private val releaseCount = AtomicInt(0)
    private var engine: SupertonicOnnx? = null

    override fun isReady(): Boolean = engine != null

    override suspend fun awaitReady(timeoutMs: Long): Boolean = ensureLoaded()

    override fun availableVoices(): List<TtsVoice> {
        val isDownloaded = modelManager.isSupertonicModelDownloaded()
        return SUPERTONIC_VOICES.map { voice ->
            voice.copy(
                isDownloaded = isDownloaded,
                downloadSizeBytes = modelManager.supertonicDownloadSizeBytes(),
                updateAvailable = modelManager.isSupertonicUpdateAvailable(),
                updateSizeBytes = modelManager.supertonicUpdateSizeBytes(),
            )
        }
    }

    override fun defaultVoice(): TtsVoice = availableVoices().first()

    override suspend fun prepareVoice(
        voiceId: String?,
        updateToLatest: Boolean,
        onProgress: (TtsPreparationProgress) -> Unit,
    ): Boolean {
        if (!termsStore.hasAcceptedCurrentTerms()) return false.also { logNoTerms() }
        if (updateToLatest || !modelManager.isSupertonicModelDownloaded()) {
            // The store resumes `.part` files and only moves `.active` once every file is verified.
            modelManager.ensureSupertonicModel(onProgress, updateToLatest) ?: return false
            if (updateToLatest) release()
        }
        onProgress(TtsPreparationProgress.Finalizing)
        return ensureLoaded()
    }

    override fun activeModelVersion(voiceId: String?): String? = modelManager.activeSupertonicVersion()

    override suspend fun warmUp(voiceId: String?): Boolean = ensureLoaded()

    override suspend fun deleteNeuralVoicePackage(voicePackage: NeuralVoicePackage): Boolean {
        if (voicePackage != NeuralVoicePackage.SUPERTONIC) return false
        release()
        return modelManager.deleteSupertonicModel()
    }

    override suspend fun synthesize(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        outputFile: Path,
        language: String?,
    ): TtsSynthesisResult =
        // In use while it runs (a sentence, a voice preview, a spoken word): a memory warning keeps the model.
        if (guard != null) guard.synthesizing(NeuralVoicePackage.SUPERTONIC) { synthesizeLoaded(text, voiceId, rate, outputFile, language) }
        else synthesizeLoaded(text, voiceId, rate, outputFile, language)

    private suspend fun synthesizeLoaded(text: String, voiceId: String?, rate: Float, outputFile: Path, language: String?): TtsSynthesisResult {
        repeat(2) { attempt ->
            if (!ensureLoaded()) return TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = "Supertonic model unavailable")
            var released = false
            val result = synthesizeOnce(text, voiceId, rate, outputFile, language) { released = true }
            // Let go of between the load and this synthesis (another engine's switch): asked and loaded again once, never silent.
            if (!released) return result
            if (attempt == 0) Logger.w(tag = TAG) { "Supertonic was released before the synthesis: loading it again" }
        }
        return TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = "Supertonic engine released")
    }

    private suspend fun synthesizeOnce(
        text: String,
        voiceId: String?,
        rate: Float,
        outputFile: Path,
        language: String?,
        onReleased: () -> Unit,
    ): TtsSynthesisResult {
        val job = currentCoroutineContext()[Job]
        val generation = stopGeneration.load()
        val releasesBefore = releaseCount.load()
        return try {
            fileSystem.delete(outputFile, mustExist = false)
            outputFile.parent?.let(fileSystem::createDirectories)
            var sampleRate = 0
            val samples = mutex.withLock {
                val tts = engine ?: return TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = "Supertonic engine released").also { onReleased() }
                sampleRate = tts.sampleRate
                val generate: suspend () -> FloatArray? = {
                    withContext(dispatcher) {
                        tts.generate(
                            text = text,
                            speakerId = voiceId?.substringAfter(':', "")?.toIntOrNull() ?: 0,
                            speed = rate.coerceIn(TtsSpeechRate.MIN, TtsSpeechRate.MAX),
                            steps = GENERATION_STEPS,
                            language = supertonicLanguage(language),
                        ) { job?.isActive == false || stopGeneration.load() != generation }
                    }
                }
                if (guard != null) guard.measured("supertonic synthesize ${text.length} chars", generate) else generate()
            }
            val stopped = samples == null || stopGeneration.load() != generation
            when {
                stopped && releaseCount.load() != releasesBefore ->
                    TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = "Supertonic engine released").also { onReleased() }
                stopped ->
                    TtsSynthesisResult(TtsSynthesisStatus.CANCELLED, error = "Supertonic synthesis stopped")
                samples.isEmpty() -> TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = "Supertonic produced no audio")
                else -> {
                    writePcm16Wav(outputFile, samples, sampleRate, fileSystem)
                    TtsSynthesisResult(TtsSynthesisStatus.SUCCESS, outputFile)
                }
            }
        } catch (error: CancellationException) {
            fileSystem.delete(outputFile, mustExist = false)
            throw error
        } catch (error: Exception) {
            // A partial file would be a cache entry: leave nothing behind (TTS-F03).
            fileSystem.delete(outputFile, mustExist = false)
            Logger.e(error, tag = TAG) { "Supertonic synthesis failed" }
            TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = error.message)
        }
    }

    override suspend fun synthesizeIfDownloaded(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        outputFile: Path,
        language: String?,
    ): TtsSynthesisResult = synthesize(text, voiceId, rate, pitch, outputFile, language)

    override fun stop() {
        stopGeneration.incrementAndFetch()
    }

    override suspend fun release() {
        releaseCount.incrementAndFetch()
        stop()
        val wasLoaded = mutex.withLock {
            (engine != null).also {
                engine?.close()
                engine = null
            }
        }
        collector.afterRelease(wasLoaded)
    }

    /**
     * Loads the installed pack; false without accepted terms, without a pack, or when it does not load. Never downloads. The guard is
     * asked even when the model is loaded, before this engine's own lock (lock order: guard, then engine; admission may release the
     * other engine): its answer is atomic with a memory warning's release, so nothing goes on to use a model being let go of.
     */
    private suspend fun ensureLoaded(): Boolean {
        if (!termsStore.hasAcceptedCurrentTerms()) return false.also { logNoTerms() }
        if (guard == null) return engine != null || load()
        repeat(MAX_ASKS) {
            if (engine == null && modelManager.supertonicModelFilesIfPresent() == null) return false
            when (guard.acquire(NeuralVoicePackage.SUPERTONIC, NeuralModelNeeds.SUPERTONIC_BYTES)) {
                NeuralMemoryGuard.Admission.REFUSED -> return false
                NeuralMemoryGuard.Admission.LOAD -> return load()
                // Gone again right after the answer (another engine's switch): ask again.
                NeuralMemoryGuard.Admission.LOADED -> if (engine != null) return true
            }
        }
        return false
    }

    /** The load the guard admitted; it always ends the guard's "loading". */
    private suspend fun load(): Boolean {
        try {
            val dir = modelManager.supertonicModelFilesIfPresent()?.vocoder?.parent ?: return false
            val loaded = mutex.withLock {
                if (engine != null) return@withLock true
                try {
                    val load: suspend () -> SupertonicOnnx = {
                        val tts = withContext(dispatcher) { openEngine(dir) }
                        // The first sentence should not pay the one-time graph and kernel set-up.
                        withContext(dispatcher) { runCatching { tts.generate(WARMUP_TEXT, 0, 1f, GENERATION_STEPS) } }
                        tts
                    }
                    val tts = if (guard != null) guard.measured("supertonic load", load) else load()
                    engine = tts
                    Logger.i(tag = TAG) { "Supertonic loaded: sampleRate=${tts.sampleRate} speakers=${tts.numSpeakers}" }
                    true
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Logger.e(error, tag = TAG) { "Supertonic failed to load" }
                    guard?.loadFailed(NeuralVoicePackage.SUPERTONIC, error)
                    false
                }
            }
            // Outside the lock: a memory warning that came in during the load releases it (which takes the lock).
            return loaded && guard?.loadFinished(NeuralVoicePackage.SUPERTONIC) != false
        } finally {
            guard?.loadEnded(NeuralVoicePackage.SUPERTONIC)
        }
    }

    private fun logNoTerms() = Logger.w(tag = TAG) { "Supertonic terms not accepted: nothing downloaded or spoken" }

    private companion object {
        const val TAG = "IosSupertonicTts"
        const val WARMUP_TEXT = "a"
        const val MAX_ASKS = 3

        // As Android's SupertonicOnnxSynthesizer.
        const val GENERATION_STEPS = 8
    }
}
