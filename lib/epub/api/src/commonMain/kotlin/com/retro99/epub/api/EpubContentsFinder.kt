package com.retro99.epub.api

import com.retro99.base.result.AppResult

/**
 * Chapters Parrot finds in a book whose own table of contents is useless (toc-fallback): its
 * headings, chapter-like lines, title-styled lines, or else one entry per file. The book and its
 * pages are never changed; an entry points at an element by its own id or by [FOUND_ANCHOR_PREFIX].
 */
interface EpubContentsFinder {
    /** Null when nothing sensible was found or the file is not an EPUB with text. */
    suspend fun findContents(filePath: String): AppResult<FoundContents?>
}

/** Which step of the cascade found the list (the book's own list is step 1, decided by the reader). */
enum class FoundContentsMethod { HEADINGS, CHAPTER_LINES, TITLE_LINES, FILES }

data class FoundContents(val method: FoundContentsMethod, val chapters: List<FoundChapter>)

data class FoundChapter(
    /** The file's path inside the EPUB. */
    val href: String,
    /** The element's own id, or `parrot-toc-<tag>-<n>` (the n-th `<tag>` of the file, from 0); null for the file's start. */
    val anchorId: String?,
    /** Cleaned title; null for [FoundContentsMethod.FILES], which the reader names "Section n". */
    val title: String?,
    /** 0 for the top level. */
    val level: Int,
    /** Where the title starts in its file's text, 0 to 1. */
    val progression: Double,
    /** The page text just before, of and after the title's first line, exactly as the page's textContent has it. */
    val before: String = "",
    val highlight: String = "",
    val after: String = "",
)

/** Anchors of found titles that have no id: `parrot-toc-p-12` is the file's 13th `<p>`. */
const val FOUND_ANCHOR_PREFIX = "parrot-toc-"

fun foundAnchorId(tag: String, index: Int): String = "$FOUND_ANCHOR_PREFIX$tag-$index"
