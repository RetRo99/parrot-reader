package com.retro99.reader.ui.tts

import com.retro99.base.bookLanguageCode

/**
 * The device voice that speaks a whole sentence in [language] (the translation in language mode), or null when none can.
 * Unlike [resolveWordVoice] this is not English only: any offline system voice of the language counts. Neural voices are
 * left out, so a sentence can never start a pack download. Preference: the chosen voice, the engine default, then the
 * best of the rest.
 */
fun resolveSentenceVoice(
    language: String,
    selectedVoiceId: String?,
    voices: List<TtsVoice>,
    defaultSystemVoiceId: String?,
): TtsVoice? {
    val code = bookLanguageCode(language) ?: return null
    val candidates = voices.filter { voice ->
        bookLanguageCode(voice.locale) == code && !voice.requiresNetwork && !voice.isNeural && voice.neuralVoicePackage == null
    }
    return candidates.firstOrNull { voice -> voice.id == selectedVoiceId }
        ?: candidates.firstOrNull { voice -> voice.id == defaultSystemVoiceId }
        ?: candidates.sortedWith(compareByDescending<TtsVoice> { voice -> voice.quality }.thenBy { voice -> voice.latency }.thenBy { voice -> voice.name })
            .firstOrNull()
}
