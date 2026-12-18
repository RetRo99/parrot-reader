package com.retro99.books.ui.edit

import com.retro99.base.ui.compose.LocalCloudBookStorageEnabled
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.retro99.base.ui.BaseScreen
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.LoadingScreen
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberCover
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.EmberMessageBox
import com.retro99.base.ui.compose.EmberTextField
import com.retro99.base.ui.compose.EmberTooltip
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.books.domain.BookDetailsError
import com.retro99.books.domain.BookDetailsField
import com.retro99.books.domain.BookDetailsFields
import com.retro99.books.domain.COVER_MAX_BYTES
import com.retro99.books.domain.DESCRIPTION_MAX_LENGTH
import com.retro99.books.domain.PickedCover
import com.retro99.books.domain.ServerSaveFailure
import com.retro99.books.domain.coverImageType
import com.retro99.books.ui.detail.coverPickerType
import com.retro99.translations.StringRes
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher
import io.github.vinceglb.filekit.readBytes
import io.github.vinceglb.filekit.size
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import resources.translations.edit_details_cloud_note_body
import resources.translations.edit_details_cloud_note_title
import resources.translations.edit_details_author_helper
import resources.translations.edit_details_author_label
import resources.translations.edit_details_change_cover
import resources.translations.edit_details_counter
import resources.translations.edit_details_counter_description
import resources.translations.edit_details_cover
import resources.translations.edit_details_description_label
import resources.translations.edit_details_discard
import resources.translations.edit_details_discard_body
import resources.translations.edit_details_discard_title
import resources.translations.edit_details_error_cover
import resources.translations.edit_details_error_description
import resources.translations.edit_details_error_number
import resources.translations.edit_details_error_series_name
import resources.translations.edit_details_error_title
import resources.translations.edit_details_keep_editing
import resources.translations.edit_details_number_label
import resources.translations.edit_details_reset
import resources.translations.edit_details_reset_body
import resources.translations.edit_details_reset_confirm
import resources.translations.edit_details_reset_title
import resources.translations.edit_details_save
import resources.translations.edit_details_save_failed
import resources.translations.edit_details_series_helper
import resources.translations.edit_details_series_label
import resources.translations.book_detail_retry
import resources.translations.edit_details_no_permission
import resources.translations.edit_details_not_saved_offline
import resources.translations.edit_details_not_saved_refused
import resources.translations.edit_details_old_edits_body
import resources.translations.edit_details_saves_to_body
import resources.translations.edit_details_saves_to_title
import resources.translations.edit_details_saving
import resources.translations.edit_details_send_edits
import resources.translations.edit_details_server_note_body
import resources.translations.edit_details_server_note_title
import resources.translations.edit_details_storyteller_files
import resources.translations.edit_details_title
import resources.translations.edit_details_title_label
import resources.translations.edit_details_use_original_cover
import resources.translations.general_cancel

/** WP6 "Edit details": a full screen over book details. [onDone] goes back to it. */
@Composable
fun EditDetailsScreen(
    serverId: String,
    bookUuid: String,
    onDone: () -> Unit,
    viewModel: EditDetailsViewModel = koinViewModel(key = "edit:$serverId:$bookUuid") {
        parametersOf(serverId, bookUuid, onDone)
    },
) {
    val scope = rememberCoroutineScope()
    BaseScreen(viewModel = viewModel) { state, dispatch ->
        val picker = rememberFilePickerLauncher(type = coverPickerType) { file ->
            if (file != null) scope.launch { dispatch(EditDetailsIntent.OnCoverPicked(readCover(file))) }
        }
        EditDetailsContent(state, dispatch, onPickCover = { picker.launch() })
    }
}

/** A picked image as a cover, or null when it is not a JPEG, PNG or WebP of at most 10 MB. */
private suspend fun readCover(file: PlatformFile): PickedCover? = runCatching {
    if (file.size() > COVER_MAX_BYTES) return@runCatching null
    val bytes = file.readBytes()
    coverImageType(bytes)?.let { type -> PickedCover(bytes, type) }
}.getOrNull()

