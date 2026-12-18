package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.reader.ui.reader.TocLocation
import com.retro99.reader.ui.reader.tocLocator
import com.retro99.reader.ui.tts.TtsSentence

/**
 * The chapter line of the playback notification, lock screen and media widgets, one per
 * sentence of the file being read (RA-38). It is the reader's header's answer: the same
 * resolver with the reading order, so a file outside the Contents takes the entry before
 * it, and the locator's title only where the Contents name nothing.
 *
 * A sentence's place in its file is the share of the file's text before its middle, as the
 * header uses the page's progression: sentence ids are Parrot's own spans, never Contents
 * anchors, so the element itself cannot name the entry.
 */
internal fun readAloudChapterTitles(
    toc: List<TocItemUiModel>,
    readingOrder: List<String>,
    chapterHref: String?,
    sentences: List<TtsSentence>,
    locatorHref: String?,
    locatorTitle: String?,
    // A seam for the test: how many times the Contents are read.
    locatorFor: (List<TocItemUiModel>, String?, List<String>) -> (Double?) -> TocLocation? = ::tocLocator,
): List<String?> {
    // After an automatic move the locator can still be the previous file: its title is not this chapter's.
    val fallback = locatorTitle?.trim()?.takeIf { it.isNotEmpty() && locatorHref == chapterHref }
    val total = sentences.sumOf { it.text.length }.coerceAtLeast(1)
    var before = 0
    val locate = locatorFor(toc, chapterHref, readingOrder) // once per chapter, not per sentence
    return sentences.map { sentence ->
        val progression = (before + sentence.text.length / 2.0) / total
        before += sentence.text.length
        locate(progression)?.item?.title?.trim()?.takeIf(String::isNotEmpty)
            ?: fallback
    }
}

/**
 * RA-44: the title a preparation run carries into its notification and the queue: the
 * Contents entry its first sentence sits under, as [readAloudChapterTitles] names it and
 * the card shows it, never a range label for the whole file. Null where the Contents name
 * nothing there.
 */
internal fun preparationChapterTitle(
    toc: List<TocItemUiModel>,
    readingOrder: List<String>,
    chapterHref: String,
    texts: List<String>,
    startSentenceIndex: Int,
): String? {
    if (texts.isEmpty()) return null
    val start = startSentenceIndex.coerceIn(texts.indices)
    val total = texts.sumOf { it.length }.coerceAtLeast(1)
    val before = texts.subList(0, start).sumOf { it.length }
    val progression = (before + texts[start].length / 2.0) / total
    return tocLocator(toc, chapterHref, readingOrder)(progression)?.item?.title?.trim()?.takeIf(String::isNotEmpty)
}
