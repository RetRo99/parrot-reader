package com.retro99.reader.ui.reader

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ownvoice.OwnVoiceAvailability
import com.retro99.base.ownvoice.OwnVoiceSampleCheck
import com.retro99.base.ownvoice.ownVoiceAllowedForLanguage
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.readableOnNavActive
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.clipFill
import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.reader.ui.tts.isOwnVoice
import com.retro99.reader.ui.tts.OWN_VOICE_MODEL_MB
import com.retro99.translations.StringRes
import resources.translations.reader_own_voice_beta
import resources.translations.reader_own_voice_cancel
import resources.translations.reader_own_voice_check_clipped
import resources.translations.reader_own_voice_check_long
import resources.translations.reader_own_voice_check_ok
import resources.translations.reader_own_voice_check_short
import resources.translations.reader_own_voice_check_silent
import resources.translations.reader_own_voice_consent_check
import resources.translations.reader_own_voice_consent_intro
import resources.translations.reader_own_voice_consent_sentence
import resources.translations.reader_own_voice_delete
import resources.translations.reader_own_voice_delete_body
import resources.translations.reader_own_voice_delete_confirm
import resources.translations.reader_own_voice_delete_title
import resources.translations.reader_own_voice_download
import resources.translations.reader_own_voice_english_only
import resources.translations.reader_own_voice_in_use
import resources.translations.reader_own_voice_intro
import resources.translations.reader_own_voice_level
import resources.translations.reader_own_voice_listen
import resources.translations.reader_own_voice_load_crashed
import resources.translations.reader_own_voice_memory
import resources.translations.reader_own_voice_mic_failed
import resources.translations.reader_own_voice_model_downloading
import resources.translations.reader_own_voice_model_failed_corrupt
import resources.translations.reader_own_voice_model_failed_network
import resources.translations.reader_own_voice_model_failed_space
import resources.translations.reader_own_voice_model_missing
import resources.translations.reader_own_voice_model_ready
import resources.translations.reader_own_voice_model_unpacking
import resources.translations.reader_own_voice_permission
import resources.translations.reader_own_voice_play
import resources.translations.reader_own_voice_record
import resources.translations.reader_own_voice_record_hint
import resources.translations.reader_own_voice_record_title
import resources.translations.reader_own_voice_recording
import resources.translations.reader_own_voice_rerecord
import resources.translations.reader_own_voice_retry
import resources.translations.reader_own_voice_sample_none
import resources.translations.reader_own_voice_sample_saved
import resources.translations.reader_own_voice_save
import resources.translations.reader_own_voice_start
import resources.translations.reader_own_voice_stop
import resources.translations.reader_own_voice_stop_listening
import resources.translations.reader_own_voice_sync_failed
import resources.translations.reader_own_voice_title
import resources.translations.reader_own_voice_unsupported
import resources.translations.reader_own_voice_use
import resources.translations.reader_voices_licence_link
import org.jetbrains.compose.resources.stringResource