@Composable
internal fun EditDetailsContent(
    state: EditDetailsViewState,
    dispatch: IntentDispatcher<EditDetailsIntent>,
    onPickCover: () -> Unit,
) {
    val wide = LocalWindowWidthClass.current == WindowWidthClass.Expanded
    val cancel = { dispatch(EditDetailsIntent.OnCancel) }
    // With changes, Back asks first; without, it leaves as usual.
    if (state.changed && state.dialog == null) {
        NavigationBackHandler(state = rememberNavigationEventState(NavigationEventInfo.None), onBackCompleted = cancel)
    }
    Column(
        Modifier.fillMaxSize().background(Ember.colors.bg)
            .onPreviewKeyEvent { event ->
                (event.type == KeyEventType.KeyDown && event.key == Key.Escape && state.dialog == null)
                    .also { escape -> if (escape) cancel() }
            }
            .statusBarsPadding().navigationBarsPadding().imePadding(),
    ) {
        if (!wide) {
            EditTopBar(onClose = cancel)
        }
        when {
            state.isLoading -> Box(Modifier.weight(1f)) { LoadingScreen() }
            state.loadFailed -> Box(Modifier.weight(1f).padding(20.dp)) {
                EmberMessageBox(stringResource(StringRes.edit_details_save_failed), isError = true)
            }
            else -> {
                val scroll = rememberScrollState()
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll)
                        // Phone sideways and small tablets keep the phone layout in the same 720 column.
                        .centredMaxWidth(720.dp)
                        .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (wide) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CloseButton(cancel)
                            Text(stringResource(StringRes.edit_details_title), color = Ember.colors.ink,
                                style = Ember.type.screenTitle.copy(fontSize = 28.sp, lineHeight = 34.sp))
                        }
                    }
                    EditForm(state, dispatch, onPickCover, wide)
                    if (wide) {
                        NotSavedBox(state, dispatch)
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                            FormButtons(state, dispatch, Modifier)
                        }
                    }
                }
                if (!wide && state.notSaved != null) {
                    Box(Modifier.centredMaxWidth(720.dp).padding(start = 20.dp, end = 20.dp, bottom = 12.dp)) { NotSavedBox(state, dispatch) }
                }
                if (!wide) {
                    HorizontalDivider(color = Ember.colors.line, thickness = if (Ember.style.isEink) 1.5.dp else 1.dp)
                    Row(Modifier.centredMaxWidth(720.dp).padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        FormButtons(state, dispatch, Modifier.weight(1f))
                    }
                }
            }
        }
    }
    EditDetailsDialogs(state, dispatch)
}

@Composable
private fun EditTopBar(onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        CloseButton(onClose)
        Text(stringResource(StringRes.edit_details_title), color = Ember.colors.ink,
            style = Ember.type.screenTitle.copy(fontSize = 22.sp, lineHeight = 28.sp))
    }
    HorizontalDivider(color = Ember.colors.line, thickness = if (Ember.style.isEink) 1.5.dp else 1.dp)
}

@Composable
private fun CloseButton(onClose: () -> Unit) {
    val label = stringResource(StringRes.general_cancel)
    EmberTooltip(label) {
        IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Filled.Close, label, tint = Ember.colors.ink)
        }
    }
}

@Composable
private fun FormButtons(state: EditDetailsViewState, dispatch: IntentDispatcher<EditDetailsIntent>, modifier: Modifier) {
    // One way out: the X in the header (QA-BUG-2418). Save is the one action here.
    val save = if (state.isSaving && state.savesToServer) StringRes.edit_details_saving else StringRes.edit_details_save
    EmberButton(stringResource(save), onClick = { dispatch(EditDetailsIntent.OnSave) },
        enabled = state.changed && !state.readOnly, loading = state.isSaving, modifier = modifier)
}

