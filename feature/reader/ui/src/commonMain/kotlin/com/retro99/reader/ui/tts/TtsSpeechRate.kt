package com.retro99.reader.ui.tts

internal object TtsSpeechRate {

    const val MIN = 0.5f
    const val MAX = 2.0f

    /** RA-56: past 1.5x Supertonic squeezes its words and cuts the last one; the player does the rest. */
    const val SUPERTONIC_MAX_SYNTHESIS = 1.5f

    fun coerce(rate: Float): Float = rate.coerceIn(MIN, MAX)

    /** The rate [voiceId] synthesizes at for [rate]: every clip, cache key and preparation uses it. */
    fun synthesisRate(voiceId: String?, rate: Float): Float = when {
        // The own voice's engine has no speed control: it always speaks at 1 and the player changes the speed.
        voiceId.isOwnVoice() -> 1f
        voiceId.isSupertonicVoice() -> coerce(rate).coerceAtMost(SUPERTONIC_MAX_SYNTHESIS)
        else -> coerce(rate)
    }

    /** The player's speed for a live clip made at [synthesisRate], pitch kept: 1 unless capped. */
    fun playerSpeed(voiceId: String?, rate: Float): Float = coerce(rate) / synthesisRate(voiceId, rate)
}
