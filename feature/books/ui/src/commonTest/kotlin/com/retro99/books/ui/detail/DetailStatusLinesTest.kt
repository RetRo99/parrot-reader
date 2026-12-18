package com.retro99.books.ui.detail

import com.retro99.base.result.AppError
import com.retro99.base.ui.compose.StatusBar
import com.retro99.base.ui.compose.StatusKind
import com.retro99.base.ui.compose.StatusLineSpec
import com.retro99.base.ui.compose.StatusText
import com.retro99.books.domain.BookFileTransfer
import com.retro99.books.domain.copy.CopyJobFailure
import com.retro99.books.domain.model.BookKind
import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.model.DownloadState
import com.retro99.translations.StringRes
import resources.translations.book_detail_download_failed
import resources.translations.book_detail_downloading
import resources.translations.book_detail_downloading_unknown
import resources.translations.book_detail_link_copy
import resources.translations.book_detail_preparation
import resources.translations.book_detail_preparation_stage
import resources.translations.book_detail_read_along
import resources.translations.book_detail_replace
import resources.translations.book_detail_retry
import resources.translations.books_media_ebook
import resources.translations.cloud_backup_failed
import resources.translations.cloud_backup_finishing
import resources.translations.cloud_backup_progress
import resources.translations.cloud_backup_queued
import resources.translations.cloud_backup_reason_file_exists
import resources.translations.cloud_backup_reason_quota_exceeded
import resources.translations.cloud_backup_replacing
import resources.translations.cloud_backup_retry
import resources.translations.cloud_content_notice_dismiss
import resources.translations.cloud_content_removed_notice
import resources.translations.cloud_content_removed_notice_no_copy
import resources.translations.cloud_download_failed
import resources.translations.cloud_download_reason_generic
import resources.translations.cloud_download_retry
import resources.translations.copy_cancelled_abs_body
import resources.translations.copy_cancelled_title
import resources.translations.copy_cant_reach
import resources.translations.copy_failed_other
import resources.translations.copy_failed_title
import resources.translations.copy_not_linked_body
import resources.translations.copy_not_linked_title
import resources.translations.copy_ok
import resources.translations.copy_progress_getting
import resources.translations.copy_progress_resumed
import resources.translations.copy_progress_sending
import resources.translations.copy_progress_title
import resources.translations.copy_progress_waiting
import resources.translations.copy_progress_waiting_for
import resources.translations.book_detail_transferred_bytes
import resources.translations.general_cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

private typealias Spec = StatusLineSpec<DetailStatusAction>

class DetailStatusLinesTest {
    private fun copy(
        stage: CopyStage,
        failure: CopyJobFailure? = null,
        transfer: BookFileTransfer? = null,
        sent: Long? = null,
        total: Long? = null,
        resumed: Boolean = false,
        targetKind: String? = null,
    ) = BookCopyViewState(
        sourceKind = "Storyteller",
        targetKind = "Parrot Cloud",
        progress = CopyProgress("job", stage, failure, transfer, sent, total, resumed, targetKind = targetKind),
    )

    private fun transfer(
        state: String,
        direction: String = "upload",
        bytes: Long = 0,
        total: Long = 0,
        error: String? = null,
        attempts: Int = 0,
    ) = BookFileTransfer(
        transferId = "t1", serverId = "parrot-cloud", libraryBookId = "lib", direction = direction,
        mediaType = "ebook", state = state, bytesTransferred = bytes, totalBytes = total, attemptCount = attempts,
        lastError = error,
    )

    private fun Spec.texts() = listOf(headline) + detail

    // The copy row

    @Test
    fun `no copy has no status line`() {
        assertNull(copyStatusLine(BookCopyViewState()))
    }

    @Test
    fun `a waiting copy says so with a cancel and no bar`() {
        val spec = copyStatusLine(copy(CopyStage.Waiting))!!
        assertEquals(StatusKind.Working, spec.kind)
        assertEquals(StatusText(StringRes.copy_progress_title, listOf("Parrot Cloud")), spec.headline)
        assertEquals(listOf(StatusText(StringRes.copy_progress_waiting)), spec.detail)
        assertEquals(StatusBar.None, spec.bar)
        assertNull(spec.fix)
        assertEquals(DetailStatusAction.CancelCopy, spec.second?.action)
    }

