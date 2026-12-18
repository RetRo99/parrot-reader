package com.retro99.books.ui.detail

import com.retro99.base.network.MobileDataAnswers
import com.retro99.books.domain.model.BookHome
import com.retro99.books.domain.model.BookType
import com.retro99.books.ui.model.BookUiModel
import com.retro99.reader.domain.model.DownloadState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** QA-BUG-0309: a tapped Parrot Cloud book download asks first on mobile data. */
class BookDownloadMobileDataTest {
    private val book = BookUiModel.LibraryBook(
        uuid = "book", serverId = "local", serverType = null, title = "Book", description = null, coverUrl = null,
        author = null, publicationDate = null, addedAt = "2026-10-01", lastOpenedAt = null,
        home = BookHome.ThisDevice, mediaResources = emptyList(),
    )
    private val canDownload = mapOf(BookType.EBOOK to LibraryMediaActions(open = false, download = true, removeDownload = false, addToParrot = false, retryUpload = false))
    private val state = BookDetailViewState(book = book, libraryMediaActions = canDownload)
    private val tap = BookDetailIntent.OnDownloadClicked(BookType.EBOOK)

    @Test
    fun `a download on mobile data asks first`() {
        assertEquals(BookType.EBOOK, downloadAskingForMobileData(tap, state, onMobileData = true))
    }

    @Test
    fun `a download on Wi-Fi starts at once`() {
        assertNull(downloadAskingForMobileData(tap, state, onMobileData = false))
    }

    @Test
    fun `the tap that cancels a running download does not ask`() {
        assertNull(downloadAskingForMobileData(tap, state.copy(ebookDownloadState = DownloadState.Downloading()), onMobileData = true))
    }

    @Test
    fun `a book that cannot be downloaded does not ask`() {
        assertNull(downloadAskingForMobileData(tap, state.copy(libraryMediaActions = emptyMap()), onMobileData = true))
    }

    @Test
    fun `other intents never ask`() {
        assertNull(downloadAskingForMobileData(BookDetailIntent.OnBackClicked, state, onMobileData = true))
    }

    // QA-BUG-0343
    @Test
    fun `a download answered Download now is not asked again for that type`() {
        val answers = MobileDataAnswers().apply { accept(BookType.EBOOK.mobileDataKind()) }
        assertNull(downloadAskingForMobileData(tap, state, onMobileData = true, answers = answers))
    }

    @Test
    fun `another type is still asked after Download now for one`() {
        val answers = MobileDataAnswers().apply { accept(BookType.EBOOK.mobileDataKind()) }
        val audio = BookDetailIntent.OnDownloadClicked(BookType.AUDIOBOOK)
        val canDownloadAudio = state.copy(
            libraryMediaActions = canDownload + (BookType.AUDIOBOOK to canDownload.getValue(BookType.EBOOK)),
        )
        assertEquals(BookType.AUDIOBOOK, downloadAskingForMobileData(audio, canDownloadAudio, onMobileData = true, answers = answers))
    }

    @Test
    fun `an audiobook download asks under the kind the Up next queue shares`() {
        assertEquals(com.retro99.base.network.MobileDataAnswers.AUDIOBOOK_DOWNLOAD_KIND, BookType.AUDIOBOOK.mobileDataKind())
    }
}
