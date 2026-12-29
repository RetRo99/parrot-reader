package com.retro99.cloudaccount.ui

import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import com.retro99.base.ui.compose.EmberSnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.retro99.base.formatByteSize
import com.retro99.base.ui.BaseScreen
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberCard
import com.retro99.base.ui.compose.EmberCover
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.EmberDialogBody
import com.retro99.base.ui.compose.EmberEmptyState
import com.retro99.base.ui.compose.EmberSectionLabel
import com.retro99.base.ui.compose.EmberTopBar
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.base.ui.compose.offerToPageScroll
import androidx.compose.foundation.lazy.rememberLazyListState
import com.retro99.base.ui.compose.clipFill
import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.cloudaccount.domain.CloudPreparedAudioBook
import com.retro99.translations.PluralRes
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import resources.translations.general_cancel
import resources.translations.parrot_cloud_audio_being_removed
import resources.translations.parrot_cloud_audio_cloud_only
import resources.translations.parrot_cloud_audio_cloud_only_web
import resources.translations.parrot_cloud_audio_delete_backup_stops
import resources.translations.parrot_cloud_audio_delete_deleted_stays
import resources.translations.parrot_cloud_audio_delete_deleted_stays_web
import resources.translations.parrot_cloud_audio_delete_action
import resources.translations.parrot_cloud_audio_delete_confirm
import resources.translations.parrot_cloud_audio_delete_failed
import resources.translations.parrot_cloud_audio_delete_removes
import resources.translations.parrot_cloud_audio_delete_stays
import resources.translations.parrot_cloud_audio_delete_stays_web
import resources.translations.parrot_cloud_audio_delete_title
import resources.translations.parrot_cloud_audio_empty_body
import resources.translations.parrot_cloud_audio_empty_title
import resources.translations.parrot_cloud_audio_group_deleted
import resources.translations.parrot_cloud_audio_group_in_cloud
import resources.translations.parrot_cloud_audio_load_failed
import resources.translations.cloud_account_sign_in
import resources.translations.parrot_cloud_audio_signed_out_body
import resources.translations.parrot_cloud_audio_signed_out_title
import resources.translations.parrot_cloud_audio_removing
import resources.translations.parrot_cloud_audio_row_meta
import resources.translations.parrot_cloud_audio_summary
import resources.translations.parrot_cloud_audio_unknown_book
import resources.translations.parrot_cloud_storage_prepared_audio
import resources.translations.parrot_cloud_try_again

/** The wide-screen column (design/CLOUD_PREPARED_AUDIO_DESIGN.md, "Wide screens"). */
private val PreparedAudioMaxWidth = 640.dp

/** Settings → Parrot Cloud → Prepared audio: the account's cloud audio per book, each deletable. */
@Composable
fun CloudPreparedAudioScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** False in the wide Settings pane, which draws the heading and the way back itself. */
    showTitle: Boolean = true,
    viewModel: CloudPreparedAudioViewModel = koinViewModel { parametersOf(onBack) },
    onSignIn: (() -> Unit)? = null,
) {
    BaseScreen(modifier = modifier, viewModel = viewModel) { state, dispatch ->
        CloudPreparedAudioContent(state, dispatch, showTitle, onSignIn)
    }
}

