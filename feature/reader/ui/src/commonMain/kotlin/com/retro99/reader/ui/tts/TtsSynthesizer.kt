package com.retro99.reader.ui.tts

import com.retro99.reader.domain.tts.endpoint.SpeechFailure
import okio.Path

enum class TtsSynthesisStatus {
    SUCCESS,
    ERROR,
    TIMEOUT,
    CANCELLED,
}

data class TtsSynthesisResult(
    val status: TtsSynthesisStatus,
    val file: Path? = null,
    val error: String? = null,
    val durationMs: Long? = null,
    /** A prepared file's recorded encoder priming, skipped when it plays (RA-25); [durationMs] is without it. */
    val primingUs: Long? = null,
    /** Answered from the cache, not made: its work time says nothing of how fast the voice is. */
    val cached: Boolean = false,
)

interface TtsSynthesizer {

    fun isReady(): Boolean

    suspend fun awaitReady(timeoutMs: Long = 3_000L): Boolean

    fun availableVoices(): List<TtsVoice>

    fun defaultVoice(): TtsVoice?

    suspend fun resolveSystemVoiceIdentity(voiceId: String?): TtsSystemVoiceIdentity? = null

    suspend fun prepareVoice(
        voiceId: String?,
        updateToLatest: Boolean = false,
        onProgress: (TtsPreparationProgress) -> Unit,
    ): Boolean = awaitReady()

    /** Model version the audio cache key is scoped to, or null for stateless voices. */
    fun activeModelVersion(voiceId: String?): String? = null

    /**
     * Loads a downloaded neural engine in the background (speak-word warm-up). Never
     * downloads or installs anything; false when the pack is absent or the voice is not neural.
     */
    suspend fun warmUp(voiceId: String?): Boolean = false

    suspend fun deleteNeuralVoicePackage(
        voicePackage: NeuralVoicePackage,
    ): Boolean = false

    suspend fun synthesize(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        outputFile: Path,
        /** The book's BCP 47 language, null when unknown. Only Supertonic uses it (RA-62). */
        language: String?,
    ): TtsSynthesisResult

    /** Automatic System preparation refuses a voice that cannot still match its frozen identity. */
    suspend fun synthesizeExactSystem(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        expectedIdentity: TtsSystemVoiceIdentity,
        outputFile: Path,
        language: String?,
    ): TtsSynthesisResult = TtsSynthesisResult(
        status = TtsSynthesisStatus.ERROR,
        error = "Exact System voice synthesis is unavailable",
    )

    /** Live car playback may only use a voice already installed on this device. */
    suspend fun synthesizeOffline(
        text: String, voiceId: String?, rate: Float, pitch: Float, outputFile: Path, language: String?,
    ): TtsSynthesisResult = TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = "Offline voice unavailable")

    suspend fun synthesizeAutomatic(
        text: String,
        voiceId: String?,
        rate: Float,
        pitch: Float,
        expectedSystemIdentity: TtsSystemVoiceIdentity?,
        outputFile: Path,
        language: String?,
    ): TtsSynthesisResult = if (expectedSystemIdentity != null) {
        synthesizeExactSystem(text, voiceId, rate, pitch, expectedSystemIdentity, outputFile, language)
    } else {
        TtsSynthesisResult(TtsSynthesisStatus.ERROR, error = "Automatic neural synthesis is unavailable")
    }

    /** Why the last sentence from the typed-in speech server failed, null when it worked or the server is not in use (the screen names it plainly). */
    fun lastEndpointFailure(): SpeechFailure? = null

    fun stop()

    suspend fun release()
}