    @Test
    fun `getting the book runs a bar with no count`() {
        val spec = copyStatusLine(copy(CopyStage.Getting))!!
        assertEquals(StatusBar.Running, spec.bar)
        assertEquals(listOf(StatusText(StringRes.copy_progress_getting, listOf("Storyteller"))), spec.detail)
    }

    @Test
    fun `uploading shows the engine's share`() {
        val spec = copyStatusLine(copy(CopyStage.Uploading, transfer = transfer("transferring", bytes = 400, total = 1000)))!!
        assertEquals(StatusBar.Fraction(0.4f), spec.bar)
        assertEquals(listOf(StatusText(StringRes.cloud_backup_progress, listOf(40))), spec.detail)
    }

    @Test
    fun `sending to a server shows percent and bytes`() {
        val spec = copyStatusLine(copy(CopyStage.Sending, sent = 450_000, total = 1_100_000, targetKind = "Storyteller"))!!
        assertEquals(StatusKind.Working, spec.kind)
        assertEquals(StatusText(StringRes.copy_progress_title, listOf("Storyteller")), spec.headline)
        assertEquals(StatusBar.Fraction(450_000f / 1_100_000f), spec.bar)
        assertEquals(StringRes.copy_progress_sending, spec.detail.single().res)
        assertEquals(listOf<Any>("Storyteller", 40), spec.detail.single().args.take(2))
    }

    @Test
    fun `a resumed copy says it picked up where it stopped`() {
        val spec = copyStatusLine(copy(CopyStage.Sending, sent = 682_000, total = 1_100_000, resumed = true))!!
        assertEquals(StringRes.copy_progress_resumed, spec.detail.single().res)
    }

    @Test
    fun `a failed copy is a problem with try again and cancel`() {
        val spec = copyStatusLine(copy(CopyStage.Failed, CopyJobFailure.DownloadFailed))!!
        assertEquals(StatusKind.Problem, spec.kind)
        assertEquals(StatusText(StringRes.copy_failed_title, listOf("Parrot Cloud")), spec.headline)
        assertEquals(listOf(StatusText(StringRes.copy_cant_reach, listOf("Storyteller"))), spec.detail)
        assertEquals(StatusText(StringRes.book_detail_retry), spec.fix?.label)
        assertEquals(DetailStatusAction.RetryCopy, spec.fix?.action)
        assertEquals(DetailStatusAction.CancelCopy, spec.second?.action)
        assertEquals(StatusBar.None, spec.bar)
    }

    @Test
    fun `a failed copy names the target when the server is offline`() {
        val spec = copyStatusLine(copy(CopyStage.Failed, CopyJobFailure.ServerOffline, targetKind = "Storyteller"))!!
        assertEquals(StatusText(StringRes.copy_cant_reach, listOf("Storyteller")), spec.detail.single())
    }

    @Test
    fun `an unknown failure falls back to the catch-all`() {
        val spec = copyStatusLine(copy(CopyStage.Failed, CopyJobFailure.UploadFailed))!!
        assertEquals(StatusText(StringRes.copy_failed_other, listOf("Parrot Cloud")), spec.detail.single())
    }

    @Test
    fun `a failed upload says why from the engine's own reason`() {
        val spec = copyStatusLine(copy(CopyStage.Failed, transfer = transfer("failed", error = "quota_exceeded")))!!
        assertEquals(StatusText(StringRes.cloud_backup_reason_quota_exceeded), spec.detail.single())
    }

    @Test
    fun `waiting for the target has no button because the wait ends by itself`() {
        val spec = copyStatusLine(copy(CopyStage.WaitingForTarget, targetKind = "Audiobookshelf"))!!
        assertEquals(StatusText(StringRes.copy_progress_waiting_for, listOf("Audiobookshelf")), spec.detail.single())
        assertNull(spec.fix)
        assertNull(spec.second)
    }

    @Test
    fun `a copy that was not linked offers to mark it as the same book`() {
        val spec = copyStatusLine(copy(CopyStage.NotLinked, targetKind = "Audiobookshelf"))!!
        assertEquals(StatusKind.Note, spec.kind)
        assertEquals(StatusText(StringRes.copy_not_linked_title, listOf("Audiobookshelf")), spec.headline)
        assertEquals(StatusText(StringRes.copy_not_linked_body, listOf("Audiobookshelf")), spec.detail.single())
        assertEquals(StatusText(StringRes.book_detail_link_copy), spec.fix?.label)
        assertEquals(DetailStatusAction.LinkCopy, spec.fix?.action)
    }

