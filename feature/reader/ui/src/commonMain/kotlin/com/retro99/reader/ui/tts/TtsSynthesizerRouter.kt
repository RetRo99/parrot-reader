package com.retro99.reader.ui.tts

import co.touchlab.kermit.Logger
import com.retro99.reader.domain.tts.endpoint.SpeechFailure
import okio.Path

/**
 * A downloadable voice engine (Kokoro, Supertonic). Automatic preparation must never start
 * a download, so it asks for synthesis only when the pack is already on the device.
 */
interface NeuralTtsSynthesizer : TtsSynthesizer {
    suspend fun synthesizeIfDownloaded(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        outputFile: Path,
        language: String?,
    ): TtsSynthesisResult
}

/**
 * Sends each voice to its engine: the system voice, Kokoro, Supertonic or Piper's Slovenian artur. Each platform
 * subclasses it with its own engines and binds it as the [TtsSynthesizer]; a platform without Piper leaves
 * [piperSynthesizer] at its default, which has no voices.
 */
open class TtsSynthesizerRouter(
    private val systemSynthesizer: TtsSynthesizer,
    private val kokoroSynthesizer: NeuralTtsSynthesizer,
    private val supertonicSynthesizer: NeuralTtsSynthesizer,
    private val piperSynthesizer: NeuralTtsSynthesizer = UnavailableNeuralSynthesizer,
    private val endpointSynthesizer: NeuralTtsSynthesizer = UnavailableNeuralSynthesizer,
    private val ownVoiceSynthesizer: NeuralTtsSynthesizer = UnavailableNeuralSynthesizer,
) : TtsSynthesizer {

    override fun isReady(): Boolean =
        systemSynthesizer.isReady() ||
                kokoroSynthesizer.isReady() ||
                supertonicSynthesizer.isReady() ||
                piperSynthesizer.isReady() ||
                ownVoiceSynthesizer.isReady()

    override suspend fun awaitReady(timeoutMs: Long): Boolean = awaitSynthesizerReady(
        timeoutMs = timeoutMs,
        isNeuralPackUsable = {
            kokoroSynthesizer.availableVoices().any { voice -> voice.isDownloaded } ||
                    supertonicSynthesizer.availableVoices().any { voice -> voice.isDownloaded } ||
                    piperSynthesizer.availableVoices().any { voice -> voice.isDownloaded } ||
                    ownVoiceSynthesizer.availableVoices().any { voice -> voice.isDownloaded }
        },
        awaitSystemReady = { timeout -> systemSynthesizer.awaitReady(timeout) },
    )

    override fun availableVoices(): List<TtsVoice> =
        systemSynthesizer.availableVoices() +
                kokoroSynthesizer.availableVoices() +
                supertonicSynthesizer.availableVoices() +
                piperSynthesizer.availableVoices() +
                endpointSynthesizer.availableVoices() +
                ownVoiceSynthesizer.availableVoices()

    override fun defaultVoice(): TtsVoice? =
        systemSynthesizer.defaultVoice() ?: kokoroSynthesizer.defaultVoice()

    override suspend fun prepareVoice(
        voiceId: String?,
        updateToLatest: Boolean,
        onProgress: (TtsPreparationProgress) -> Unit,
    ): Boolean = if (voiceId.isOwnVoice()) ownVoiceSynthesizer.prepareVoice(voiceId, updateToLatest, onProgress) else when (voiceId.neuralVoicePackage()) {
        NeuralVoicePackage.KOKORO -> {
            kokoroSynthesizer.prepareVoice(voiceId, updateToLatest, onProgress)
        }

        NeuralVoicePackage.SUPERTONIC -> {
            supertonicSynthesizer.prepareVoice(voiceId, updateToLatest, onProgress)
        }

        NeuralVoicePackage.PIPER_SL_ARTUR -> {
            piperSynthesizer.prepareVoice(voiceId, updateToLatest, onProgress)
        }

        NeuralVoicePackage.ENDPOINT -> endpointSynthesizer.prepareVoice(voiceId, updateToLatest, onProgress)

        null -> systemSynthesizer.awaitReady()
    }

    override fun activeModelVersion(voiceId: String?): String? =
        if (voiceId.isOwnVoice()) ownVoiceSynthesizer.activeModelVersion(voiceId) else when (voiceId.neuralVoicePackage()) {
            NeuralVoicePackage.KOKORO -> kokoroSynthesizer.activeModelVersion(voiceId)
            NeuralVoicePackage.SUPERTONIC -> supertonicSynthesizer.activeModelVersion(voiceId)
            NeuralVoicePackage.PIPER_SL_ARTUR -> piperSynthesizer.activeModelVersion(voiceId)
            NeuralVoicePackage.ENDPOINT -> endpointSynthesizer.activeModelVersion(voiceId)
            null -> null
        }

    override suspend fun resolveSystemVoiceIdentity(voiceId: String?): TtsSystemVoiceIdentity? =
        if (voiceId.isOwnVoice() || voiceId.neuralVoicePackage() != null) null
        else systemSynthesizer.resolveSystemVoiceIdentity(voiceId)

    override suspend fun synthesizeExactSystem(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        expectedIdentity: TtsSystemVoiceIdentity,
        outputFile: Path,
        language: String?,
    ): TtsSynthesisResult = systemSynthesizer.synthesizeExactSystem(
        text, voiceId, rate, pitch, expectedIdentity, outputFile, language,
    )

    override suspend fun synthesizeOffline(
        text: String, voiceId: String?, rate: Float, pitch: Float, outputFile: Path, language: String?,
    ): TtsSynthesisResult {
        if (voiceId.isEndpointVoice()) return TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = "Voice requires network")
        if (voiceId.isOwnVoice()) return ownVoiceSynthesizer.synthesizeIfDownloaded(text, voiceId, rate, pitch, outputFile, language)
        val identity = if (voiceId.neuralVoicePackage() == null) resolveSystemVoiceIdentity(voiceId) else null
        return synthesizeAutomatic(text, voiceId, rate, pitch, identity, outputFile, language)
    }

    override suspend fun synthesizeAutomatic(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        expectedSystemIdentity: TtsSystemVoiceIdentity?,
        outputFile: Path,
        language: String?,
    ): TtsSynthesisResult {
        logSynthesize(voiceId)
        // Automatic (charging-time) preparation never uses the own voice: it is made when the person asks for it.
        if (voiceId.isOwnVoice()) return TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = OWN_VOICE_NOT_AUTOMATIC_ERROR)
        return when (voiceId.neuralVoicePackage()) {
            NeuralVoicePackage.KOKORO -> kokoroSynthesizer.synthesizeIfDownloaded(text, voiceId, rate, pitch, outputFile, language)
            NeuralVoicePackage.SUPERTONIC -> supertonicSynthesizer.synthesizeIfDownloaded(text, voiceId, rate, pitch, outputFile, language)
            NeuralVoicePackage.PIPER_SL_ARTUR -> piperSynthesizer.synthesizeIfDownloaded(text, voiceId, rate, pitch, outputFile, language)
            NeuralVoicePackage.ENDPOINT -> endpointSynthesizer.synthesizeIfDownloaded(text, voiceId, rate, pitch, outputFile, language)
            null -> expectedSystemIdentity?.let { identity ->
                systemSynthesizer.synthesizeExactSystem(text, voiceId, rate, pitch, identity, outputFile, language)
            } ?: TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = "System voice identity is unavailable")
        }
    }

    /** One line for every generated sentence, whoever asked, so "nothing was generated" can be shown. */
    private fun logSynthesize(voiceId: String?) {
        val engineName = voiceId.traceEngineName()
        Logger.i(tag = "TtsRouter") { "synthesize voice=$voiceId engine=$engineName" }
    }

    override suspend fun warmUp(voiceId: String?): Boolean =
        if (voiceId.isOwnVoice()) ownVoiceSynthesizer.warmUp(voiceId) else when (voiceId.neuralVoicePackage()) {
            NeuralVoicePackage.KOKORO -> kokoroSynthesizer.warmUp(voiceId)
            NeuralVoicePackage.SUPERTONIC -> supertonicSynthesizer.warmUp(voiceId)
            NeuralVoicePackage.PIPER_SL_ARTUR -> piperSynthesizer.warmUp(voiceId)
            NeuralVoicePackage.ENDPOINT -> endpointSynthesizer.warmUp(voiceId)
            null -> false
        }

    override suspend fun deleteNeuralVoicePackage(
        voicePackage: NeuralVoicePackage,
    ): Boolean = when (voicePackage) {
        NeuralVoicePackage.KOKORO -> {
            kokoroSynthesizer.deleteNeuralVoicePackage(voicePackage)
        }

        NeuralVoicePackage.SUPERTONIC -> {
            supertonicSynthesizer.deleteNeuralVoicePackage(voicePackage)
        }

        NeuralVoicePackage.PIPER_SL_ARTUR -> {
            piperSynthesizer.deleteNeuralVoicePackage(voicePackage)
        }

        NeuralVoicePackage.ENDPOINT -> false
    }

    override suspend fun synthesize(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        outputFile: Path,
        language: String?,
    ): TtsSynthesisResult {
        if (voiceId.isOwnVoice()) {
            logSynthesize(voiceId)
            return ownVoiceRefusal(language)?.let { TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = it) }
                ?: ownVoiceSynthesizer.synthesize(text, voiceId, rate, pitch, outputFile, language)
        }
        val synthesizer = when (voiceId.neuralVoicePackage()) {
            NeuralVoicePackage.KOKORO -> kokoroSynthesizer
            NeuralVoicePackage.SUPERTONIC -> supertonicSynthesizer
            NeuralVoicePackage.PIPER_SL_ARTUR -> piperSynthesizer
            NeuralVoicePackage.ENDPOINT -> endpointSynthesizer
            null -> systemSynthesizer
        }
        logSynthesize(voiceId)
        return synthesizer.synthesize(text, voiceId, rate, pitch, outputFile, language)
    }

    override fun stop() {
        systemSynthesizer.stop()
        kokoroSynthesizer.stop()
        supertonicSynthesizer.stop()
        piperSynthesizer.stop()
        endpointSynthesizer.stop()
        ownVoiceSynthesizer.stop()
    }

    override fun lastEndpointFailure(): SpeechFailure? = endpointSynthesizer.lastEndpointFailure()

    override suspend fun release() {
        systemSynthesizer.release()
        kokoroSynthesizer.release()
        supertonicSynthesizer.release()
        piperSynthesizer.release()
        endpointSynthesizer.release()
        ownVoiceSynthesizer.release()
    }
}

