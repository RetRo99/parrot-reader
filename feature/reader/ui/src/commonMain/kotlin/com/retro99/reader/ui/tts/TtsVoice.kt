package com.retro99.reader.ui.tts

internal const val KOKORO_VOICE_PREFIX = "kokoro:"
internal const val SUPERTONIC_VOICE_PREFIX = "supertonic:"

/** The one voice of the typed-in speech server; which server, model and voice it means is the setup, so the id never changes. */
const val ENDPOINT_VOICE_ID = "endpoint:custom"
internal const val ENDPOINT_VOICE_PREFIX = "endpoint:"

enum class NeuralVoicePackage {
    KOKORO,
    SUPERTONIC,

    /** Piper's Slovenian voice artur (one voice, Slovenian only). */
    PIPER_SL_ARTUR,

    /** The reader's own OpenAI-compatible speech server: nothing to download; the book text goes to the typed address. */
    ENDPOINT,
}

internal fun String?.isKokoroVoice(): Boolean =
    this?.startsWith(KOKORO_VOICE_PREFIX) == true

internal fun String?.isSupertonicVoice(): Boolean =
    this?.startsWith(SUPERTONIC_VOICE_PREFIX) == true

internal fun String?.isEndpointVoice(): Boolean =
    this?.startsWith(ENDPOINT_VOICE_PREFIX) == true

fun String?.neuralVoicePackage(): NeuralVoicePackage? = when {
    isEndpointVoice() -> NeuralVoicePackage.ENDPOINT
    isKokoroVoice() -> NeuralVoicePackage.KOKORO
    isSupertonicVoice() -> NeuralVoicePackage.SUPERTONIC
    isPiperVoice() -> NeuralVoicePackage.PIPER_SL_ARTUR
    else -> null
}

data class TtsVoice(
    val id: String,
    val name: String,
    val locale: String,
    val quality: Int = 0,
    val latency: Int = 0,
    val requiresNetwork: Boolean = false,
    val isNeural: Boolean = false,
    val downloadSizeBytes: Long? = null,
    val isDownloaded: Boolean = true,
    val updateAvailable: Boolean = false,
    /** Download size of the pending update, when the manifest publishes one. */
    val updateSizeBytes: Long? = null,
    /** Display name of the region (e.g. "United States"); blank when the voice has none. */
    val regionLabel: String = "",
    /** The voice's own name ("Samantha") where the engine has one; Android's have only ids. */
    val ownName: String? = null,
) {
    val isHighQuality: Boolean
        get() = quality >= 400 || isNeural

    val needsDownload: Boolean
        get() = isNeural && !isDownloaded

    val neuralVoicePackage: NeuralVoicePackage?
        get() = id.neuralVoicePackage()
}

/** Supertonic 3's ten voices; Android and iPhone share the ids. */
internal val SUPERTONIC_VOICES: List<TtsVoice> = listOf(
    "Ivy (female)",
    "Maya (female)",
    "Clara (female)",
    "Ruby (female)",
    "Willa (female)",
    "Owen (male)",
    "Hugo (male)",
    "Felix (male)",
    "Jasper (male)",
    "Elliot (male)",
).mapIndexed { index, label ->
    TtsVoice(
        id = "$SUPERTONIC_VOICE_PREFIX$index",
        name = label,
        locale = "en",
        quality = 600,
        latency = 500,
        requiresNetwork = false,
        isNeural = true,
        isDownloaded = false,
    )
}
