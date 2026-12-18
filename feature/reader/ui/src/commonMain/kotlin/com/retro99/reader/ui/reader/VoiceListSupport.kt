package com.retro99.reader.ui.reader

import com.retro99.onboarding.domain.voiceDetails
import com.retro99.onboarding.domain.voiceLabel
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.reader.ui.tts.NeuralVoicePackage
import com.retro99.reader.ui.tts.TtsVoice
import com.retro99.reader.ui.tts.isOwnVoice
import com.retro99.translations.StringRes
import resources.translations.reader_own_voice_title
import org.jetbrains.compose.resources.stringResource
import resources.translations.reader_tts_artur_pack_name
import resources.translations.reader_tts_endpoint_pack_name
import resources.translations.general_close
import resources.translations.reader_tts_kokoro_pack_name
import resources.translations.reader_tts_model_license_loading
import resources.translations.reader_tts_model_license_title
import resources.translations.reader_tts_supertonic_pack_name
import resources.translations.reader_tts_system_voice
import resources.translations.reader_voices_voice_numbered
import kotlin.math.roundToInt

@Composable
internal fun SupertonicLicenseDialog(
    licenseText: String,
    onDismiss: () -> Unit,
    title: String = stringResource(StringRes.reader_tts_model_license_title),
) {
    EmberDialog(
        onDismissRequest = onDismiss,
        title = title,
        actions = listOf(
            EmberDialogAction(
                label = stringResource(StringRes.general_close),
                style = EmberDialogActionStyle.Neutral,
                onClick = onDismiss,
            ),
        ),
        content = {
            Column(
                modifier = Modifier
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = licenseText.ifBlank {
                        stringResource(StringRes.reader_tts_model_license_loading)
                    },
                    style = com.retro99.base.ui.compose.Ember.type.meta.copy(fontSize = 13.sp),
                    color = com.retro99.base.ui.compose.Ember.colors.ink2,
                )
            }
        },
    )
}

internal fun Long.toNetworkMegabytes(): Int =
    (this / BYTES_PER_MEGABYTE).roundToInt()

internal fun List<TtsVoice>.isNeuralVoicePackageDownloaded(
    voicePackage: NeuralVoicePackage,
): Boolean {
    val packageVoices = filter { voice -> voice.neuralVoicePackage == voicePackage }
    return packageVoices.isNotEmpty() && packageVoices.all { voice -> voice.isDownloaded }
}

internal fun List<TtsVoice>.isNeuralVoicePackageUpdateAvailable(
    voicePackage: NeuralVoicePackage,
): Boolean = any { voice ->
    voice.neuralVoicePackage == voicePackage && voice.updateAvailable
}

internal fun List<TtsVoice>.toSystemVoiceGroups(): List<SystemVoiceGroup> =
    filterNot { voice -> voice.isNeural }
        .groupBy { voice -> voice.locale.primaryLanguageCode().ifBlank { voice.id } }
        .map { (languageCode, voices) ->
            SystemVoiceGroup(
                languageCode = languageCode,
                languageLabel = voices.first().languageLabel(),
                voices = voices.sortedBy { voice -> voice.name },
            )
        }
        .sortedBy { group -> group.languageLabel }

private fun TtsVoice.languageLabel(): String =
    name.substringBefore(" (")
        .substringBefore(" - ")

internal fun TtsVoice.displayName(): String =
    if (isNeural) voiceLabel(name) else name

@Composable
internal fun TtsVoice?.inUseLabel(allVoices: List<TtsVoice>): String {
    val phoneDefault = stringResource(StringRes.reader_tts_system_voice)
    if (this == null) return phoneDefault
    if (id.isOwnVoice()) return stringResource(StringRes.reader_own_voice_title)

    val pack = neuralVoicePackage
    if (pack != null) {
        return formatVoiceInUseLabel(
            voice = this,
            phoneDefaultLabel = phoneDefault,
            neuralPackageLabel = pack.shortName(),
            numberedSystemVoiceLabel = null,
        )
    }

    val number = allVoices
        .filter { voice -> !voice.isNeural && voice.locale.primaryLanguageCode() == locale.primaryLanguageCode() }
        .toRegionGroups()
        .flatMap { group -> group.voices }
        .firstOrNull { row -> row.voice.id == id }
        ?.number
    val numberedLabel = number?.let { value ->
        stringResource(StringRes.reader_voices_voice_numbered, value)
    }
    return formatVoiceInUseLabel(
        voice = this,
        phoneDefaultLabel = phoneDefault,
        neuralPackageLabel = null,
        numberedSystemVoiceLabel = numberedLabel,
    )
}

internal fun formatVoiceInUseLabel(
    voice: TtsVoice?,
    phoneDefaultLabel: String,
    neuralPackageLabel: String?,
    numberedSystemVoiceLabel: String?,
): String = when {
    voice == null -> phoneDefaultLabel
    neuralPackageLabel != null -> "$neuralPackageLabel · ${voice.displayName()}"
    numberedSystemVoiceLabel != null -> numberedSystemVoiceLabel
    else -> phoneDefaultLabel
}

@Composable
internal fun NeuralVoicePackage.displayName(): String = when (this) {
    NeuralVoicePackage.KOKORO -> stringResource(StringRes.reader_tts_kokoro_pack_name)
    NeuralVoicePackage.SUPERTONIC -> stringResource(StringRes.reader_tts_supertonic_pack_name)
    NeuralVoicePackage.PIPER_SL_ARTUR -> stringResource(StringRes.reader_tts_artur_pack_name)
    NeuralVoicePackage.ENDPOINT -> stringResource(StringRes.reader_tts_endpoint_pack_name)
}

internal fun TtsVoice.neuralVoiceDetails(): String? = if (isNeural) voiceDetails(name) else null

internal data class SystemVoiceGroup(
    val languageCode: String,
    val languageLabel: String,
    val voices: List<TtsVoice>,
)

private const val BYTES_PER_MEGABYTE = 1_000_000.0

internal const val SUPERTONIC_LICENSE_RESOURCE = "files/supertonic_openrail_m_license.txt"
