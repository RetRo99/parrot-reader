package com.retro99.books.ui.detail

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Storage
import com.retro99.base.formatByteSize
import com.retro99.base.ui.compose.StatusBar
import com.retro99.base.ui.compose.StatusButton
import com.retro99.base.ui.compose.StatusKind
import com.retro99.base.ui.compose.StatusLineSpec
import com.retro99.base.ui.compose.StatusText
import com.retro99.books.domain.BookFileTransfer
import com.retro99.books.domain.copy.CopyJobFailure
import com.retro99.books.domain.model.BookKind
import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.model.DownloadState
import com.retro99.server.api.ServerType
import com.retro99.translations.StringRes
import resources.translations.book_detail_download_failed
import resources.translations.book_detail_downloading
import resources.translations.book_detail_downloading_unknown
import resources.translations.book_detail_link_copy
import resources.translations.book_detail_preparation
import resources.translations.book_detail_preparation_stage
import resources.translations.book_detail_replace
import resources.translations.book_detail_retry
import resources.translations.book_detail_transferred_bytes
import resources.translations.cloud_backup_failed
import resources.translations.cloud_backup_finishing
import resources.translations.cloud_backup_progress
import resources.translations.cloud_backup_queued
import resources.translations.cloud_backup_reason_quota_exceeded
import resources.translations.cloud_backup_replacing
import resources.translations.cloud_backup_retry
import resources.translations.cloud_backup_unknown_state
import resources.translations.cloud_content_notice_dismiss
import resources.translations.cloud_download_failed
import resources.translations.cloud_download_finishing
import resources.translations.cloud_download_progress
import resources.translations.cloud_download_queued
import resources.translations.cloud_download_retry
import resources.translations.copy_abs_folder_title
import resources.translations.copy_cancelled_abs_body
import resources.translations.copy_cancelled_title
import resources.translations.copy_cant_reach
import resources.translations.copy_failed_other
import resources.translations.copy_failed_title
import resources.translations.copy_failed_too_big_web
import resources.translations.copy_not_linked_body
import resources.translations.copy_not_linked_title
import resources.translations.copy_ok
import resources.translations.copy_progress_getting
import resources.translations.copy_progress_restarted
import resources.translations.copy_progress_resumed
import resources.translations.copy_progress_sending
import resources.translations.copy_progress_title
import resources.translations.copy_progress_waiting
import resources.translations.copy_progress_waiting_for
import resources.translations.copy_to_no_permission
import resources.translations.general_cancel

/** What a status line on the book details page does when its button is pressed. */
internal sealed interface DetailStatusAction {
    data object RetryCopy : DetailStatusAction
    data object CancelCopy : DetailStatusAction
    data object LinkCopy : DetailStatusAction
    data object OkCopy : DetailStatusAction
    data class CancelTransfer(val transferId: String) : DetailStatusAction
    data class RetryTransfer(val transferId: String) : DetailStatusAction
    data class ReplaceTransfer(val transferId: String) : DetailStatusAction
    data class CancelDownload(val type: BookType) : DetailStatusAction
    data class RetryDownload(val type: BookType) : DetailStatusAction
    data class DismissNotice(val noticeId: String) : DetailStatusAction
}

private typealias Spec = StatusLineSpec<DetailStatusAction>

private val cancelLabel = StatusText(StringRes.general_cancel)

private fun fractionOf(sent: Long, total: Long): Float = (sent.toFloat() / total).coerceIn(0f, 1f)

private fun barOf(fraction: Float?): StatusBar = fraction?.let { StatusBar.Fraction(it) } ?: StatusBar.Running

