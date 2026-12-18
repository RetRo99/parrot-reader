package com.retro99.books.ui.detail

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.StatusLine
import com.retro99.base.ui.compose.StatusLineSpec

/** A status on the book details page, in the locations card's row inset; its buttons do what [DetailStatusAction] says. */
@Composable
internal fun DetailStatusLine(
    spec: StatusLineSpec<DetailStatusAction>,
    dispatch: IntentDispatcher<BookDetailIntent>,
    copyDispatch: (BookCopyIntent) -> Unit = {},
    onLinkCopy: () -> Unit = {},
) {
    StatusLine(
        spec = spec,
        modifier = Modifier.padding(horizontal = LocalLocationRowInset.current, vertical = 14.dp),
        onAction = { action ->
            when (action) {
                DetailStatusAction.RetryCopy -> copyDispatch(BookCopyIntent.OnRetryClicked)
                DetailStatusAction.CancelCopy -> copyDispatch(BookCopyIntent.OnCancelClicked)
                DetailStatusAction.OkCopy -> copyDispatch(BookCopyIntent.OnOkClicked)
                DetailStatusAction.LinkCopy -> onLinkCopy()
                is DetailStatusAction.CancelTransfer -> dispatch(BookDetailIntent.OnCancelBookFileTransferClicked(action.transferId))
                is DetailStatusAction.RetryTransfer -> dispatch(BookDetailIntent.OnRetryBookBackupClicked(action.transferId))
                is DetailStatusAction.ReplaceTransfer -> dispatch(BookDetailIntent.OnReplaceBackupClicked(action.transferId))
                is DetailStatusAction.CancelDownload -> dispatch(BookDetailIntent.OnDownloadClicked(action.type))
                is DetailStatusAction.RetryDownload -> dispatch(BookDetailIntent.OnDownloadClicked(action.type))
                is DetailStatusAction.DismissNotice -> dispatch(BookDetailIntent.OnDismissCloudContentNoticeClicked(action.noticeId))
            }
        },
    )
}
