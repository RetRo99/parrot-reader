package com.retro99.reader.ui.tts

import android.util.Log
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.DiagnosticContext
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

/** Piper's Slovenian voice artur on onnxruntime ([PiperOnnx]); no voice is listed while [SLOVENIAN_ARTUR_VOICE] is off. */
@Single
class PiperOnnxSynthesizer(
    @Provided private val analytics: Analytics,
    private val modelManager: TtsModelManager,
) : NeuralTtsSynthesizer {

    private val holder = PiperEngineHolder { path -> openOnnxSession(path, deviceIntraOpThreads) }
    private val engine: PiperOnnx? get() = holder.engine
    private val loadMutex get() = holder.loadMutex
    private val generationMutex = Mutex()
    private val cancellationGeneration = AtomicInteger(0)

    override fun isReady(): Boolean = engine != null

    override suspend fun awaitReady(timeoutMs: Long): Boolean {
        return withTimeoutOrNull(timeoutMs.coerceAtLeast(1L)) {
            ensureLoaded() != null
        } ?: false
    }

    override fun availableVoices(): List<TtsVoice> {
        if (!SLOVENIAN_ARTUR_VOICE) return emptyList()
        return listOf(
            ARTUR_VOICE.copy(
                isDownloaded = modelManager.isPiperArturModelDownloaded(),
                downloadSizeBytes = modelManager.piperArturDownloadSizeBytes(),
                updateAvailable = modelManager.isPiperArturUpdateAvailable(),
                updateSizeBytes = modelManager.piperArturUpdateSizeBytes(),
            ),
        )
    }

    override fun defaultVoice(): TtsVoice? = availableVoices().firstOrNull()

    override suspend fun prepareVoice(
        voiceId: String?,
        updateToLatest: Boolean,
        onProgress: (TtsPreparationProgress) -> Unit,
    ): Boolean {
        if (updateToLatest) {
            val updated = modelManager.ensurePiperArturModel(onProgress, updateToLatest = true) != null
            if (!updated) return false
            loadMutex.withLock {
                stop()
                releaseEngine()
            }
        }
        return ensureLoaded(onProgress) != null
    }

    override fun activeModelVersion(voiceId: String?): String? =
        modelManager.activePiperArturVersion()

    override suspend fun warmUp(voiceId: String?): Boolean = ensureLoadedIfDownloaded() != null

    override suspend fun deleteNeuralVoicePackage(
        voicePackage: NeuralVoicePackage,
    ): Boolean {
        if (voicePackage != NeuralVoicePackage.PIPER_SL_ARTUR) return false
        return loadMutex.withLock {
            stop()
            releaseEngine()
            modelManager.deletePiperArturModel()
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
        if (ensureLoaded(warmUp = false) == null) {
            return TtsSynthesisResult(
                status = TtsSynthesisStatus.ERROR,
                error = "Piper model unavailable",
            )
        }

        return try {
            outputFile.parentFile?.mkdirs()
            if (outputFile.exists()) outputFile.delete()

            val speed = rate.coerceIn(MIN_SPEED, MAX_SPEED)
            val requestJob = currentCoroutineContext()[Job]
            val requestGeneration = cancellationGeneration.get()

            // The text itself is never logged.
            Log.i(TAG, "Piper synthesize start: speed=$speed chars=${text.length}")
            val startedAt = System.currentTimeMillis()
            var sampleRate = 0
            val samples = generationMutex.withLock {
                val activeEngine = engine
                    ?: throw CancellationException("Piper engine released")
                runTerminable(Dispatchers.IO, activeEngine::terminate) {
                    sampleRate = activeEngine.sampleRate
                    activeEngine.generate(text, speed) {
                        requestJob?.isActive == false ||
                                cancellationGeneration.get() != requestGeneration
                    }
                }
            }
            if (requestJob?.isActive == false) {
                throw CancellationException("Piper synthesis cancelled")
            }
            if (samples == null || cancellationGeneration.get() != requestGeneration) {
                outputFile.delete()
                return TtsSynthesisResult(
                    status = TtsSynthesisStatus.CANCELLED,
                    error = "Piper synthesis stopped",
                )
            }
            if (samples.isNotEmpty()) {
                withContext(Dispatchers.IO) { writePcm16Wav(outputFile.toOkioPath(), samples, sampleRate) }
            }
            Log.i(
                TAG,
                "Piper synthesize done in ${System.currentTimeMillis() - startedAt}ms, " +
                        "samples=${samples.size}, rate=$sampleRate, audio=${samples.size * 1000L / sampleRate.coerceAtLeast(1)}ms",
            )

            if (samples.isNotEmpty() && outputFile.exists() && outputFile.length() > 0) {
                TtsSynthesisResult(TtsSynthesisStatus.SUCCESS, outputFile.toOkioPath())
            } else {
                // The output file is the cache entry: a partial save must leave nothing
                // behind, as every other failure path here does (TTS-F03).
                outputFile.delete()
                TtsSynthesisResult(
                    status = TtsSynthesisStatus.ERROR,
                    error = "Piper produced no audio",
                )
            }
        } catch (error: CancellationException) {
            outputFile.delete()
            throw error
        } catch (error: Exception) {
            outputFile.delete()
            analytics.logException(error, DiagnosticContext(screen = "reader", operation = "piper_synthesis", outcome = "failed"))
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
        if (ensureLoadedIfDownloaded(warmUp = false) == null) {
            return TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = "Piper model unavailable")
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
            holder.close()
        }
    }

    private suspend fun ensureLoaded(
        onProgress: ((TtsPreparationProgress) -> Unit)? = null,
        warmUp: Boolean = true,
    ): PiperOnnx? {
        engine?.let { existing -> return existing }
        val files = modelManager.ensurePiperArturModel(onProgress) ?: return null
        return loadEngine(files, onProgress, warmUp)
    }

    /** Load-only variant for speak-word warm-up; can never reach the model download path. */
    private suspend fun ensureLoadedIfDownloaded(warmUp: Boolean = true): PiperOnnx? {
        engine?.let { existing -> return existing }
        val files = modelManager.piperArturModelFilesIfPresent() ?: return null
        return loadEngine(files, onProgress = null, warmUp = warmUp)
    }

    private suspend fun loadEngine(
        files: PiperModelFiles,
        onProgress: ((TtsPreparationProgress) -> Unit)?,
        warmUp: Boolean,
    ): PiperOnnx? {
        engine?.let { existing -> return existing }
        onProgress?.invoke(TtsPreparationProgress.Finalizing)
        return try {
            holder.load(files.model.toString(), warmUp) { files.voiceJson.toFile().readText() }
                .also { Log.i(TAG, "Piper loaded: sampleRate=${it.sampleRate} warmUp=$warmUp") }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            analytics.logException(error, DiagnosticContext(screen = "reader", operation = "load_piper_model", outcome = "failed"))
            null
        }
    }

    private companion object {
        const val MIN_SPEED = TtsSpeechRate.MIN
        const val MAX_SPEED = TtsSpeechRate.MAX
        const val TAG = "PiperOnnxTts"
    }
}
