package com.retro99.reader.domain.translate

import com.retro99.base.text.indexOfChapterHref
import com.retro99.epub.api.EpubChapterText
import com.retro99.server.api.TextAnchor
import kotlin.math.ceil

/** The chapter [href] names: the same path, or one path ending with the other. */
internal fun List<EpubChapterText>.indexOfHref(href: String?): Int =
    if (href == null) -1 else map { chapter -> chapter.href }.indexOfChapterHref(href)

/**
 * Where a locator points in [chapters]: its element's start when the CSS selector names an id,
 * otherwise the progression through the chapter.
 */
internal fun List<EpubChapterText>.pointOf(
    href: String?,
    progression: Double?,
    cssSelector: String?,
): TextPoint? {
    val chapterIndex = indexOfHref(href)
    if (chapterIndex < 0) return null
    val chapter = this[chapterIndex]
    val elementId = cssSelector?.trim()?.takeIf { selector -> selector.startsWith("#") }
        ?.removePrefix("#")
    val element = elementId?.let { id ->
        chapter.elementOffsets.firstOrNull { offset -> offset.elementId == id }
    }
    val offset = element?.startOffset
        ?: ((progression ?: 0.0).coerceIn(0.0, 1.0) * chapter.text.length).toInt()
    return TextPoint(chapterIndex, offset.coerceIn(0, chapter.text.length))
}

/** The anchor around [point]: up to 20 words before and 30 after. */
internal fun List<EpubChapterText>.anchorAt(point: TextPoint): TextAnchor? {
    val text = this[point.chapterIndex].text
    val offset = point.offset.coerceIn(0, text.length)
    return TextAnchor.of(
        before = text.substring((offset - ANCHOR_CONTEXT_CHARS).coerceAtLeast(0), offset),
        after = text.substring(offset, (offset + ANCHOR_CONTEXT_CHARS).coerceAtMost(text.length)),
    )
}

/** The innermost element with an id that contains [point], as a CSS selector. */
internal fun List<EpubChapterText>.cssSelectorAt(point: TextPoint): String? =
    this[point.chapterIndex].elementOffsets
        .filter { element ->
            element.startOffset <= point.offset && point.offset < element.endOffset
        }
        .maxByOrNull { element -> element.startOffset }
        ?.let { element -> "#${element.elementId}" }

/** Progression through the whole book at [point], from the chapters' text lengths. */
internal fun List<EpubChapterText>.totalProgressionAt(point: TextPoint): Double {
    val total = sumOf { chapter -> chapter.text.length }
    if (total == 0) return 0.0
    val before = take(point.chapterIndex).sumOf { chapter -> chapter.text.length }
    return ((before + point.offset).toDouble() / total).coerceIn(0.0, 1.0)
}

/**
 * Progression through the whole book as the reader shows it, so a translated place carries the
 * reader's own percentage: Readium counts one position per 1024 stored bytes of each file, at
 * least one, and a place by the position it falls in (EpubPositionsService and
 * EpubNavigatorFragment, readium 3.4.0; the web reader copies it). Null when a file's stored
 * length is unknown.
 * shortcut: counts only the XHTML files of the reading order, as the text does; a book with
 * other files in its reading order is off by those, upgrade if such books show up.
 */
internal fun List<EpubChapterText>.readerTotalProgressionAt(chapterIndex: Int, progression: Double): Double? {
    val counts = map { chapter ->
        val length = chapter.entryLength ?: return null
        ceil(length / 1024.0).toInt().coerceAtLeast(1)
    }
    val count = counts.getOrNull(chapterIndex) ?: return null
    val position = counts.take(chapterIndex).sum() + ceil(progression.coerceIn(0.0, 1.0) * (count - 1)).toInt()
    return position.toDouble() / counts.sum()
}

internal fun List<EpubChapterText>.progressionAt(point: TextPoint): Double {
    val length = this[point.chapterIndex].text.length
    if (length == 0) return 0.0
    return (point.offset.toDouble() / length).coerceIn(0.0, 1.0)
}

/** The point at [totalProgression] through the book, by text length. */
internal fun List<EpubChapterText>.pointAtTotalProgression(totalProgression: Double): TextPoint? {
    if (isEmpty()) return null
    val total = sumOf { chapter -> chapter.text.length }
    val target = (totalProgression.coerceIn(0.0, 1.0) * total).toInt()
    var start = 0
    forEachIndexed { index, chapter ->
        val end = start + chapter.text.length
        if (target < end || index == lastIndex) {
            return TextPoint(index, (target - start).coerceIn(0, chapter.text.length))
        }
        start = end
    }
    return null
}

private const val ANCHOR_CONTEXT_CHARS = 400