@Composable
internal fun CloudPreparedAudioContent(
    state: CloudPreparedAudioViewState,
    dispatch: IntentDispatcher<CloudPreparedAudioIntent>,
    showTitle: Boolean = true,
    onSignIn: (() -> Unit)? = null,
) {
    val colors = Ember.colors
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.deleteFailed) {
        if (state.deleteFailed) {
            // Mark it shown only afterwards: clearing the flag changes this effect's key and would cancel the snackbar.
            snackbar.showSnackbar(getString(StringRes.parrot_cloud_audio_delete_failed))
            dispatch(CloudPreparedAudioIntent.OnDeleteFailedShown)
        }
    }
    state.confirmingDelete?.let { DeleteAudioDialog(it, dispatch) }
    val column = if (LocalWindowWidthClass.current != WindowWidthClass.Compact) Modifier.centredMaxWidth(PreparedAudioMaxWidth) else Modifier
    Scaffold(
        containerColor = colors.bg,
        contentColor = colors.ink,
        snackbarHost = { EmberSnackbarHost(snackbar) },
        // Without the bar, Scaffold's own top inset applies, as it did when the bar slot was empty.
        contentWindowInsets = if (showTitle) ScaffoldDefaults.contentWindowInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
            else ScaffoldDefaults.contentWindowInsets,
    ) { padding ->
        // The top bar is drawn in the content, first, not as Scaffold's topBar slot: Scaffold composes that slot after the content, so Tab reached the body before Back (QA-BUG-1066).
        // Scaffold's content padding no longer holds the bar's height; the body takes the other insets as before.
        Column(Modifier.fillMaxSize()) {
        if (showTitle) EmberTopBar(
            title = stringResource(StringRes.parrot_cloud_storage_prepared_audio),
            onBack = { dispatch(CloudPreparedAudioIntent.OnBackClicked) },
            modifier = column,
            horizontalPadding = if (Ember.dense) 12.dp else 8.dp,
            titleStartPadding = if (Ember.dense) 4.dp else 0.dp,
        )
        val books = state.books
        Box(Modifier.weight(1f).fillMaxWidth().padding(padding)) {
            when {
                state.signedOut -> EmberEmptyState(
                    title = stringResource(StringRes.parrot_cloud_audio_signed_out_title),
                    message = stringResource(StringRes.parrot_cloud_audio_signed_out_body),
                    actionLabel = if (onSignIn != null) stringResource(StringRes.cloud_account_sign_in) else null,
                    onAction = onSignIn,
                    modifier = column,
                )
                books == null && state.loadFailed -> LoadFailed(column) { dispatch(CloudPreparedAudioIntent.OnRetryClicked) }
                books == null -> LoadingPlaceholders(column)
                books.isEmpty() -> EmberEmptyState(
                    title = stringResource(StringRes.parrot_cloud_audio_empty_title),
                    message = stringResource(StringRes.parrot_cloud_audio_empty_body),
                    modifier = column,
                )
                else -> PreparedAudioList(books, state, dispatch, column)
            }
        }
        }
    }
}

@Composable
private fun PreparedAudioList(
    books: List<CloudPreparedAudioBook>,
    state: CloudPreparedAudioViewState,
    dispatch: IntentDispatcher<CloudPreparedAudioIntent>,
    column: Modifier,
) {
    val summary = pluralStringResource(PluralRes.parrot_cloud_audio_summary, books.size, formatByteSize(state.totalBytes), books.size)
    val removing = state.removingBytes
    val summaryLine = if (removing > 0) "$summary · ${stringResource(StringRes.parrot_cloud_audio_being_removed, formatByteSize(removing))}" else summary
    val listState = rememberLazyListState()
    offerToPageScroll(listState)
    LazyColumn(
        modifier = Modifier.fillMaxSize().then(column),
        state = listState,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "summary") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(summaryLine, style = Ember.type.meta, color = Ember.colors.ink)
                Text(stringResource(if (isWebPlatform()) StringRes.parrot_cloud_audio_cloud_only_web else StringRes.parrot_cloud_audio_cloud_only), style = Ember.type.meta, color = Ember.colors.ink2)
            }
        }
        group(StringRes.parrot_cloud_audio_group_in_cloud, books.filter { it.bookInCloud }, state, dispatch)
        group(StringRes.parrot_cloud_audio_group_deleted, books.filterNot { it.bookInCloud }, state, dispatch)
    }
}

private fun LazyListScope.group(
    label: org.jetbrains.compose.resources.StringResource,
    books: List<CloudPreparedAudioBook>,
    state: CloudPreparedAudioViewState,
    dispatch: IntentDispatcher<CloudPreparedAudioIntent>,
) {
    if (books.isEmpty()) return
    item(key = label.key) {
        EmberSectionLabel(stringResource(label), Modifier.padding(top = 8.dp))
    }
    item(key = "${label.key}-card") {
        EmberCard(contentPadding = 8.dp) {
            books.forEach { book -> AudioBookRow(book, state.isRemoving(book), dispatch) }
        }
    }
}

@Composable
private fun AudioBookRow(book: CloudPreparedAudioBook, removing: Boolean, dispatch: IntentDispatcher<CloudPreparedAudioIntent>) {
    val title = book.title ?: stringResource(StringRes.parrot_cloud_audio_unknown_book)
    val meta = pluralStringResource(PluralRes.parrot_cloud_audio_row_meta, book.chapterCount, book.chapterCount, formatByteSize(book.bytes))
    Row(
        Modifier.fillMaxWidth().heightIn(min = 76.dp).padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (book.bookInCloud) {
            EmberCover(book.coverPath, book.coverPath, null, Modifier.size(40.dp, 60.dp), fallbackLabel = title)
        } else {
            DashedEmptyCover()
        }
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                style = Ember.type.cardTitle,
                color = if (book.bookInCloud) Ember.colors.ink else Ember.colors.ink2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(meta, style = Ember.type.meta, color = Ember.colors.ink2)
            if (removing && !book.bookInCloud) {
                Text(stringResource(StringRes.parrot_cloud_audio_removing), style = Ember.type.meta, color = Ember.colors.ink2)
            }
        }
        when {
            removing && book.bookInCloud -> RemovingMark()
            removing -> Unit
            else -> IconButton(onClick = { dispatch(CloudPreparedAudioIntent.OnDeleteClicked(book)) }, Modifier.size(48.dp)) {
                Icon(
                    Icons.Outlined.Delete,
                    contentDescription = stringResource(StringRes.parrot_cloud_audio_delete_action, title),
                    tint = Ember.colors.ink2,
                )
            }
        }
    }
}