/** A neural engine this platform does not have yet: no voices, nothing to synthesize. */
internal object UnavailableNeuralSynthesizer : NeuralTtsSynthesizer {
    private val unavailable = TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = "Voice engine not available here")

    override fun isReady(): Boolean = false
    override suspend fun awaitReady(timeoutMs: Long): Boolean = false
    override fun availableVoices(): List<TtsVoice> = emptyList()
    override fun defaultVoice(): TtsVoice? = null
    override suspend fun prepareVoice(
        voiceId: String?,
        updateToLatest: Boolean,
        onProgress: (TtsPreparationProgress) -> Unit,
    ): Boolean = false

    override suspend fun synthesize(text: String, voiceId: String?, rate: Float, pitch: Float, outputFile: Path, language: String?) = unavailable
    override suspend fun synthesizeIfDownloaded(text: String, voiceId: String?, rate: Float, pitch: Float, outputFile: Path, language: String?) =
        unavailable

    override fun stop() = Unit
    override suspend fun release() = Unit
}

/**
 * Whether anything can speak, for the readiness gate in front of the word speaker and the
 * voice list. The decision lives here, apart from the engines, and is tested on its own.
 *
 * An installed, usable neural pack is ready at once: it needs no system engine, and waiting on
 * one that is missing or slow to initialise is what hid the word speaker on a neural-only
 * phone. With no neural pack the system engine is waited for, as before.
 */
internal suspend fun awaitSynthesizerReady(
    timeoutMs: Long,
    isNeuralPackUsable: () -> Boolean,
    awaitSystemReady: suspend (Long) -> Boolean,
): Boolean = isNeuralPackUsable() || awaitSystemReady(timeoutMs)