/** "Not saved to <server>" with Retry, above Cancel and Save; the form stays as typed. */
@Composable
private fun NotSavedBox(state: EditDetailsViewState, dispatch: IntentDispatcher<EditDetailsIntent>) {
    val failure = state.notSaved ?: return
    val server = state.sourceName.orEmpty()
    val text = when (failure) {
        ServerSaveFailure.Offline -> stringResource(StringRes.edit_details_not_saved_offline, server)
        ServerSaveFailure.Refused -> stringResource(StringRes.edit_details_not_saved_refused, server)
    }
    EmberMessageBox(text, isError = true) {
        EmberButton(stringResource(StringRes.book_detail_retry), onClick = { dispatch(EditDetailsIntent.OnRetry) },
            style = EmberButtonStyle.Soft, compact = true, enabled = !state.isSaving)
    }
}

/** The "Saves to your Parrot Cloud library" note: not while Parrot Cloud holds no library. */
internal fun showCloudEditNote(syncsToCloud: Boolean, bookStorageEnabled: Boolean): Boolean =
    syncsToCloud && bookStorageEnabled

/** Where Save goes: the server (R5), or this device's edits as before. */
@Composable
private fun SourceNote(state: EditDetailsViewState, dispatch: IntentDispatcher<EditDetailsIntent>) {
    val server = state.sourceName ?: return run {
        if (showCloudEditNote(state.syncsToCloud, LocalCloudBookStorageEnabled.current)) EmberMessageBox(
            title = stringResource(StringRes.edit_details_cloud_note_title),
            message = stringResource(StringRes.edit_details_cloud_note_body),
        )
    }
    when {
        !state.savesToServer -> if (state.canReset) EmberMessageBox(
            title = stringResource(StringRes.edit_details_server_note_title, server),
            message = stringResource(StringRes.edit_details_server_note_body, server),
        )
        state.readOnly -> EmberMessageBox(stringResource(StringRes.edit_details_no_permission, server))
        state.hasEdits -> EmberMessageBox(
            title = stringResource(StringRes.edit_details_server_note_title, server),
            message = stringResource(StringRes.edit_details_old_edits_body, server),
        ) {
            EmberButton(stringResource(StringRes.edit_details_send_edits, server), onClick = { dispatch(EditDetailsIntent.OnSendEdits) },
                style = EmberButtonStyle.Soft, compact = true, enabled = !state.isSaving)
        }
        else -> EmberMessageBox(
            title = stringResource(StringRes.edit_details_saves_to_title, server),
            message = stringResource(StringRes.edit_details_saves_to_body, server) +
                if (state.isStoryteller) " " + stringResource(StringRes.edit_details_storyteller_files) else "",
        )
    }
}

@Composable
private fun ColumnScope.EditForm(
    state: EditDetailsViewState,
    dispatch: IntentDispatcher<EditDetailsIntent>,
    onPickCover: () -> Unit,
    wide: Boolean,
) {
    val focus = remember { BookDetailsField.entries.associateWith { FocusRequester() } }
    LaunchedEffect(state.focusRequest) { if (state.focusRequest > 0) state.focus?.let { focus.getValue(it).requestFocus() } }
    if (state.saveFailed) EmberMessageBox(stringResource(StringRes.edit_details_save_failed), isError = true)
    SourceNote(state, dispatch)
    if (wide) {
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(Modifier.width(176.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CoverPreview(state, Modifier.size(160.dp, 240.dp))
                CoverButtons(state, dispatch, onPickCover)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                TextFields(state, dispatch, focus)
            }
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            CoverPreview(state, Modifier.size(72.dp, 108.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(StringRes.edit_details_cover), style = Ember.type.meta.copy(fontSize = 13.sp),
                    color = Ember.colors.ink2)
                CoverButtons(state, dispatch, onPickCover)
            }
        }
        TextFields(state, dispatch, focus)
    }
    if (state.canReset) {
        EmberButton(stringResource(StringRes.edit_details_reset), onClick = { dispatch(EditDetailsIntent.OnResetClicked) },
            style = EmberButtonStyle.Outline, destructive = true, compact = true)
    }
}