/** "One message" and "Try again". */
@Composable
private fun LoadFailed(column: Modifier, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().then(column).padding(horizontal = 32.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            stringResource(StringRes.parrot_cloud_audio_load_failed),
            style = Ember.type.meta,
            color = Ember.colors.ink,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        EmberButton(stringResource(StringRes.parrot_cloud_try_again), onRetry, style = EmberButtonStyle.Outline)
    }
}

/** The ring and "Removing…" in the delete button's place. */
@Composable
private fun RemovingMark() {
    Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!Ember.style.isEink) {
            CircularProgressIndicator(Modifier.size(20.dp).noSessionReplay().clearAndSetSemantics {}, color = Ember.colors.accent, strokeWidth = 2.dp)
        }
        Text(stringResource(StringRes.parrot_cloud_audio_removing), style = Ember.type.meta, color = Ember.colors.ink2)
    }
}

@Composable
private fun DashedEmptyCover() {
    val line = Ember.colors.line
    Box(
        Modifier.size(40.dp, 60.dp).drawBehind {
            drawRoundRect(
                color = line,
                cornerRadius = CornerRadius(4.dp.toPx()),
                style = Stroke(width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))),
            )
        },
    )
}

/** "Summary bar and five placeholder rows, no spinner." */
@Composable
private fun LoadingPlaceholders(column: Modifier) {
    val fill = Ember.colors.track
    Column(
        Modifier.fillMaxSize().then(column).padding(horizontal = 20.dp, vertical = 12.dp).noSessionReplay().clearAndSetSemantics {},
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.fillMaxWidth(0.6f).height(16.dp).clipFill(fill, RoundedCornerShape(4.dp)))
        Box(Modifier.fillMaxWidth().height(32.dp).clipFill(fill, RoundedCornerShape(4.dp)))
        Spacer(Modifier.height(8.dp))
        EmberCard(contentPadding = 8.dp) {
            repeat(5) {
                Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp, 60.dp).clipFill(fill, RoundedCornerShape(4.dp)))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.fillMaxWidth(0.7f).height(14.dp).clipFill(fill, RoundedCornerShape(4.dp)))
                        Box(Modifier.width(120.dp).height(12.dp).clipFill(fill, RoundedCornerShape(4.dp)))
                    }
                }
            }
        }
    }
}

@Composable
private fun DeleteAudioDialog(book: CloudPreparedAudioBook, dispatch: IntentDispatcher<CloudPreparedAudioIntent>) {
    val title = book.title ?: stringResource(StringRes.parrot_cloud_audio_unknown_book)
    val chapters = book.deletableFileIds.size
    val dismiss = { dispatch(CloudPreparedAudioIntent.OnDeleteDismissed) }
    EmberDialog(
        onDismissRequest = dismiss,
        title = stringResource(StringRes.parrot_cloud_audio_delete_title, title),
        actions = listOf(
            EmberDialogAction(stringResource(StringRes.general_cancel), onClick = dismiss),
            EmberDialogAction(
                stringResource(StringRes.parrot_cloud_audio_delete_confirm),
                style = EmberDialogActionStyle.Destructive,
                onClick = { dispatch(CloudPreparedAudioIntent.OnDeleteConfirmed) },
            ),
        ),
    ) {
        EmberDialogBody(pluralStringResource(PluralRes.parrot_cloud_audio_delete_removes, chapters, chapters, formatByteSize(book.deletableBytes)))
        if (book.bookInCloud) {
            EmberDialogBody(stringResource(if (isWebPlatform()) StringRes.parrot_cloud_audio_delete_stays_web else StringRes.parrot_cloud_audio_delete_stays, title))
            EmberDialogBody(stringResource(StringRes.parrot_cloud_audio_delete_backup_stops))
        } else {
            // The book is gone from Parrot Cloud, so the dialog does not say it stays there.
            EmberDialogBody(stringResource(if (isWebPlatform()) StringRes.parrot_cloud_audio_delete_deleted_stays_web else StringRes.parrot_cloud_audio_delete_deleted_stays))
        }
    }
}
