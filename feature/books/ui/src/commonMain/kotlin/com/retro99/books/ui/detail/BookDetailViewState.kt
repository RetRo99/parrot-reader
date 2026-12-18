package com.retro99.books.ui.detail

import com.retro99.base.result.AppError
import com.retro99.books.ui.model.BookProgressInfoUiModel
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.LinkedCopyUiModel
import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.model.DownloadState
import com.retro99.books.domain.BookFileTransfer
import com.retro99.books.domain.BookFinish
import com.retro99.books.domain.BookFinishMark
import com.retro99.books.domain.CloudContentNotice
import com.retro99.reader.domain.linked.LinkedResumeOffer
import org.jetbrains.compose.resources.StringResource

/** What the page says after Play next / Add to queue: [playNext] tells which, [title] the book. */
data class QueueNotice(val playNext: Boolean, val title: String, val notOnDevice: Boolean = false)

data class BookDetailViewState(
    val book: BookUiModel? = null,
    val isLoading: Boolean = true,
    /** A newer Dropbox file is being downloaded over the old copy before the book opens. */
    val dropboxUpdating: Boolean = false,
    /** What the page says about this Dropbox book: a download that failed, a file that would not open, gone from Dropbox. */
    val dropboxNotice: DropboxBookNotice? = null,
    val queueNotice: QueueNotice? = null,
    /** Dropbox holds prepared read-aloud audio for this book that this device does not have yet. */
    val dropboxAudio: com.retro99.books.domain.DropboxAudioToGet? = null,
    val dropboxAudioDownloading: Boolean = false,
    val error: AppError? = null,
    val ebookDownloadState: DownloadState = DownloadState.Idle,
    val audiobookDownloadState: DownloadState = DownloadState.Idle,
    val readaloudDownloadState: DownloadState = DownloadState.Idle,
    val deleteConfirmationBookType: BookType? = null,
    val isFavorite: Boolean = false,
    val showDeleteLocalBookConfirmation: Boolean = false,
    val deleteLocalBookError: StringResource? = null,
    val progressInfo: BookProgressInfoUiModel? = null,
    val isResolvingConflict: Boolean = false,
    val conflictResolutionError: AppError? = null,
    val positionConflict: com.retro99.reader.domain.model.ReadingProgressResult.Conflict? = null,
    val conflictServerName: String = "",
    /** What this device calls itself: "This phone", "This iPhone", "This tablet". */
    val thisDeviceName: String = "",
    /** The conflict side being applied right now; shows the progress on its card. */
    val resolvingConflictSide: com.retro99.books.ui.components.ConflictSide? = null,
    /** The book type the user wants to open, shown when there's a conflict to resolve first */
    val pendingOpenBookType: BookType? = null,
    /** Whether "Add to Parrot Cloud" is shown: some media type of a library book can go. */
    val supportsBookBackup: Boolean = false,
    /** Actions per media type of a library book, from [libraryActions]. */
    val libraryMediaActions: Map<BookType, LibraryMediaActions> = emptyMap(),
    /** Whole-book actions of a library book, from [bookActions]. Null for server books. */
    val libraryBookActions: LibraryBookActions? = null,
    /** Media types whose device copy the user can remove. */
    val removableDownloadTypes: Set<BookType> = emptySet(),
    val showRemoveFromParrotConfirmation: Boolean = false,
    val showBackupConfirmation: Boolean = false,
    val backupRightsAttested: Boolean = false,
    val bookFileTransfers: List<BookFileTransfer> = emptyList(),
    val cloudContentNotices: List<CloudContentNotice> = emptyList(),
    val bookFileTransferError: String? = null,
    val cloudContentNoticeError: StringResource? = null,
    val replaceBackupConfirmationTransferId: String? = null,
    val replacingBackupTransferId: String? = null,
    /** The other copies this book is linked to, shown under "Also in". */
    val linkedCopies: List<LinkedCopyUiModel> = emptyList(),
    /** The copy the user is about to unlink with "Not the same book". */
    val unlinkConfirmationCopy: LinkedCopyUiModel? = null,
    /** The copy the user is about to Unlink: asked first, since Unlink has no undo (QA-BUG-2284). */
    val unlinkAskCopy: LinkedCopyUiModel? = null,
    /** Another linked copy was read more recently: offered before opening (§1.3). */
    val linkedResumeOffer: LinkedResumeOffer? = null,
    val comparingLinkedPositions: Boolean = false,
    val pendingListenMode: Boolean = false,
    val parrotActive: Boolean = false,
    /** The audiobook player's speed, which the "about N left" estimate counts. */
    val audiobookSpeed: Float = 1f,
    /** The book's latest hand mark (the Library's Mark as finished / unread, or this page's); null: none. */
    val finishMark: BookFinishMark? = null,
    /** [BookFinish.isFinished] of [finishMark] and the progress; set by [withFinishState]. */
    val isFinished: Boolean = false,
    /** When the finish mark was made, shown beside "Finished"; null when unknown. */
    val finishedAtMillis: Long? = null,
    /** The length read from the book's file, for a book the reader has not measured yet. */
    val fileLength: com.retro99.reader.domain.model.BookFileLength? = null,
) {
    /** Finished by the shared rule; the date shows only for a hand finish. */
    fun withFinishState(): BookDetailViewState {
        val finished = BookFinish.isFinished(progressInfo?.displayProgression, finishMark, progressInfo?.positionAtMillis, progressInfo?.length)
        val handFinish = finishMark?.takeIf { finished && it.finished && it.atMillis > 0 }
        return copy(isFinished = finished, finishedAtMillis = handFinish?.atMillis)
    }
}
