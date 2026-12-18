package com.retro99.books.ui.detail

import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.formatByteSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import resources.translations.book_detail_download_failed
import resources.translations.parrot_cloud_account_suspended
import resources.translations.book_detail_retry
import resources.translations.book_detail_remove_download_label
import resources.translations.book_detail_remove_download_label_web
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.Ember
import com.retro99.books.domain.BookFileTransfer
import com.retro99.books.domain.model.BookType
import com.retro99.books.ui.links.label
import com.retro99.books.ui.model.BookUiModel
import com.retro99.reader.domain.model.DownloadState
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.pluralStringResource
import resources.translations.Res
import resources.translations.book_detail_format_quantity
import resources.translations.book_detail_phone
import resources.translations.book_detail_phone_web
import resources.translations.book_detail_phone_only
import resources.translations.book_detail_phone_only_web
import resources.translations.book_detail_phone_missing
import resources.translations.book_detail_import_again
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher
import resources.translations.book_detail_phone_missing_web
import resources.translations.book_detail_action_size
import resources.translations.book_detail_remove
import resources.translations.book_detail_manage
import resources.translations.book_detail_cloud
import resources.translations.book_detail_cloud_available
import resources.translations.book_detail_only_phone
import resources.translations.book_detail_only_phone_web
import resources.translations.book_detail_also_on
import resources.translations.book_detail_open
import resources.translations.book_detail_preparation
import resources.translations.book_detail_preparation_stage
import resources.translations.book_detail_downloading
import resources.translations.book_detail_downloading_unknown
import resources.translations.book_detail_transferred_bytes
import resources.translations.general_cancel
import resources.translations.cloud_backup_button
import resources.translations.cloud_backup_queued
import resources.translations.cloud_backup_progress
import resources.translations.cloud_backup_finishing
import resources.translations.cloud_backup_failed
import resources.translations.cloud_backup_retry
import resources.translations.cloud_backup_replacing
import resources.translations.book_detail_replace
import resources.translations.cloud_download_queued
import resources.translations.cloud_download_progress
import resources.translations.cloud_download_finishing
import resources.translations.cloud_download_failed
import resources.translations.cloud_download_retry
import resources.translations.cloud_backup_unknown_state
import resources.translations.cloud_backup_reason_attestation_required
import resources.translations.cloud_backup_reason_backups_suspended
import resources.translations.cloud_backup_reason_content_blocked
import resources.translations.cloud_backup_reason_file_exists
import resources.translations.cloud_backup_reason_generic
import resources.translations.cloud_backup_reason_quota_exceeded
import resources.translations.cloud_backup_reason_verify_failed
import resources.translations.cloud_backup_reason_uploads_not_enabled
import resources.translations.cloud_backup_reason_file_too_large
import resources.translations.cloud_backup_reason_protected_file
import resources.translations.cloud_backup_reason_narrated_edition
import resources.translations.cloud_download_reason_generic
import resources.translations.cloud_download_reason_unavailable
import resources.translations.cloud_download_reason_verify_failed
import resources.translations.cloud_download_reason_content_blocked
import resources.translations.cloud_content_removed_notice
import resources.translations.cloud_content_removed_notice_no_copy
import resources.translations.cloud_content_notice_dismiss
import com.retro99.base.ui.compose.LocalCloudBookStorageEnabled
import com.retro99.base.ui.compose.clipFill