@Composable
private fun CoverPreview(state: EditDetailsViewState, modifier: Modifier) {
    EmberCover(
        data = state.coverModel,
        cacheKey = null,
        contentDescription = null,
        fallbackLabel = state.fields.title,
        elevation = Ember.style.coverElevation,
        modifier = modifier,
    )
}

@Composable
private fun CoverButtons(state: EditDetailsViewState, dispatch: IntentDispatcher<EditDetailsIntent>, onPickCover: () -> Unit) {
    EmberButton(stringResource(StringRes.edit_details_change_cover), onClick = onPickCover,
        style = EmberButtonStyle.Soft, compact = true, icon = Icons.Outlined.Image, enabled = !state.readOnly)
    if (state.showsUseOriginalCover && !state.readOnly) {
        EmberButton(stringResource(StringRes.edit_details_use_original_cover),
            onClick = { dispatch(EditDetailsIntent.OnUseOriginalCover) }, style = EmberButtonStyle.Text)
    }
    if (state.coverError) ErrorLine(stringResource(StringRes.edit_details_error_cover))
}

@Composable
private fun ErrorLine(text: String) {
    Text(text, style = Ember.type.meta.copy(fontSize = 13.sp, lineHeight = 18.sp), color = Ember.colors.destructive,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}

@Composable
private fun TextFields(
    state: EditDetailsViewState,
    dispatch: IntentDispatcher<EditDetailsIntent>,
    focus: Map<BookDetailsField, FocusRequester>,
) {
    val f = state.fields
    val change = { fields: BookDetailsFields -> dispatch(EditDetailsIntent.OnFieldsChanged(fields)) }
    val next = KeyboardOptions(imeAction = ImeAction.Next)
    @Composable
    fun error(field: BookDetailsField): String? = state.errors[field]?.let { stringResource(it.sentence()) }

    EmberTextField(f.title, { change(f.copy(title = it)) }, stringResource(StringRes.edit_details_title_label), enabled = !state.readOnly,
        modifier = Modifier.leaves(BookDetailsField.Title, dispatch), isError = BookDetailsField.Title in state.errors,
        errorText = error(BookDetailsField.Title), keyboardOptions = next, focusRequester = focus[BookDetailsField.Title])
    EmberTextField(f.authors, { change(f.copy(authors = it)) }, stringResource(StringRes.edit_details_author_label), enabled = !state.readOnly,
        modifier = Modifier.leaves(BookDetailsField.Authors, dispatch),
        helperText = stringResource(StringRes.edit_details_author_helper), keyboardOptions = next,
        focusRequester = focus[BookDetailsField.Authors])
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val seriesError = error(BookDetailsField.SeriesName)
        val numberError = error(BookDetailsField.SeriesNumber)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            EmberTextField(f.seriesName, { change(f.copy(seriesName = it)) }, stringResource(StringRes.edit_details_series_label), enabled = !state.readOnly,
                modifier = Modifier.weight(1f).leaves(BookDetailsField.SeriesName, dispatch),
                isError = seriesError != null, errorText = seriesError, showsErrorText = false,
                keyboardOptions = next, focusRequester = focus[BookDetailsField.SeriesName])
            EmberTextField(f.seriesNumber, { change(f.copy(seriesNumber = it)) }, stringResource(StringRes.edit_details_number_label), enabled = !state.readOnly,
                modifier = Modifier.width(92.dp).leaves(BookDetailsField.SeriesNumber, dispatch),
                isError = numberError != null, errorText = numberError, showsErrorText = false,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                focusRequester = focus[BookDetailsField.SeriesNumber])
        }
        when {
            seriesError != null || numberError != null -> listOfNotNull(seriesError, numberError).forEach { ErrorLine(it) }
            else -> Text(stringResource(StringRes.edit_details_series_helper),
                style = Ember.type.meta.copy(fontSize = 13.sp, lineHeight = 18.sp), color = Ember.colors.ink2)
        }
        if (!state.readOnly) SeriesSuggestionChips(state.knownSeries, f.seriesName, { change(f.copy(seriesName = it)) })
    }
    val count = formatThousands(f.description.length)
    val limit = formatThousands(DESCRIPTION_MAX_LENGTH)
    EmberTextField(f.description, { change(f.copy(description = it)) }, stringResource(StringRes.edit_details_description_label), enabled = !state.readOnly,
        modifier = Modifier.tabMovesFocus().leaves(BookDetailsField.Description, dispatch),
        isError = BookDetailsField.Description in state.errors, errorText = error(BookDetailsField.Description),
        singleLine = false, minLines = 5, maxLines = 8,
        labelNote = stringResource(StringRes.edit_details_counter, count, limit),
        labelNoteIsError = f.description.length > DESCRIPTION_MAX_LENGTH,
        stateText = stringResource(StringRes.edit_details_counter_description, count, limit),
        focusRequester = focus[BookDetailsField.Description])
}

