package com.retro99.reader.ui.reader

import com.retro99.epub.api.EpubPageList
import com.retro99.reader.ui.model.ChapterInfo
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.reader.ui.navigator.PageAnchor
import com.retro99.reader.ui.navigator.PLACE_BEFORE_CHARS
import com.retro99.reader.ui.navigator.PLACE_QUOTE_WORDS
import com.retro99.reader.ui.navigator.isInReadingOrder

/** Prefer the publisher's body landmark; an unambiguous chapter or part one also works for older EPUBs. */
internal fun epubFirstReadingPosition(pages: EpubPageList?, toc: List<TocItemUiModel>): PositionUiModel? {
    if (pages == null || pages.fixedLayout || pages.readingOrder.isEmpty()) return null
    fun inSpine(href: String) = isInReadingOrder(href, pages.readingOrder)

    val chapter = toc.firstOrNull { entry ->
        FirstChapter.containsMatchIn(entry.title.trim()) && inSpine(entry.href)
    }
    val href = pages.bodyStartHref?.takeIf(::inSpine) ?: chapter?.href ?: return null
    return PositionUiModel(
        createdAt = null,
        href = href,
        type = "application/xhtml+xml",
        title = chapter?.title?.takeIf { chapter.href == href },
        progression = 0.0,
        position = null,
        totalProgression = null,
        chapterIndex = null,
        totalChapters = null,
    )
}

private val FirstChapter = Regex(
    """^(?:(?:chapter|part|book)\s+(?:0?1|one|i|first)|(?:0?1|i))(?=$|[\s.:—–-])""",
    RegexOption.IGNORE_CASE,
)

/** Resource page totals describe a chapter only when both TOC boundaries match the spine. */
internal fun hasVerifiedChapterPages(href: String?, toc: List<TocItemUiModel>, readingOrder: List<String>): Boolean {
    if (href.isNullOrBlank()) return false
    val file = normaliseTocHref(href)
    val spineIndex = readingOrder.indexOfFirst { normaliseTocHref(it) == file }
    if (spineIndex < 0) return false
    val entryIndex = toc.indexOfFirst { normaliseTocHref(it.href) == file }
    if (entryIndex < 0 || tocFragment(toc[entryIndex].href) != null) return false
    if (toc.count { normaliseTocHref(it.href) == file } != 1) return false
    val next = toc.getOrNull(entryIndex + 1) ?: return spineIndex == readingOrder.lastIndex
    val nextFile = readingOrder.getOrNull(spineIndex + 1) ?: return false
    return tocFragment(next.href) == null && normaliseTocHref(next.href) == normaliseTocHref(nextFile)
}

internal val ReaderViewState.journeyChapterInfo: ChapterInfo?
    get() = chapterInfo?.takeIf { hasVerifiedChapterPages(currentPosition?.href, tableOfContents, bookSearchReadingOrder) }

data class ReaderReturnPlace(
    val position: PositionUiModel,
    val chapter: String?,
    val page: Int?,
    val excerpt: String?,
) {
    internal fun pageAnchor(): PageAnchor? = position.textAnchor?.let { anchor ->
        PageAnchor(
            quote = anchor.after.split(' ').take(PLACE_QUOTE_WORDS).joinToString(" "),
            before = anchor.before.takeLast(PLACE_BEFORE_CHARS),
            progression = position.progression,
        )
    }

    /** Reflow can change page numbers and fractions while leaving the text at the same place. */
    internal fun matches(here: PositionUiModel): Boolean {
        if (normaliseTocHref(position.href) != normaliseTocHref(here.href)) return false
        val anchor = position.textAnchor
        if (anchor != null) return anchor == here.textAnchor
        val selector = position.cssSelector
        if (selector != null && here.cssSelector != null) return selector == here.cssSelector
        if (position.position != null && here.position != null && position.position != here.position) return false
        val progression = position.progression ?: return position.sameReturnLocation(here)
        return here.progression?.let { kotlin.math.abs(it - progression) <= 0.002 } == true
    }
}

internal val ReaderViewState.showsSavedPlaceUndo: Boolean
    get() = !isContentsVisible && positionSettleBar?.movedToOther == true

internal val ReaderViewState.visibleReadingReturn: ReaderReturnPlace?
    get() = journeyReturn?.takeUnless { route ->
        showsSavedPlaceUndo || (hasTextLayer && isListening) || currentPosition?.let(route::matches) == true
    }

internal fun ReaderViewState.rememberReadingPlace(origin: PositionUiModel?, kind: JumpKind): ReaderReturnPlace? {
    if (!hasTextLayer || origin == null) return journeyReturn
    // A saved-place or search jump returns to the place it just left; older places stay in the ReturnHistory (QA-BUG-3352).
    val latestWins = kind == JumpKind.MARK || kind == JumpKind.SEARCH
    if (journeyReturn != null && (!latestWins || journeyReturn.matches(origin))) return journeyReturn
    when (kind) {
        JumpKind.CONTENTS, JumpKind.MARK, JumpKind.SEARCH, JumpKind.SCRUB, JumpKind.LINK, JumpKind.POSITION -> Unit
        else -> return null
    }
    val chapter = findTocLocation(tableOfContents, origin.href, origin.progression, bookSearchReadingOrder, tocAnchorStarts)
        ?.item?.title?.takeIf { it.isNotBlank() } ?: origin.title?.takeIf { it.isNotBlank() }
    return ReaderReturnPlace(
        position = origin,
        chapter = chapter,
        page = journeyChapterInfo?.currentPage?.takeIf { it > 0 && currentPosition?.href == origin.href },
        excerpt = origin.textAnchor?.after?.trim()?.take(110)?.takeIf { it.isNotEmpty() },
    )
}
