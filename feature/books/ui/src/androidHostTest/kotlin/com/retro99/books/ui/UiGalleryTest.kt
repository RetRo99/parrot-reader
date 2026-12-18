package com.retro99.books.ui


import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.StatusKind
import com.retro99.base.ui.compose.StatusText
import com.retro99.base.ui.testing.captureGallery
import com.retro99.books.ui.list.AddBooksMessage
import com.retro99.books.ui.list.AddBooksPage
import resources.translations.catalogue_removed_note_many
import com.retro99.books.domain.AudiobookDraft
import com.retro99.books.domain.AudiobookImportProgress
import com.retro99.books.domain.model.BookHome
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.pairing.NarrationPairer
import com.retro99.books.domain.pairing.PairBook
import com.retro99.books.domain.pairing.PairPlan
import com.retro99.books.domain.pairing.PairRequest
import com.retro99.books.domain.pairing.PairStage
import com.retro99.books.domain.pairing.PairState
import com.retro99.books.ui.components.LinkedCopyFormat
import com.retro99.books.ui.components.LinkedResumeDialog
import com.retro99.books.ui.components.LinkedResumeUiModel
import com.retro99.books.ui.components.PositionConflictDialog
import com.retro99.books.ui.components.PositionOffer
import com.retro99.books.ui.detail.BookDetailDialogs
import com.retro99.books.ui.detail.BookDetailViewState
import com.retro99.books.ui.detail.BookDownloadMobileDataDialog
import com.retro99.books.ui.detail.PairRestartDialog
import com.retro99.books.ui.detail.PairSheet
import com.retro99.books.ui.detail.PairSheets
import com.retro99.books.ui.detail.PairStep
import com.retro99.books.ui.detail.PairStopDialog
import com.retro99.books.ui.edit.EditDetailsDialog
import com.retro99.books.ui.edit.EditDetailsDialogs
import com.retro99.books.ui.edit.EditDetailsViewState
import com.retro99.books.ui.links.LinkPickerNotice
import com.retro99.books.ui.links.LinkReviewNotice
import com.retro99.books.ui.list.AudiobookConfirmSheet
import com.retro99.books.ui.list.AudiobookProgressDialog
import com.retro99.books.ui.list.BooksListViewState
import com.retro99.books.ui.list.CloudBackupSelectionSheet
import com.retro99.books.ui.list.ImportBackupDialog
import com.retro99.books.ui.list.LibraryFirstBook
import com.retro99.books.ui.list.LibraryFirstBookImportDialog
import com.retro99.books.ui.list.SmartShelfDiscardDialog
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.CloudBackupBook
import com.retro99.books.ui.model.MediaResourceUiModel
import com.retro99.translations.StringRes
import io.github.vinceglb.filekit.PlatformFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.jetbrains.compose.resources.stringResource
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import resources.translations.cloud_backup_selection_storage_unavailable
import resources.translations.link_error_same_source

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class UiGalleryTest {

    @Test
    fun addBooksAfterACatalogueIsRemoved() = captureGallery("catalogue-removed-note") {
        AddBooksPage(
            onBack = {}, onDevice = {}, onAudioFolder = {}, onRead = {}, onClipboard = {}, linksWork = true, offline = false,
            yourSources = {}, onGetBooks = {}, onConnectSource = {},
            messages = listOf(AddBooksMessage(StatusKind.Note, StatusText(StringRes.catalogue_removed_note_many, listOf("Home library", 3L)), onDismiss = {})),
        )
    }

    @Test
    fun emptyLibrary() = captureGallery("3") {
        LibraryFirstBook(null, 0, {}, {}, {}, {}, {}, web = false, linksWork = true)
    }

    @Test
    fun confirmFirstBook() = captureGallery("library-first-book-confirm") {
        LibraryFirstBook(null, 0, {}, {}, {}, {}, {}, web = false, linksWork = true)
        LibraryFirstBookImportDialog(listOf("pride-and-prejudice.epub"), web = false, cloudAvailable = false, {}, {}, {})
    }

    @Test
    fun confirmFirstAudiobook() = captureGallery("library-first-audiobook-confirm") {
        LibraryFirstBook(null, 0, {}, {}, {}, {}, {}, web = false, linksWork = true)
        LibraryFirstBookImportDialog(
            fileNames = listOf("Chapter 1.mp3", "Chapter 2.mp3"),
            web = false,
            cloudAvailable = false,
            onAdd = {},
            onBack = {},
            onDismiss = {},
            bookCount = 1,
        )
    }

    @Test
    fun firstBookAdded() = captureGallery("library-first-book-added") {
        LibraryFirstBook(book, 1, {}, {}, {}, {}, {}, web = false, linksWork = true)
    }

    @Test
    fun automaticBackupConsent() = captureGallery("9") {
        ImportBackupDialog(BooksListViewState(books = listOf(book), pendingAutoBackupBookUuid = book.uuid), IntentDispatcher {})
    }

    @Test
    fun confirmAudiobookImport() = captureGallery("10") {
        val tracks = List(3) { index -> PlatformFile("/chapter-${index + 1}.mp3") }
        AudiobookConfirmSheet(listOf(AudiobookDraft(book.title, tracks, 122_000_000)), false, {}, {})
    }

    @Test
    fun audiobookImportProgress() = captureGallery("11") {
        AudiobookProgressDialog(AudiobookImportProgress(book.title, 54_000_000, 122_000_000, 1, 1))
    }

    @Test
    fun cloudBackupSelection() = captureGallery("12") {
        CloudBackupSelectionSheet(
            books = listOf(CloudBackupBook(book, listOf(BookType.EBOOK.value), 460_000)),
            selectedBookIds = setOf(book.uuid), selectedBytes = 460_000, availableBytes = 7_000_000,
            storageLoading = false, storageUnavailable = false, rightsAttested = false, isAdding = false,
            failed = false, failureReason = StringRes.cloud_backup_selection_storage_unavailable,
            onBookToggled = { _, _ -> }, onSelectAll = {}, onSelectNone = {}, onRightsChanged = {},
            onConfirm = {}, onDismiss = {},
        )
    }

    @Test
    fun discardSmartShelf() = captureGallery("23") {
        SmartShelfDiscardDialog({}, {})
    }

    @Test
    fun replaceCloudFile() = captureGallery("36") {
        BookDetailDialogs(BookDetailViewState(book = book, replaceBackupConfirmationTransferId = "transfer"), IntentDispatcher {})
    }

    @Test
    fun removeCloudFile() = captureGallery("37") {
        BookDetailDialogs(BookDetailViewState(book = book, showRemoveFromParrotConfirmation = true), IntentDispatcher {})
    }

    @Test
    fun deleteDownload() = captureGallery("38") {
        BookDetailDialogs(BookDetailViewState(book = book, deleteConfirmationBookType = BookType.EBOOK), IntentDispatcher {})
    }

    @Test
    fun downloadOnMobileData() = captureGallery("41") {
        BookDownloadMobileDataDialog({}, {})
    }

    @Test
    fun pairingProgress() = captureGallery("44") {
        PairSheet(pairer, book, PairBook("audio", book.title), { _, _ -> }, {})
    }

    @Test
    fun restartPairing() = captureGallery("45") {
        PairRestartDialog({}, {})
    }

    @Test
    fun removeNarratedEdition() = captureGallery("46") {
        PairSheets(pairer, book, PairStep.Unpair, {}, { _, _ -> })
    }

    @Test
    fun positionConflict() = captureGallery("48") {
        PositionConflictDialog(
            PositionOffer("24", "Chapter 3", "This phone · 15 minutes ago", false),
            PositionOffer("36", "Chapter 5", "Storyteller · 2 minutes ago", true),
            {}, {}, {},
        )
    }

    @Test
    fun resumeFromAnotherCopy() = captureGallery("49") {
        LinkedResumeDialog(resume, {}, {}, onCompareAll = {})
    }

    @Test
    fun resetBookDetails() = captureGallery("52") {
        EditDetailsDialogs(EditDetailsViewState(sourceName = "Storyteller", dialog = EditDetailsDialog.Reset), IntentDispatcher {})
    }

    @Test
    fun linkPickerNotice() = captureGallery("55") {
        LinkPickerNotice(stringResource(StringRes.link_error_same_source, "Storyteller"), {})
    }

    @Test
    fun linkReviewNotice() = captureGallery("57") {
        LinkReviewNotice(stringResource(StringRes.link_error_same_source, "Storyteller"), false, {})
    }

    @Test
    fun stopPairing() = captureGallery("pair-stop") {
        PairStopDialog({}, {})
    }
}

