package com.retro99.books.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.retro99.base.formatByteSize
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.books.domain.copy.CopyJobFailure
import com.retro99.books.domain.copy.CopyRefusal
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.ui.model.LinkedCopyUiModel
import com.retro99.server.api.ServerType
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.book_detail_link_copy
import resources.translations.book_detail_open
import resources.translations.book_detail_retry
import resources.translations.cloud_backup_finishing
import resources.translations.cloud_backup_progress
import resources.translations.cloud_backup_queued
import resources.translations.cloud_backup_reason_quota_exceeded
import resources.translations.copy_already_body
import resources.translations.copy_already_linked
import resources.translations.copy_already_title
import resources.translations.copy_cant_reach
import resources.translations.copy_close
import resources.translations.copy_done
import resources.translations.copy_duplicate_anyway_note
import resources.translations.copy_duplicate_body
import resources.translations.copy_duplicate_copy_anyway
import resources.translations.copy_duplicate_link
import resources.translations.copy_duplicate_same_isbn
import resources.translations.copy_duplicate_same_title
import resources.translations.copy_duplicate_title
import resources.translations.copy_failed_other
import resources.translations.copy_failed_title
import resources.translations.copy_formats_body
import resources.translations.copy_formats_confirm
import resources.translations.copy_formats_kept_ebook
import resources.translations.copy_formats_kept_readaloud
import resources.translations.copy_formats_no_audiobook
import resources.translations.copy_formats_row
import resources.translations.copy_formats_title
import resources.translations.copy_progress_getting
import resources.translations.copy_progress_title
import resources.translations.copy_progress_waiting
import resources.translations.copy_rights_line
import resources.translations.copy_to_already_there
import resources.translations.copy_to_audiobook_not_yet
import resources.translations.copy_to_button
import resources.translations.copy_to_caption
import resources.translations.copy_to_copy
import resources.translations.copy_to_ebook_only
import resources.translations.copy_to_footer
import resources.translations.copy_to_gets
import resources.translations.copy_to_same_kind
import resources.translations.copy_to_sign_in
import resources.translations.copy_to_subtitle
import resources.translations.copy_to_the_ebook
import resources.translations.copy_to_the_readaloud
import resources.translations.copy_to_title
import resources.translations.copy_to_subtitle_library
import resources.translations.copy_to_no_permission
import resources.translations.copy_progress_sending
import resources.translations.copy_progress_resumed
import resources.translations.general_cancel
import resources.translations.copy_to_too_big_web
import resources.translations.copy_formats_kept_book_ebook
import resources.translations.copy_formats_kept_abs_readaloud
import resources.translations.copy_abs_folder_title
import resources.translations.copy_abs_folder_body
import resources.translations.copy_progress_waiting_for
import resources.translations.copy_progress_restarted
import resources.translations.copy_failed_too_big_web
import resources.translations.copy_cancelled_title
import resources.translations.copy_cancelled_abs_body
import resources.translations.copy_ok
import resources.translations.copy_not_linked_title
import resources.translations.copy_not_linked_body

private val parrotCloud get() = ServerType.ParrotCloud.displayName

