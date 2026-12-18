package com.retro99.books.ui.detail

import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.base.server.ServerType
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.StringResource
import resources.translations.book_detail_continue_listening
import resources.translations.book_detail_continue_reading
import resources.translations.books_detail_action_listen
import resources.translations.books_detail_action_read
import resources.translations.books_detail_publication_date
import resources.translations.books_detail_publication_edition
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.base.result.AppError
import com.retro99.books.domain.BookFileTransfer
import com.retro99.books.domain.PREPARED_AUDIO_MEDIA_TYPE
import com.retro99.books.domain.model.BookType
import com.retro99.books.ui.model.BookUiModel
import com.retro99.catalogue.domain.CatalogueDescriptionFormat
import com.retro99.catalogue.domain.plainText
import com.retro99.catalogue.domain.sanitizeCatalogueDescription
import com.retro99.reader.domain.model.DownloadState

/** Finished books start again; progress only changes the resume label of an unfinished book. */
internal fun detailOpenActionLabel(type: BookType, finished: Boolean, progressPercent: Int): StringResource = when {
    type == BookType.AUDIOBOOK && !finished && progressPercent > 0 -> StringRes.book_detail_continue_listening
    type == BookType.AUDIOBOOK -> StringRes.books_detail_action_listen
    !finished && progressPercent > 0 -> StringRes.book_detail_continue_reading
    else -> StringRes.books_detail_action_read
}

internal data class DetailMedia(
    val type: BookType,
    val state: DownloadState,
    val size: Long?,
    val canOpen: Boolean,
    val canDownload: Boolean,
    val canRemove: Boolean,
    val awaitingUpload: Boolean,
    val preparing: Boolean,
)

/**
 * The note that the server no longer has a book's files. A copy already downloaded to this phone
 * still opens, so with one the note is not shown (the server's flag says nothing about the phone's file).
 */
internal fun showsMissingOnServerNote(book: BookUiModel?, media: List<DetailMedia>): Boolean =
    (book as? BookUiModel.StorytellerBook)?.missingOnServer == true && media.none { it.canOpen }

/**
 * A server book whose file can be neither opened nor fetched, while the server does not say the files are gone
 * (QA-BUG-0422): the page says why the greyed Download is greyed and offers a retry, as with the missing note.
 */
internal fun showsDownloadUnavailableNote(book: BookUiModel?, media: List<DetailMedia>): Boolean {
    if (book == null || book is BookUiModel.LibraryBook || showsMissingOnServerNote(book, media)) return false
    val primary = detailActionMedia(media).firstOrNull() ?: return false
    return !primary.canOpen && !primary.canDownload && primary.state !is DownloadState.Downloading && !primary.preparing
}

internal data class PhoneMediaSummary(
    val singleType: BookType?,
    val formatCount: Int,
    val size: Long?,
)

/** Open a usable local format first; otherwise prefer the complete read-and-listen EPUB. */
internal fun detailActionMedia(media: List<DetailMedia>): List<DetailMedia> {
    val priority = listOf(BookType.READALOUD, BookType.EBOOK, BookType.AUDIOBOOK)
    val ready = media.filter { !it.preparing }.sortedBy { priority.indexOf(it.type) }
    val primary = ready.firstOrNull { it.canOpen }
        ?: ready.firstOrNull { it.canDownload || it.state is DownloadState.Downloading }
        ?: ready.firstOrNull() ?: media.firstOrNull() ?: return emptyList()
    val others = ready.filter { it.type != primary.type }
    // A downloaded read-along already supplies both capabilities; don't hide Listen
    // behind an unnecessary download of the text-only or audio-only copy.
    val missing = others.takeUnless { primary.canOpen && primary.type == BookType.READALOUD }
        ?.firstOrNull {
            !it.canOpen && (it.canDownload || it.state is DownloadState.Downloading)
        }
    val listen = if (primary.type != BookType.AUDIOBOOK) ready.firstOrNull {
        it.type != BookType.EBOOK && it.canOpen
    } else null
    return listOfNotNull(primary, missing ?: listen?.takeIf { primary.canOpen })
}

internal fun detailTags(tags: List<String>): List<String> = tags
    .flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

internal fun phoneMediaSummary(media: List<DetailMedia>): PhoneMediaSummary {
    val cached = media.filter { item -> item.state is DownloadState.Cached }
    val sizes = cached.mapNotNull { item -> item.size }
    return PhoneMediaSummary(
        singleType = cached.singleOrNull()?.type,
        formatCount = cached.size,
        size = sizes.takeIf { values -> values.isNotEmpty() && values.size == cached.size }?.sum(),
    )
}

