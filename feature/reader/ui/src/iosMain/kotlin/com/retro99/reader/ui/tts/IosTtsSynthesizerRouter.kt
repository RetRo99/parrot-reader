package com.retro99.reader.ui.tts

import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import okio.FileSystem
import okio.Path

/**
 * iPhone's voices by id, as Android's `AndroidTtsSynthesizerRouter`: Apple's, Kokoro and Supertonic.
 * Only one neural engine stays loaded (plan risk R6, two models do not fit an older iPhone's memory), but not
 * the router's doing: every load goes through [NeuralMemoryGuard.admitLoad], which frees an idle other engine and
 * refuses while that one is reading, paused, preparing or loading. The router once freed the other engine
 * itself, so a voice preview or a prepare in the other voice cut the voice that was reading.
 */
class IosTtsSynthesizerRouter(
    systemSynthesizer: TtsSynthesizer,
    kokoroSynthesizer: NeuralTtsSynthesizer,
    supertonicSynthesizer: NeuralTtsSynthesizer,
    endpointSynthesizer: NeuralTtsSynthesizer = UnavailableNeuralSynthesizer,
) : TtsSynthesizerRouter(systemSynthesizer, kokoroSynthesizer, supertonicSynthesizer, endpointSynthesizer = endpointSynthesizer)

/**
 * [IosKokoroSynthesizer] (R8, the Swift sherpa-onnx bridge) as a [TtsSynthesizer], on the pack
 * [TtsModelManager] has installed. Preparing a voice downloads the pack when it is missing or an
 * update was asked for; [IosReadAloudPlatform] keeps that download alive and checks free space.
 */
