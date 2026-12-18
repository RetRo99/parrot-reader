package com.retro99.onboarding.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberProgress
import com.retro99.base.ui.compose.EmberRowDivider
import com.retro99.base.ui.compose.LocalGuideEvents
import com.retro99.base.ui.compose.tipAnchor
import com.retro99.onboarding.domain.LibraryCard
import com.retro99.onboarding.domain.VoiceId
import com.retro99.onboarding.domain.VoiceStatus
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.onboarding_card_download
import resources.translations.onboarding_card_download_unknown
import resources.translations.onboarding_card_downloading
import resources.translations.onboarding_card_downloading_unknown
import resources.translations.onboarding_card_play_after_download
import resources.translations.onboarding_card_play_with
import resources.translations.onboarding_voice_download_now

@Composable
fun LibraryVoiceTerms(viewModel: LibraryVoiceCardViewModel) {
    val termsFor by viewModel.termsFor.collectAsState()
    termsFor?.let { VoiceTermsSheet(viewModel.termsSizeMb(it), onAccept = viewModel::acceptTerms, onDecline = viewModel::declineTerms) }
}

/** Voice status and playback inside the book's Continue reading card. */
@Composable
fun LibraryVoiceCardContent(
    card: LibraryCard,
    onPlay: () -> Unit,
    onDownloadNow: () -> Unit = {},
    onDownloadVoice: () -> Unit = {},
) {
    val guide = LocalGuideEvents.current
    val ready = card is LibraryCard.Ready
    LaunchedEffect(ready) { guide.voiceReady(ready); if (ready) guide.event("voice:ready") }
    DisposableEffect(Unit) { onDispose { guide.voiceReady(false) } }
    Column(Modifier.fillMaxWidth().padding(top = 12.dp).testTag("library-voice-card"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        EmberRowDivider(Modifier.padding(bottom = 4.dp))
        when (card) {
            is LibraryCard.Preparing -> {
                val status = card.status
                if (status is VoiceStatus.Downloading) {
                    val name = card.voice.displayName
                    val total = status.totalMb
                    val label = if (total != null) stringResource(StringRes.onboarding_card_downloading, name, status.doneMb, total)
                    else stringResource(StringRes.onboarding_card_downloading_unknown, name, status.doneMb)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp), tint = Ember.colors.ink2)
                        VoiceStatusLine(status, text = label)
                    }
                    if (total != null && total > 0) {
                        EmberProgress(status.doneMb.toFloat() / total, 3.dp, Modifier.fillMaxWidth(), color = Ember.colors.ink2)
                    }
                } else {
                    VoiceStatusLine(status)
                    if (status is VoiceStatus.MobileData) {
                        EmberButton(stringResource(StringRes.onboarding_voice_download_now), onDownloadNow, Modifier.testTag("card-download-now"), style = EmberButtonStyle.Outline)
                    }
                }
            }
            is LibraryCard.NotStarted -> EmberButton(
                card.totalMb?.let { stringResource(StringRes.onboarding_card_download, it) }
                    ?: stringResource(StringRes.onboarding_card_download_unknown),
                onDownloadVoice, Modifier.testTag("card-download-voice"), style = EmberButtonStyle.Outline,
            )
            is LibraryCard.Ready -> Unit
        }
        if (!ready) {
            Text(stringResource(StringRes.onboarding_card_play_after_download), color = Ember.colors.ink2, style = Ember.type.meta)
        }
        EmberButton(
            text = stringResource(StringRes.onboarding_card_play_with, card.voice.displayName),
            onClick = { guide.event("play"); onPlay() },
            modifier = Modifier.fillMaxWidth().testTag("card-play").then(if (ready) Modifier.tipAnchor("voice-card") else Modifier),
            style = if (ready) EmberButtonStyle.Soft else EmberButtonStyle.Outline,
            enabled = ready,
            icon = Icons.Default.PlayArrow,
        )
    }
}

/**
 * The reader keeps what the person set: if it already has a voice id NOTHING is written (the chosen speed is dropped too, on purpose).
 * With no voice id the voice is written, and the speed only while the reader speed is still the default 1.0.
 */
fun applyOnboardingVoice(
    settings: com.retro99.reader.domain.model.ReaderSettingsDomainModel,
    voice: com.retro99.onboarding.domain.VoiceId,
    speed: Float,
): com.retro99.reader.domain.model.ReaderSettingsDomainModel {
    if (settings.ttsVoiceId != null) return settings
    val untouchedRate = settings.ttsRate == 1.0f
    return settings.copy(ttsVoiceId = voice.readerId, ttsRate = if (untouchedRate) speed else settings.ttsRate)
}