/** The copy's status line; null when no copy is running. */
internal fun copyStatusLine(copy: BookCopyViewState): Spec? {
    val progress = copy.progress ?: return null
    val kind = progress.targetKind ?: copy.targetKind
    val transfer = progress.transfer
    val sending = progress.totalBytes?.takeIf { total -> total > 0 }
        ?.let { total -> fractionOf(progress.sentBytes ?: 0, total) }
    val fraction = sending ?: transfer?.takeIf { it.totalBytes > 0 }?.let { fractionOf(it.bytesTransferred, it.totalBytes) }
    val percent = ((fraction ?: 0f) * 100).toInt()
    val stage = progress.stage
    val failed = stage == CopyStage.Failed
    val headline = when (stage) {
        CopyStage.Failed -> StringRes.copy_failed_title
        CopyStage.Cancelled -> StringRes.copy_cancelled_title
        CopyStage.NotLinked -> StringRes.copy_not_linked_title
        else -> StringRes.copy_progress_title
    }
    val detail = when (stage) {
        CopyStage.Waiting -> StatusText(StringRes.copy_progress_waiting)
        CopyStage.Getting -> StatusText(StringRes.copy_progress_getting, listOf(copy.sourceKind))
        CopyStage.UploadQueued -> StatusText(StringRes.cloud_backup_queued)
        CopyStage.Uploading -> StatusText(StringRes.cloud_backup_progress, listOf(percent))
        CopyStage.Finishing -> StatusText(StringRes.cloud_backup_finishing)
        CopyStage.Failed -> transfer?.let { StatusText(transferFailureReasonRes(false, it.lastError)) }
            ?: failureText(progress.failure, copy.sourceKind, kind)
        CopyStage.Sending -> {
            val total = progress.totalBytes
            when {
                progress.resumed -> StatusText(StringRes.copy_progress_resumed, listOf(kind, percent))
                progress.restarted -> StatusText(StringRes.copy_progress_restarted, listOf(kind, percent))
                total != null -> StatusText(
                    StringRes.copy_progress_sending,
                    listOf(kind, percent, formatByteSize(progress.sentBytes ?: 0), formatByteSize(total)),
                )
                else -> StatusText(StringRes.copy_progress_title, listOf(kind))
            }
        }
        CopyStage.WaitingForTarget -> StatusText(StringRes.copy_progress_waiting_for, listOf(kind))
        CopyStage.NotLinked -> StatusText(StringRes.copy_not_linked_body, listOf(kind))
        CopyStage.Cancelled -> StatusText(StringRes.copy_cancelled_abs_body)
    }
    val bar = when (stage) {
        CopyStage.Getting -> StatusBar.Running
        CopyStage.Uploading, CopyStage.Finishing, CopyStage.Sending -> barOf(fraction)
        else -> StatusBar.None
    }
    // WaitingForTarget has no button: the wait ends by itself.
    val fix: StatusButton<DetailStatusAction>? = when (stage) {
        CopyStage.NotLinked -> StatusButton(StatusText(StringRes.book_detail_link_copy), DetailStatusAction.LinkCopy)
        CopyStage.Cancelled -> StatusButton(StatusText(StringRes.copy_ok), DetailStatusAction.OkCopy)
        CopyStage.Failed -> StatusButton(StatusText(StringRes.book_detail_retry), DetailStatusAction.RetryCopy)
        else -> null
    }
    val second: StatusButton<DetailStatusAction>? = when (stage) {
        CopyStage.WaitingForTarget, CopyStage.NotLinked, CopyStage.Cancelled -> null
        else -> StatusButton(cancelLabel, DetailStatusAction.CancelCopy)
    }
    return StatusLineSpec(
        kind = when (stage) {
            CopyStage.Failed -> StatusKind.Problem
            CopyStage.NotLinked, CopyStage.Cancelled -> StatusKind.Note
            else -> StatusKind.Working
        },
        icon = if (failed) Icons.Outlined.ErrorOutline else Icons.Outlined.ContentCopy,
        headline = StatusText(headline, listOf(kind)),
        detail = listOf(detail),
        bar = bar,
        fix = fix,
        second = second,
    )
}

private fun failureText(failure: CopyJobFailure?, sourceKind: String, targetKind: String): StatusText = when (failure) {
    CopyJobFailure.OutOfParrotCloudSpace -> StatusText(StringRes.cloud_backup_reason_quota_exceeded)
    CopyJobFailure.ParrotCloudUnreachable -> StatusText(StringRes.copy_cant_reach, listOf(ServerType.ParrotCloud.displayName))
    CopyJobFailure.DownloadFailed -> StatusText(StringRes.copy_cant_reach, listOf(sourceKind))
    CopyJobFailure.NoPermission -> StatusText(StringRes.copy_to_no_permission, listOf(targetKind))
    CopyJobFailure.ServerOffline -> StatusText(StringRes.copy_cant_reach, listOf(targetKind))
    CopyJobFailure.FolderExists -> StatusText(StringRes.copy_abs_folder_title)
    CopyJobFailure.TooBigForWeb -> StatusText(StringRes.copy_failed_too_big_web)
    // FileMissing, UploadFailed, MetadataNotSaved and the rest: the design's catch-all (N59).
    else -> StatusText(StringRes.copy_failed_other, listOf(targetKind))
}

