package com.retro99.reader.domain.align

import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** One [loudness] value covers this much audio. */
const val LOUDNESS_FRAME_MS = 10

/** The quietest level [loudness] holds; digital silence is this. */
const val LOUDNESS_FLOOR_DB = -91

/**
 * How loud [samples] are: the RMS of every [LOUDNESS_FRAME_MS] in dB (0 is full scale), rounded, one byte per frame, so the speech
 * pass can keep it with its checkpoint (a 20 hour audiobook is 7 MB). Pauses ([pauseEndIn]) and silences ([silenceStarts]) are read from it.
 */
fun loudness(samples: FloatArray, sampleRate: Int): ByteArray {
    val hop = sampleRate * LOUDNESS_FRAME_MS / 1000
    return ByteArray(samples.size / hop) { f ->
        var sum = 0.0
        for (i in f * hop until (f + 1) * hop) sum += samples[i].toDouble() * samples[i]
        (20 * log10(sqrt(sum / hop) + 1e-7)).roundToInt().coerceIn(LOUDNESS_FLOOR_DB, 0).toByte()
    }
}

/**
 * Where the silences of one audio file begin, in ms from its start, in order. The level is taken over 20 ms every 10 ms; quiet is
 * under the higher of the file's 10th percentile + 6 dB and its 95th percentile - 30 dB; a silence is [MIN_SILENCE_FRAMES] or more of
 * quiet, and a click or breath shorter than [MAX_BLIP_FRAMES] between two quiet runs of [MIN_BLIP_SIDE_FRAMES] or more does not
 * split it. The bake-off's rule (align-bakeoff/BAKEOFF.md section 2, 2026-11-14), on levels rounded to 1 dB.
 */
fun silenceStarts(loudness: ByteArray): IntArray {
    val frames = loudness.size - 1
    if (frames < 1) return IntArray(0)
    // The level of two frames together, in tenths of a dB above the floor, for every pair of byte levels.
    val span = -LOUDNESS_FLOOR_DB + 1
    val power = DoubleArray(span) { 10.0.pow((it + LOUDNESS_FLOOR_DB) / 10.0) }
    val pair = IntArray(span * span) { (100 * log10((power[it / span] + power[it % span]) / 2)).roundToInt() - 10 * LOUDNESS_FLOOR_DB }
    fun level(f: Int) = pair[(loudness[f] - LOUDNESS_FLOOR_DB) * span + (loudness[f + 1] - LOUDNESS_FLOOR_DB)]
    val histogram = IntArray(10 * span + 1)
    for (f in 0 until frames) histogram[level(f)]++
    fun percentile(share: Double): Int {
        var left = (share * (frames - 1)).toInt()
        var bin = 0
        while (left >= histogram[bin]) left -= histogram[bin++]
        return bin
    }
    val quietUnder = maxOf(percentile(0.10) + 60, percentile(0.95) - 300)
    val starts = ArrayList<Int>()
    var from = -1 // the silence being gathered: quiet runs joined over blips
    var to = -1
    var lastRun = 0 // length of the quiet run that ended at [to]
    var f = 0
    while (f <= frames) {
        if (f < frames && level(f) < quietUnder) {
            var end = f
            while (end < frames && level(end) < quietUnder) end++
            val joins = from >= 0 && f - to < MAX_BLIP_FRAMES && minOf(lastRun, end - f) >= MIN_BLIP_SIDE_FRAMES
            if (!joins) {
                if (from >= 0 && to - from >= MIN_SILENCE_FRAMES) starts += from * LOUDNESS_FRAME_MS
                from = f
            }
            to = end
            lastRun = end - f
            f = end
        } else f++
    }
    if (from >= 0 && to - from >= MIN_SILENCE_FRAMES) starts += from * LOUDNESS_FRAME_MS
    return starts.toIntArray()
}

/**
 * Where the clip of a sentence that starts at [startMs] ends: [END_TAIL_MS] after the start of the first of [silences]
 * ([silenceStarts], same clock) that begins at or after [lastTokenMs], where the last token of its last word was heard (or up to
 * [END_TOKEN_SLACK_MS] before it), when that
 * silence begins within [END_REACH_MS] and before [limitMs], the next sentence's start. With a silence before [limitMs] but none
 * in reach (the last token was heard early in a long word, or the narrator read on) it is the last one before [limitMs]
 * ([sentenceEndBeforeNext]); with none at all the sentence runs into the next one and ends at [limitMs]. Never after [limitMs],
 * never before [startMs] + [END_MIN_MS]. The tail is there because the silence is called while the last sound still fades
 * (bake-off: 28 % of such ends were over 60 ms early without it; 13.1 % with 60 ms (kept: Peter Pan held-out is 2.5 points better than with 90), 9.4 % with 90, align-ends 2026-11-14).
 */
fun sentenceEnd(silences: IntArray, startMs: Long, lastTokenMs: Long, limitMs: Long): Long {
    // The token is stamped to a 40 ms frame of the speech model; the level can already be quiet by then.
    val from = lastTokenMs - END_TOKEN_SLACK_MS
    var low = 0
    var high = silences.size
    while (low < high) { val mid = (low + high) / 2; if (silences[mid] < from) low = mid + 1 else high = mid }
    val silence = silences.getOrNull(low)?.toLong()
    if (silence == null || silence >= limitMs || silence >= lastTokenMs + END_REACH_MS) return sentenceEndBeforeNext(silences, startMs, from - 1, limitMs)
    return maxOf(minOf(silence + END_TAIL_MS, limitMs), startMs + END_MIN_MS)
}

/**
 * The same for a sentence whose final word was not heard: [END_TAIL_MS] after the start of the last of [silences] that begins
 * after [lastWordMs], its last heard word, and before [limitMs], the next sentence's start: the pause before the next sentence.
 * Without one it ends at [limitMs].
 */
fun sentenceEndBeforeNext(silences: IntArray, startMs: Long, lastWordMs: Long, limitMs: Long): Long {
    var low = 0
    var high = silences.size
    while (low < high) { val mid = (low + high) / 2; if (silences[mid] < limitMs) low = mid + 1 else high = mid }
    val silence = silences.getOrNull(low - 1)?.toLong()
    val end = if (silence != null && silence > lastWordMs) minOf(silence + END_TAIL_MS, limitMs) else limitMs
    return maxOf(end, startMs + END_MIN_MS)
}

private const val MIN_SILENCE_FRAMES = 6
private const val MAX_BLIP_FRAMES = 5
private const val MIN_BLIP_SIDE_FRAMES = 3
private const val END_TAIL_MS = 60L
private const val END_REACH_MS = 1_040L
private const val END_TOKEN_SLACK_MS = 40L
private const val END_MIN_MS = 50L