/**
 * "Your own voice" in the Voices sheet: the model download, the recording, using and deleting the voice. Shown only
 * where [OwnVoiceFeature] exists (Android) and the flag is on; a phone that cannot run it gets the reason instead of buttons.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OwnVoiceCard(
    feature: OwnVoiceFeature,
    state: OwnVoiceUiState,
    bookLanguage: String?,
    selectedVoiceId: String?,
    isEink: Boolean,
    onUseVoice: () -> Unit,
    onVoiceDeleted: () -> Unit,
    onOpenLicence: () -> Unit,
) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(20.dp)
    val englishBook = ownVoiceAllowedForLanguage(bookLanguage)
    var showRecord by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    val inUse = selectedVoiceId.isOwnVoice()
    val title = stringResource(StringRes.reader_own_voice_title)
    val beta = stringResource(StringRes.reader_own_voice_beta)
    val modelReady = state.model == OwnVoiceModelState.Installed
    val ready = modelReady && state.hasSample

    Column(
        Modifier.fillMaxWidth().clipFill(colors.surface, shape)
            .border(if (isEink) 2.dp else 1.dp, if (isEink) colors.ink else colors.line, shape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.noSessionReplay().clearAndSetSemantics {}.size(40.dp).clipFill(if (isEink) colors.ink else colors.navActive, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(title.take(1), style = Ember.type.cardTitle, color = if (isEink) colors.surface else colors.navActiveContent)
            }
            FlowRow(
                Modifier.weight(1f).padding(start = 12.dp).clearAndSetSemantics { contentDescription = "$title, $beta"; heading() },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(title, style = Ember.type.cardTitle.copy(fontSize = 19.sp), color = colors.ink, modifier = Modifier.align(Alignment.CenterVertically))
                QualityPill(beta, filled = false, isEink = isEink, modifier = Modifier.align(Alignment.CenterVertically))
            }
        }
        Note(stringResource(StringRes.reader_own_voice_intro))
        when (state.availability) {
            OwnVoiceAvailability.TooLittleMemory -> Note(stringResource(StringRes.reader_own_voice_memory), colors.ink)
            OwnVoiceAvailability.Unsupported -> Note(stringResource(StringRes.reader_own_voice_unsupported), colors.ink)
            OwnVoiceAvailability.CrashedOnLoad -> {
                Note(stringResource(StringRes.reader_own_voice_load_crashed), colors.ink)
                EmberButton(stringResource(StringRes.reader_own_voice_retry), feature::tryLoadAgain, compact = true)
            }
            OwnVoiceAvailability.Hidden -> Unit
            OwnVoiceAvailability.Available -> {
                if (!englishBook) Note(stringResource(StringRes.reader_own_voice_english_only), colors.ink)
                ModelStatus(state.model)
                Note(stringResource(if (state.hasSample) StringRes.reader_own_voice_sample_saved else StringRes.reader_own_voice_sample_none), colors.ink)
                if (state.syncFailed) Note(stringResource(StringRes.reader_own_voice_sync_failed))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    when (val model = state.model) {
                        is OwnVoiceModelState.Installing -> EmberButton(stringResource(StringRes.reader_own_voice_cancel), feature::cancelDownload, compact = true, style = EmberButtonStyle.Outline)
                        is OwnVoiceModelState.Failed -> EmberButton(stringResource(StringRes.reader_own_voice_retry), feature::downloadModel, compact = true)
                        OwnVoiceModelState.NotInstalled -> EmberButton(stringResource(StringRes.reader_own_voice_download), feature::downloadModel, compact = true)
                        OwnVoiceModelState.Installed -> Unit
                    }
                    if (ready && englishBook) {
                        if (inUse) {
                            EmberButton(stringResource(StringRes.reader_own_voice_in_use), {}, compact = true, enabled = false)
                        } else {
                            EmberButton(stringResource(StringRes.reader_own_voice_use), onUseVoice, compact = true)
                        }
                    }
                    EmberButton(
                        stringResource(if (state.hasSample) StringRes.reader_own_voice_rerecord else StringRes.reader_own_voice_record),
                        { showRecord = true },
                        compact = true,
                        style = if (!state.hasSample && modelReady) EmberButtonStyle.Primary else EmberButtonStyle.Soft,
                    )
                    if (state.hasSample) {
                        EmberButton(
                            stringResource(if (state.samplePlaying) StringRes.reader_own_voice_stop_listening else StringRes.reader_own_voice_listen),
                            { if (state.samplePlaying) feature.stopPlayback() else feature.playSample() },
                            compact = true,
                            style = EmberButtonStyle.Outline,
                        )
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.hasSample) {
                        EmberButton(
                            stringResource(StringRes.reader_own_voice_delete), { showDelete = true },
                            style = EmberButtonStyle.Text, destructive = true, enabled = !state.deleting,
                        )
                    }
                    EmberButton(stringResource(StringRes.reader_voices_licence_link), onOpenLicence, style = EmberButtonStyle.Text)
                }
            }
        }
    }

    if (showRecord) {
        OwnVoiceRecordDialog(
            feature = feature,
            state = state,
            onClose = { feature.discardRecording(); showRecord = false },
            onSaved = { feature.saveRecording(); showRecord = false },
        )
    }
    if (showDelete) {
        OwnVoiceDeleteDialog({ showDelete = false }) {
            showDelete = false
            if (inUse) onVoiceDeleted()
            feature.deleteVoice()
        }
    }
}

@Composable
private fun Note(text: String, color: Color = Ember.colors.ink2) {
    Text(text, color = color, fontSize = 14.sp)
}

@Composable
private fun ModelStatus(model: OwnVoiceModelState) {
    val colors = Ember.colors
    when (model) {
        OwnVoiceModelState.NotInstalled -> Note(stringResource(StringRes.reader_own_voice_model_missing, OWN_VOICE_MODEL_MB), colors.ink)
        OwnVoiceModelState.Installed -> Note(stringResource(StringRes.reader_own_voice_model_ready), colors.ink)
        is OwnVoiceModelState.Installing -> {
            PackProgressBar(fraction = model.fraction, isEink = false)
            val text = when (model.phase) {
                OwnVoicePhase.Download -> stringResource(StringRes.reader_own_voice_model_downloading, model.fraction?.let { "${(it * 100).toInt()}%" } ?: "…")
                OwnVoicePhase.Unpack -> stringResource(StringRes.reader_own_voice_model_unpacking)
            }
            // Only the phase announces: the percentage changes too often to speak.
            Text(text, Modifier.semantics { if (model.phase == OwnVoicePhase.Unpack) liveRegion = LiveRegionMode.Polite }, color = colors.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
        is OwnVoiceModelState.Failed -> Text(
            when (model.reason) {
                OwnVoiceFailure.Network -> stringResource(StringRes.reader_own_voice_model_failed_network)
                OwnVoiceFailure.NoSpace -> stringResource(StringRes.reader_own_voice_model_failed_space, OWN_VOICE_MODEL_NEEDED_MB)
                OwnVoiceFailure.Corrupt -> stringResource(StringRes.reader_own_voice_model_failed_corrupt)
            },
            Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error, fontSize = 14.sp, fontWeight = FontWeight.Bold,
        )
    }
}

private const val OWN_VOICE_MODEL_NEEDED_MB = 360

@Composable
private fun OwnVoiceRecordDialog(feature: OwnVoiceFeature, state: OwnVoiceUiState, onClose: () -> Unit, onSaved: () -> Unit) {
    val colors = Ember.colors
    val permission = rememberMicrophonePermission()
    var consent by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    val recording = state.recording
    val actions = buildList {
        add(EmberDialogAction(stringResource(StringRes.reader_own_voice_cancel), EmberDialogActionStyle.Neutral, onClick = onClose))
        when (recording) {
            OwnVoiceRecording.Idle -> add(
                EmberDialogAction(stringResource(StringRes.reader_own_voice_start), EmberDialogActionStyle.Main, enabled = consent) {
                    permission.request { granted -> if (granted) { denied = false; feature.startRecording() } else denied = true }
                },
            )
            is OwnVoiceRecording.Recording -> add(EmberDialogAction(stringResource(StringRes.reader_own_voice_stop), EmberDialogActionStyle.Main, onClick = feature::stopRecording))
            is OwnVoiceRecording.Review -> add(
                EmberDialogAction(stringResource(StringRes.reader_own_voice_save), EmberDialogActionStyle.Main, enabled = recording.check == OwnVoiceSampleCheck.Ok, onClick = onSaved),
            )
            OwnVoiceRecording.MicrophoneFailed -> add(EmberDialogAction(stringResource(StringRes.reader_own_voice_retry), EmberDialogActionStyle.Main, onClick = feature::discardRecording))
        }
    }
    EmberDialog(onDismissRequest = onClose, title = stringResource(StringRes.reader_own_voice_record_title), actions = actions) {
        Text(stringResource(StringRes.reader_own_voice_consent_intro), color = colors.ink2, fontSize = 14.sp)
        Text(
            stringResource(StringRes.reader_own_voice_consent_sentence),
            Modifier.fillMaxWidth().clipFill(colors.navActive, RoundedCornerShape(12.dp)).padding(14.dp),
            color = readableOnNavActive(colors, colors.ink), fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
        )
        when (recording) {
            OwnVoiceRecording.Idle -> {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Checkbox) { consent = !consent },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(consent, onCheckedChange = null)
                    Text(stringResource(StringRes.reader_own_voice_consent_check), Modifier.padding(start = 12.dp), color = colors.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
                Text(stringResource(StringRes.reader_own_voice_record_hint), color = colors.ink2, fontSize = 14.sp)
                if (denied) Text(stringResource(StringRes.reader_own_voice_permission), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
            is OwnVoiceRecording.Recording -> {
                val levelLabel = stringResource(StringRes.reader_own_voice_level)
                Box(
                    Modifier.fillMaxWidth().height(10.dp).clipFill(colors.line, RoundedCornerShape(5.dp)).semantics { contentDescription = levelLabel },
                ) {
                    Box(Modifier.fillMaxWidth(recording.level.coerceIn(0.03f, 1f)).height(10.dp).clipFill(colors.accent, RoundedCornerShape(5.dp)))
                }
                Text(stringResource(StringRes.reader_own_voice_recording, recording.seconds), color = colors.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
            is OwnVoiceRecording.Review -> {
                Text(
                    stringResource(
                        when (recording.check) {
                            OwnVoiceSampleCheck.Ok -> StringRes.reader_own_voice_check_ok
                            OwnVoiceSampleCheck.TooShort -> StringRes.reader_own_voice_check_short
                            OwnVoiceSampleCheck.TooLong -> StringRes.reader_own_voice_check_long
                            OwnVoiceSampleCheck.Silent -> StringRes.reader_own_voice_check_silent
                            OwnVoiceSampleCheck.Clipped -> StringRes.reader_own_voice_check_clipped
                        },
                    ),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = if (recording.check == OwnVoiceSampleCheck.Ok) colors.ink else colors.error, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EmberButton(
                        stringResource(if (recording.playing) StringRes.reader_own_voice_stop_listening else StringRes.reader_own_voice_play),
                        { if (recording.playing) feature.stopPlayback() else feature.playReview() }, compact = true, style = EmberButtonStyle.Outline,
                    )
                    EmberButton(stringResource(StringRes.reader_own_voice_rerecord), feature::discardRecording, compact = true, style = EmberButtonStyle.Soft)
                }
            }
            OwnVoiceRecording.MicrophoneFailed -> Text(stringResource(StringRes.reader_own_voice_mic_failed), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
internal fun OwnVoiceDeleteDialog(onDismiss: () -> Unit, onDelete: () -> Unit) {
    EmberDialog(
        onDismissRequest = onDismiss,
        title = stringResource(StringRes.reader_own_voice_delete_title),
        body = AnnotatedString(stringResource(StringRes.reader_own_voice_delete_body)),
        actions = listOf(
            EmberDialogAction(stringResource(StringRes.reader_own_voice_cancel), EmberDialogActionStyle.Neutral, onClick = onDismiss),
            EmberDialogAction(stringResource(StringRes.reader_own_voice_delete_confirm), EmberDialogActionStyle.Destructive, onClick = onDelete),
        ),
    )
}
