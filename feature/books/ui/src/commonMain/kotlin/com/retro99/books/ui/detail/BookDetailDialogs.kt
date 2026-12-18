package com.retro99.books.ui.detail

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.text.AnnotatedString
import com.retro99.analytics.api.UsageOperation
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.books.ui.components.LinkedResumeDialog
import com.retro99.books.ui.components.PositionConflictDialog
import com.retro99.books.ui.components.localPositionSource
import com.retro99.books.ui.components.positionOffer
import com.retro99.books.ui.components.positionObservedMillis
import com.retro99.books.ui.components.positionPercentTexts
import com.retro99.books.ui.components.toUiModel
import com.retro99.books.ui.links.UnlinkCopyConfirmationDialog
import com.retro99.books.ui.model.BookUiModel
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.general_cancel
import resources.translations.position_conflict_error
import resources.translations.books_delete_cache_title
import resources.translations.books_delete_cache_message
import resources.translations.books_delete_cache_confirm
import resources.translations.books_delete_local_title
import resources.translations.books_delete_local_message
import resources.translations.books_delete_local_message_web
import resources.translations.books_delete_local_confirm
import resources.translations.library_remove_from_parrot_title
import resources.translations.library_remove_from_parrot_message
import resources.translations.library_remove_from_parrot_message_keep_local
import resources.translations.library_remove_from_parrot_confirm
import resources.translations.cloud_backup_replace_title
import resources.translations.cloud_backup_replace_message
import resources.translations.cloud_backup_replace_button
import resources.translations.cloud_backup_title
import resources.translations.cloud_backup_confirm
import resources.translations.cloud_backup_attestation_checkbox

@Composable
internal fun BookDetailDialogs(
    state: BookDetailViewState,
    dispatch: IntentDispatcher<BookDetailIntent>,
) {
    val book = state.book ?: return
    state.deleteConfirmationBookType?.let { type ->
        DetailConfirmation(
            stringResource(StringRes.books_delete_cache_title),
            stringResource(StringRes.books_delete_cache_message, mediaLabel(type)),
            stringResource(StringRes.books_delete_cache_confirm),
            onConfirm = { dispatch(BookDetailIntent.OnDeleteCacheConfirmed) },
            onDismiss = { dispatch(BookDetailIntent.OnDeleteCacheDismissed) },
        )
    }
    if (state.showDeleteLocalBookConfirmation) DetailConfirmation(
        stringResource(StringRes.books_delete_local_title, book.title),
        stringResource(if (isWebPlatform()) StringRes.books_delete_local_message_web else StringRes.books_delete_local_message),
        stringResource(StringRes.books_delete_local_confirm),
        onConfirm = { dispatch(BookDetailIntent.OnDeleteLocalBookConfirmed) },
        onDismiss = { dispatch(BookDetailIntent.OnDeleteLocalBookDismissed) },
    )
    if (state.showRemoveFromParrotConfirmation) DetailConfirmation(
        stringResource(StringRes.library_remove_from_parrot_title),
        stringResource(if ((book as? BookUiModel.LibraryBook)?.hasDeviceCopy == true)
            StringRes.library_remove_from_parrot_message_keep_local
            else StringRes.library_remove_from_parrot_message, book.title),
        stringResource(StringRes.library_remove_from_parrot_confirm),
        onConfirm = { dispatch(BookDetailIntent.OnRemoveFromParrotConfirmed) },
        onDismiss = { dispatch(BookDetailIntent.OnRemoveFromParrotDismissed) },
    )
    if (state.replaceBackupConfirmationTransferId != null) DetailConfirmation(
        stringResource(StringRes.cloud_backup_replace_title),
        stringResource(StringRes.cloud_backup_replace_message, book.title),
        stringResource(StringRes.cloud_backup_replace_button),
        onConfirm = { dispatch(BookDetailIntent.OnReplaceBackupConfirmed) },
        onDismiss = { dispatch(BookDetailIntent.OnReplaceBackupDismissed) },
    )
    if (state.showBackupConfirmation) {
        RightsAttestationDialog(
            bookTitle = book.title,
            attested = state.backupRightsAttested,
            onAttestedChange = { checked -> dispatch(BookDetailIntent.OnBackupAttestationChanged(checked)) },
            onConfirm = { dispatch(BookDetailIntent.OnBackupConfirmed) },
            onDismiss = { dispatch(BookDetailIntent.OnBackupDismissed) },
        )
    }
    state.unlinkConfirmationCopy?.let { copy ->
        UnlinkCopyConfirmationDialog(
            copy = copy,
            onConfirm = { dispatch(BookDetailIntent.OnNotSameBookConfirmed) },
            onDismiss = { dispatch(BookDetailIntent.OnNotSameBookDismissed) },
        )
    }
    state.unlinkAskCopy?.let { copy ->
        UnlinkCopyConfirmationDialog(
            copy = copy,
            plain = true,
            onConfirm = { dispatch(BookDetailIntent.OnUnlinkConfirmed) },
            onDismiss = { dispatch(BookDetailIntent.OnUnlinkDismissed) },
        )
    }
    val offer = state.linkedResumeOffer
    if (offer != null && !state.comparingLinkedPositions) {
        LaunchedEffect(offer.dismissalEntry) { dispatch(BookDetailIntent.OnPromptVisible(UsageOperation.LinkedResume)) }
        LinkedResumeDialog(
            model = offer.toUiModel(state.progressInfo?.length),
            isResolving = state.isResolvingConflict,
            error = state.conflictResolutionError?.let { stringResource(StringRes.position_conflict_error) },
            onContinue = { dispatch(BookDetailIntent.OnLinkedResumeContinueClicked) },
            onStay = { dispatch(BookDetailIntent.OnLinkedResumeStayClicked) },
            onCompareAll = { dispatch(BookDetailIntent.OnLinkedResumeCompareClicked) },
        )
    } else if (offer == null && state.pendingOpenBookType != null &&
        state.positionConflict != null) {
        LaunchedEffect(Unit) { dispatch(BookDetailIntent.OnPromptVisible(UsageOperation.Conflict)) }
        val conflict = state.positionConflict
        val localMillis = positionObservedMillis(conflict.localPosition)
        val remoteMillis = positionObservedMillis(conflict.remotePosition)
        val (localPercent, remotePercent) = positionPercentTexts(conflict.localPosition, conflict.remotePosition, state.progressInfo?.length)
        PositionConflictDialog(
            localOffer = positionOffer(
                position = conflict.localPosition,
                whereName = localPositionSource(conflict.localPosition, state.thisDeviceName, state.conflictServerName),
                isLatest = localMillis != null && remoteMillis != null && localMillis > remoteMillis,
                percent = localPercent,
                preferDeviceName = false,
            ),
            remoteOffer = positionOffer(
                position = conflict.remotePosition,
                whereName = state.conflictServerName,
                isLatest = localMillis != null && remoteMillis != null && remoteMillis > localMillis,
                percent = remotePercent,
            ),
            isResolving = state.isResolvingConflict,
            resolvingSide = state.resolvingConflictSide,
            error = state.conflictResolutionError?.let { stringResource(StringRes.position_conflict_error) },
            onUseLocal = { dispatch(BookDetailIntent.OnUseLocalPositionClicked) },
            onUseRemote = { dispatch(BookDetailIntent.OnUseRemotePositionClicked) },
            onDismissRequest = { dispatch(BookDetailIntent.OnConflictDialogDismissed) },
        )
    }
}