@Composable
internal fun BookLocationsCard(
    state: BookDetailViewState,
    media: List<DetailMedia>,
    dispatch: IntentDispatcher<BookDetailIntent>,
    onManage: () -> Unit,
    copy: BookCopyViewState = BookCopyViewState(),
    copyDispatch: (BookCopyIntent) -> Unit = {},
) {
    val book = state.book ?: return
    val shape = RoundedCornerShape(18.dp)
    val transfers = visibleDetailTransfers(state.bookFileTransfers)
    Column(Modifier.fillMaxWidth().clipFill(Ember.colors.surface, shape)
        .border(Ember.style.detailBorder, Ember.colors.line, shape)) {
        val cached = media.filter { item -> item.state is DownloadState.Cached }
        val removable = cached.filter { item -> item.canRemove }
        val deviceOnly = book is BookUiModel.LibraryBook &&
            state.libraryBookActions?.deleteFromDevice == true
        val summary = phoneMediaSummary(media)
        val format = summary.singleType?.let { type -> mediaLabel(type) }
            ?: pluralStringResource(
                Res.plurals.book_detail_format_quantity, summary.formatCount, summary.formatCount,
            )
        val description = when {
            cached.isEmpty() -> media.map { item ->
                val name = mediaLabel(item.type)
                item.size?.let { "$name ${formatByteSize(it)}" } ?: name
            }.joinToString(" · ")
            summary.size != null -> stringResource(
                StringRes.book_detail_action_size, format, formatByteSize(summary.size),
            )
            else -> format
        }
        val downloading = media.any { item -> item.state is DownloadState.Downloading }
        val restoreRows = transfers.any { transfer -> transfer.direction == "download" }
        if (cached.isNotEmpty() || (!downloading && !restoreRows)) LocationRow(
            title = stringResource(when {
                cached.isEmpty() -> (if (isWebPlatform()) StringRes.book_detail_phone_missing_web else StringRes.book_detail_phone_missing)
                deviceOnly -> (if (isWebPlatform()) StringRes.book_detail_phone_only_web else StringRes.book_detail_phone_only)
                else -> (if (isWebPlatform()) StringRes.book_detail_phone_web else StringRes.book_detail_phone)
            }),
            subtitle = description,
            icon = Icons.Outlined.PhoneAndroid,
            action = if (removable.isNotEmpty()) {
                {
                    DetailButton(stringResource(StringRes.book_detail_remove) + "…", onClick = {
                        if (removable.size == 1) dispatch(
                            BookDetailIntent.OnDeleteCacheClicked(removable.single().type),
                        ) else onManage()
                    }, neutral = true,
                        actionDescription = stringResource(if (isWebPlatform()) StringRes.book_detail_remove_download_label_web else StringRes.book_detail_remove_download_label))
                }
            } else if ((book as? BookUiModel.LibraryBook)?.isFileMissing == true) {
                { ImportAgainButton(dispatch) }
            } else null,
        )
        transfers.filter { transfer -> transfer.direction == "download" }.forEach { transfer ->
            TransferLocationRow(transfer, state, dispatch)
        }
        if (book !is BookUiModel.LibraryBook) {
            media.forEach { item ->
                downloadStatusLine(item.type, item.state, LocalBookKind.current)?.let { spec -> DetailStatusLine(spec, dispatch) }
            }
        }
        if (copy.progress != null) {
            LocationDivider()
            copyStatusLine(copy)?.let { spec ->
                DetailStatusLine(spec, dispatch, copyDispatch, onLinkCopy = { dispatch(BookDetailIntent.OnSameBookAsClicked) })
            }
        }
        if (book is BookUiModel.LibraryBook && showCloudLocations(state.parrotActive, LocalCloudBookStorageEnabled.current, book.hasReadaloud)) {
            LocationDivider()
            CloudLocations(state, dispatch)
        }
        if (book.narrationIsPreparing()) {
            LocationDivider()
            DetailStatusLine(narrationStatusLine(book.narrationStage, book.narrationProgress, LocalBookKind.current), dispatch)
        }
        state.linkedCopies.forEach { linked ->
            val copied = copiedStatus(copy, linked)
            LocationDivider()
            LocationRow(
                title = stringResource(StringRes.book_detail_also_on, linked.home.label()),
                success = copied != null,
                subtitle = copied ?: listOfNotNull(
                    if (linked.hasReadaloud) mediaLabel(BookType.READALOUD)
                    else if (linked.hasAudiobook) mediaLabel(BookType.AUDIOBOOK)
                    else mediaLabel(BookType.EBOOK),
                    linked.serverLabel.readableServerLabel(),
                ).joinToString(" · "),
                icon = Icons.Outlined.Storage,
                action = {
                    DetailButton(stringResource(StringRes.book_detail_open), neutral = true, onClick = {
                        dispatch(BookDetailIntent.OnOpenLinkedCopyClicked(linked))
                    })
                },
            )
        }
        LocationDivider()
        EmberButton(
            text = stringResource(StringRes.book_detail_manage),
            onClick = onManage,
            modifier = Modifier.fillMaxWidth(),
            style = EmberButtonStyle.Text,
        )
    }
}

/** Picks the book's EPUB again; the same file goes back into this book by its content hash. */
@Composable
private fun ImportAgainButton(dispatch: IntentDispatcher<BookDetailIntent>) {
    val picker = rememberFilePickerLauncher(type = FileKitType.File(extensions = listOf("epub"))) { file ->
        file?.let { dispatch(BookDetailIntent.OnImportAgainPicked(it)) }
    }
    DetailButton(stringResource(StringRes.book_detail_import_again), onClick = { picker.launch() }, neutral = true)
}

