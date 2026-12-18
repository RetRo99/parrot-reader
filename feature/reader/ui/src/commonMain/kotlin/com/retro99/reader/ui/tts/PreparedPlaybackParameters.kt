package com.retro99.reader.ui.tts

import kotlin.math.roundToInt

internal fun preparedPlaybackSpeed(savedRate: Float, currentRate: Float): Float =
    if ((savedRate * 100).roundToInt() == (currentRate * 100).roundToInt()) 1f
    else (currentRate / savedRate).coerceIn(MIN_PREPARED_PLAYBACK_PARAMETER, MAX_PREPARED_PLAYBACK_PARAMETER)

/**
 * RA-56: the rate a chapter prepared for [voiceId] at [rate] holds audio made at: the capped
 * synthesis rate, or, for one prepared above Supertonic's cap before the cap existed, the rate
 * it names; the first that [holdsAudioAt] finds audio for.
 */
internal fun preparedSynthesisRate(voiceId: String?, rate: Float, holdsAudioAt: (Float) -> Boolean): Float =
    listOf(TtsSpeechRate.synthesisRate(voiceId, rate), TtsSpeechRate.coerce(rate))
        .distinct()
        .firstOrNull(holdsAudioAt)
        ?: TtsSpeechRate.synthesisRate(voiceId, rate)

internal fun preparedPlaybackPitch(
    savedVoiceIsNeural: Boolean,
    savedPitch: Float,
    currentPitch: Float,
): Float = if (savedVoiceIsNeural) {
    currentPitch.coerceIn(MIN_PREPARED_PLAYBACK_PARAMETER, MAX_PREPARED_PLAYBACK_PARAMETER)
} else {
    (currentPitch / savedPitch).coerceIn(MIN_PREPARED_PLAYBACK_PARAMETER, MAX_PREPARED_PLAYBACK_PARAMETER)
}

internal fun scaledPreparedDuration(durationMs: Long, speed: Float): Long =
    (durationMs / speed.coerceIn(MIN_PREPARED_PLAYBACK_PARAMETER, MAX_PREPARED_PLAYBACK_PARAMETER))
        .toLong()
        .coerceAtLeast(1L)

internal fun preparedPlaybackTimeline(durationsMs: List<Long>, speed: Float): TtsChapterTimeline =
    TtsChapterTimeline.fromDurations(durationsMs.map { durationMs -> scaledPreparedDuration(durationMs, speed) })

private const val MIN_PREPARED_PLAYBACK_PARAMETER = 0.25f
private const val MAX_PREPARED_PLAYBACK_PARAMETER = 4f