@Composable
private fun DetailConfirmation(
    title: String,
    message: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    EmberDialog(
        onDismissRequest = onDismiss,
        title = title,
        body = AnnotatedString(message),
        actions = listOf(
            EmberDialogAction(
                label = stringResource(StringRes.general_cancel),
                style = EmberDialogActionStyle.Neutral,
                onClick = onDismiss,
            ),
            EmberDialogAction(
                label = confirm,
                style = EmberDialogActionStyle.Destructive,
                onClick = onConfirm,
            ),
        ),
    )
}

/**
 * "Add this book to Parrot Cloud?" with the rights attestation: the backup's dialog, and the
 * Rights step of "Copy to…" with its [extraLine] (N49) between the title and the box.
 */
@Composable
internal fun RightsAttestationDialog(
    bookTitle: String,
    attested: Boolean,
    onAttestedChange: (Boolean) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    extraLine: String? = null,
) {
    EmberDialog(
        onDismissRequest = onDismiss,
        title = stringResource(StringRes.cloud_backup_title),
        actions = listOf(
            EmberDialogAction(
                label = stringResource(StringRes.general_cancel),
                style = EmberDialogActionStyle.Neutral,
                onClick = onDismiss,
            ),
            EmberDialogAction(
                label = stringResource(StringRes.cloud_backup_confirm),
                style = EmberDialogActionStyle.Main,
                enabled = attested,
                onClick = onConfirm,
            ),
        ),
        content = {
            Column {
                Text(bookTitle)
                extraLine?.let { line -> Text(line) }
                // One TalkBack stop: the checkbox read with its sentence.
                Row(Modifier.semantics(mergeDescendants = true) {}) {
                    Checkbox(checked = attested, onCheckedChange = onAttestedChange)
                    Text(stringResource(StringRes.cloud_backup_attestation_checkbox))
                }
            }
        },
    )
}
