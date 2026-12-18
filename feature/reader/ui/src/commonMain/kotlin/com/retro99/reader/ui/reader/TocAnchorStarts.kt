package com.retro99.reader.ui.reader

import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.TocItemUiModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest

/**
 * RA-50: when to read where the shown file's Contents anchors start, and the file each read
 * was for. [read] runs again for a new file, new Contents, or a reflow: new [settings] (font
 * size, margins, line spacing, paged or scroll) or a new page count (rotation, window size).
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun tocAnchorStartsReads(
    locators: Flow<LocatorState>,
    settings: Flow<Any?>,
    toc: Flow<List<TocItemUiModel>>,
    read: suspend (href: String, toc: List<TocItemUiModel>) -> FileAnchorStarts?,
): Flow<Pair<String, FileAnchorStarts?>> = combine(
    locators.map { locator -> locator.href to locator.chapterInfo?.totalPages }.distinctUntilChanged(),
    settings.distinctUntilChanged(),
    toc.distinctUntilChanged(),
) { (href, _), _, entries -> href to entries }
    .mapLatest { (href, entries) -> href to read(href, entries) }

/**
 * The starts to show after a jump to [target] (RA-50, review item 3). Reading a file's starts
 * takes up to two seconds after it loads; until then the entry gone to answers (its fragment
 * rides on an empty [FileAnchorStarts]). Starts already read for the shown file stay.
 */
internal fun anchorStartsForJump(current: FileAnchorStarts?, shownHref: String?, target: String): FileAnchorStarts? {
    val file = normaliseTocHref(target)
    val settled = current == null || (normaliseTocHref(current.href) == file && current.starts.isNotEmpty())
    return if (shownHref != null && normaliseTocHref(shownHref) == file && settled) current else FileAnchorStarts(target, emptyMap())
}

/** A finished read of [readFor]'s starts, unless the reader has since jumped to another file and waits for that one's. */
internal fun keptAnchorStarts(current: FileAnchorStarts?, readFor: String, read: FileAnchorStarts?): FileAnchorStarts? {
    val waitingElsewhere = current != null && current.starts.isEmpty() && normaliseTocHref(current.href) != normaliseTocHref(readFor)
    return if (waitingElsewhere) current else read
}