/** Tab inside a multi-line field moves focus on (Shift+Tab back) instead of typing a tab. */
@Composable
internal fun Modifier.tabMovesFocus(): Modifier {
    val focusManager = LocalFocusManager.current
    return onPreviewKeyEvent { event ->
        val plain = event.key == Key.Tab && !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed
        if (plain && event.type == KeyEventType.KeyDown) {
            focusManager.moveFocus(if (event.isShiftPressed) FocusDirection.Previous else FocusDirection.Next)
        }
        plain
    }
}

/** Reports leaving a field, so its rule is checked then. */
@Composable
private fun Modifier.leaves(field: BookDetailsField, dispatch: IntentDispatcher<EditDetailsIntent>): Modifier {
    val had = remember { booleanArrayOf(false) }
    return onFocusChanged { state ->
        if (had[0] && !state.hasFocus) dispatch(EditDetailsIntent.OnFieldLeft(field))
        had[0] = state.hasFocus
    }
}

/** 4000 as "4,000", the way the design writes the counter. */
internal fun formatThousands(value: Int): String = value.toString().reversed().chunked(3).joinToString(",").reversed()

private fun BookDetailsError.sentence() = when (this) {
    BookDetailsError.AddTitle -> StringRes.edit_details_error_title
    BookDetailsError.UseNumber -> StringRes.edit_details_error_number
    BookDetailsError.AddSeriesName -> StringRes.edit_details_error_series_name
    BookDetailsError.ShortenDescription -> StringRes.edit_details_error_description
}

@Composable
internal fun EditDetailsDialogs(state: EditDetailsViewState, dispatch: IntentDispatcher<EditDetailsIntent>) {
    val dismiss = { dispatch(EditDetailsIntent.OnDialogDismissed) }
    when (state.dialog) {
        EditDetailsDialog.Discard -> EmberDialog(
            onDismissRequest = dismiss,
            title = stringResource(StringRes.edit_details_discard_title),
            body = AnnotatedString(stringResource(StringRes.edit_details_discard_body, state.initial.title)),
            actions = listOf(
                EmberDialogAction(stringResource(StringRes.edit_details_keep_editing), onClick = dismiss),
                EmberDialogAction(stringResource(StringRes.edit_details_discard), EmberDialogActionStyle.Destructive,
                    onClick = { dispatch(EditDetailsIntent.OnDiscard) }),
            ),
        )
        EditDetailsDialog.Reset -> EmberDialog(
            onDismissRequest = dismiss,
            title = stringResource(StringRes.edit_details_reset_title),
            body = AnnotatedString(stringResource(StringRes.edit_details_reset_body, state.sourceName.orEmpty())),
            actions = listOf(
                EmberDialogAction(stringResource(StringRes.general_cancel), onClick = dismiss),
                EmberDialogAction(stringResource(StringRes.edit_details_reset_confirm), EmberDialogActionStyle.Destructive,
                    onClick = { dispatch(EditDetailsIntent.OnResetConfirmed) }),
            ),
        )
        null -> Unit
    }
}
