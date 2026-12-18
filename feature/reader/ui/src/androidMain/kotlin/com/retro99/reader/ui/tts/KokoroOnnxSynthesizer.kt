package com.retro99.reader.ui.tts

import android.util.Log
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.g2p.KokoroG2p
import com.retro99.g2p.KokoroTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import okio.Path
import okio.Path.Companion.toOkioPath
import java.util.concurrent.atomic.AtomicInteger

/**
 * Kokoro v1.0 on onnxruntime ([KokoroOnnx]) with the espeak-free front end from lib/g2p
 * (docs/ios-read-aloud-plan.md section 3.8). Replaced the sherpa-onnx engine in R18.
 */
@Single
class KokoroOnnxSynthesizer(
    @Provided private val analytics: Analytics,
    private val modelManager: TtsModelManager,
) : NeuralTtsSynthesizer {

    @Volatile
    private var engine: KokoroOnnx? = null
    private val loadMutex = Mutex()
    private val generationMutex = Mutex()
    private val cancellationGeneration = AtomicInteger(0)

    override fun isReady(): Boolean = engine != null

    override suspend fun awaitReady(timeoutMs: Long): Boolean {
        return withTimeoutOrNull(timeoutMs.coerceAtLeast(1L)) {
            ensureLoaded() != null
        } ?: false
    }

    override fun availableVoices(): List<TtsVoice> {
        val isDownloaded = modelManager.isKokoroModelDownloaded()
        val downloadSizeBytes = modelManager.kokoroDownloadSizeBytes()
        val updateAvailable = modelManager.isKokoroUpdateAvailable()
        val updateSizeBytes = modelManager.kokoroUpdateSizeBytes()
        return KOKORO_VOICES.map { voice ->
            voice.copy(
                isDownloaded = isDownloaded,
                downloadSizeBytes = downloadSizeBytes,
                updateAvailable = updateAvailable,
                updateSizeBytes = updateSizeBytes,
            )
        }
    }

    override fun defaultVoice(): TtsVoice = availableVoices().first()

    override suspend fun prepareVoice(
        voiceId: String?,
        updateToLatest: Boolean,
        onProgress: (TtsPreparationProgress) -> Unit,
    ): Boolean {
        if (updateToLatest) {
            val updated = modelManager.ensureKokoroModel(onProgress, updateToLatest = true) != null
            if (!updated) return false
            loadMutex.withLock {
                stop()
                releaseEngine()
            }
        }
        return ensureLoaded(onProgress) != null
    }

    // The front end is part of the version: sentences prepared with espeak-ng phonemes are
    // "other settings", never mixed with these.
    override fun activeModelVersion(voiceId: String?): String? =
        modelManager.activeKokoroVersion()?.let { version -> "$version+$KOKORO_FRONT_END" }

    override suspend fun warmUp(voiceId: String?): Boolean = ensureLoadedIfDownloaded() != null

    override suspend fun deleteNeuralVoicePackage(
        voicePackage: NeuralVoicePackage,
    ): Boolean {
        if (voicePackage != NeuralVoicePackage.KOKORO) return false
        return loadMutex.withLock {
            stop()
            releaseEngine()
            modelManager.deleteKokoroModel()
        }
    }

    override suspend fun synthesize(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        outputFile: Path,
        language: String?,
    ): TtsSynthesisResult {
        @Suppress("NAME_SHADOWING") val outputFile = outputFile.toFile()
        if (ensureLoaded() == null) {
            return TtsSynthesisResult(
                status = TtsSynthesisStatus.ERROR,
                error = "Kokoro model unavailable",
            )
        }

        return try {
            outputFile.parentFile?.mkdirs()
            if (outputFile.exists()) outputFile.delete()

            val speakerId = parseKokoroSpeakerId(voiceId)
            val speed = rate.coerceIn(MIN_SPEED, MAX_SPEED)
            val requestJob = currentCoroutineContext()[Job]
            val requestGeneration = cancellationGeneration.get()

            Log.i(TAG, "Kokoro synthesize start: sid=$speakerId speed=$speed chars=${text.length}")
            val startedAt = System.currentTimeMillis()
            var sampleRate = KokoroOnnx.DEFAULT_SAMPLE_RATE
            val samples = generationMutex.withLock {
                val activeEngine = engine
                    ?: throw CancellationException("Kokoro engine released")
                runTerminable(Dispatchers.IO, activeEngine::terminate) {
                    sampleRate = activeEngine.sampleRate
                    activeEngine.generate(text, speakerId, speed, isBritishKokoroVoice(voiceId)) {
                        requestJob?.isActive == false ||
                                cancellationGeneration.get() != requestGeneration
                    }
                }
            }
            if (requestJob?.isActive == false) {
                throw CancellationException("Kokoro synthesis cancelled")
            }
            if (samples == null || cancellationGeneration.get() != requestGeneration) {
                outputFile.delete()
                return TtsSynthesisResult(
                    status = TtsSynthesisStatus.CANCELLED,
                    error = "Kokoro synthesis stopped",
                )
            }
            if (samples.isNotEmpty()) {
                withContext(Dispatchers.IO) { writePcm16Wav(outputFile.toOkioPath(), samples, sampleRate) }
            }
            Log.i(
                TAG,
                "Kokoro synthesize done in ${System.currentTimeMillis() - startedAt}ms, " +
                        "samples=${samples.size}, rate=$sampleRate, file=${outputFile.length()} bytes",
            )

            if (samples.isNotEmpty() && outputFile.exists() && outputFile.length() > 0) {
                TtsSynthesisResult(TtsSynthesisStatus.SUCCESS, outputFile.toOkioPath())
            } else {
                // The output file is the cache entry: a partial save must leave nothing
                // behind, as every other failure path here does (TTS-F03).
                outputFile.delete()
                TtsSynthesisResult(
                    status = TtsSynthesisStatus.ERROR,
                    error = "Kokoro produced no audio",
                )
            }
        } catch (error: CancellationException) {
            outputFile.delete()
            throw error
        } catch (error: Exception) {
            outputFile.delete()
            analytics.logException(error, DiagnosticContext(screen = "reader", operation = "kokoro_synthesis", outcome = "failed"))
            TtsSynthesisResult(status = TtsSynthesisStatus.ERROR, error = error.message)
        }
    }

    override suspend fun synthesizeIfDownloaded(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        outputFile: Path,
        language: String?,
    ): TtsSynthesisResult {
        if (ensureLoadedIfDownloaded() == null) {
            return TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = "Kokoro model unavailable")
        }
        return synthesize(text, voiceId, rate, pitch, outputFile, language)
    }

    override fun stop() {
        cancellationGeneration.incrementAndGet()
    }

    override suspend fun release() {
        loadMutex.withLock {
            stop()
            releaseEngine()
        }
    }

    private suspend fun releaseEngine() {
        generationMutex.withLock {
            engine?.close()
            engine = null
        }
    }

    private suspend fun ensureLoaded(
        onProgress: ((TtsPreparationProgress) -> Unit)? = null,
    ): KokoroOnnx? {
        engine?.let { existing -> return existing }
        val files = modelManager.ensureKokoroModel(onProgress) ?: return null
        return loadEngine(files, onProgress)
    }

    /** Load-only variant for speak-word warm-up; can never reach the model download path. */
    private suspend fun ensureLoadedIfDownloaded(): KokoroOnnx? {
        engine?.let { existing -> return existing }
        val files = modelManager.kokoroModelFilesIfPresent() ?: return null
        return loadEngine(files, onProgress = null)
    }

    private suspend fun loadEngine(
        files: KokoroModelFiles,
        onProgress: ((TtsPreparationProgress) -> Unit)?,
    ): KokoroOnnx? {
        return loadMutex.withLock {
            engine?.let { existing -> return@withLock existing }
            onProgress?.invoke(TtsPreparationProgress.Finalizing)

            try {
                val tts = withContext(Dispatchers.IO) {
                    val session = openOnnxSession(files.model.toString(), deviceIntraOpThreads)
                    try {
                        KokoroOnnx(
                            session = session,
                            voicesBin = files.voices.toFile().readBytes(),
                            tokens = KokoroTokens(files.tokens.toFile().readText()),
                            loadG2p = { british -> KokoroG2p.load(files.directory, british) },
                        )
                    } catch (error: Throwable) {
                        session.close()
                        throw error
                    }
                }
                // Load the American front end and warm the runtime up, so the first spoken
                // sentence pays neither the dictionaries nor the one-time graph set-up.
                withContext(Dispatchers.IO) {
                    runCatching { tts.generate(WARMUP_TEXT, KOKORO_DEFAULT_SPEAKER_ID, 1f, british = false) }
                }
                engine = tts
                Log.i(TAG, "Kokoro loaded: sampleRate=${tts.sampleRate}")
                tts
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                analytics.logException(error, DiagnosticContext(screen = "reader", operation = "load_kokoro_model", outcome = "failed"))
                null
            }
        }
    }

    private companion object {
        const val WARMUP_TEXT = "a"
        const val MIN_SPEED = TtsSpeechRate.MIN
        const val MAX_SPEED = TtsSpeechRate.MAX
        const val TAG = "KokoroOnnxTts"
    }
}
