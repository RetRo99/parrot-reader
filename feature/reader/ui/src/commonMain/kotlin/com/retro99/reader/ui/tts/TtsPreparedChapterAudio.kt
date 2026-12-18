package com.retro99.reader.ui.tts

/**
 * What prepared audio exists for one chapter, read for the voice, speed and pitch selected
 * right now. The store itself is Android-only; this is the shape the screen sees.
 */
sealed interface TtsPreparedChapterAudio {

    data object NotPrepared : TtsPreparedChapterAudio

    /** [done] of [total] sentences are on disk for the current settings. */
    data class Partial(val done: Int, val total: Int, val bytes: Long = 0) : TtsPreparedChapterAudio

    data class Ready(
        val bytes: Long,
        val preparedWhileCharging: Boolean = false,
        val preparedLastNight: Boolean = false,
        val anotherVoice: Boolean = false,
        val anotherVoiceId: String? = null,
        val fromAnotherDevice: Boolean = false,
        val readLive: Boolean = false,
    ) : TtsPreparedChapterAudio

    /** A partial made with a different voice is never played into the current voice. */
    data class PartialAnotherVoice(
        val voiceId: String?,
        val done: Int,
        val total: Int,
        val canContinueWithSavedVoice: Boolean,
        val bytes: Long = 0,
    ) : TtsPreparedChapterAudio
}
