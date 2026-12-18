package com.retro99.saved.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberProgress
import com.retro99.base.ui.sharing.FileSharer
import com.retro99.saved.domain.HighlightExportFormat
import com.retro99.saved.domain.SavedItemsExport
import com.retro99.saved.domain.anki.AnkiDeckCheck
import com.retro99.saved.domain.anki.AnkiDeckFailure
import com.retro99.saved.domain.anki.AnkiDeckMaker
import com.retro99.saved.domain.anki.AnkiDeckProgress
import com.retro99.saved.domain.anki.AnkiVoiceProblem
import com.retro99.saved.ui.readwise.ErrorBox
import com.retro99.translations.PluralRes
import com.retro99.translations.StringRes
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import resources.translations.general_cancel
import resources.translations.general_retry
import resources.translations.saved_anki_cancel_a11y
import resources.translations.saved_anki_done
import resources.translations.saved_anki_done_hint
import resources.translations.saved_anki_failed_space
import resources.translations.saved_anki_failed_unexpected
import resources.translations.saved_anki_failed_voice
import resources.translations.saved_anki_missing
import resources.translations.saved_anki_no_sentence
import resources.translations.saved_anki_no_words
import resources.translations.saved_anki_ready
import resources.translations.saved_anki_voice
import resources.translations.saved_anki_voice_not_downloaded
import resources.translations.saved_anki_voice_terms
import resources.translations.saved_anki_voice_unavailable
import resources.translations.saved_anki_words_only
import resources.translations.saved_anki_working
import resources.translations.saved_export_save
import resources.translations.saved_export_share

/** Where an Anki deck run stands. */
internal sealed interface AnkiDeckRun {
    data object Idle : AnkiDeckRun
    data class Working(val done: Int, val total: Int) : AnkiDeckRun
    data class Done(val result: AnkiDeckProgress.Done) : AnkiDeckRun
    data class Failed(val reason: AnkiDeckFailure) : AnkiDeckRun
}

/**
 * The "Anki deck with audio" part of the export sheet: what the deck will hold and the voice that
 * speaks it, then Save to file and Share (which make the deck first, with progress and Cancel),
 * or why it cannot be made. Leaving the sheet or the format cancels a run and deletes what it made.
 */
@Composable
internal fun AnkiDeckPanel(
    maker: AnkiDeckMaker,
    books: List<SavedItemsExport.BookNotes>,
    fileName: String,
    shareTitle: String,
    onWordsOnly: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val sharer: FileSharer = koinInject()
    val scope = rememberCoroutineScope()
    var check by remember(books) { mutableStateOf<AnkiDeckCheck?>(null) }
    var run by remember(books) { mutableStateOf<AnkiDeckRun>(AnkiDeckRun.Idle) }
    var job by remember(books) { mutableStateOf<Job?>(null) }
    LaunchedEffect(books) { check = maker.check(books) }

    fun deliver(done: AnkiDeckProgress.Done, save: Boolean) {
        val mime = HighlightExportFormat.AnkiDeck.mimeType
        if (save) sharer.saveFileAs(done.fileName, done.path, mime, shareTitle) else sharer.shareFile(done.path, mime, shareTitle)
    }

    fun start(save: Boolean) {
        job?.cancel()
        run = AnkiDeckRun.Working(0, 0)
        job = scope.launch {
            maker.make(books, fileName).collect { progress ->
                when (progress) {
                    is AnkiDeckProgress.Working -> run = AnkiDeckRun.Working(progress.done, progress.total)
                    is AnkiDeckProgress.Done -> {
                        run = AnkiDeckRun.Done(progress)
                        deliver(progress, save)
                    }
                    is AnkiDeckProgress.Failed -> run = AnkiDeckRun.Failed(progress.reason)
                }
            }
        }
    }

    Column(modifier.fillMaxWidth().padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val shown = run
        when {
            shown is AnkiDeckRun.Working -> Working(shown, onCancel = {
                job?.cancel()
                run = AnkiDeckRun.Idle
            })
            shown is AnkiDeckRun.Failed -> ErrorBox(
                stringResource(
                    when (shown.reason) {
                        AnkiDeckFailure.VoiceNotReady -> StringRes.saved_anki_failed_voice
                        AnkiDeckFailure.Storage -> StringRes.saved_anki_failed_space
                        AnkiDeckFailure.Unexpected -> StringRes.saved_anki_failed_unexpected
                    },
                ),
            ) {
                EmberButton(stringResource(StringRes.general_retry), onClick = { start(save = false) }, style = EmberButtonStyle.Soft, compact = true)
            }
            else -> when (val ready = check) {
                null -> Unit
                AnkiDeckCheck.NoWords -> Text(
                    stringResource(StringRes.saved_anki_no_words),
                    style = Ember.type.meta.copy(fontSize = 13.sp),
                    color = colors.ink2,
                )
                is AnkiDeckCheck.VoiceNotReady -> ErrorBox(voiceProblem(ready)) {
                    EmberButton(
                        stringResource(StringRes.saved_anki_words_only),
                        onClick = onWordsOnly,
                        style = EmberButtonStyle.Soft,
                        compact = true,
                    )
                }
                is AnkiDeckCheck.Ready -> {
                    val done = (shown as? AnkiDeckRun.Done)?.result
                    if (done == null) {
                        Text(
                            pluralStringResource(PluralRes.saved_anki_ready, ready.words, ready.words, ready.sentences),
                            style = Ember.type.meta.copy(fontSize = 13.sp),
                            color = colors.ink2,
                        )
                    } else {
                        DoneText(done)
                    }
                    Text(
                        stringResource(StringRes.saved_anki_voice, ready.voiceName),
                        style = Ember.type.meta.copy(fontSize = 13.sp),
                        color = colors.ink2,
                    )
                    EqualButtonsRow(Modifier.fillMaxWidth().padding(top = 4.dp), first = { mod ->
                        EmberButton(
                            stringResource(StringRes.saved_export_save),
                            onClick = { if (done != null) deliver(done, save = true) else start(save = true) },
                            style = EmberButtonStyle.Soft,
                            modifier = mod,
                        )
                    }, second = { mod ->
                        EmberButton(
                            stringResource(StringRes.saved_export_share),
                            onClick = { if (done != null) deliver(done, save = false) else start(save = false) },
                            modifier = mod,
                        )
                    })
                }
            }
        }
    }
}

