package com.retro99.reader.ui.tts

/** Packs whose use is gated by in-app terms; any other pack needs none. */
val NeuralVoicePackage.requiresTerms: Boolean
    get() = this == NeuralVoicePackage.SUPERTONIC

/**
 * Which downloaded natural voice pack to load before Play, or null for none. The same rule for every pack:
 * read-aloud on, no voice preview open, the chosen voice one of the pack's, the pack already installed
 * (nothing ever downloads for this), and its terms accepted when it has any.
 */
fun naturalVoiceToPreload(
    readAloudOn: Boolean,
    previewIdle: Boolean,
    voiceId: String?,
    isInstalled: Boolean,
    termsAccepted: Boolean,
): NeuralVoicePackage? {
    val pack = voiceId.neuralVoicePackage() ?: return null
    if (!readAloudOn || !previewIdle || !isInstalled) return null
    if (pack.requiresTerms && !termsAccepted) return null
    return pack
}
