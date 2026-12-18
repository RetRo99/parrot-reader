package com.retro99.reader.ui.tts

import com.retro99.base.ownvoice.ownVoiceAllowedForLanguage

internal const val OWN_VOICE_PREFIX = "ownvoice:"

/** The one voice of the account: the person's own, cloned from the recorded sample. */
internal const val OWN_VOICE_ID = "${OWN_VOICE_PREFIX}me"

internal fun String?.isOwnVoice(): Boolean = this?.startsWith(OWN_VOICE_PREFIX) == true

/** The voice's entry in the voice list; the engine fills in whether the model and the sample are on the phone. */
internal val OWN_VOICE_ENTRY = TtsVoice(
    id = OWN_VOICE_ID,
    name = "My voice",
    locale = "en",
    quality = 600,
    latency = 2000,
    isNeural = true,
    isDownloaded = false,
)

internal const val OWN_VOICE_NOT_ENGLISH_ERROR = "Your own voice reads English only"
internal const val OWN_VOICE_NOT_AUTOMATIC_ERROR = "Your own voice is made on request, not by automatic preparation"

/**
 * Why a synthesis for [language] must not run, or null. The engine says English phonetics over any other
 * language without an error, so the refusal is made here, before the engine. An unknown language is refused too,
 * unless the book's detected language ([detectedLanguage]) is English; a preview names the app's language.
 */
internal fun ownVoiceRefusal(language: String?, detectedLanguage: String? = null): String? {
    val effective = language?.takeIf { it.isNotBlank() } ?: detectedLanguage
    return if (ownVoiceAllowedForLanguage(effective)) null else OWN_VOICE_NOT_ENGLISH_ERROR
}

/** What the voice list shows for the own voice: nothing until it is on, allowed here, and has both its model and its sample. */
internal fun ownVoiceVoices(
    availability: com.retro99.base.ownvoice.OwnVoiceAvailability,
    modelInstalled: Boolean,
    hasSample: Boolean,
): List<TtsVoice> =
    if (availability == com.retro99.base.ownvoice.OwnVoiceAvailability.Available && modelInstalled && hasSample) {
        listOf(OWN_VOICE_ENTRY.copy(isDownloaded = true))
    } else emptyList()

/** The model's download size as the card says it (98,336,520 bytes). */
internal const val OWN_VOICE_MODEL_MB = 98