    @Test
    fun `a cancelled copy is told once and closed with ok`() {
        val spec = copyStatusLine(copy(CopyStage.Cancelled, targetKind = "Audiobookshelf"))!!
        assertEquals(StatusText(StringRes.copy_cancelled_title, listOf("Audiobookshelf")), spec.headline)
        assertEquals(StatusText(StringRes.copy_cancelled_abs_body), spec.detail.single())
        assertEquals(StatusText(StringRes.copy_ok), spec.fix?.label)
        assertEquals(DetailStatusAction.OkCopy, spec.fix?.action)
    }

    // Transfers

    @Test
    fun `a queued upload waits and can be cancelled`() {
        val spec = transferStatusLine(transfer("pending"), parrotActive = true, replacing = false, kind = BookKind.EPUB)
        assertEquals(StatusKind.Working, spec.kind)
        assertEquals(StatusText(StringRes.cloud_backup_queued), spec.headline)
        assertEquals(DetailStatusAction.CancelTransfer("t1"), spec.second?.action)
        assertNull(spec.fix)
    }

    @Test
    fun `a moving upload shows the share and the bytes`() {
        val spec = transferStatusLine(transfer("transferring", bytes = 250, total = 1000), true, false, BookKind.EPUB)
        assertEquals(StatusText(StringRes.cloud_backup_progress, listOf(25)), spec.headline)
        assertEquals(StatusBar.Fraction(0.25f), spec.bar)
        assertEquals(StatusText(StringRes.books_media_ebook), spec.detail.first())
        assertEquals(StringRes.book_detail_transferred_bytes, spec.detail.last().res)
    }

    @Test
    fun `a transfer with no size runs a bar with no count`() {
        val spec = transferStatusLine(transfer("transferring"), true, false, BookKind.EPUB)
        assertEquals(StatusBar.Running, spec.bar)
    }

    @Test
    fun `verifying says finishing`() {
        val spec = transferStatusLine(transfer("verifying", bytes = 10, total = 10), true, false, BookKind.EPUB)
        assertEquals(StatusText(StringRes.cloud_backup_finishing), spec.headline)
    }

    @Test
    fun `a failed upload is a problem with a reason and try again`() {
        val spec = transferStatusLine(transfer("failed", error = "quota_exceeded"), true, false, BookKind.EPUB)
        assertEquals(StatusKind.Problem, spec.kind)
        assertEquals(StringRes.cloud_backup_failed, spec.headline.res)
        assertEquals(StatusText(StringRes.cloud_backup_retry), spec.fix?.label)
        assertEquals(DetailStatusAction.RetryTransfer("t1"), spec.fix?.action)
        assertNull(spec.second)
    }

    @Test
    fun `a failed upload that finds the file there offers a destructive replace`() {
        val spec = transferStatusLine(transfer("failed", error = "file_exists"), true, false, BookKind.EPUB)
        assertEquals(StatusText(StringRes.book_detail_replace), spec.fix?.label)
        assertEquals(DetailStatusAction.ReplaceTransfer("t1"), spec.fix?.action)
        assertEquals(true, spec.fix?.destructive)
        assertEquals(StringRes.cloud_backup_reason_file_exists, (spec.headline.args.single() as StatusText).res)
    }

    @Test
    fun `a failed upload signed out has no fix`() {
        val spec = transferStatusLine(transfer("failed", error = "quota_exceeded"), parrotActive = false, replacing = false, kind = BookKind.EPUB)
        assertNull(spec.fix)
    }

    @Test
    fun `a failed restore retries the restore even signed out`() {
        val spec = transferStatusLine(transfer("failed", direction = "download"), parrotActive = false, replacing = false, kind = BookKind.EPUB)
        assertEquals(StatusText(StringRes.cloud_download_retry), spec.fix?.label)
        assertEquals(StringRes.cloud_download_failed, spec.headline.res)
        assertEquals(StatusText(StringRes.cloud_download_reason_generic), spec.headline.args.single())
    }

