package com.retro99.reader.ui.reader

import com.retro99.reader.ui.tts.NeuralVoicePackage
import com.retro99.reader.ui.tts.TtsVoice
import com.retro99.reader.ui.tts.neuralVoicePackage

/**
 * RA-3: "Switch to Supertonic" under the Listen sheet's falling-behind line.
 * [needsTerms]: the Supertonic terms sheet comes first, as in the voice picker.
 * [downloadMb]: the pack is not on this device; picking the voice downloads it.
 */
internal data class SupertonicSwitch(val voiceId: String, val needsTerms: Boolean, val downloadMb: Int?) {
    /** The voice picker's intent for this voice; sent after the terms sheet when [needsTerms]. */
    val intent: ReaderIntent
        get() = if (needsTerms) ReaderIntent.AcceptSupertonicTermsAndSelect(voiceId) else ReaderIntent.SelectTtsVoice(voiceId)
}

internal fun supertonicSwitch(
    selectedVoiceId: String?,
    voices: List<TtsVoice>,
    lastSupertonicVoiceId: String?,
    hasAcceptedTerms: Boolean,
    preparingPackage: NeuralVoicePackage?,
): SupertonicSwitch? {
    // Only for Kokoro; and not while the pack downloads, where the picker's voices do nothing either.
    if (selectedVoiceId.neuralVoicePackage() != NeuralVoicePackage.KOKORO) return null
    if (preparingPackage == NeuralVoicePackage.SUPERTONIC) return null
    val supertonic = voices.filter { voice -> voice.neuralVoicePackage == NeuralVoicePackage.SUPERTONIC }
    // The one used last on this device, else the first the picker lists.
    val voice = supertonic.firstOrNull { voice -> voice.id == lastSupertonicVoiceId } ?: supertonic.firstOrNull() ?: return null
    return SupertonicSwitch(
        voiceId = voice.id,
        needsTerms = !hasAcceptedTerms,
        downloadMb = voice.downloadSizeBytes?.takeIf { voice.needsDownload }?.toNetworkMegabytes(),
    )
}

/**
 * RA-3 round 1: the button shows exactly where the falling-behind line shows, plus under a slow
 * voice's "You may hear pauses" card, which stands in for the line there. Never alone.
 */
internal fun supertonicSwitchShows(isFallingBehind: Boolean, state: PreparedChapterRowState?): Boolean =
    fallingBehindLineShows(isFallingBehind, state) ||
        (isFallingBehind && state is PreparedChapterRowState.NotPrepared && state.isSlow)
