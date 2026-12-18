package com.retro99.reader.ui.align

import com.retro99.epub.implementation.narration.NarrationUnit
import com.retro99.epub.implementation.narration.UnitTime
import com.retro99.reader.domain.align.GapAligner
import com.retro99.reader.domain.align.HeardWord
import com.retro99.reader.domain.align.LOUDNESS_FRAME_MS
import com.retro99.reader.domain.align.PauseFinder
import com.retro99.reader.domain.align.alignWords
import com.retro99.reader.domain.align.pauseEndIn
import com.retro99.reader.domain.align.sentenceEnd
import com.retro99.reader.domain.align.sentenceEndBeforeNext
import com.retro99.reader.domain.align.silenceStarts

/**
 * What the speech pass heard, laid over the book's text units: the result for each chapter lists, for each unit,
 * the audio file and the start and end inside it, or null when the audio never reached that text (front matter,
 * licence text, a part the narrator skipped). A unit starts where its first word that got a time starts. It ends where
 * the next timed unit of the same file starts (the end of the file for the last), or, with [loudness] (one curve per file,
 * [AsrResult.loudness]), at the first silence after its last word when that word was heard ([sentenceEnd]), else at the last
 * silence before the next unit that begins after its last heard word ([sentenceEndBeforeNext]): the clip then
 * holds the sentence and not the pause or the unread text after it. Players keep the sentence marked until the next clip
 * starts and play on, but take 0.2 s past a chapter's last clip for the chapter's end (NarrationClock.ended), so the
 * last timed unit of a chapter always runs to the next start. Project Gutenberg's start and end lines are never timed.
 * [trackDurationsMs] are the files' lengths in order; [heard] times are on the files laid end to end.
 */
internal fun timeUnits(
    chapters: List<List<NarrationUnit>>,
    heard: List<HeardWord>,
    trackDurationsMs: List<Long>,
    gapAligner: GapAligner? = null,
    pauses: PauseFinder? = null,
    loudness: List<ByteArray?>? = null,
): List<List<UnitTime?>> {
    val units = chapters.flatten()
    val words = ArrayList<String>()
    val firstWord = IntArray(units.size)
    val headings = ArrayList<Int>()
    units.forEachIndexed { i, unit ->
        firstWord[i] = words.size
        // Nobody reads the marker lines; the narrator's closing "end of <title>" must not time one (QA-BUG-0503).
        if (!gutenbergMarker.containsMatchIn(unit.text)) words += unit.text.split(Regex("\\s+")).filter { it.isNotEmpty() }
        // A one word unit in a heading or paragraph of its own may be a bare chapter numeral ("II."); the same word inside a paragraph is not.
        if (unit.ownBlock && words.size - firstWord[i] == 1) headings += firstWord[i]
    }
    val wordEnd = LongArray(words.size) { -1L }
    val wordMs = alignWords(words, heard, gapAligner, BooleanArray(words.size).also { for (f in firstWord) if (f < it.size) it[f] = true }, pauses, wordEnd, BooleanArray(words.size).also { for (h in headings) it[h] = true })
    val chapterOf = chapters.flatMapIndexed { c, list -> list.map { c } }
    val silences = arrayOfNulls<IntArray>(trackDurationsMs.size)
    fun silencesOf(track: Int): IntArray? = silences[track] ?: loudness?.getOrNull(track)?.let(::silenceStarts)?.also { silences[track] = it }
    val offsets = LongArray(trackDurationsMs.size + 1)
    for (i in trackDurationsMs.indices) offsets[i + 1] = offsets[i] + trackDurationsMs[i]
    fun trackOf(ms: Long): Int = (offsets.indexOfLast { it <= ms }).coerceIn(0, trackDurationsMs.lastIndex)

    // A sentence's timed words, without the ones detached from the rest by a long jump (the narrator's "chapter two" outro matched
    // the heading "Chapter III" 40 s before it, or a stray word far after the sentence): first and last of what is left.
    val spans = Array(units.size) { i ->
        val end = if (i + 1 < units.size) firstWord[i + 1] else words.size
        val times = (firstWord[i] until end).map { wordMs[it] }.filter { it >= 0 }.toMutableList()
        while (times.size > 1 && times[1] - times[0] > MAX_DETACH_MS) times.removeAt(0)
        while (times.size > 1 && times[times.lastIndex] - times[times.lastIndex - 1] > MAX_DETACH_MS) times.removeAt(times.lastIndex)
        if (times.isEmpty()) null else times.first() to times.last()
    }
    // Where each unit's last word was last heard, when that word is the unit's final one and it was heard (-1: not known).
    val heardEnd = LongArray(units.size) { i ->
        val last = (if (i + 1 < units.size) firstWord[i + 1] else words.size) - 1
        val span = spans[i]
        if (span != null && last >= firstWord[i] && wordMs[last] == span.second) wordEnd[last] else -1L
    }
    val startMs = LongArray(units.size) { spans[it]?.first ?: -1L }
    val timed = units.indices.filter { startMs[it] >= 0 }
    val out = arrayOfNulls<UnitTime>(units.size)
    for ((n, i) in timed.withIndex()) {
        val track = trackOf(startMs[i])
        val begin = startMs[i] - offsets[track]
        val nextUnit = timed.getOrNull(n + 1)
        val next = nextUnit?.let { startMs[it] }
        val lastTrack = trackOf(spans[i]!!.second)
        // The sentence runs on into the next file: the first part ends with its file, the rest is a part of its own at the start of that file.
        val tail = if (lastTrack > track) {
            val tailEnd = if (next != null && trackOf(next) == lastTrack) next - offsets[lastTrack] else trackDurationsMs[lastTrack]
            UnitTime(lastTrack, 0L, maxOf(tailEnd, MIN_UNIT_MS))
        } else null
        var end = if (tail == null && next != null && trackOf(next) == track) next - offsets[track] else trackDurationsMs[track]
        if (tail == null && nextUnit != null && trackOf(next!!) == track && chapterOf[nextUnit] == chapterOf[i]) {
            silencesOf(track)?.let {
                end = if (heardEnd[i] >= 0) sentenceEnd(it, begin, heardEnd[i] - offsets[track], end)
                else sentenceEndBeforeNext(it, begin, spans[i]!!.second - offsets[track], end)
            }
        }
        out[i] = UnitTime(track, begin, maxOf(end, begin + MIN_UNIT_MS), tail)
    }
    var at = 0
    return chapters.map { chapter -> chapter.indices.map { out[at++] } }
}

