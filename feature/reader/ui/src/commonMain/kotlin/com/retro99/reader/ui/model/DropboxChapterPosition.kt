package com.retro99.reader.ui.model

import com.retro99.base.book.DropboxChapterRef
import com.retro99.saved.domain.model.SavedItem

/**
 * A Dropbox book's place pulled from Parrot Cloud names its chapter by a one-way [DropboxChapterRef], not a file path
 * (QA-BUG-0561). The reader turns it back into the path this copy of the book has before it opens the place: the entry of
 * [chapterHrefs] (asked for only when the place holds a reference) whose reference it is; a PDF's list is its one place, `pdf` ([PdfPosition.HREF], given by the reader), and an EPUB whose
 * reading order is empty resolves nothing. A reference
 * no entry matches becomes an empty href, which opens the place by its total progression (`openTarget`), never by a reference.
 * Any other place, an old plain path included, is returned as it is.
 */
internal suspend fun PositionUiModel?.withResolvedChapter(chapterHrefs: suspend () -> List<String>): PositionUiModel? {
    if (this == null || !DropboxChapterRef.isRef(href)) return this
    val file = DropboxChapterRef.resolve(href, chapterHrefs())
    return copy(href = file ?: "")
}

/** A Dropbox book's saved item pulled before this phone had the book: its reference turned into this copy's chapter file. */
internal suspend fun SavedItem.withResolvedChapter(chapterHrefs: suspend () -> List<String>): SavedItem {
    if (!DropboxChapterRef.isRef(location.href)) return this
    val file = DropboxChapterRef.resolve(location.href, chapterHrefs()) ?: return this
    return copy(location = location.copy(href = file))
}