@Composable
internal fun CloudLocations(
    state: BookDetailViewState,
    dispatch: IntentDispatcher<BookDetailIntent>,
) {
    val book = state.book as? BookUiModel.LibraryBook ?: return
    val uploads = visibleDetailTransfers(state.bookFileTransfers)
        .filter { transfer -> transfer.direction == "upload" }
    val available = hasAvailableCloudCopy(book.mediaResources.map { it.remoteAvailability })
    if (uploads.isEmpty() || available || state.supportsBookBackup) {
        LocationRow(
            title = stringResource(StringRes.book_detail_cloud),
            subtitle = stringResource(if (available) StringRes.book_detail_cloud_available
                else (if (isWebPlatform()) StringRes.book_detail_only_phone_web else StringRes.book_detail_only_phone)),
            icon = Icons.Outlined.Cloud,
            success = available,
            action = if (state.supportsBookBackup) {
                {
                    DetailButton(stringResource(StringRes.cloud_backup_button), neutral = true, onClick = {
                        dispatch(BookDetailIntent.OnBackupClicked)
                    })
                }
            } else null,
        )
    }
    uploads.forEach { transfer -> TransferLocationRow(transfer, state, dispatch) }
    state.cloudContentNotices.forEach { notice ->
        DetailStatusLine(contentNoticeStatusLine(notice.id, book.hasDeviceCopy), dispatch)
    }
}

internal fun cloudContentNoticeMessageRes(hasDeviceCopy: Boolean): StringResource =
    if (hasDeviceCopy) StringRes.cloud_content_removed_notice
    else StringRes.cloud_content_removed_notice_no_copy

@Composable
internal fun TransferLocationRow(
    transfer: BookFileTransfer,
    state: BookDetailViewState,
    dispatch: IntentDispatcher<BookDetailIntent>,
) {
    DetailStatusLine(
        transferStatusLine(
            transfer, state.parrotActive, replacing = state.replacingBackupTransferId == transfer.transferId,
            kind = LocalBookKind.current,
        ),
        dispatch,
    )
}

@Composable
internal fun LocationDivider() = HorizontalDivider(color = Ember.colors.line)

internal fun hasAvailableCloudCopy(remoteAvailabilities: List<String>) =
    remoteAvailabilities.any { it == "Available" }

/** A location row's side inset: inside the page's card 14; in a sheet 0, so the row lines up with the sheet's title. */
internal val LocalLocationRowInset = staticCompositionLocalOf { 14.dp }

@Composable
internal fun LocationRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    action: (@Composable () -> Unit)? = null,
    progress: Float? = null,
    showProgress: Boolean = false,
    success: Boolean = false,
    error: Boolean = false,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 80.dp).padding(horizontal = LocalLocationRowInset.current, vertical = 14.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = Ember.colors.accentText,
            modifier = Modifier.background(if (Ember.style.isEink) Ember.colors.surface
                else Ember.colors.navActive, RoundedCornerShape(10.dp)).padding(10.dp).size(16.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = Ember.type.label.copy(fontSize = 15.sp), color = Ember.colors.ink)
            if (subtitle.isNotBlank()) Text(subtitle, style = Ember.type.meta,
                color = when {
                    error -> Ember.colors.destructive
                    success -> Ember.colors.success
                    else -> Ember.colors.ink2
                })
            if (showProgress) DetailProgressBar(progress)
        }
        if (action != null) Column { action() }
    }
}

@Composable
private fun localizedTransferFailureReason(download: Boolean, reason: String?): String =
    stringResource(transferFailureReasonRes(download, reason))

internal fun transferFailureReasonRes(download: Boolean, reason: String?): StringResource =
    when {
        download && reason == "content_blocked" -> StringRes.cloud_download_reason_content_blocked
        download && reason == "verify_failed" -> StringRes.cloud_download_reason_verify_failed
        download && reason in setOf("cloud_file_unavailable", "cloud_file_changed") ->
            StringRes.cloud_download_reason_unavailable
        download -> StringRes.cloud_download_reason_generic
        reason == "file_exists" -> StringRes.cloud_backup_reason_file_exists
        reason == "quota_exceeded" -> StringRes.cloud_backup_reason_quota_exceeded
        reason == "content_blocked" -> StringRes.cloud_backup_reason_content_blocked
        reason == "attestation_required" -> StringRes.cloud_backup_reason_attestation_required
        reason == "protected_file" -> StringRes.cloud_backup_reason_protected_file
        reason == "narrated_edition" -> StringRes.cloud_backup_reason_narrated_edition
        reason == "verify_failed" -> StringRes.cloud_backup_reason_verify_failed
        // Server gates (allowlist, size cap): retrying won't help.
        reason == "uploads_not_enabled" -> StringRes.cloud_backup_reason_uploads_not_enabled
        reason == "file_too_large" -> StringRes.cloud_backup_reason_file_too_large
        reason == "backups_suspended" -> StringRes.cloud_backup_reason_backups_suspended
        reason == "cloud_account_suspended" -> StringRes.parrot_cloud_account_suspended
        else -> StringRes.cloud_backup_reason_generic
    }

/** A server label made of a raw id such as "local:3f2a" says nothing to a reader: it is left out (QA-BUG-2284). */
internal fun String?.readableServerLabel(): String? = this?.takeUnless { it.startsWith("local:") }
