package com.retro99.reader.ui.tts

internal fun preparedChapterSettingsForOperations(
    local: PreparedChapterState,
    current: PreparedVoiceSettings,
): PreparedVoiceSettings = (local as? PreparedChapterState.OtherSettings)?.settings ?: current

internal fun preparedChapterSettingsForContinue(
    local: PreparedChapterState,
    current: PreparedVoiceSettings,
    currentModelVersion: String?,
): PreparedVoiceSettings {
    val saved = (local as? PreparedChapterState.OtherSettings)?.settings ?: return current
    return saved.takeIf {
        it.voiceId.orEmpty() == current.voiceId.orEmpty() &&
            it.modelVersion.orEmpty() == currentModelVersion.orEmpty()
    } ?: current
}

/**
 * Whether a chapter half-prepared in another voice may be continued in it: that voice must be in the voice list right now
 * (the own voice is only listed where the phone can run it, see [ownVoiceVoices]), downloaded, at the model it was started with.
 * A voice that is not listed, such as a saved own voice on a phone that cannot run it, is never continued.
 */
internal fun savedVoiceCanContinue(
    savedVoiceId: String?,
    savedModelVersion: String?,
    voices: List<TtsVoice>,
    activeModelVersion: (String) -> String?,
): Boolean {
    savedVoiceId ?: return true
    val voice = voices.firstOrNull { candidate -> candidate.id == savedVoiceId } ?: return false
    return !voice.needsDownload && runCatching { activeModelVersion(savedVoiceId) == savedModelVersion }.getOrDefault(false)
}
