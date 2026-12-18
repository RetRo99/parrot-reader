package com.retro99.reader.ui.anki

import com.retro99.reader.ui.tts.NeuralVoicePackage
import com.retro99.reader.ui.tts.TtsVoice
import com.retro99.saved.domain.anki.AnkiVoiceProblem

/** Whether the reader's chosen voice can speak sentences into files now, without downloading anything. */
internal sealed interface AnkiVoiceStatus {
    data class Ready(val voiceId: String?, val name: String) : AnkiVoiceStatus
    data class Problem(val name: String?, val problem: AnkiVoiceProblem) : AnkiVoiceStatus
}

/**
 * [selectedVoiceId] null is the phone's default voice. A system voice can always speak; a natural voice
 * needs its pack on the device, and Supertonic its terms accepted: the export never starts a download.
 */
internal fun ankiVoiceStatus(
    selectedVoiceId: String?,
    voices: List<TtsVoice>,
    defaultVoice: TtsVoice?,
    supertonicTermsAccepted: Boolean,
): AnkiVoiceStatus {
    val voice = if (selectedVoiceId == null) defaultVoice else voices.firstOrNull { it.id == selectedVoiceId }
    if (voice == null) return AnkiVoiceStatus.Problem(null, AnkiVoiceProblem.Unavailable)
    val pack = voice.neuralVoicePackage
    return when {
        pack != null && !voice.isDownloaded -> AnkiVoiceStatus.Problem(voice.name, AnkiVoiceProblem.NotDownloaded)
        pack == NeuralVoicePackage.SUPERTONIC && !supertonicTermsAccepted ->
            AnkiVoiceStatus.Problem(voice.name, AnkiVoiceProblem.TermsNotAccepted)
        else -> AnkiVoiceStatus.Ready(selectedVoiceId, voice.name)
    }
}
