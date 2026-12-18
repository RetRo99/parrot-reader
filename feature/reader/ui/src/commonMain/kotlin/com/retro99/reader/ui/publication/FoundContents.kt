package com.retro99.reader.ui.publication

import com.github.michaelbull.result.getOrElse
import com.retro99.epub.api.EpubContentsFinder
import com.retro99.epub.api.FoundContentsMethod
import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.reader.ui.model.TocPlace
import com.retro99.reader.ui.navigator.BookController
import com.retro99.reader.ui.reader.ReaderSearchResult
import com.retro99.reader.ui.reader.normaliseTocHref
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * toc-fallback step 1: the book's own list is kept when its entries point at 2 or more places. In a long book
 * (more than [LONG_BOOK_FILES] files) two places must also reach past the first quarter of the files: a Cover
 * and a Start list is front matter, not chapters (QA-BUG-2663).
 */
internal fun ownContentsAreUseful(toc: List<TocItemUiModel>, readingOrder: List<String> = emptyList()): Boolean {
    val places = toc.map { it.href }.distinct()
    if (places.size < 2) return false
    if (places.size > 2 || readingOrder.size <= LONG_BOOK_FILES) return true
    val keys = readingOrder.map(::normaliseTocHref)
    // A file the order does not name cannot be judged: the book's own list stays.
    val furthest = places.maxOf { keys.indexOf(normaliseTocHref(it)).let { index -> if (index < 0) return true else index } }
    return furthest >= readingOrder.size / 4
}

private const val LONG_BOOK_FILES = 8

/**
 * toc-fallback: the chapters Parrot finds in the text when the book's own list is useless, with
 * each href spelled as the reader's [readingOrder] spells the file; null keeps the book's own.
 */
internal suspend fun foundContentsFor(
    own: List<TocItemUiModel>,
    filePath: String?,
    readingOrder: List<String>,
    finder: EpubContentsFinder?,
    sectionTitle: suspend (Int) -> String,
): List<TocItemUiModel>? {
    if (ownContentsAreUseful(own, readingOrder) || filePath == null || finder == null) return null
    val found = finder.findContents(filePath).getOrElse { return null } ?: return null
    val byKey = readingOrder.associateBy(::normaliseTocHref)
    fun spelled(path: String): String = byKey[normaliseTocHref(path)]
        ?: readingOrder.firstOrNull { path.endsWith("/$it") || it.endsWith("/$path") }
        ?: path
    return found.chapters.mapIndexed { index, chapter ->
        val file = spelled(chapter.href)
        TocItemUiModel(
            href = chapter.anchorId?.let { "$file#$it" } ?: file,
            title = chapter.title ?: if (found.method == FoundContentsMethod.FILES) sectionTitle(index + 1) else file,
            level = chapter.level,
            place = chapter.anchorId?.let { TocPlace(chapter.progression, chapter.before, chapter.highlight, chapter.after) },
        )
    }
}

/** A found chapter's jump: to its title's words, at its place when the words are not found. */
internal fun foundChapterJump(item: TocItemUiModel): ReaderSearchResult? {
    val place = item.place ?: return null
    val file = item.href.substringBefore('#')
    val type = "application/xhtml+xml"
    val locator = buildJsonObject {
        put("href", file)
        put("type", type)
        putJsonObject("locations") { put("progression", place.progression) }
        putJsonObject("text") {
            put("before", place.before)
            put("highlight", place.highlight)
            put("after", place.after)
        }
    }
    return ReaderSearchResult(
        href = file,
        type = type,
        title = item.title,
        progression = place.progression,
        position = null,
        totalProgression = null,
        before = place.before,
        match = place.highlight,
        after = place.after,
        index = 0,
        locatorJson = locator.toString(),
    )
}

/** Goes to a Contents entry: a found chapter by its title's words (its id is not in the file), any other by href. */
internal fun BookController.goToTocEntry(toc: List<TocItemUiModel>, href: String) {
    toc.firstOrNull { it.href == href }?.let(::foundChapterJump)?.let(::goToSearchResult) ?: goToChapter(href)
}
