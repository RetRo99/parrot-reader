package com.retro99.reader.ui.tts

import android.util.Log
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsPocketModelConfig
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.base.ownvoice.OwnVoiceAvailability
import com.retro99.base.ownvoice.mergeShortSentences
import com.retro99.base.ownvoice.ownVoiceCapChars
import com.retro99.base.ownvoice.ownVoiceConfigFor
import com.retro99.base.ownvoice.ownVoiceEngineExtra
import com.retro99.base.ownvoice.normalizeForOwnVoice
import com.retro99.base.ownvoice.ownVoiceHasFreeMemory
import com.retro99.base.ownvoice.ownVoiceMaxAudioMs
import com.retro99.base.ownvoice.ownVoiceSpokenUnits
import com.retro99.base.ownvoice.splitSentences
import com.retro99.base.ownvoice.wavToPcm16
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.Path
import okio.Path.Companion.toOkioPath
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import java.util.concurrent.atomic.AtomicInteger

/** The engine call's config for one unit: the shared reference settings plus the unit's own extra (frame limit, low temperature when short). */
internal fun ownVoiceUnitConfig(config: GenerationConfig, unit: String, spokenChars: Int, retry: Boolean = false): GenerationConfig =
    config.copy(extra = ownVoiceEngineExtra(unit, spokenChars, retry))

/**
 * The person's own voice: Pocket TTS through sherpa-onnx, cloned from the recorded sample (the reference is sent with
 * every sentence; the engine caches its encoding). English only (the router refuses other languages first). About 600 MB
 * while loaded, so the engine is let go [IDLE_RELEASE_MS] after the last sentence. No voice is listed unless the flag is
 * on, the phone passes the memory gate, the model is installed and a sample exists ([ownVoiceVoices]).
 */
