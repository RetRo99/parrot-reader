@file:OptIn(ExperimentalNativeApi::class)

package com.retro99.reader.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.reader.ui.tts.NeuralVoicePackage
import com.retro99.reader.ui.tts.SUPERTONIC_VOICES
import platform.Foundation.NSUserDefaults
import kotlin.experimental.ExperimentalNativeApi

/**
 * Debug builds only, for simulator screenshots without driving the UI (R10):
 * `-ParrotSupertonicPreview terms` shows D2's terms sheet, `pack` the Supertonic pack card in its
 * terms and downloading states, `downloaded` the downloaded one; `-ParrotPreviewDay YES` picks Day. Null otherwise.
 */
fun supertonicDebugPreview(): (@Composable () -> Unit)? {
    if (!Platform.isDebugBinary) return null
    val which = NSUserDefaults.standardUserDefaults.stringForKey("ParrotSupertonicPreview") ?: return null
    val mode = if (NSUserDefaults.standardUserDefaults.boolForKey("ParrotPreviewDay")) EmberMode.Day else EmberMode.Night
    return {
        ParrotTheme(mode) {
            Column(
                Modifier
                    .fillMaxSize()
                    .background(Ember.colors.bg)
                    .safeDrawingPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (which == "terms") {
                    SupertonicTermsSheet(sizeMb = 145, isEink = false, onDismiss = {}, onViewLicense = {}, onAccept = {})
                } else {
                    listOf(
                        PackUiState.TermsRequired(145) to false,
                        PackUiState.Downloading(42, 61, 145) to true,
                        PackUiState.Downloaded to true,
                    ).filter { (state, _) -> (which == "downloaded") == (state == PackUiState.Downloaded) }.forEach { (state, accepted) -> PreviewCard(state, accepted) }
                }
            }
        }
    }
}

@Composable
private fun PreviewCard(state: PackUiState, accepted: Boolean) {
    VoicePackCard(
        voicePackage = NeuralVoicePackage.SUPERTONIC,
        voices = SUPERTONIC_VOICES.take(2).map { voice -> voice.copy(isDownloaded = state == PackUiState.Downloaded) },
        state = state,
        hasAcceptedTerms = accepted,
        selectedVoiceId = null,
        pendingVoiceId = null,
        previewingVoiceKey = null,
        isPreviewPlaying = false,
        isEink = false,
        actions = VoicePackActions({}, {}, {}, {}, {}, {}, {}),
        onVoiceClick = {},
        onPreview = {},
        onStopPreview = {},
    )
}
