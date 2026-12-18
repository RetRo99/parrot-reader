package com.retro99.reader.ui

import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.testing.Shot
import com.retro99.books.domain.model.BookKind
import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.reader.ComicReader
import com.retro99.reader.ui.reader.ReaderIntent
import com.retro99.reader.ui.reader.ReaderViewState
import com.retro99.reader.ui.reader.comic.ComicUiState
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private fun comicState(comic: ComicUiState) = ReaderViewState(
    bookType = BookType.EBOOK, bookUuid = "comic", bookKind = BookKind.COMIC,
    bookTitle = "Little Nemo in Slumberland", bookAuthor = "Winsor McCay", comic = comic,
)

/**
 * The comic reader (design/PDF_COMICS_DESIGN.md, section 1) at phone, phone sideways, tablet and
 * desktop: placeholder pages (no picture source), so the chrome and spread layout are pinned.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ComicReaderScreenshotTest(private val shot: Shot) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots() = listOf(Shot.PhoneNight, Shot.PhoneLandNight, Shot.TabletNight, Shot.DesktopNight).map { arrayOf<Any>(it) }
    }

    private val pages = (1..24).map { "pages/$it.jpg" }

    /** Page 6 of 24 with the top bar and the page panel; wide windows show pages 6 and 7 side by side. */
    @Test
    fun comicReader() = shot.capture("ComicReader", page = false) {
        ComicReader(comicState(ComicUiState(pages = pages, page = 5, rightToLeft = false)), IntentDispatcher<ReaderIntent> {})
    }

    /** The first-open tap guide for a right-to-left comic. */
    @Test
    fun comicTapZonesRightToLeft() = shot.capture("ComicTapZonesRtl", page = false) {
        ComicReader(comicState(ComicUiState(pages = pages, page = 0, rightToLeft = true, showTapZones = true)), IntentDispatcher<ReaderIntent> {})
    }
}
