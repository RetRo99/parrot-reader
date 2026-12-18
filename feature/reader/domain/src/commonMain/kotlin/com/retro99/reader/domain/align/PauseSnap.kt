package com.retro99.reader.domain.align

/** Says where the narrator's pauses end, from the audio itself. */
fun interface PauseFinder {
    /** The end, in ms on the audiobook's timeline, of the pause that holds [atMs]; null when [atMs] is not inside a pause or the audio cannot say. */
    fun pauseEnd(atMs: Long): Long?
}

/** [pauseEndIn] for raw audio: the pause that holds [atMs] in [samples], from their [loudness]. */
fun pauseEndIn(samples: FloatArray, sampleRate: Int, atMs: Long): Long? = pauseEndIn(loudness(samples, sampleRate), atMs)

/**
 * The end, in ms from the start of [loudness] (one value per 10 ms, see [loudness]), of the pause that holds [atMs] (also from its start),
 * or null when [atMs] is not inside a pause or the pause runs on to the end of the curve. Levels are averaged over 3 frames; quiet is
 * within [PAUSE_RISE_DB] of the floor (the 10th percentile of the curve, so give it some 20 s around the moment), and a pause is
 * [PAUSE_MIN_MS] or more of quiet. Values of the accuracy study (2026-11-14, align-accuracy-study/STUDY.md, recommendation 2).
 */
fun pauseEndIn(loudness: ByteArray, atMs: Long): Long? {
    val frames = loudness.size
    val at = (atMs / LOUDNESS_FRAME_MS).toInt()
    if (atMs < 0 || at >= frames) return null
    val sorted = loudness.sortedArray()
    val rank = (frames - 1) * 0.10
    val floor = sorted[rank.toInt()] + (sorted[minOf(frames - 1, rank.toInt() + 1)] - sorted[rank.toInt()]) * (rank - rank.toInt())
    fun quiet(f: Int): Boolean {
        val from = maxOf(0, f - 1)
        val to = minOf(frames - 1, f + 1)
        var sum = 0.0
        for (k in from..to) sum += loudness[k]
        return sum / (to - from + 1) <= floor + PAUSE_RISE_DB
    }
    if (!quiet(at)) return null
    var first = at
    while (first > 0 && quiet(first - 1)) first--
    var end = at + 1
    while (end < frames && quiet(end)) end++
    return if (end == frames || (end - first) * LOUDNESS_FRAME_MS < PAUSE_MIN_MS) null else end * LOUDNESS_FRAME_MS.toLong()
}

private const val PAUSE_RISE_DB = 12.0
private const val PAUSE_MIN_MS = 150
