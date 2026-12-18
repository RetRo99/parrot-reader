package com.retro99.reader.ui.reader.comic

import com.retro99.epub.api.OpenComic
import com.retro99.reader.ui.model.ChapterInfo
import com.retro99.reader.ui.model.ComicPosition
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.model.comicSpreadOf
import com.retro99.reader.ui.model.comicSpreads
import com.retro99.reader.ui.navigator.BookController
import com.retro99.reader.ui.navigator.SentenceDoubleTapEvent
import com.retro99.reader.ui.navigator.SentenceVisibilityResult
import com.retro99.reader.ui.reader.ReaderSearchResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow

/**
 * The comic reader's navigator: the ViewModel's position saving, sync, bookmarks and jumps
 * drive it through [BookController] like any reader. [page] is the first page of the spread
 * on screen (0-based); the Compose view shows it and reports turns with [showPage].
 */
internal class ComicBookController(
    private val comic: OpenComic,
    startPage: Int,
) : BookController, ComicPageSource {
    val pages: List<String> = comic.pages
    private val _page = MutableStateFlow(startPage.coerceIn(0, (pages.size - 1).coerceAtLeast(0)))
    val page: StateFlow<Int> = _page.asStateFlow()

    // State the saved locator reads: turning sideways on the last spread re-saves without a page turn.
    private val _twoPagesShown = MutableStateFlow(false)

    /** Whether the view shows two pages side by side now; next and previous step a spread. */
    var twoPagesShown: Boolean
        get() = _twoPagesShown.value
        set(value) { _twoPagesShown.value = value }

    // shortcut: a page's shape is known only once some view has decoded it (the pager loads
    // the next spread ahead), so pairing can settle as pages load; read sizes at open if it jumps.
    private val _widePages = MutableStateFlow(emptySet<Int>())
    val widePages: StateFlow<Set<Int>> = _widePages.asStateFlow()

    override suspend fun page(index: Int): ByteArray? = comic.page(index)

    override fun onPageSize(index: Int, width: Float, height: Float) {
        if (width > height && index !in _widePages.value) _widePages.value += index
    }

    /** The 0-based pages on screen now (or with [index] first), in reading order. */
    fun shownPages(index: Int = _page.value): List<Int> {
        val spreads = comicSpreads(pages.size, twoPagesShown, _widePages.value)
        return spreads.getOrNull(comicSpreadOf(index, spreads)) ?: listOf(index)
    }

    fun showPage(index: Int) {
        _page.value = index.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
    }

    override val hasMediaOverlays: Boolean = false
    // A spread holding the last page saves the last page, so "finished" sees the end; reopening shows the same spread.
    override val currentLocator: Flow<LocatorState> = combine(page, widePages, _twoPagesShown) { index, _, _ ->
        ComicPosition.locator(pages, if (pages.lastIndex in shownPages(index)) pages.lastIndex else index)
    }.distinctUntilChanged()
    override val sentenceDoubleTapEvents: Flow<SentenceDoubleTapEvent> = emptyFlow()

    override fun goToNextPage() = step(+1)
    override fun goToPreviousPage() = step(-1)

    private fun step(delta: Int) {
        val spreads = comicSpreads(pages.size, twoPagesShown, _widePages.value)
        val target = spreads.getOrNull(comicSpreadOf(_page.value, spreads) + delta) ?: return
        showPage(target.first())
    }

    override fun goToChapter(href: String) = goTo(href, null, null)
    override fun goToLocator(locator: LocatorState) = goTo(locator.href, locator.position, locator.totalProgression)
    override fun goToPosition(position: PositionUiModel) = goTo(position.href, position.position, position.totalProgression)
    override fun goToSearchResult(result: ReaderSearchResult) = goTo(result.href, result.position, result.totalProgression)

    private fun goTo(href: String?, position: Int?, totalProgression: Double?) {
        showPage(ComicPosition.pageIndex(href, position, totalProgression, pages))
    }

    override suspend fun goToTotalProgression(progression: Double): Boolean {
        goTo(null, null, progression)
        return true
    }

    override suspend fun positionCount(): Int = pages.size
    override fun searchReadingOrder(): List<String> = pages
    override suspend fun readingOrderHrefs(): List<String> = pages

    override fun setSettings(settings: ReaderSettingsUiModel) = Unit
    override suspend fun applyHighlightWithPageTurn(locator: LocatorState, sentenceDurationMs: Long) = Unit
    override suspend fun checkSentenceVisibility(elementId: String) = SentenceVisibilityResult.FULLY_VISIBLE
    override suspend fun getChapterPageInfo(): ChapterInfo? = null
    override suspend fun getVisibleSentenceId(): String? = null

    override fun close() = comic.close()
}
