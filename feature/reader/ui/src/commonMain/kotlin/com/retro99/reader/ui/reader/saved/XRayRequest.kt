package com.retro99.reader.ui.reader.saved

import com.retro99.reader.ui.model.PdfPosition
import com.retro99.reader.ui.model.PositionUiModel

/**
 * What the X-Ray lookup is asked: the selected word's own place ([href], the chapter's [progression] before
 * it) and its own text, which pins it to the character. A jump leaves the reader's reported position behind
 * for a moment, so the selection is the place, and [position] only stands in for a selection without a file.
 */
internal data class XRayRequest(val href: String, val progression: Double?, val quote: String, val before: String)

private val NO_TEXT_FILES = listOf(".pdf", ".cbz", ".cbr", ".cb7", ".cbt")

/** Null when there is nothing to ask: no EPUB text (PDF, comic), a German book (nouns are all capitalised), no selection. */
internal fun xrayRequest(path: String?, isComic: Boolean, selection: ReaderTextSelection?, position: PositionUiModel?, language: String?): XRayRequest? {
    if (selection == null || path == null || isComic) return null
    if (selection.href == PdfPosition.HREF || NO_TEXT_FILES.any { path.endsWith(it, ignoreCase = true) }) return null
    if (language.orEmpty().startsWith("de", ignoreCase = true)) return null
    val href = selection.href.ifBlank { position?.href ?: return null }
    return XRayRequest(href, selection.text.progression, selection.text.quote, selection.text.before)
}