private val book = BookUiModel.LibraryBook(
    uuid = "ebook", serverId = "phone", serverType = null, title = "Pride and Prejudice",
    description = null, coverUrl = null, author = "Jane Austen", publicationDate = null,
    addedAt = "", lastOpenedAt = null, home = BookHome.ThisDevice,
    mediaResources = listOf(MediaResourceUiModel(BookType.EBOOK.value, "/book.epub", "Available", 460_000, null, null)),
)

private val resume = LinkedResumeUiModel("Chapter 5", 36, false, BookHome.Storyteller, LinkedCopyFormat.Ebook, false, null)

private val pairer = object : NarrationPairer {
    override val state = MutableStateFlow<PairState>(PairState.Working("pair", book.uuid, "audio", PairStage.Speech, 0.45f))
    override val notificationsOff = MutableStateFlow(false)
    override suspend fun plan(ebookId: String, audioId: String): PairPlan = error("Fixture already has a running pair")
    override fun start(request: PairRequest) = Unit
    override fun cancel() = Unit
    override fun dismiss() = Unit
    override fun narratedEditionOf(bookId: String) = flowOf(null)
    override suspend fun unpair(bookId: String) = Unit
    override suspend fun interrupted(bookId: String): PairRequest? = null
    override suspend fun discardInterrupted(bookId: String) = Unit
    override suspend fun cleanUp() = Unit
}