/** Board Entry: "Copy to…" before "Link another copy…" in the Manage sheet, with its caption (N1, N2). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CopyEntryButtons(showCopyTo: Boolean, onCopyTo: () -> Unit, onLinkCopy: () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (showCopyTo) DetailButton(stringResource(StringRes.copy_to_button), onClick = onCopyTo,
            icon = Icons.Outlined.ContentCopy)
        DetailButton(stringResource(StringRes.book_detail_link_copy), onClick = onLinkCopy)
    }
    if (showCopyTo) Text(stringResource(StringRes.copy_to_caption), color = Ember.colors.ink2, style = Ember.type.meta)
}

/** The sheets and the rights dialog of "Copy to…", by [BookCopyViewState.step]. [onLinkCopy]: "Link another copy…". */
@Composable
internal fun BookCopySheets(copy: BookCopyViewState, onLinkCopy: () -> Unit = {}, dispatch: (BookCopyIntent) -> Unit) {
    val dismiss = { dispatch(BookCopyIntent.OnDismissed) }
    when (copy.step) {
        CopyStep.Closed -> Unit
        CopyStep.Targets -> CopySheet(dismiss) { CopyTargetsContent(copy, dispatch) }
        CopyStep.Formats -> CopySheet(dismiss) { CopyFormatsContent(copy, dispatch) }
        CopyStep.Duplicate -> CopySheet(dismiss) { CopyDuplicateContent(copy, dispatch) }
        CopyStep.AlreadyThere -> CopySheet(dismiss) { CopyAlreadyThereContent(copy, dispatch) }
        CopyStep.FolderExists -> CopySheet(dismiss) { CopyFolderExistsContent(dispatch, onLinkCopy) }
        CopyStep.Rights -> RightsAttestationDialog(
            bookTitle = copy.title,
            attested = copy.rightsAttested,
            onAttestedChange = { checked -> dispatch(BookCopyIntent.OnRightsAttestationChanged(checked)) },
            onConfirm = { dispatch(BookCopyIntent.OnRightsConfirmed) },
            onDismiss = dismiss,
            extraLine = copy.selectedFormat?.let { format ->
                stringResource(StringRes.copy_rights_line, formatWord(format), copy.sourceKind)
            },
        )
    }
}

@Composable
private fun CopySheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    EmberBottomSheet(onDismiss = onDismiss) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) { CompositionLocalProvider(LocalLocationRowInset provides 0.dp) { content() } }
    }
}

@Composable
private fun SheetTitle(text: String) =
    Text(text, style = Ember.type.screenTitle, modifier = Modifier.semantics { heading() })

/** Board Target: the Parrot Cloud row (the only target in R4). */
@Composable
internal fun CopyTargetsContent(copy: BookCopyViewState, dispatch: (BookCopyIntent) -> Unit) {
    SheetTitle(stringResource(StringRes.copy_to_title))
    Text(
        if (copy.fromLibrary) stringResource(StringRes.copy_to_subtitle_library, copy.title)
        else stringResource(StringRes.copy_to_subtitle, copy.title, copy.sourceKind),
        color = Ember.colors.ink2, style = Ember.type.meta,
    )
    copy.servers.forEach { server -> ServerTargetRow(copy, server, dispatch) }
    when (val target = copy.target) {
        is CopyTarget.Possible -> LocationRow(
            title = parrotCloud,
            subtitle = copy.refusal?.let { reason -> refusalText(reason) } ?: when {
                target.audiobookLeftOut -> stringResource(StringRes.copy_to_ebook_only)
                target.sizeBytes != null -> stringResource(
                    StringRes.copy_to_gets, formatWord(target.format), formatByteSize(target.sizeBytes),
                )
                else -> ""
            },
            icon = Icons.Outlined.Cloud,
            error = copy.refusal != null,
            action = {
                DetailButton(stringResource(StringRes.copy_to_copy), primary = true, compact = true,
                    onClick = { dispatch(BookCopyIntent.OnCopyClicked) })
            },
        )
        is CopyTarget.AlreadyThere -> LocationRow(
            title = parrotCloud,
            subtitle = stringResource(StringRes.copy_to_already_there),
            icon = Icons.Outlined.Cloud,
            success = true,
            action = {
                DetailButton(stringResource(StringRes.book_detail_open),
                    onClick = { dispatch(BookCopyIntent.OnOpenCopyClicked(target.copy)) })
            },
        )
        CopyTarget.AudiobookNotYet -> LocationRow(
            title = parrotCloud,
            subtitle = stringResource(StringRes.copy_to_audiobook_not_yet),
            icon = Icons.Outlined.Block,
        )
        null -> Unit
    }
    Text(stringResource(StringRes.copy_to_footer), color = Ember.colors.ink2, style = Ember.type.meta)
}

