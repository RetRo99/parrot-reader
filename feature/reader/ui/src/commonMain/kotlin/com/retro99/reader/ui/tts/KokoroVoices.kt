package com.retro99.reader.ui.tts

// Shared by Android (KokoroOnnxSynthesizer) and iPhone (IosKokoroSynthesizer).

/** The speaker index a stored `kokoro:<n>` voice id names, for the native engine. */
internal fun parseKokoroSpeakerId(voiceId: String?): Int {
    if (voiceId?.startsWith(KOKORO_VOICE_PREFIX) != true) return KOKORO_DEFAULT_SPEAKER_ID
    return voiceId.removePrefix(KOKORO_VOICE_PREFIX).toIntOrNull()
        ?.takeIf { it in 0..27 } ?: KOKORO_DEFAULT_SPEAKER_ID
}

internal const val KOKORO_DEFAULT_SPEAKER_ID = 3

internal fun kokoroVoiceLocale(voiceId: String?): String =
    if (parseKokoroSpeakerId(voiceId) in 20..27) "en-GB" else "en-US"

/** Names the front end behind the Kokoro `activeModelVersion`; change it when phonemes change. */
internal const val KOKORO_FRONT_END = "misaki-g2p1"

/** UK voices read with the British lexicon (lexicon-gb-en.txt, misaki's GB rules). */
internal fun isBritishKokoroVoice(voiceId: String?): Boolean = kokoroVoiceLocale(voiceId) == "en-GB"

/** English speaker IDs of the Kokoro v1.0 pack (voices.bin), not list positions. */
internal val KOKORO_VOICES: List<TtsVoice> = listOf(
    3 to "Heart (US female)",
    0 to "Alloy (US female)",
    1 to "Aoede (US female)",
    2 to "Bella (US female)",
    4 to "Jessica (US female)",
    5 to "Kore (US female)",
    6 to "Nicole (US female)",
    7 to "Nova (US female)",
    8 to "River (US female)",
    9 to "Sarah (US female)",
    10 to "Sky (US female)",
    11 to "Adam (US male)",
    12 to "Echo (US male)",
    13 to "Eric (US male)",
    14 to "Fenrir (US male)",
    15 to "Liam (US male)",
    16 to "Michael (US male)",
    17 to "Onyx (US male)",
    18 to "Puck (US male)",
    19 to "Santa (US male)",
    20 to "Alice (UK female)",
    21 to "Emma (UK female)",
    22 to "Isabella (UK female)",
    23 to "Lily (UK female)",
    24 to "Daniel (UK male)",
    25 to "Fable (UK male)",
    26 to "George (UK male)",
    27 to "Lewis (UK male)",
).map { (speakerId, label) ->
    TtsVoice(
        id = "$KOKORO_VOICE_PREFIX$speakerId",
        name = label,
        locale = kokoroVoiceLocale("$KOKORO_VOICE_PREFIX$speakerId"),
        quality = 500,
        latency = 500,
        requiresNetwork = false,
        isNeural = true,
        isDownloaded = false,
    )
}
