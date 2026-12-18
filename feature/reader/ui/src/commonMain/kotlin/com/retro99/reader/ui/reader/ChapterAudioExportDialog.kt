package com.retro99.reader.ui.reader

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.translations.StringRes
import okio.Path
import org.jetbrains.compose.resources.stringResource
import resources.translations.general_cancel
import resources.translations.general_close
import resources.translations.reader_export_chapter_audio
import resources.translations.reader_export_chapter_audio_failed
import resources.translations.reader_export_chapter_audio_progress
import resources.translations.reader_export_chapter_audio_ready
import resources.translations.reader_export_chapter_audio_saved
import resources.translations.reader_export_chapter_audio_starting
import resources.translations.reader_export_chapter_audio_saving
import resources.translations.reader_export_chapter_audio_keep_screen_on
import resources.translations.reader_export_chapter_audio_faster_open
import resources.translations.saved_export_save
import resources.translations.saved_export_save_failed

sealed interface ChapterAudioExportState {
    data class Rendering(val title: String, val voice: String, val completed: Int = 0, val total: Int = 0) : ChapterAudioExportState
    data class Ready(
        val title: String,
        val file: Path,
        val saving: Boolean = false,
        val saved: Boolean = false,
        val saveFailed: Boolean = false,
    ) : ChapterAudioExportState
    data object Failed : ChapterAudioExportState
}

/** How far the export is, 0 to 1: nothing before the sentence count is known, and never past the end. */
internal fun exportProgressFraction(completed: Int, total: Int): Float =
    if (total <= 0) 0f else (completed.toFloat() / total).coerceIn(0f, 1f)

/** The voice in words, never an id: "English (United States) · en-US-language - High" shows as "English (United States)". */
internal fun exportVoiceLabel(name: String): String =
    name.substringBefore(" · ").substringBefore(" - ").trim()

/** The screen stays on only while the export runs and the person kept the offer (QA-BUG-0995); it ends with the job. */
internal fun exportKeepsScreenOn(state: ChapterAudioExportState, chosen: Boolean): Boolean =
    chosen && state is ChapterAudioExportState.Rendering

@Composable
internal fun ChapterAudioExportDialog(state: ChapterAudioExportState, onCancel: () -> Unit, onSave: () -> Unit) {
    val colors = Ember.colors
    var keepOn by rememberSaveable { mutableStateOf(true) }
    // Outside the dialog window, so the flag lands on the Activity's window.
    KeepScreenOn(enabled = exportKeepsScreenOn(state, keepOn))
    // Progress, the result and the failure are spoken without moving focus.
    val live = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    AlertDialog(
        onDismissRequest = onCancel,
        // Opened only from the reader, as a window of its own: the whole dialog stays out of recordings.
        modifier = Modifier.noSessionReplay(),
        title = { Text(stringResource(StringRes.reader_export_chapter_audio)) },
        containerColor = colors.surface,
        titleContentColor = colors.ink,
        textContentColor = colors.ink,
        text = {
            when (state) {
                is ChapterAudioExportState.Rendering -> Column {
                    Text(state.title)
                    Text(state.voice)
                    // One steady line and a determinate bar from the start, so the dialog never changes height (QA-BUG-2316).
                    Text(
                        if (state.total > 0) stringResource(StringRes.reader_export_chapter_audio_progress, state.completed, state.total)
                        else stringResource(StringRes.reader_export_chapter_audio_starting),
                        live,
                    )
                    LinearProgressIndicator(
                        progress = { exportProgressFraction(state.completed, state.total) },
                        modifier = Modifier.fillMaxWidth(),
                        color = colors.accent,
                    )
                    Text(stringResource(StringRes.reader_export_chapter_audio_faster_open))
                    Row(
                        Modifier.fillMaxWidth().toggleable(keepOn, role = Role.Checkbox, onValueChange = { keepOn = it }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = keepOn, onCheckedChange = null)
                        Text(stringResource(StringRes.reader_export_chapter_audio_keep_screen_on))
                    }
                }
                is ChapterAudioExportState.Ready -> Text(
                    stringResource(
                        when {
                            state.saving -> StringRes.reader_export_chapter_audio_saving
                            state.saved -> StringRes.reader_export_chapter_audio_saved
                            state.saveFailed -> StringRes.saved_export_save_failed
                            else -> StringRes.reader_export_chapter_audio_ready
                        },
                    ),
                    live,
                )
                ChapterAudioExportState.Failed -> Text(stringResource(StringRes.reader_export_chapter_audio_failed), live)
            }
        },
        confirmButton = {
            if (state is ChapterAudioExportState.Ready) {
                EmberButton(stringResource(StringRes.saved_export_save), onSave, style = EmberButtonStyle.Text, enabled = !state.saving)
            }
        },
        dismissButton = {
            val label = if (state is ChapterAudioExportState.Rendering) StringRes.general_cancel else StringRes.general_close
            EmberButton(stringResource(label), onCancel, style = EmberButtonStyle.Text)
        },
    )
}
