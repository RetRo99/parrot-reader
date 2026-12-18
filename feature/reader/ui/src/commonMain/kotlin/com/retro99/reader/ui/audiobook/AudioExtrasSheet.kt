package com.retro99.reader.ui.audiobook

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberSegmented
import com.retro99.base.ui.compose.EmberStepper
import com.retro99.base.ui.compose.EmberSwitchRow
import com.retro99.reader.ui.playback.AudioExtras
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.audio_skip_silence
import resources.translations.audio_skip_silence_sub
import resources.translations.audio_smart_rewind
import resources.translations.audio_smart_rewind_sub
import resources.translations.audio_volume_boost
import resources.translations.audio_volume_boost_db
import resources.translations.audio_volume_boost_off
import resources.translations.audio_volume_boost_sub
import resources.translations.audiobook_sound_unavailable
import resources.translations.audiobook_speed_global
import resources.translations.audiobook_speed_sound
import resources.translations.audiobook_speed_title

/** The sheet of audio options (skip silence, volume boost, smart rewind), opened from the player's "Audio options" row. */
@Composable
internal fun AudioExtrasSheet(state: AudioPlayerState, callbacks: AudioPlayerCallbacks, onDismiss: () -> Unit) {
    AudiobookSheet(onDismiss = onDismiss) {
        AudiobookSheetHeading(stringResource(StringRes.audiobook_speed_sound), Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp))
        Column(Modifier.padding(horizontal = 24.dp)) {
            EmberStepper(
                label = stringResource(StringRes.audiobook_speed_title),
                value = speedChipLabel(state.playbackSpeed),
                canDecrease = state.playbackSpeed > 0.5f,
                canIncrease = state.playbackSpeed < 2f,
                onDecrease = { callbacks.onSpeedChange((state.playbackSpeed - 0.25f).coerceAtLeast(0.5f)) },
                onIncrease = { callbacks.onSpeedChange((state.playbackSpeed + 0.25f).coerceAtMost(2f)) },
            )
            Text(stringResource(StringRes.audiobook_speed_global), color = Ember.colors.ink2)
            if (!state.canSkipSilence || !state.canBoostVolume) {
                Text(stringResource(StringRes.audiobook_sound_unavailable), color = Ember.colors.ink2)
            }
        }
        AudioExtrasSheetContent(
            extras = state.audioExtras,
            canSkipSilence = state.canSkipSilence,
            canBoostVolume = state.canBoostVolume,
            onChange = callbacks.onAudioExtrasChange,
            modifier = Modifier.padding(bottom = 24.dp),
        )
    }
}

@Composable
internal fun AudioExtrasSheetContent(
    extras: AudioExtras,
    canSkipSilence: Boolean,
    canBoostVolume: Boolean,
    onChange: (AudioExtras) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        if (canSkipSilence) {
            EmberSwitchRow(
                title = stringResource(StringRes.audio_skip_silence),
                subtitle = stringResource(StringRes.audio_skip_silence_sub),
                checked = extras.skipSilence,
                onCheckedChange = { onChange(extras.copy(skipSilence = it)) },
            )
        }
        EmberSwitchRow(
            title = stringResource(StringRes.audio_smart_rewind),
            subtitle = stringResource(StringRes.audio_smart_rewind_sub),
            checked = extras.smartRewind,
            onCheckedChange = { onChange(extras.copy(smartRewind = it)) },
        )
        if (canBoostVolume) {
            VolumeBoostChoices(
                selectedDb = extras.volumeBoostDb,
                onSelect = { onChange(extras.copy(volumeBoostDb = it)) },
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
            )
        }
    }
}

@Composable
private fun VolumeBoostChoices(selectedDb: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val colors = Ember.colors
    val isEink = Ember.style.isEink
    Column(modifier) {
        Text(
            stringResource(StringRes.audio_volume_boost).uppercase(),
            color = colors.ink2,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(2.dp))
        Text(stringResource(StringRes.audio_volume_boost_sub), color = colors.ink2, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        EmberSegmented(
            options = AudioExtras.VolumeBoostChoicesDb,
            selected = selectedDb,
            label = { db ->
                if (db == 0) stringResource(StringRes.audio_volume_boost_off) else stringResource(StringRes.audio_volume_boost_db, db)
            },
            onSelect = onSelect,
            segmentHeight = 48.dp,
        )
    }
}