internal fun BookDetailViewState.detailMedia(web: Boolean = isWebPlatform()): List<DetailMedia> {
    val book = book ?: return emptyList()
    return listOf(BookType.EBOOK, BookType.READALOUD, BookType.AUDIOBOOK).mapNotNull { type ->
        val exists = when (type) {
            BookType.EBOOK -> book.hasEbook
            BookType.READALOUD -> book.hasReadaloud
            BookType.AUDIOBOOK -> book.hasAudiobook
        }
        if (!exists) return@mapNotNull null
        val state = downloadState(type)
        val permissions = libraryMediaActions[type]
        val resource = (book as? BookUiModel.LibraryBook)?.mediaResource(type)
        val preparing = type == BookType.READALOUD && book.narrationIsPreparing()
        val streams = type == BookType.AUDIOBOOK && book.streamsAudiobook(web)
        DetailMedia(
            type = type,
            state = state,
            size = book.mediaSizes[type]?.takeIf { size -> size > 0 },
            canOpen = (streams || state is DownloadState.Cached && !preparing) &&
                (book !is BookUiModel.LibraryBook || permissions?.open == true),
            // A book the server no longer has cannot be downloaded (QA-BUG-0313); a copy already on the phone still opens.
            canDownload = !streams && !preparing && (book as? BookUiModel.StorytellerBook)?.missingOnServer != true && if (book is BookUiModel.LibraryBook) {
                permissions?.download == true
            } else book.filePath(type) != null,
            canRemove = state is DownloadState.Cached && type in removableDownloadTypes,
            awaitingUpload = resource?.remoteAvailability in setOf("UploadPending", "Uploading"),
            preparing = preparing,
        )
    }
}

/** A book with no copy left is listed only for its notices; dismissing the last one removes it. */
internal fun BookDetailViewState.leavesWithNotice(noticeId: String): Boolean =
    book != null && detailMedia().isEmpty() && cloudContentNotices.none { notice -> notice.id != noticeId }

/** A book this page showed is gone (removed from Parrot Cloud with no device copy, say): leave rather than show it stale. */
internal fun BookDetailViewState.leavesOnLoadFailure(error: AppError): Boolean =
    book != null && error is AppError.NotFoundError

internal fun BookDetailViewState.downloadState(type: BookType): DownloadState = when (type) {
    BookType.EBOOK -> ebookDownloadState
    BookType.READALOUD -> readaloudDownloadState
    BookType.AUDIOBOOK -> audiobookDownloadState
}

/** Comparing is navigation, not an answer to the pending open. */
internal fun BookDetailViewState.beginPositionComparison(): BookDetailViewState =
    copy(comparingLinkedPositions = true)

internal fun BookDetailViewState.returnFromPositionComparison(): BookDetailViewState =
    copy(comparingLinkedPositions = false)

internal fun BookUiModel.narrationIsPreparing(): Boolean =
    narrationStatus?.lowercase()?.let { status ->
        status !in setOf("ready", "completed", "complete", "available", "aligned")
    } ?: false

/** The web plays an Audiobookshelf audiobook straight from the server: no download there. */
internal fun BookUiModel.streamsAudiobook(web: Boolean = isWebPlatform()): Boolean =
    web && serverType == ServerType.Audiobookshelf && filePath(BookType.AUDIOBOOK) != null

internal fun DetailMedia.openIntent(): BookDetailIntent = when (type) {
    BookType.EBOOK -> BookDetailIntent.OnReadEbookClicked
    BookType.READALOUD -> BookDetailIntent.OnReadReadaloudClicked
    BookType.AUDIOBOOK -> BookDetailIntent.OnPlayAudiobookClicked
}

/**
 * A current row per direction and format; old completed attempts aren't duplicate status.
 * A failed chapter audio upload belongs to its chapter row: shown here it read as the book
 * failing, and its Replace could not replace a chapter.
 */
/** The Parrot Cloud row and heading on a book page: only with an account and with Parrot Cloud taking books. */
/** A book with narration audio (a narrated edition) never goes to Parrot Cloud: large audio stays out of it. */
internal fun showCloudLocations(parrotActive: Boolean, bookStorageEnabled: Boolean, hasNarration: Boolean = false): Boolean =
    parrotActive && bookStorageEnabled && !hasNarration

/** "Available after upload finishes": an upload that Parrot Cloud no longer takes is not waited for. */
internal fun showUploadWait(awaitingUpload: Boolean, bookStorageEnabled: Boolean): Boolean =
    awaitingUpload && bookStorageEnabled

internal fun visibleDetailTransfers(transfers: List<BookFileTransfer>): List<BookFileTransfer> =
    transfers.filter { transfer ->
        transfer.isActive ||
            (transfer.state == "failed" && !transfer.mediaType.equals(PREPARED_AUDIO_MEDIA_TYPE, ignoreCase = true))
    }

internal fun formatPublicationDate(raw: String?): String? {
    val value = raw?.trim()?.takeIf { text -> text.isNotEmpty() } ?: return null
    val year = value.take(4).toIntOrNull() ?: return null
    return year.takeIf { number -> number >= 1000 }?.toString()
}

/** A book's description as text; the catalogue's sanitizer reads its markup and entities. */
fun plainTextDescription(description: String): String {
    // Text without tags keeps its own line breaks, which markup would fold into spaces, and its "<".
    val markup = if (TAG.containsMatchIn(description)) description
    else description.replace("<", "&lt;").replace("\r\n", "\n").replace("\n", "<br>")
    return sanitizeCatalogueDescription(markup, CatalogueDescriptionFormat.Html).plainText()
}

private val TAG = Regex("</?[a-zA-Z][^<>]*>")

/**
 * The label of the year in a book's facts. A book file on this device has only its own edition's date (an EPUB's
 * dc:date: Standard Ebooks gives the year it made the ebook, not 1813); a server's year is the one it holds for the book.
 */
internal fun publicationDateLabel(serverId: String): StringResource =
    if (serverId == LOCAL_SERVER_ID) StringRes.books_detail_publication_edition else StringRes.books_detail_publication_date
