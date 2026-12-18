package com.retro99.books.ui.detail

import com.retro99.base.ui.BaseIntent
import com.retro99.books.domain.model.BookType
import com.retro99.books.ui.model.LinkedCopyUiModel

sealed interface BookDetailIntent : BaseIntent {
    data class OnPromptVisible(val operation: com.retro99.analytics.api.UsageOperation) : BookDetailIntent
    data class OnFeatureVisible(val feature: com.retro99.analytics.api.UsageFeature, val available: Boolean) : BookDetailIntent
    data object OnDropboxAudioDownload : BookDetailIntent
    data object OnBackClicked : BookDetailIntent
    data object OnRetryClicked : BookDetailIntent
    data object OnReturnedToDetail : BookDetailIntent
    data class OnListenClicked(val bookType: BookType) : BookDetailIntent
    data class OnTagClicked(val tagName: String) : BookDetailIntent
    data class OnSeriesClicked(val seriesUuid: String) : BookDetailIntent
    data object OnReadEbookClicked : BookDetailIntent
    data object OnPlayAudiobookClicked : BookDetailIntent
    data object OnReadReadaloudClicked : BookDetailIntent
    data class OnDownloadClicked(val bookType: BookType) : BookDetailIntent
    data class OnDeleteCacheClicked(val bookType: BookType) : BookDetailIntent
    data object OnDeleteCacheConfirmed : BookDetailIntent
    data object OnDeleteCacheDismissed : BookDetailIntent
    data object OnFavoriteClicked : BookDetailIntent
    data object OnDeleteLocalBookClicked : BookDetailIntent
    data object OnDeleteLocalBookConfirmed : BookDetailIntent
    data object OnDeleteLocalBookDismissed : BookDetailIntent
    data object OnDeleteLocalBookErrorShown : BookDetailIntent
    data class OnImportAgainPicked(val file: io.github.vinceglb.filekit.PlatformFile) : BookDetailIntent
    data object OnBackupClicked : BookDetailIntent
    data class OnBackupAttestationChanged(val attested: Boolean) : BookDetailIntent
    data object OnBackupConfirmed : BookDetailIntent
    data object OnBackupDismissed : BookDetailIntent
    data object OnRemoveFromParrotClicked : BookDetailIntent
    data object OnRemoveFromParrotConfirmed : BookDetailIntent
    data class OnDismissCloudContentNoticeClicked(val noticeId: String) : BookDetailIntent
    data object OnRemoveFromParrotDismissed : BookDetailIntent
    data class OnCancelBookFileTransferClicked(val transferId: String) : BookDetailIntent
    data class OnRetryBookBackupClicked(val transferId: String) : BookDetailIntent
    data class OnReplaceBackupClicked(val transferId: String) : BookDetailIntent
    data object OnReplaceBackupConfirmed : BookDetailIntent
    data object OnReplaceBackupDismissed : BookDetailIntent
    data object OnUseLocalPositionClicked : BookDetailIntent
    data object OnUseRemotePositionClicked : BookDetailIntent
    data object OnConflictResolutionErrorDismissed : BookDetailIntent
    data object OnConflictDialogDismissed : BookDetailIntent
    data object OnLinkedResumeContinueClicked : BookDetailIntent
    data object OnLinkedResumeStayClicked : BookDetailIntent
    data object OnLinkedResumeCompareClicked : BookDetailIntent
    data object OnReadingPositionsClicked : BookDetailIntent
    /** Mark as finished, or Mark as unread when [finished] is false. */
    data class OnMarkFinishedClicked(val finished: Boolean) : BookDetailIntent
    /** Audiobook Up next: this book first / last in the queue. */
    data object OnPlayNextClicked : BookDetailIntent
    data object OnAddToQueueClicked : BookDetailIntent
    data object OnQueueNoticeShown : BookDetailIntent
    data object OnSameBookAsClicked : BookDetailIntent
    /** Opens the page of another library book (the narrated edition a pairing made). */
    data class OnOpenBookPageClicked(val serverId: String, val bookId: String) : BookDetailIntent
    data class OnOpenLinkedCopyClicked(val copy: LinkedCopyUiModel) : BookDetailIntent
    data class OnNotSameBookClicked(val copy: LinkedCopyUiModel) : BookDetailIntent
    data object OnNotSameBookConfirmed : BookDetailIntent
    data object OnNotSameBookDismissed : BookDetailIntent
    /** "Unlink": separates the copy at once and keeps suggesting the pair, unlike "Not the same book". */
    data class OnUnlinkClicked(val copy: LinkedCopyUiModel) : BookDetailIntent
    data object OnUnlinkConfirmed : BookDetailIntent
    data object OnUnlinkDismissed : BookDetailIntent
}
