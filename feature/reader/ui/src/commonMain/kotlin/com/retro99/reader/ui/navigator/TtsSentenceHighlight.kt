package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.tts.TtsReadAloudEngine
import com.retro99.reader.ui.tts.TtsSentence
import kotlinx.coroutines.flow.combine

/**
 * Highlights the engine's sentence (and lets the page turn with it) once its length is known,
 * and only while reading is on: a sentence that arrives while paused in a wait becomes ready
 * silently, and is shown when reading resumes (RA-22).
 */
internal suspend fun followSentenceHighlight(
    engine: TtsReadAloudEngine,
    apply: suspend (sentence: TtsSentence, durationMs: Long) -> Unit,
) {
    var shown: Pair<TtsSentence, Long>? = null
    combine(engine.currentSentence, engine.currentSentenceDurationMs, engine.isSessionRunning) { sentence, durationMs, running ->
        Triple(sentence, durationMs, running)
    }.collect { (sentence, durationMs, running) ->
        if (sentence == null || durationMs <= 0L) {
            // A new start of the same sentence shows it again, as before.
            shown = null
            return@collect
        }
        if (!running || shown == sentence to durationMs) return@collect
        shown = sentence to durationMs
        apply(sentence, durationMs)
    }
}