    @Test
    fun `a pending upload that already failed once offers a retry`() {
        val spec = transferStatusLine(transfer("pending", error = "boom", attempts = 2), true, false, BookKind.EPUB)
        assertEquals(DetailStatusAction.RetryTransfer("t1"), spec.fix?.action)
        assertEquals(DetailStatusAction.CancelTransfer("t1"), spec.second?.action)
    }

    @Test
    fun `a replacement in progress has no fix`() {
        val spec = transferStatusLine(transfer("failed", error = "file_exists"), true, replacing = true, kind = BookKind.EPUB)
        assertEquals(StatusText(StringRes.cloud_backup_replacing), spec.headline)
        assertNull(spec.fix)
    }

    // Downloads, narration, notices

    @Test
    fun `a download in progress shows its share and cancels`() {
        val spec = downloadStatusLine(BookType.EBOOK, DownloadState.Downloading(0.4f), BookKind.EPUB)!!
        assertEquals(StatusKind.Working, spec.kind)
        assertEquals(StatusBar.Fraction(0.4f), spec.bar)
        assertEquals(StatusText(StringRes.book_detail_downloading, listOf(40)), spec.detail.single())
        assertEquals(DetailStatusAction.CancelDownload(BookType.EBOOK), spec.second?.action)
    }

    @Test
    fun `a download with no share runs a bar with no count`() {
        val spec = downloadStatusLine(BookType.EBOOK, DownloadState.Downloading(null), BookKind.EPUB)!!
        assertEquals(StatusBar.Running, spec.bar)
        assertEquals(StatusText(StringRes.book_detail_downloading_unknown), spec.detail.single())
    }

    @Test
    fun `a failed download is a problem with try again`() {
        val spec = downloadStatusLine(BookType.EBOOK, DownloadState.Failed(AppError.ApiError(500)), BookKind.EPUB)!!
        assertEquals(StatusKind.Problem, spec.kind)
        assertEquals(StatusText(StringRes.book_detail_download_failed), spec.detail.single())
        assertEquals(DetailStatusAction.RetryDownload(BookType.EBOOK), spec.fix?.action)
    }

    @Test
    fun `an idle or cached format has no status line`() {
        assertNull(downloadStatusLine(BookType.EBOOK, DownloadState.Idle, BookKind.EPUB))
        assertNull(downloadStatusLine(BookType.EBOOK, DownloadState.Cached, BookKind.EPUB))
    }

    @Test
    fun `narration preparing shows its stage and share`() {
        val spec = narrationStatusLine("Aligning", 0.4, BookKind.EPUB)
        assertEquals(StatusText(StringRes.book_detail_read_along), spec.headline)
        assertEquals(StatusText(StringRes.book_detail_preparation_stage, listOf("Aligning", 40)), spec.detail.single())
        assertEquals(StatusBar.Fraction(0.4f), spec.bar)
    }

    @Test
    fun `narration with no stage yet runs a bar with no count`() {
        val spec = narrationStatusLine(null, null, BookKind.EPUB)
        assertEquals(StatusText(StringRes.book_detail_preparation), spec.detail.single())
        assertEquals(StatusBar.Running, spec.bar)
    }

    @Test
    fun `a removed-content notice names whether the device copy is safe and dismisses`() {
        val withCopy = contentNoticeStatusLine("n1", hasDeviceCopy = true)
        assertEquals(StatusText(StringRes.cloud_content_removed_notice), withCopy.headline)
        assertEquals(StatusText(StringRes.cloud_content_notice_dismiss), withCopy.fix?.label)
        assertEquals(DetailStatusAction.DismissNotice("n1"), withCopy.fix?.action)
        assertEquals(StatusText(StringRes.cloud_content_removed_notice_no_copy), contentNoticeStatusLine("n1", false).headline)
    }

    @Test
    fun `every status line of a running job has a stable cancel label`() {
        val labels = listOf(
            copyStatusLine(copy(CopyStage.Waiting))!!.second,
            transferStatusLine(transfer("pending"), true, false, BookKind.EPUB).second,
            downloadStatusLine(BookType.EBOOK, DownloadState.Downloading(0.1f), BookKind.EPUB)!!.second,
        ).map { assertNotNull(it).label }
        assertEquals(listOf(StatusText(StringRes.general_cancel)), labels.distinct())
    }
}