@Single
class OwnVoiceSynthesizer(
    @Provided private val analytics: Analytics,
    private val environment: OwnVoiceEnvironment,
) : NeuralTtsSynthesizer {

    private var tts: OfflineTts? = null
    private val loadMutex = Mutex()
    private val generationMutex = Mutex()
    private val cancellation = AtomicInteger(0)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var idleRelease: Job? = null

    override fun isReady(): Boolean = tts != null

    override suspend fun awaitReady(timeoutMs: Long): Boolean = ensureLoaded() != null

    override fun availableVoices(): List<TtsVoice> {
        val availability = environment.availability
        if (availability != OwnVoiceAvailability.Available) return emptyList()
        return ownVoiceVoices(availability, environment.modelInstalled(), environment.samples.info() != null)
    }

    override fun defaultVoice(): TtsVoice? = null

    override suspend fun prepareVoice(voiceId: String?, updateToLatest: Boolean, onProgress: (TtsPreparationProgress) -> Unit): Boolean =
        ensureLoaded() != null

    /** A new recording is a new model version, so chapters prepared with the old sample stop counting as prepared. */
    override fun activeModelVersion(voiceId: String?): String? =
        environment.samples.info()?.let { info -> "pocket-2026-01-26-${info.sha256.take(12)}" }

    override suspend fun warmUp(voiceId: String?): Boolean = ensureLoaded() != null

    override suspend fun synthesizeIfDownloaded(
        text: String, voiceId: String?, rate: Float, pitch: Float, outputFile: Path, language: String?,
    ): TtsSynthesisResult = synthesize(text, voiceId, rate, pitch, outputFile, language)

    override suspend fun synthesize(
        text: String, voiceId: String?, rate: Float, pitch: Float, outputFile: Path, language: String?,
    ): TtsSynthesisResult {
        ownVoiceRefusal(language)?.let { return TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = it) }
        val file = outputFile.toFile()
        val reference = referenceFor() ?: return TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = "Your own voice has no recording")
        val engine = ensureLoaded() ?: return TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = "Your own voice could not be loaded")
        val generation = cancellation.get()
        return try {
            file.parentFile?.mkdirs()
            file.delete()
            val startedAt = System.currentTimeMillis()
            // Book typography (curly quotes, em dashes, no-break spaces) is not what the model was trained on: plain text first.
            val clean = normalizeForOwnVoice(text)
            // What makes the model run on is taken out here (see ownVoiceEngineText); a text with nothing to say is a short silence.
            val units = ownVoiceSpokenUnits(mergeShortSentences(splitSentences(clean)).ifEmpty { listOf(clean) })
            val config = GenerationConfig(speed = 1f, referenceAudio = reference.samples, referenceSampleRate = reference.rate, silenceScale = 0f)
            val audio = generationMutex.withLock {
                withContext(Dispatchers.Default) {
                    var sampleRate = 0
                    val parts = ArrayList<FloatArray>()
                    for (unit in units) {
                        if (cancellation.get() != generation) return@withContext null
                        // Digits and Roman numerals are read out longer than they are written ("1984." is "nineteen eighty-four").
                        val spoken = ownVoiceCapChars(unit)
                        val limit = engine.sampleRate().toLong() * ownVoiceMaxAudioMs(spoken) / 1000
                        val unitConfig = ownVoiceUnitConfig(config, unit, spoken)
                        val retryConfig = ownVoiceUnitConfig(config, unit, spoken, retry = true)
                        var kept: FloatArray? = null
                        // The model sometimes never ends a sentence (a 2-character heading made 43 s on the Samsung, about
                        // 1 sentence in 20 of a chapter does): the callback stops it past what the text can plausibly say, and a
                        // second try (the sampling is random) usually ends. A second run-on is cut and faded.
                        for (attempt in 1..ATTEMPTS) {
                            // An object, not a lambda: the native code looks up `invoke([F)Ljava/lang/Integer;`, which a
                            // desugared (invokedynamic) lambda does not have.
                            val callback = object : Function1<FloatArray, Int> {
                                var received = 0L
                                override fun invoke(samples: FloatArray): Int {
                                    received += samples.size
                                    return if (cancellation.get() != generation || received > limit) 0 else 1
                                }
                            }
                            val generated = engine.generateWithConfigAndCallback(unit, ownVoiceConfigFor(attempt, unitConfig, retryConfig), callback)
                            sampleRate = generated.sampleRate
                            if (cancellation.get() != generation) return@withContext null
                            if (generated.samples.size <= limit) {
                                kept = generated.samples
                                break
                            }
                            Log.w(TAG, "own voice ran on: attempt=$attempt chars=${unit.length} audioMs=${generated.samples.size * 1000L / generated.sampleRate} limitMs=${limit * 1000 / generated.sampleRate}")
                            if (attempt == ATTEMPTS) {
                                // Never cut in silence: the second run-on is logged as a cut and reported (without the text).
                                Log.w(TAG, "own voice run-on CUT after $ATTEMPTS attempts: chars=${unit.length} spokenChars=$spoken limitMs=${limit * 1000 / generated.sampleRate}")
                                analytics.logException(
                                    IllegalStateException("own voice run-on cut after $ATTEMPTS attempts"),
                                    DiagnosticContext(screen = "reader", operation = "own_voice_run_on", outcome = "cut"),
                                )
                                kept = generated.samples.copyOf(limit.toInt()).also { cut -> fadeOut(cut, generated.sampleRate / 12) }
                            }
                        }
                        parts += checkNotNull(kept)
                    }
                    if (cancellation.get() != generation) return@withContext null
                    if (parts.isEmpty()) return@withContext FloatArray(engine.sampleRate() * SILENCE_MS / 1000) to engine.sampleRate()
                    val gap = FloatArray(sampleRate * GAP_MS / 1000)
                    FloatArray(parts.sumOf { it.size } + gap.size * (parts.size - 1).coerceAtLeast(0)).also { out ->
                        var at = 0
                        parts.forEachIndexed { index, part ->
                            if (index > 0) at += gap.size
                            part.copyInto(out, at)
                            at += part.size
                        }
                    } to sampleRate
                }
            }
            scheduleIdleRelease()
            if (audio == null) {
                return TtsSynthesisResult(TtsSynthesisStatus.CANCELLED, error = "Your own voice was stopped")
            }
            val (samples, sampleRate) = audio
            if (samples.isEmpty()) return TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = "Your own voice produced no audio")
            withContext(Dispatchers.IO) { writePcm16Wav(outputFile, samples, sampleRate) }
            val audioMs = samples.size * 1000L / sampleRate
            val tookMs = System.currentTimeMillis() - startedAt
            // The text itself is never logged; the real-time factor is what the device checks read.
            Log.i(TAG, "own voice synthesized: units=${units.size} chars=${text.length} audioMs=$audioMs tookMs=$tookMs rtf=${"%.2f".format(tookMs.toDouble() / audioMs)}")
            TtsSynthesisResult(TtsSynthesisStatus.SUCCESS, outputFile, durationMs = audioMs)
        } catch (error: CancellationException) {
            file.delete()
            throw error
        } catch (error: Throwable) {
            file.delete()
            analytics.logException(Exception(error), DiagnosticContext(screen = "reader", operation = "own_voice_synthesis", outcome = "failed"))
            TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = error.message)
        }
    }

    override fun stop() {
        cancellation.incrementAndGet()
    }

    override suspend fun release() {
        stop()
        idleRelease?.cancel()
        loadMutex.withLock { generationMutex.withLock { tts?.release(); tts = null } }
    }

    private fun fadeOut(samples: FloatArray, length: Int) {
        val n = minOf(length, samples.size)
        for (i in 0 until n) samples[samples.size - n + i] *= 1f - (i + 1f) / n
    }

    private val references = OwnVoiceReferenceCache()

    private fun referenceFor(): OwnVoiceReference? {
        val info = environment.samples.info() ?: return null
        return references.get(info.sha256) {
            val wav = environment.samples.loadWav()?.let(::wavToPcm16) ?: return@get null
            OwnVoiceReference(FloatArray(wav.pcm.size) { wav.pcm[it] / 32768f }, wav.sampleRate, info.sha256)
        }
    }

    /** The voice was deleted: whatever is generating stops, and the decoded recording leaves memory. */
    fun forgetVoice() {
        stop()
        references.clear()
    }

    private suspend fun ensureLoaded(): OfflineTts? {
        tts?.let { return it }
        return loadMutex.withLock {
            tts?.let { return@withLock it }
            if (!environment.modelInstalled() || environment.availability != com.retro99.base.ownvoice.OwnVoiceAvailability.Available) return@withLock null
            // Once per load: a file that changed after the install (a flipped byte keeps its size) is never given to the engine.
            if (!withContext(Dispatchers.IO) { environment.modelVerified() }) {
                Log.w(TAG, "own voice not loaded: the model files do not match their install record")
                return@withLock null
            }
            if (!ownVoiceHasFreeMemory(environment.availableMemoryBytes())) {
                Log.w(TAG, "own voice not loaded: not enough free memory")
                return@withLock null
            }
            withContext(Dispatchers.IO) {
                try {
                    val dir = environment.modelDirectory
                    val config = OfflineTtsConfig(
                        model = OfflineTtsModelConfig(
                            pocket = OfflineTtsPocketModelConfig(
                                lmFlow = (dir / "lm_flow.int8.onnx").toString(),
                                lmMain = (dir / "lm_main.int8.onnx").toString(),
                                encoder = (dir / "encoder.onnx").toString(),
                                decoder = (dir / "decoder.int8.onnx").toString(),
                                textConditioner = (dir / "text_conditioner.onnx").toString(),
                                vocabJson = (dir / "vocab.json").toString(),
                                tokenScoresJson = (dir / "token_scores.json").toString(),
                            ),
                            // The spike: more threads than fast cores is much slower; four is the measured best.
                            numThreads = THREADS,
                        ),
                    )
                    // A native abort here cannot be caught: the guard's marker is what the next start finds, and the voice
                    // is then off on this phone (availability CrashedOnLoad) instead of crashing at every use.
                    environment.loadGuard.loading { OfflineTts(config = config) }
                        .also { tts = it; Log.i(TAG, "own voice loaded: sampleRate=${it.sampleRate()}") }
                } catch (error: Throwable) {
                    analytics.logException(Exception(error), DiagnosticContext(screen = "reader", operation = "load_own_voice", outcome = "failed"))
                    null
                }
            }
        }
    }

    private fun scheduleIdleRelease() {
        idleRelease?.cancel()
        idleRelease = scope.launch {
            delay(IDLE_RELEASE_MS)
            loadMutex.withLock { generationMutex.withLock { tts?.release(); tts = null } }
        }
    }

    private companion object {
        const val TAG = "OwnVoice"
        const val THREADS = 4
        const val GAP_MS = 150
        const val SILENCE_MS = 500
        const val ATTEMPTS = 2
        const val IDLE_RELEASE_MS = 120_000L
    }
}
