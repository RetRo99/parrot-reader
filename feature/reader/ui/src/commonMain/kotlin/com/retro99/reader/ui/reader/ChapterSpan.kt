package com.retro99.reader.ui.reader

import com.retro99.base.text.sameChapterHref
import com.retro99.epub.api.TimedClip
import com.retro99.reader.ui.model.TocItemUiModel

/*
 * A Contents chapter can run over several reading-order files: a book that puts each picture in its own file splits one
 * chapter into text, picture, text. Chapter progress counted the file, so it ran out at every picture
 * (QA-BUG-NEW-user-email-4). These count the Contents chapter.
 */

/**
 * The reading-order files of the Contents chapter that holds [href], from the chapter's own file up to the next chapter's.
 * Null when the chapter is one file, or either end starts inside a file (a fragment): there the file's progress is the chapter's.
 */
internal fun contentsChapterFiles(
    toc: List<TocItemUiModel>,
    href: String?,
    progression: Double?,
    readingOrder: List<String>,
    anchors: FileAnchorStarts? = null,
): List<String>? {
    val here = findTocLocation(toc, href, progression, readingOrder, anchors)?.item?.href ?: return null
    val next = nextChapterHref(toc, href, progression, readingOrder, anchors)
    if ('#' in here || next?.contains('#') == true) return null
    val order = readingOrder.map(::normaliseTocHref)
    val from = order.indexOf(normaliseTocHref(here)).takeIf { it >= 0 } ?: return null
    val to = next?.let { order.indexOf(normaliseTocHref(it)) }?.takeIf { it > from } ?: order.size
    return readingOrder.subList(from, to).takeIf { it.size > 1 }
}

/** Progress (0..1) through [files] at book fraction [total], from where each [readingOrder] file starts in the book ([starts]). */
internal fun contentsChapterProgress(total: Double?, files: List<String>?, readingOrder: List<String>, starts: List<Double>): Double? {
    if (total == null || files.isNullOrEmpty() || starts.size != readingOrder.size) return null
    val order = readingOrder.map(::normaliseTocHref)
    val first = order.indexOf(normaliseTocHref(files.first())).takeIf { it >= 0 } ?: return null
    val last = order.indexOf(normaliseTocHref(files.last())).takeIf { it >= first } ?: return null
    val start = starts[first]
    val end = starts.getOrNull(last + 1) ?: 1.0
    if (end <= start) return null
    return ((total - start) / (end - start)).coerceIn(0.0, 1.0)
}

/**
 * Each [readingOrder] file's narration length in ms: to the next narrated file's first clip when that is in the same audio,
 * else to its own last clip's end; 0 for a file narration has no clips for (a picture).
 */
internal fun narrationFileLengths(readingOrder: List<String>, clipsOf: (String) -> List<TimedClip>?): List<Long> {
    val clips = readingOrder.map { href -> clipsOf(href).orEmpty().filter { it.clipEndMs > it.clipBeginMs } }
    return clips.mapIndexed { index, own ->
        val first = own.minByOrNull { it.clipBeginMs } ?: return@mapIndexed 0L
        val nextStart = clips.drop(index + 1).firstOrNull { it.isNotEmpty() }
            ?.filter { it.audioSrc == first.audioSrc }?.minOfOrNull { it.clipBeginMs }
            ?.takeIf { it >= first.clipBeginMs }
        val end = nextStart ?: own.filter { it.audioSrc == first.audioSrc }.maxOf { it.clipEndMs }
        end - first.clipBeginMs
    }
}

/** The chapter's narration before and after [current] among [files], with [lengths] one per [readingOrder] file. */
internal fun narrationAround(files: List<String>, current: String, readingOrder: List<String>, lengths: List<Long>): Pair<Long, Long>? {
    val here = files.indexOfFirst { sameChapterHref(it, current) }.takeIf { it >= 0 } ?: return null
    fun length(href: String) = lengths.getOrNull(readingOrder.indexOf(href)) ?: 0L
    return files.take(here).sumOf(::length) to files.drop(here + 1).sumOf(::length)
}

/**
 * Where a time [chapterMs] into the chapter's narration lands: the file and the clip that holds it (the file's first clip
 * when [chapterMs] is before it). Null when the chapter has no narrated file.
 */
internal fun narrationSeekTarget(
    files: List<String>,
    readingOrder: List<String>,
    lengths: List<Long>,
    clipsOf: (String) -> List<TimedClip>?,
    chapterMs: Long,
): Pair<String, String?>? {
    val narrated = files.filter { (lengths.getOrNull(readingOrder.indexOf(it)) ?: 0L) > 0L }
    var left = chapterMs.coerceAtLeast(0L)
    for ((index, href) in narrated.withIndex()) {
        val length = lengths[readingOrder.indexOf(href)]
        if (left < length || index == narrated.lastIndex) {
            val clips = clipsOf(href).orEmpty().filter { it.clipEndMs > it.clipBeginMs }.sortedBy { it.clipBeginMs }
            val at = (clips.firstOrNull()?.clipBeginMs ?: 0L) + left.coerceAtMost(length)
            return href to (clips.lastOrNull { it.clipBeginMs <= at } ?: clips.firstOrNull())?.fragmentId
        }
        left -= length
    }
    return null
}