@Composable
private fun voiceProblem(problem: AnkiDeckCheck.VoiceNotReady): String {
    val name = problem.voiceName.orEmpty()
    return when (problem.problem) {
        AnkiVoiceProblem.NotDownloaded -> stringResource(StringRes.saved_anki_voice_not_downloaded, name)
        AnkiVoiceProblem.TermsNotAccepted -> stringResource(StringRes.saved_anki_voice_terms, name)
        AnkiVoiceProblem.Unavailable -> stringResource(StringRes.saved_anki_voice_unavailable)
    }
}

@Composable
private fun Working(run: AnkiDeckRun.Working, onCancel: () -> Unit) {
    val colors = Ember.colors
    val cancelLabel = stringResource(StringRes.saved_anki_cancel_a11y)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(StringRes.saved_anki_working, run.done, run.total),
            style = Ember.type.meta.copy(fontSize = 13.sp),
            color = colors.ink,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        )
        EmberButton(
            stringResource(StringRes.general_cancel),
            onClick = onCancel,
            style = EmberButtonStyle.Text,
            modifier = Modifier.semantics { contentDescription = cancelLabel },
        )
    }
    EmberProgress(
        progress = if (run.total == 0) 0f else run.done.toFloat() / run.total,
        height = 4.dp,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun DoneText(done: AnkiDeckProgress.Done) {
    val colors = Ember.colors
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        Text(
            pluralStringResource(PluralRes.saved_anki_done, done.cards, done.cards),
            style = Ember.type.meta.copy(fontSize = 13.sp),
            color = colors.success,
            fontWeight = FontWeight.Bold,
        )
        if (done.withoutAudio > 0) {
            Text(
                pluralStringResource(PluralRes.saved_anki_missing, done.withoutAudio, done.withoutAudio),
                style = Ember.type.meta.copy(fontSize = 13.sp),
                color = colors.ink2,
            )
        }
        if (done.noSentence > 0) {
            Text(
                pluralStringResource(PluralRes.saved_anki_no_sentence, done.noSentence, done.noSentence),
                style = Ember.type.meta.copy(fontSize = 13.sp),
                color = colors.ink2,
            )
        }
        Text(stringResource(StringRes.saved_anki_done_hint), style = Ember.type.meta.copy(fontSize = 13.sp), color = colors.ink2)
    }
}
