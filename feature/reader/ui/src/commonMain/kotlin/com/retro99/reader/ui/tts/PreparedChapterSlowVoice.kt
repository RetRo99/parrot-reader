package com.retro99.reader.ui.tts

/**
 * Whether preparing should be offered loudly for this voice on this phone (design
 * decision 3). Two independent reasons, and either is enough:
 *
 * - **This voice generates slower than it speaks.** The real-time factor is the work this
 *   device measured divided by the length of the audio that work produced. Above 1 means a
 *   minute of listening costs more than a minute of synthesis, so live reading must stall
 *   sooner or later. It is taken over the totals rather than as a mean of per-sample
 *   factors, so a handful of short sentences cannot outvote the long ones that actually
 *   fill a chapter. At least [PREPARATION_MIN_SAMPLES] samples, as the estimate asks: a
 *   phone should not be called slow on one reading.
 * - **Live playback has already waited for synthesis twice this session.** Measurements
 *   are an average; an underrun is the thing the user heard. Two, not one, because the
 *   first can be the engine warming up.
 *
 * Quiet whenever neither is established: the design's point is that the row is invisible
 * on the phones that do not need it.
 */
internal fun preparedChapterSlowVoice(
    record: TtsPreparationSpeedRecord,
    voiceId: String?,
    underruns: Int,
): Boolean = underruns >= SLOW_UNDERRUNS || isSlowerThanRealTime(record, voiceId)

/**
 * Null-free: a voice with too few measured samples is not slow, it is unknown, and the
 * design asks for the quiet row until the device has said otherwise.
 */
private fun isSlowerThanRealTime(record: TtsPreparationSpeedRecord, voiceId: String?): Boolean {
    val usable = record.samplesByVoice[voiceId.orEmpty()].orEmpty()
        .filter { sample -> sample.workMs > 0 && sample.audioMs > 0 }
    if (usable.size < PREPARATION_MIN_SAMPLES) return false
    val workMs = usable.sumOf { sample -> sample.workMs }
    val audioMs = usable.sumOf { sample -> sample.audioMs }
    return workMs > audioMs
}

/** Two gaps in one session. The first can be the engine loading; the second is a pattern. */
internal const val SLOW_UNDERRUNS = 2