class IosKokoroTtsSynthesizer(
    private val modelManager: TtsModelManager,
    private val kokoro: IosKokoroSynthesizer = IosKokoroSynthesizer(),
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val guard: NeuralMemoryGuard? = null,
    private val collector: ReleaseCollector = ReleaseCollector(),
) : NeuralTtsSynthesizer {

    init {
        guard?.register(NeuralVoicePackage.KOKORO, isLoaded = { kokoro.isReady() }, release = { releaseKokoro() })
    }

    override fun isReady(): Boolean = kokoro.isReady()

    override suspend fun awaitReady(timeoutMs: Long): Boolean = ensureLoaded()

    override fun availableVoices(): List<TtsVoice> {
        val isDownloaded = modelManager.isKokoroModelDownloaded()
        return KOKORO_VOICES.map { voice ->
            voice.copy(
                isDownloaded = isDownloaded,
                downloadSizeBytes = modelManager.kokoroDownloadSizeBytes(),
                updateAvailable = modelManager.isKokoroUpdateAvailable(),
                updateSizeBytes = modelManager.kokoroUpdateSizeBytes(),
            )
        }
    }

    override fun defaultVoice(): TtsVoice = availableVoices().first()

    override suspend fun prepareVoice(
        voiceId: String?,
        updateToLatest: Boolean,
        onProgress: (TtsPreparationProgress) -> Unit,
    ): Boolean {
        if (updateToLatest || !modelManager.isKokoroModelDownloaded()) {
            // The store resumes `.part` files and only moves `.active` once every file is verified.
            modelManager.ensureKokoroModel(onProgress, updateToLatest) ?: return false
            if (updateToLatest) releaseKokoro()
        }
        onProgress(TtsPreparationProgress.Finalizing)
        return ensureLoaded()
    }

    // The sherpa front end (espeak-ng) is not Android's misaki one: never share prepared audio keys.
    override fun activeModelVersion(voiceId: String?): String? =
        modelManager.activeKokoroVersion()?.let { version -> "$version+$KOKORO_FRONT_END" }

    override suspend fun warmUp(voiceId: String?): Boolean = ensureLoaded()

    override suspend fun deleteNeuralVoicePackage(voicePackage: NeuralVoicePackage): Boolean {
        if (voicePackage != NeuralVoicePackage.KOKORO) return false
        releaseKokoro()
        return modelManager.deleteKokoroModel()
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
        if (guard != null) guard.synthesizing(NeuralVoicePackage.KOKORO) { synthesizeLoaded(text, voiceId, rate, outputFile) }
        else synthesizeLoaded(text, voiceId, rate, outputFile)

    private suspend fun synthesizeLoaded(text: String, voiceId: String?, rate: Float, outputFile: Path): TtsSynthesisResult {
        repeat(2) { attempt ->
            if (!ensureLoaded(warmUp = false)) return TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = "Kokoro model unavailable")
            val releasesBefore = kokoro.releases
            try {
                fileSystem.delete(outputFile, mustExist = false)
                outputFile.parent?.let(fileSystem::createDirectories)
                val audio = if (guard != null) {
                    guard.measured("kokoro synthesize ${text.length} chars") { kokoro.synthesize(text, voiceId, rate) }
                } else {
                    kokoro.synthesize(text, voiceId, rate)
                }
                if (audio.samples.isEmpty()) return TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = "Kokoro produced no audio")
                writePcm16Wav(outputFile, audio.samples, audio.sampleRate, fileSystem)
                return TtsSynthesisResult(TtsSynthesisStatus.SUCCESS, outputFile)
            } catch (error: CancellationException) {
                fileSystem.delete(outputFile, mustExist = false)
                // Only a real cancellation of this coroutine ends it so; a stop or a release underneath never does (an uncancelled caller
                // would end silently: a preview, a spoken word).
                if (!currentCoroutineContext().isActive) throw error
                if (kokoro.releases == releasesBefore) return TtsSynthesisResult(TtsSynthesisStatus.CANCELLED, error = "Kokoro synthesis stopped")
                if (attempt == 0) {
                    Logger.w(tag = TAG) { "Kokoro was released during the synthesis (another voice's switch): loading it again" }
                    return@repeat
                }
                return TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = "Kokoro model released")
            } catch (error: Exception) {
                // A partial file would be a cache entry: leave nothing behind (TTS-F03).
                fileSystem.delete(outputFile, mustExist = false)
                // Let go of between the load and this synthesis (another engine's switch): asked and loaded again once, never silent.
                if (attempt == 0 && (!kokoro.isReady() || kokoro.releases != releasesBefore)) {
                    Logger.w(tag = TAG) { "Kokoro was released before the synthesis: loading it again" }
                    return@repeat
                }
                Logger.e(error, tag = TAG) { "Kokoro synthesis failed" }
                return TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = error.message)
            }
        }
        return TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = "Kokoro model released")
    }

    override suspend fun synthesizeIfDownloaded(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        outputFile: Path,
        language: String?,
    ): TtsSynthesisResult = synthesize(text, voiceId, rate, pitch, outputFile, language)

    override fun stop() = kokoro.stop()

    override suspend fun release() = releaseKokoro()

    /** Every release of the model goes through here, so each one is followed by the collection (QA-BUG-0264). */
    private suspend fun releaseKokoro() {
        val wasLoaded = kokoro.isReady()
        kokoro.release()
        collector.afterRelease(wasLoaded)
    }

    /**
     * Loads the installed pack; false when there is none or it does not load. Never downloads. The guard is asked even when the model
     * is loaded, before this engine's own lock (lock order: guard, then engine): its answer is atomic with a memory warning's release,
     * so nothing goes on to use a model that is being let go of.
     */
    private suspend fun ensureLoaded(warmUp: Boolean = true): Boolean {
        if (guard == null) return kokoro.isReady() || load(warmUp)
        repeat(MAX_ASKS) {
            if (!kokoro.isReady() && modelManager.kokoroModelFilesIfPresent() == null) return false
            when (guard.acquire(NeuralVoicePackage.KOKORO, NeuralModelNeeds.KOKORO_BYTES)) {
                NeuralMemoryGuard.Admission.REFUSED -> return false
                NeuralMemoryGuard.Admission.LOAD -> return load(warmUp)
                // Gone again right after the answer (another engine's switch): ask again.
                NeuralMemoryGuard.Admission.LOADED -> if (kokoro.isReady()) return true
            }
        }
        return false
    }

    /** The load the guard admitted; it always ends the guard's "loading". */
    private suspend fun load(warmUp: Boolean): Boolean {
        val files = modelManager.kokoroModelFilesIfPresent() ?: return false.also { guard?.loadEnded(NeuralVoicePackage.KOKORO) }
        return try {
            val directory = files.directory.toString()
            if (guard != null) guard.measured("kokoro load") { kokoro.load(directory, warmUp) } else kokoro.load(directory, warmUp)
            guard?.loadFinished(NeuralVoicePackage.KOKORO) != false
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Logger.e(error, tag = TAG) { "Kokoro failed to load" }
            guard?.loadFailed(NeuralVoicePackage.KOKORO, error)
            false
        } finally {
            guard?.loadEnded(NeuralVoicePackage.KOKORO)
        }
    }

    private companion object {
        const val TAG = "IosKokoroTts"
        const val MAX_ASKS = 3
    }
}

/**
 * About what each model adds to the app's footprint once loaded (model, voices, onnxruntime's arena),
 * which [NeuralMemoryGuard] wants free, plus its margin, before it loads one. Simulator-measured in the running app with the
 * reader open (NOTES.md): Kokoro went 217 -> 979 MB (+762 MB) from the load through a 212-character sentence, so 800 MB; Supertonic was
 * only measured in the test process (+227 MB over its closed baseline, against Kokoro's +435 MB there), scaled by the 1.75 the app showed
 * for Kokoro: about 400 MB. Real iPhones are Run 3's.
 */
internal object NeuralModelNeeds {
    const val KOKORO_BYTES = 800L * 1024 * 1024
    const val SUPERTONIC_BYTES = 400L * 1024 * 1024
}