/** A Storyteller row for a library book (board Target, views library and no-permission). */
@Composable
private fun ServerTargetRow(copy: BookCopyViewState, server: CopyServerTarget, dispatch: (BookCopyIntent) -> Unit) {
    when (val status = server.status) {
        ServerTargetStatus.Possible -> LocationRow(
            title = server.name,
            subtitle = copy.refusal?.let { reason -> refusalText(reason) }
                ?: server.sizeBytes?.let { size ->
                    stringResource(StringRes.copy_to_gets, formatWord(BookType.EBOOK), formatByteSize(size))
                }.orEmpty(),
            icon = Icons.Outlined.Storage,
            error = copy.refusal != null,
            action = {
                DetailButton(stringResource(StringRes.copy_to_copy),
                    onClick = { dispatch(BookCopyIntent.OnCopyToServerClicked(server.serverId)) })
            },
        )
        ServerTargetStatus.NoPermission -> LocationRow(
            title = server.name,
            subtitle = stringResource(StringRes.copy_to_no_permission, kindName(server.kind)),
            icon = Icons.Outlined.Block,
        )
        ServerTargetStatus.TooBigForWeb -> LocationRow(
            title = server.name,
            subtitle = stringResource(StringRes.copy_to_too_big_web),
            icon = Icons.Outlined.Block,
        )
        is ServerTargetStatus.AlreadyThere -> LocationRow(
            title = server.name,
            subtitle = stringResource(StringRes.copy_to_already_there),
            icon = Icons.Outlined.Storage,
            success = true,
            action = {
                DetailButton(stringResource(StringRes.book_detail_open),
                    onClick = { dispatch(BookCopyIntent.OnOpenCopyClicked(status.copy)) })
            },
        )
    }
}

private fun kindName(kind: CopySource): String =
    if (kind == CopySource.Audiobookshelf) ServerType.Audiobookshelf.displayName else ServerType.Storyteller.displayName

@Composable
private fun refusalText(reason: CopyRefusal): String = when (reason) {
    CopyRefusal.AudiobookNotSupported -> stringResource(StringRes.copy_to_audiobook_not_yet)
    CopyRefusal.ParrotCloudUnavailable -> stringResource(StringRes.copy_to_sign_in)
    CopyRefusal.SameSource -> stringResource(StringRes.copy_to_same_kind, parrotCloud)
    // The view model reopens the rights step for this one; kept for completeness.
    CopyRefusal.RightsAttestationRequired -> stringResource(StringRes.copy_failed_other, parrotCloud)
}

/** "the ebook" / "the readaloud" (N8, N9): Parrot Cloud never gets the audiobook. */
@Composable
private fun formatWord(type: BookType): String = stringResource(
    if (type == BookType.READALOUD) StringRes.copy_to_the_readaloud else StringRes.copy_to_the_ebook,
)

