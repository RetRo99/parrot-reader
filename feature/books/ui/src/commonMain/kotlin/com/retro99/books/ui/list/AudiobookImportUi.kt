package com.retro99.books.ui.list

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.books.domain.AudiobookDraft
import com.retro99.books.domain.AudiobookImportOutcome
import com.retro99.books.domain.AudiobookImportProgress
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.books_audio_confirm_add
import resources.translations.books_audio_confirm_item
import resources.translations.books_audio_confirm_left_out
import resources.translations.books_audio_confirm_item_one
import resources.translations.books_audio_confirm_title
import resources.translations.books_audio_import_failed
import resources.translations.books_audio_import_no_space
import resources.translations.books_audio_progress_book
import resources.translations.books_audio_progress_finishing
import resources.translations.books_audio_progress_description
import resources.translations.books_audio_progress_detail
import resources.translations.books_audio_progress_title
import resources.translations.general_cancel

/** Whole megabytes up to a gigabyte, then gigabytes with one decimal: no locale-dependent separators. */
internal fun audioSizeLabel(bytes: Long): String {
    val mb = 1024L * 1024
    val gb = mb * 1024
    return if (bytes >= gb) "${bytes * 10 / gb / 10}.${bytes * 10 / gb % 10} GB" else "${maxOf(1L, (bytes + mb / 2) / mb)} MB"
}

/** What a finished audiobook import tells the reader: the added count, the ones already here, and why one failed. */
internal fun audiobookImportSummary(outcomes: List<AudiobookImportOutcome>): ImportBatchSummary = ImportBatchSummary(
    added = outcomes.count { it is AudiobookImportOutcome.Added },
    alreadyOnShelf = outcomes.count { it is AudiobookImportOutcome.AlreadyOnShelf },
    failed = outcomes.filterIsInstance<AudiobookImportOutcome.Failed>().map { failed ->
        failed.title to (if (failed.noSpace) StringRes.books_audio_import_no_space else StringRes.books_audio_import_failed)
    },
)

/** The folder pick's books, listed before anything is copied. */
@Composable
internal fun AudiobookConfirmSheet(drafts: List<AudiobookDraft>, leftOut: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    EmberBottomSheet(onDismiss = onDismiss) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
            Text(
                text = stringResource(StringRes.books_audio_confirm_title),
                style = Ember.type.cardTitle,
                color = Ember.colors.ink,
                modifier = Modifier.padding(bottom = 8.dp).semantics { heading() },
            )
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                drafts.forEach { draft ->
                    Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 8.dp)) {
                        Text(draft.title, style = Ember.type.bookTitle, color = Ember.colors.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val size = audioSizeLabel(draft.totalBytes)
                        Text(
                            text = if (draft.files.size == 1) {
                                stringResource(StringRes.books_audio_confirm_item_one, size)
                            } else {
                                stringResource(StringRes.books_audio_confirm_item, draft.files.size, size)
                            },
                            style = Ember.type.meta,
                            color = Ember.colors.ink2,
                        )
                    }
                }
            }
            if (leftOut) {
                Text(
                    text = stringResource(StringRes.books_audio_confirm_left_out),
                    style = Ember.type.meta,
                    color = Ember.colors.ink2,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                EmberButton(stringResource(StringRes.general_cancel), onDismiss, Modifier.weight(1f), style = EmberButtonStyle.Outline)
                EmberButton(stringResource(StringRes.books_audio_confirm_add), onConfirm, Modifier.weight(1f))
            }
        }
    }
}

/** A big file takes a while: the book, how much is copied, a bar. */
@Composable
internal fun AudiobookProgressDialog(progress: AudiobookImportProgress) {
    val fraction = if (progress.totalBytes > 0) (progress.doneBytes.toFloat() / progress.totalBytes).coerceIn(0f, 1f) else 0f
    val finishing = progress.finishing
    val description = if (finishing) stringResource(StringRes.books_audio_progress_finishing)
    else stringResource(StringRes.books_audio_progress_description, (fraction * 100).toInt())
    EmberDialog(
        onDismissRequest = { },
        title = stringResource(StringRes.books_audio_progress_title),
        actions = emptyList(),
        content = {
            Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(progress.bookTitle, style = Ember.type.bookTitle, color = Ember.colors.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (finishing) {
                    // Every byte is copied; the book is being read and filed, which has no byte count.
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = description },
                        color = Ember.colors.accent,
                        trackColor = Ember.colors.line,
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = description },
                        color = Ember.colors.accent,
                        trackColor = Ember.colors.line,
                    )
                }
                Text(
                    if (finishing) stringResource(StringRes.books_audio_progress_finishing)
                    else stringResource(StringRes.books_audio_progress_detail, audioSizeLabel(progress.doneBytes), audioSizeLabel(progress.totalBytes)),
                    style = Ember.type.meta,
                    color = Ember.colors.ink2,
                )
                if (progress.bookCount > 1) {
                    Text(
                        stringResource(StringRes.books_audio_progress_book, progress.bookIndex + 1, progress.bookCount),
                        style = Ember.type.meta,
                        color = Ember.colors.ink2,
                    )
                }
            }
        },
    )
}