/** A backup or restore of one of the book's files, from the backup engine's transfer row. */
internal fun transferStatusLine(
    transfer: BookFileTransfer,
    parrotActive: Boolean,
    replacing: Boolean,
    kind: BookKind,
): Spec {
    val download = transfer.direction == "download"
    val fraction = if (transfer.totalBytes > 0) fractionOf(transfer.bytesTransferred, transfer.totalBytes) else null
    val percent = ((fraction ?: 0f) * 100).toInt()
    val failed = transfer.state == "failed" && !replacing
    val headline = when {
        replacing -> StatusText(StringRes.cloud_backup_replacing)
        transfer.state == "pending" -> StatusText(if (download) StringRes.cloud_download_queued else StringRes.cloud_backup_queued)
        transfer.state == "transferring" ->
            StatusText(if (download) StringRes.cloud_download_progress else StringRes.cloud_backup_progress, listOf(percent))
        transfer.state in setOf("verifying", "finalizing") ->
            StatusText(if (download) StringRes.cloud_download_finishing else StringRes.cloud_backup_finishing)
        transfer.state == "failed" -> StatusText(
            if (download) StringRes.cloud_download_failed else StringRes.cloud_backup_failed,
            listOf(StatusText(transferFailureReasonRes(download, transfer.lastError))),
        )
        else -> StatusText(StringRes.cloud_backup_unknown_state)
    }
    val type = BookType.entries.find { type -> type.value == transfer.mediaType }
    val detail = listOfNotNull(
        type?.let { media -> StatusText(mediaLabelRes(media, kind)) },
        if (transfer.isActive && transfer.totalBytes > 0) StatusText(
            StringRes.book_detail_transferred_bytes,
            listOf(formatByteSize(transfer.bytesTransferred), formatByteSize(transfer.totalBytes)),
        ) else null,
    )
    val retryable = !replacing && (transfer.state == "failed" ||
        (transfer.state == "pending" && transfer.attemptCount > 0 && transfer.lastError != null))
    val replace = !download && transfer.lastError == "file_exists"
    val fix: StatusButton<DetailStatusAction>? = if (retryable && (download || parrotActive)) {
        val label = when {
            replace -> StringRes.book_detail_replace
            download -> StringRes.cloud_download_retry
            else -> StringRes.cloud_backup_retry
        }
        StatusButton(
            StatusText(label),
            if (replace) DetailStatusAction.ReplaceTransfer(transfer.transferId)
            else DetailStatusAction.RetryTransfer(transfer.transferId),
            destructive = replace,
        )
    } else null
    return StatusLineSpec(
        kind = if (failed) StatusKind.Problem else StatusKind.Working,
        icon = when {
            failed -> Icons.Outlined.ErrorOutline
            download -> Icons.Outlined.PhoneAndroid
            else -> Icons.Outlined.Cloud
        },
        headline = headline,
        detail = detail,
        bar = if (transfer.isActive) barOf(fraction) else StatusBar.None,
        fix = fix,
        second = if (transfer.isActive) StatusButton(cancelLabel, DetailStatusAction.CancelTransfer(transfer.transferId)) else null,
    )
}

/** A download of one format of a server book: running or failed; null otherwise. */
internal fun downloadStatusLine(type: BookType, state: DownloadState, kind: BookKind): Spec? {
    val headline = StatusText(mediaLabelRes(type, kind))
    return when (state) {
        is DownloadState.Downloading -> StatusLineSpec(
            kind = StatusKind.Working,
            icon = Icons.Outlined.PhoneAndroid,
            headline = headline,
            detail = listOf(
                state.progress?.let { value -> StatusText(StringRes.book_detail_downloading, listOf((value * 100).toInt())) }
                    ?: StatusText(StringRes.book_detail_downloading_unknown),
            ),
            bar = barOf(state.progress),
            second = StatusButton(cancelLabel, DetailStatusAction.CancelDownload(type)),
        )
        is DownloadState.Failed -> StatusLineSpec(
            kind = StatusKind.Problem,
            icon = Icons.Outlined.ErrorOutline,
            headline = headline,
            detail = listOf(StatusText(StringRes.book_detail_download_failed)),
            fix = StatusButton(StatusText(StringRes.book_detail_retry), DetailStatusAction.RetryDownload(type)),
        )
        else -> null
    }
}

internal fun narrationStatusLine(stage: String?, progress: Double?, kind: BookKind): Spec = StatusLineSpec(
    kind = StatusKind.Working,
    icon = Icons.Outlined.Storage,
    headline = StatusText(mediaLabelRes(BookType.READALOUD, kind)),
    detail = listOf(
        if (stage != null) StatusText(StringRes.book_detail_preparation_stage, listOf(stage, ((progress ?: 0.0) * 100).toInt()))
        else StatusText(StringRes.book_detail_preparation),
    ),
    bar = if (stage == null && progress == null) StatusBar.Running else StatusBar.Fraction((progress ?: 0.0).toFloat()),
)

/** The note that Parrot Cloud removed this book's file after a report; one button closes it. */
internal fun contentNoticeStatusLine(noticeId: String, hasDeviceCopy: Boolean): Spec = StatusLineSpec(
    kind = StatusKind.Note,
    icon = Icons.Outlined.Cloud,
    headline = StatusText(cloudContentNoticeMessageRes(hasDeviceCopy)),
    fix = StatusButton(StatusText(StringRes.cloud_content_notice_dismiss), DetailStatusAction.DismissNotice(noticeId)),
)
