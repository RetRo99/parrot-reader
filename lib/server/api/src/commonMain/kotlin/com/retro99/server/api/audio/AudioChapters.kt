package com.retro99.server.api.audio

import kotlinx.serialization.Serializable

/** One chapter of an audiobook, on the book's timeline (milliseconds from the start of the whole book). */
@Serializable
data class AudioChapter(val title: String, val startMs: Long, val endMs: Long) {
    val lengthMs: Long get() = endMs - startMs
}

/** Random access to a file's bytes, for the chapter readers; [read] returns fewer bytes (or none) past the end. */
interface ByteSource {
    val size: Long
    fun read(offset: Long, length: Int): ByteArray
    fun close() {}
}

/** [ByteSource] over bytes in memory (tests, and a tag already read). */
class ByteArraySource(private val bytes: ByteArray) : ByteSource {
    override val size: Long get() = bytes.size.toLong()
    override fun read(offset: Long, length: Int): ByteArray {
        if (offset < 0 || length <= 0 || offset >= bytes.size) return ByteArray(0)
        val from = offset.toInt()
        return bytes.copyOfRange(from, minOf(bytes.size.toLong(), offset + length).toInt())
    }
}

/**
 * Chapters made usable: in start order, each one ending where the next starts, the first starting at 0,
 * the last ending at [totalMs], or at its own end when that is not known; chapters that start at or past [totalMs], at the
 * same time as another, or before 0 are dropped. Never throws, and is linear after the sort.
 */
fun normalizeChapters(chapters: List<AudioChapter>, totalMs: Long?): List<AudioChapter> {
    val sorted = chapters.filter { it.startMs >= 0 && (totalMs == null || it.startMs < totalMs) }.sortedBy { it.startMs }
    val distinct = ArrayList<AudioChapter>(sorted.size)
    for (chapter in sorted) if (distinct.isEmpty() || distinct.last().startMs != chapter.startMs) distinct += chapter
    val result = ArrayList<AudioChapter>(distinct.size)
    for (index in distinct.indices) {
        val chapter = distinct[index]
        val start = if (index == 0) 0L else chapter.startMs
        val end = if (index < distinct.lastIndex) {
            distinct[index + 1].startMs
        } else {
            totalMs ?: chapter.endMs.takeIf { it > chapter.startMs }
        } ?: continue
        if (end > start) result += AudioChapter(chapter.title.trim(), start, end)
    }
    return result
}

/**
 * The book's chapters from each file's own ([perTrack], times within that file), on the book's timeline:
 * a file after others is shifted by the files before it, and a file with no chapters, when others have
 * some, is one chapter named by its [trackTitles] entry. Empty when no file has chapters, or when there
 * are several files and their lengths ([trackDurationsMs]) are not all known (they could not be placed).
 */
fun chaptersAcrossTracks(
    perTrack: List<List<AudioChapter>>,
    trackDurationsMs: List<Long>?,
    trackTitles: List<String>,
): List<AudioChapter> {
    if (perTrack.none { it.isNotEmpty() }) return emptyList()
    val durations = trackDurationsMs?.takeIf { it.size == perTrack.size }
    if (perTrack.size == 1) return normalizeChapters(perTrack[0], durations?.get(0))
    durations ?: return emptyList()
    val result = ArrayList<AudioChapter>()
    var offset = 0L
    perTrack.forEachIndexed { index, chapters ->
        val length = durations[index]
        val own = normalizeChapters(chapters, length)
        if (own.isEmpty()) {
            if (length > 0) result += AudioChapter(trackTitles.getOrNull(index).orEmpty(), offset, offset + length)
        } else {
            own.mapTo(result) { AudioChapter(it.title, it.startMs + offset, it.endMs + offset) }
        }
        offset += length
    }
    return result
}

/**
 * The chapters on a book's timeline and how they map onto its files: where a chapter starts, which one
 * a place is in, Next and Previous. [trackDurationsMs] holds every file's length (null when unknown);
 * a single file needs none.
 */
class ChapterTimeline(
    val chapters: List<AudioChapter>,
    private val trackDurationsMs: List<Long>?,
    private val trackCount: Int,
) {
    private val durations: List<Long>? = trackDurationsMs?.takeIf { it.size == trackCount && trackCount > 0 }

    /** Book time of [offsetMs] into file [trackIndex]; null when it cannot be told. */
    fun bookTimeMs(trackIndex: Int, offsetMs: Long): Long? =
        durations?.let { bookTimeMs(it, trackIndex, offsetMs) }
            ?: if (trackCount == 1 && trackIndex == 0) offsetMs.coerceAtLeast(0L) else null

    /** The chapter holding [bookTimeMs]: the last one that has started, the first before any. */
    fun indexAt(bookTimeMs: Long): Int {
        var low = 0
        var high = chapters.lastIndex
        while (low < high) {
            val middle = (low + high + 1) ushr 1
            if (chapters[middle].startMs <= bookTimeMs) low = middle else high = middle - 1
        }
        return low
    }

    /** (file index, offset in it) for [bookTimeMs]; null when the files' lengths are not known. */
    fun place(bookTimeMs: Long): Pair<Int, Long>? =
        durations?.let { trackPosition(it, bookTimeMs) }
            ?: if (trackCount == 1) 0 to bookTimeMs.coerceAtLeast(0L) else null

    /** Where chapter [index] starts, as a file and offset. */
    fun startOf(index: Int): Pair<Int, Long>? = chapters.getOrNull(index)?.let { place(it.startMs) }

    /**
     * (file index, offset) for [positionMs] into chapter [index], held inside that chapter: a seek begun in one chapter
     * never lands in another, even when playback has moved on while the bar was dragged.
     */
    fun placeWithin(index: Int, positionMs: Long): Pair<Int, Long>? {
        val chapter = chapters.getOrNull(index) ?: return null
        return place(chapter.startMs + positionMs.coerceIn(0L, (chapter.lengthMs - 1).coerceAtLeast(0L)))
    }

    /** The next chapter's start from this place; null in the last chapter or when the place cannot be told. */
    fun next(trackIndex: Int, offsetMs: Long): Pair<Int, Long>? {
        val index = indexAt(bookTimeMs(trackIndex, offsetMs) ?: return null)
        return startOf(index + 1)
    }

    /** This chapter's start when more than [restartAfterMs] into it, else the one before's (the first one's start at the first). */
    fun previous(trackIndex: Int, offsetMs: Long, restartAfterMs: Long = RESTART_AFTER_MS): Pair<Int, Long>? {
        if (chapters.isEmpty()) return null
        val time = bookTimeMs(trackIndex, offsetMs) ?: return null
        val index = indexAt(time)
        val target = if (time - chapters[index].startMs > restartAfterMs) index else maxOf(index - 1, 0)
        return startOf(target)
    }

    companion object {
        const val RESTART_AFTER_MS = 3_000L
    }
}
