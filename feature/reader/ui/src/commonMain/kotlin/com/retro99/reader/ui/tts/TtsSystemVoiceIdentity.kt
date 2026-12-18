package com.retro99.reader.ui.tts

data class TtsSystemVoiceIdentity(
    val engine: String,
    val voiceName: String,
    val locale: String,
) {
    val isUsable: Boolean get() = engine.isNotBlank() && voiceName.isNotBlank() && locale.isNotBlank()

    fun matches(other: TtsSystemVoiceIdentity?): Boolean = isUsable && other?.isUsable == true && this == other
}
