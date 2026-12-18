package com.retro99.reader.ui.tts

import com.retro99.reader.ui.navigator.TtsPreviewState
import kotlinx.coroutines.flow.StateFlow

/** Plays a voice sample in the Voices sheet. Android: `TtsPreviewPlayer` (ExoPlayer). */
interface TtsPreviewPlayback : AutoCloseable {
    val state: StateFlow<TtsPreviewState>

    /** False when there was nothing to play or the voice could not speak it. */
    suspend fun play(chunks: List<String>, voiceId: String?, rate: Float, pitch: Float): Boolean

    fun stop()
}
