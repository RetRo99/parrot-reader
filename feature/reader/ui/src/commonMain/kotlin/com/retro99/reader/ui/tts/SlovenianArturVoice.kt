package com.retro99.reader.ui.tts

import com.retro99.base.bookLanguageCode

/**
 * The one switch for Piper's Slovenian voice (sl_SI-artur-medium, ARTUR / CLARIN.SI data, CC BY-SA 4.0). Off until the
 * owner approves the sound; the voice only appears, is only offered and is only picked while it is on (docs/sl-artur-report.txt).
 */
internal const val SLOVENIAN_ARTUR_VOICE = false

internal const val PIPER_VOICE_PREFIX = "piper:"

/** artur's id in the voice list: one speaker, Slovenian only. */
internal const val ARTUR_VOICE_ID = "${PIPER_VOICE_PREFIX}sl_SI-artur-medium"

internal fun String?.isPiperVoice(): Boolean = this?.startsWith(PIPER_VOICE_PREFIX) == true

/** The one voice of the artur pack; the pack's state (downloaded, size, update) is filled in by the synthesizer. */
internal val ARTUR_VOICE = TtsVoice(
    id = ARTUR_VOICE_ID,
    name = "Artur",
    locale = "sl-SI",
    quality = 600,
    latency = 300,
    isNeural = true,
    isDownloaded = false,
)

/**
 * The artur voice to offer when a book is opened, or null for no offer: the voice is switched on, the book is
 * Slovenian, the pack is listed but not installed, and this language was not answered before ([answered]: "Download"
 * or "No thanks" both count, so the offer comes once per language).
 */
internal fun arturToOffer(
    bookLanguage: String?,
    voices: List<TtsVoice>,
    answered: Boolean,
    enabled: Boolean = SLOVENIAN_ARTUR_VOICE,
): TtsVoice? {
    if (!enabled || answered || bookLanguageCode(bookLanguage) != "sl") return null
    return voices.firstOrNull { voice -> voice.id == ARTUR_VOICE_ID && voice.needsDownload }
}

/** What the person did with the offer sheet. */
enum class ArturOfferAnswer { Download, Decline, Dismiss }

/** Whether the answer is remembered for good: only a button answers; a scrim tap or back press keeps the offer for next time. */
internal fun ArturOfferAnswer.endsOffer(): Boolean = this != ArturOfferAnswer.Dismiss