private const val MIN_UNIT_MS = 200L
private const val MAX_DETACH_MS = 8_000L

/** Samples of the audiobook's timeline (files back to back) from [fromMs] to [toMs]: what [CtcGapAligner] asks for. Blocks; call it off the main thread. */
internal fun timelineAudio(tracks: List<TrackAudio>, trackDurationsMs: List<Long>): (Long, Long) -> FloatArray? {
    val offsets = trackDurationsMs.runningFold(0L) { a, b -> a + b }
    return { fromMs, toMs ->
        val track = offsets.indexOfLast { it <= fromMs }.coerceIn(0, tracks.lastIndex)
        val end = minOf(toMs, offsets[track + 1])
        if (end <= fromMs) null else kotlinx.coroutines.runBlocking { tracks[track].read(fromMs - offsets[track], end - offsets[track]) }
    }
}

/**
 * Where the pause that holds a moment ends, from the [loudness] ([AsrResult.loudness]) of up to [PAUSE_AUDIO_MS] either side of it,
 * inside the moment's own file. No audio is decoded for it; a file without a curve (a checkpoint of an older build) has no pauses.
 */
internal fun pauseFinder(loudness: List<ByteArray?>, trackDurationsMs: List<Long>): PauseFinder {
    val offsets = trackDurationsMs.runningFold(0L) { a, b -> a + b }
    return PauseFinder { atMs ->
        val track = offsets.indexOfLast { it <= atMs }.coerceIn(0, trackDurationsMs.lastIndex)
        val level = loudness.getOrNull(track) ?: return@PauseFinder null
        val at = atMs - offsets[track]
        val from = maxOf(0L, at - PAUSE_AUDIO_MS) / LOUDNESS_FRAME_MS * LOUDNESS_FRAME_MS
        val frames = level.copyOfRange(minOf(level.size, (from / LOUDNESS_FRAME_MS).toInt()), minOf(level.size, ((at + PAUSE_AUDIO_MS) / LOUDNESS_FRAME_MS).toInt()))
        pauseEndIn(frames, at - from)?.plus(from + offsets[track])
    }
}

private const val PAUSE_AUDIO_MS = 10_000L

// Project Gutenberg's own "*** START OF / END OF THE PROJECT GUTENBERG EBOOK ... ***" lines (and the older "End of Project Gutenberg's ...").
private val gutenbergMarker = Regex("^\\W*(START|END) OF (THE |THIS )?PROJECT GUTENBERG", RegexOption.IGNORE_CASE)
