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

/** Supertonic 3 on onnxruntime ([SupertonicOnnx]); sherpa-onnx ran it until R18. */
@Single
class SupertonicOnnxSynthesizer(
    @Provided private val analytics: Analytics,
    private val modelManager: TtsModelManager,
) : NeuralTtsSynthesizer {

    @Volatile
    private var engine: SupertonicOnnx? = null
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
        val isDownloaded = modelManager.isSupertonicModelDownloaded()
        val downloadSizeBytes = modelManager.supertonicDownloadSizeBytes()
        val updateAvailable = modelManager.isSupertonicUpdateAvailable()
        val updateSizeBytes = modelManager.supertonicUpdateSizeBytes()
        return SUPERTONIC_VOICES.map { voice ->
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
            val updated = modelManager.ensureSupertonicModel(onProgress, updateToLatest = true) != null
            if (!updated) return false
            loadMutex.withLock {
                stop()
                releaseEngine()
            }
        }
        return ensureLoaded(onProgress) != null
    }

    override fun activeModelVersion(voiceId: String?): String? =
        modelManager.activeSupertonicVersion()

    override suspend fun warmUp(voiceId: String?): Boolean = ensureLoadedIfDownloaded() != null

    override suspend fun deleteNeuralVoicePackage(
        voicePackage: NeuralVoicePackage,
    ): Boolean {
        if (voicePackage != NeuralVoicePackage.SUPERTONIC) return false
        return loadMutex.withLock {
            stop()
            releaseEngine()
            modelManager.deleteSupertonicModel()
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
                error = "Supertonic model unavailable",
            )
        }

        return try {
            outputFile.parentFile?.mkdirs()
            if (outputFile.exists()) outputFile.delete()

            val speakerId = parseSpeakerId(voiceId)
            val speed = rate.coerceIn(MIN_SPEED, MAX_SPEED)
            val requestJob = currentCoroutineContext()[Job]
            val requestGeneration = cancellationGeneration.get()
            val supertonicLanguage = supertonicLanguage(language)

            // RA-62: lang is the tag the model gets; the text itself is never logged.
            Log.i(
                TAG,
                "Supertonic synthesize start: sid=$speakerId speed=$speed chars=${text.length} lang=$supertonicLanguage",
            )
            val startedAt = System.currentTimeMillis()
            var sampleRate = 0
            val samples = generationMutex.withLock {
                val activeEngine = engine
                    ?: throw CancellationException("Supertonic engine released")
                val lockedAt = System.currentTimeMillis()
                Log.d(TAG, "Supertonic generate start: chars=${text.length} lockWaitMs=${lockedAt - startedAt}")
                runTerminable(Dispatchers.IO, activeEngine::terminate) {
                    sampleRate = activeEngine.sampleRate
                    activeEngine.generate(text, speakerId, speed, SUPERTONIC_GENERATION_STEPS, supertonicLanguage) {
                        requestJob?.isActive == false ||
                                cancellationGeneration.get() != requestGeneration
                    }.also {
                        Log.d(TAG, "Supertonic generate done: chars=${text.length} genMs=${System.currentTimeMillis() - lockedAt}")
                    }
                }
            }
            if (requestJob?.isActive == false) {
                throw CancellationException("Supertonic synthesis cancelled")
            }
            if (samples == null || cancellationGeneration.get() != requestGeneration) {
                outputFile.delete()
                return TtsSynthesisResult(
                    status = TtsSynthesisStatus.CANCELLED,
                    error = "Supertonic synthesis stopped",
                )
            }
            if (samples.isNotEmpty()) {
                withContext(Dispatchers.IO) { writePcm16Wav(outputFile.toOkioPath(), samples, sampleRate) }
            }
            Log.i(
                TAG,
                "Supertonic synthesize done in ${System.currentTimeMillis() - startedAt}ms, " +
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
                    error = "Supertonic produced no audio",
                )
            }
        } catch (error: CancellationException) {
            outputFile.delete()
            throw error
        } catch (error: Exception) {
            outputFile.delete()
            analytics.logException(error, DiagnosticContext(screen = "reader", operation = "supertonic_synthesis", outcome = "failed"))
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
            return TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = "Supertonic model unavailable")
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
        warmUp: Boolean = true,
    ): SupertonicOnnx? {
        engine?.let { existing -> return existing }
        val files = modelManager.ensureSupertonicModel(onProgress) ?: return null
        return loadEngine(files, onProgress, warmUp)
    }

    /** Load-only variant for speak-word warm-up; can never reach the model download path. */
    private suspend fun ensureLoadedIfDownloaded(warmUp: Boolean = true): SupertonicOnnx? {
        engine?.let { existing -> return existing }
        val files = modelManager.supertonicModelFilesIfPresent() ?: return null
        return loadEngine(files, onProgress = null, warmUp = warmUp)
    }

    private suspend fun loadEngine(
        files: SupertonicModelFiles,
        onProgress: ((TtsPreparationProgress) -> Unit)?,
        warmUp: Boolean,
    ): SupertonicOnnx? {
        return loadMutex.withLock {
            engine?.let { existing -> return@withLock existing }
            onProgress?.invoke(TtsPreparationProgress.Finalizing)

            try {
                val tts = openOnnxModel(Dispatchers.IO, open = {
                    val sessions = mutableListOf<OnnxSession>()
                    try {
                        listOf(
                            files.durationPredictor, files.textEncoder, files.vectorEstimator, files.vocoder,
                        ).forEach { model -> sessions += openOnnxSession(model.toString(), deviceIntraOpThreads) }
                        SupertonicOnnx(
                            durationPredictor = sessions[0],
                            textEncoder = sessions[1],
                            vectorEstimator = sessions[2],
                            vocoder = sessions[3],
                            ttsJson = files.ttsJson.toFile().readText(),
                            unicodeIndexer = files.unicodeIndexer.toFile().readBytes(),
                            voiceStyle = files.voiceStyle.toFile().readBytes(),
                        )
                    } catch (error: Throwable) {
                        sessions.forEach(OnnxSession::close)
                        throw error
                    }
                }) { model ->
                    // A cold playback request can warm the runtime with its own sentence.
                    if (warmUp) runCatching { model.generate(WARMUP_TEXT, 0, 1f, SUPERTONIC_GENERATION_STEPS, DEFAULT_LANGUAGE) }
                }
                engine = tts
                Log.i(TAG, "Supertonic loaded: sampleRate=${tts.sampleRate} speakers=${tts.numSpeakers} warmUp=$warmUp")
                tts
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                analytics.logException(error, DiagnosticContext(screen = "reader", operation = "load_supertonic_model", outcome = "failed"))
                null
            }
        }
    }

    private fun parseSpeakerId(voiceId: String?): Int {
        val raw = voiceId?.substringAfter(':', "")
        return raw?.toIntOrNull()?.coerceIn(SUPERTONIC_VOICES.indices) ?: 0
    }

    private companion object {
        const val WARMUP_TEXT = "a"
        const val DEFAULT_LANGUAGE = "en"
        const val MIN_SPEED = TtsSpeechRate.MIN
        const val MAX_SPEED = TtsSpeechRate.MAX
        const val TAG = "SupertonicOnnxTts"
    }
}