/** Board Formats: one EPUB goes, so the rows are a choice of one; the audiobook is disabled. */
@Composable
internal fun CopyFormatsContent(copy: BookCopyViewState, dispatch: (BookCopyIntent) -> Unit) {
    SheetTitle(stringResource(StringRes.copy_formats_title, copy.targetKind))
    Text(stringResource(StringRes.copy_formats_body, copy.targetKind), color = Ember.colors.ink2)
    val toAbs = copy.targetKind == ServerType.Audiobookshelf.displayName
    copy.formats.forEach { option ->
        val selected = option.type == copy.selectedFormat
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .alpha(if (option.keepable) 1f else 0.5f)
                .selectable(selected = selected, enabled = option.keepable, role = Role.RadioButton,
                    onClick = { dispatch(BookCopyIntent.OnFormatSelected(option.type)) }),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RadioButton(selected = selected, onClick = null, enabled = option.keepable)
            Column(Modifier.weight(1f)) {
                Text(
                    option.sizeBytes?.let { size -> stringResource(StringRes.copy_formats_row, mediaLabel(option.type), formatByteSize(size)) }
                        ?: mediaLabel(option.type),
                    style = Ember.type.label, color = Ember.colors.ink,
                )
                // D8: the design gives Audiobookshelf's disabled audiobook row no reason line.
                when {
                    !toAbs -> when (option.type) {
                        BookType.EBOOK -> StringRes.copy_formats_kept_ebook
                        BookType.READALOUD -> StringRes.copy_formats_kept_readaloud
                        BookType.AUDIOBOOK -> StringRes.copy_formats_no_audiobook
                    }
                    option.type == BookType.EBOOK -> StringRes.copy_formats_kept_book_ebook
                    option.type == BookType.READALOUD -> StringRes.copy_formats_kept_abs_readaloud
                    else -> null
                }?.let { line -> Text(stringResource(line), style = Ember.type.meta, color = Ember.colors.ink2) }
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DetailButton(stringResource(StringRes.general_cancel), onClick = { dispatch(BookCopyIntent.OnDismissed) })
        DetailButton(
            copy.selectedSize?.let { size -> stringResource(StringRes.copy_formats_confirm, formatByteSize(size)) }
                ?: stringResource(StringRes.copy_to_copy),
            primary = true, compact = true, enabled = copy.selectedFormat != null,
            onClick = { dispatch(BookCopyIntent.OnFormatsConfirmed) },
        )
    }
}

/** Board Duplicate, view likely-isbn / likely-title. */
@Composable
internal fun CopyDuplicateContent(copy: BookCopyViewState, dispatch: (BookCopyIntent) -> Unit) {
    val match = copy.match ?: return
    SheetTitle(stringResource(StringRes.copy_duplicate_title, copy.targetKind))
    Text(stringResource(StringRes.copy_duplicate_body), color = Ember.colors.ink2)
    LocationRow(
        title = match.title,
        subtitle = (match.authors + copy.targetKind).joinToString(" · ") + "\n" + stringResource(
            if (match.confident) StringRes.copy_duplicate_same_isbn else StringRes.copy_duplicate_same_title,
        ),
        icon = if (copy.targetKind == parrotCloud) Icons.Outlined.Cloud else Icons.Outlined.Storage,
    )
    FlowRow8 {
        DetailButton(stringResource(StringRes.copy_duplicate_link), primary = true, compact = true,
            onClick = { dispatch(BookCopyIntent.OnLinkToMatchClicked) })
        DetailButton(stringResource(StringRes.copy_duplicate_copy_anyway),
            onClick = { dispatch(BookCopyIntent.OnCopyAnywayClicked) })
    }
    if (!match.confident) Text(stringResource(StringRes.copy_duplicate_anyway_note), color = Ember.colors.ink2,
        style = Ember.type.meta)
}

/** Board Duplicate, view already-there: the copy job found the book linked already. */
@Composable
internal fun CopyAlreadyThereContent(copy: BookCopyViewState, dispatch: (BookCopyIntent) -> Unit) {
    SheetTitle(stringResource(StringRes.copy_already_title, copy.targetKind))
    Text(stringResource(StringRes.copy_already_body), color = Ember.colors.ink2)
    Text(stringResource(StringRes.copy_already_linked), color = Ember.colors.success, style = Ember.type.label)
    FlowRow8 {
        ((copy.target as? CopyTarget.AlreadyThere)?.copy ?: copy.alreadyThereCopy)?.let { linked ->
            DetailButton(stringResource(StringRes.book_detail_open), primary = true, compact = true,
                onClick = { dispatch(BookCopyIntent.OnOpenCopyClicked(linked)) })
        }
        DetailButton(stringResource(StringRes.copy_close), onClick = { dispatch(BookCopyIntent.OnDismissed) })
    }
}

/** N47/N48: Audiobookshelf has the book's folder already; nothing was copied (D4). */
@Composable
internal fun CopyFolderExistsContent(dispatch: (BookCopyIntent) -> Unit, onLinkCopy: () -> Unit) {
    SheetTitle(stringResource(StringRes.copy_abs_folder_title))
    Text(stringResource(StringRes.copy_abs_folder_body), color = Ember.colors.ink2)
    FlowRow8 {
        DetailButton(stringResource(StringRes.book_detail_link_copy), primary = true, compact = true, onClick = {
            dispatch(BookCopyIntent.OnDismissed)
            onLinkCopy()
        })
        DetailButton(stringResource(StringRes.copy_close), onClick = { dispatch(BookCopyIntent.OnDismissed) })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowRow8(content: @Composable () -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        content()
    }

/** "✓ Copied and linked" (N65) for the copy this screen just made, else null. */
@Composable
internal fun copiedStatus(copy: BookCopyViewState, linked: LinkedCopyUiModel): String? =
    if (copy.copiedKey == linked.key) stringResource(StringRes.copy_done) else null
