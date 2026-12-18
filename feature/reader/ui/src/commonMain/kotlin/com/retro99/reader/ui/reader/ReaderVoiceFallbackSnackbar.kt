package com.retro99.reader.ui.reader

import com.retro99.reader.ui.navigator.TtsVoiceFallback
import com.retro99.reader.ui.tts.NeuralVoicePackage
import com.retro99.reader.ui.tts.TtsVoice

/**
 * What [ReaderViewState.ttsVoiceFallback] (the snackbar) takes for [reason]. The memory messages are shown inside the Listening sheet
 * while it is open (a snackbar there sits under the sheet and was never seen), and as a snackbar when it is closed; the other
 * fallbacks are a snackbar as before. Null: leave the snackbar as it is.
 */
internal fun voiceFallbackToShow(reason: TtsVoiceFallback, sheetVisible: Boolean): TtsVoiceFallback? = when {
    // Not a fallback: the voice is asked again next time, and the open sheet says why it did not load.
    reason == TtsVoiceFallback.OTHER_VOICE_IN_USE -> null
    sheetVisible && (reason == TtsVoiceFallback.LOW_MEMORY || reason == TtsVoiceFallback.LOAD_FAILED) -> null
    else -> reason
}

/** The notice the open Listening sheet shows for [voice], from the fallbacks per package; only for the voice it concerns. */
internal fun voiceNoticeFor(voice: TtsVoice?, fallbacks: Map<NeuralVoicePackage, TtsVoiceFallback>): TtsVoiceFallback? =
    voice?.neuralVoicePackage?.let(fallbacks::get)

/** The voice that is reading: the system voice (null) while the chosen neural voice has given way (QA-BUG-0312), else [voice]. */
internal fun readingVoice(voice: TtsVoice?, fallbacks: Map<NeuralVoicePackage, TtsVoiceFallback>): TtsVoice? =
    voice.takeUnless { voiceNoticeFor(it, fallbacks) != null }
