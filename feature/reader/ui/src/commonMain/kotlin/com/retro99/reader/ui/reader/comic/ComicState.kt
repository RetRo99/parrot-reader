package com.retro99.reader.ui.reader.comic

import kotlinx.serialization.Serializable

/** What the comic reader shows (design/PDF_COMICS_DESIGN.md, section 1). */
data class ComicUiState(
    /** Entry paths in natural order; their count is the page count. */
    val pages: List<String>,
    /** 0-based first page of the spread on screen. */
    val page: Int,
    val rightToLeft: Boolean,
    val settings: ComicReaderPrefs = ComicReaderPrefs(),
    val isDisplayVisible: Boolean = false,
    val showTapZones: Boolean = false,
    /** Where page pictures come from; null in previews, which draw placeholders. */
    val source: ComicPageSource? = null,
    /** 0-based pages found to be wider than tall; each shows alone in two-page view. */
    val widePages: Set<Int> = emptySet(),
)

/** One page's picture bytes at a time, read on demand (never the whole archive). */
fun interface ComicPageSource {
    suspend fun page(index: Int): ByteArray?

    /** The view decoded page [index] at this size (any scale; only its shape counts). */
    fun onPageSize(index: Int, width: Float, height: Float) = Unit
}

/** Fit and Two pages are one setting for all comics; the tap guide shows once per device. */
@Serializable
data class ComicReaderPrefs(
    val fitWidth: Boolean = false,
    /** Two pages: Auto (true) or Off. */
    val twoPages: Boolean = true,
    val tapZonesSeen: Boolean = false,
)

sealed interface ComicAction {
    /** The view settled on the spread that starts at 0-based [page], showing [twoPages] or not. */
    data class Shown(val page: Int, val twoPages: Boolean) : ComicAction
    data class GoTo(val page: Int) : ComicAction
    data object Next : ComicAction
    data object Previous : ComicAction
    data object ToggleDisplay : ComicAction
    data class SetFitWidth(val fitWidth: Boolean) : ComicAction
    data class SetTwoPages(val twoPages: Boolean) : ComicAction
    data class SetRightToLeft(val rightToLeft: Boolean) : ComicAction
    data object ShowTapZones : ComicAction
    data object HideTapZones : ComicAction
}
