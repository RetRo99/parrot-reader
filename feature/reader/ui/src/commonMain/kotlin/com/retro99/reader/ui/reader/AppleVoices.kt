package com.retro99.reader.ui.reader

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.reader.ui.tts.TtsVoice
import com.retro99.reader.ui.util.rememberOpenAppSettings
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.general_back
import resources.translations.notification_permission_open_settings
import resources.translations.reader_voices_better_intro
import resources.translations.reader_voices_better_settings_helper
import resources.translations.reader_voices_better_siri_note
import resources.translations.reader_voices_better_step_back
import resources.translations.reader_voices_better_step_open
import resources.translations.reader_voices_better_step_path
import resources.translations.reader_voices_better_step_pick
import resources.translations.reader_voices_better_title
import resources.translations.reader_voices_get_better_ios
import resources.translations.reader_voices_get_better_ios_sub
import resources.translations.reader_voices_missing_apple_sub
import resources.translations.reader_voices_missing_get_in_settings
import resources.translations.reader_voices_missing_title
import resources.translations.reader_voices_quality_enhanced
import resources.translations.reader_voices_quality_premium
import com.retro99.base.ui.compose.clipFill

/** True on iPhone and iPad: the Voices sheet adds Apple's quality pills and the iOS Settings help. */
internal expect val showsAppleVoices: Boolean

// TtsVoice.quality uses Android's scale; IosSystemTtsSynthesizer maps Premium to 500, Enhanced to 400.
private const val PREMIUM_QUALITY = 500
private const val ENHANCED_QUALITY = 400
private const val APPLE_VOICE_PREFIX = "com.apple."

/** Premium, then Enhanced, then Default, then by name: the order of a region on iPhone. */
internal fun List<SystemVoiceRow>.sortedAppleFirst(): List<SystemVoiceRow> =
    sortedWith(
        compareByDescending<SystemVoiceRow> { row -> row.voice.quality }
            .thenBy { row -> row.voice.ownName ?: row.voice.name },
    )

/**
 * The name of the book's Apple voice when this device does not have it ("Zoe" from
 * "com.apple.voice.premium.en-US.Zoe"), else null.
 */
internal fun missingAppleVoiceName(selectedVoiceId: String?, voices: List<TtsVoice>): String? =
    selectedVoiceId
        ?.takeIf { id -> id.startsWith(APPLE_VOICE_PREFIX) && voices.none { voice -> voice.id == id } }
        ?.substringAfterLast('.')
        ?.substringBefore('-')
        ?.takeIf(String::isNotBlank)

/** The Premium (filled) or Enhanced (soft) pill after an Apple voice's name; Default has none. */
internal fun appleQualityBadge(quality: Int, isEink: Boolean): (@Composable () -> Unit)? = when {
    quality >= PREMIUM_QUALITY -> {
        { QualityPill(stringResource(StringRes.reader_voices_quality_premium), filled = true, isEink = isEink) }
    }
    quality >= ENHANCED_QUALITY -> {
        { QualityPill(stringResource(StringRes.reader_voices_quality_enhanced), filled = false, isEink = isEink) }
    }
    else -> null
}

/** 72dp card that opens [BetterVoicesPage]. */
@Composable
internal fun BetterVoicesCard(isEink: Boolean, onClick: () -> Unit) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clipFill(colors.surface, shape)
            .border(if (isEink) 2.dp else 1.dp, if (isEink) colors.ink else colors.line, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SoftTile(36.dp, isEink) {
            Icon(Icons.Filled.Download, contentDescription = null, tint = colors.softInk, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(stringResource(StringRes.reader_voices_get_better_ios), color = colors.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(StringRes.reader_voices_get_better_ios_sub), color = colors.ink2, fontSize = 13.sp)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.ink2)
    }
}

/** The "Better voices" sub-page: how to download Enhanced and Premium voices in iOS Settings. */
@Composable
internal fun BetterVoicesPage(languageLabel: String, isEink: Boolean, maxHeight: Dp, onBack: () -> Unit) {
    val colors = Ember.colors
    val openSettings = rememberOpenAppSettings()
    Column(Modifier.fillMaxWidth().heightIn(max = maxHeight).navigationBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 24.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(StringRes.general_back), tint = colors.ink)
            }
            Text(
                stringResource(StringRes.reader_voices_better_title),
                modifier = Modifier.padding(start = 4.dp).semantics { heading() },
                style = Ember.type.screenTitle.copy(fontSize = 26.sp),
                color = colors.ink,
            )
        }
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(StringRes.reader_voices_better_intro), color = colors.ink, fontSize = 16.sp)
            listOf(
                stringResource(StringRes.reader_voices_better_step_open),
                stringResource(StringRes.reader_voices_better_step_path),
                stringResource(StringRes.reader_voices_better_step_pick, languageLabel),
                stringResource(StringRes.reader_voices_better_step_back),
            ).forEachIndexed { index, step ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SoftTile(28.dp, isEink, CircleShape) {
                        Text("${index + 1}", color = colors.softInk, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                    Text(step, Modifier.weight(1f), color = colors.ink, fontSize = 15.sp)
                }
            }
            NoteBox(isEink) {
                Text(stringResource(StringRes.reader_voices_better_siri_note), color = colors.ink2, fontSize = 14.sp)
            }
            EmberButton(
                text = stringResource(StringRes.notification_permission_open_settings),
                onClick = openSettings,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(stringResource(StringRes.reader_voices_better_settings_helper), color = colors.ink2, fontSize = 13.sp)
        }
    }
}

/** The book's Apple voice is not on this device; read aloud uses System voice until it is. */
@Composable
internal fun AppleVoiceMissingNote(voiceName: String, isEink: Boolean, onGetIt: () -> Unit) {
    val colors = Ember.colors
    NoteBox(isEink) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Filled.WarningAmber, contentDescription = null, tint = colors.ink)
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(StringRes.reader_voices_missing_title, voiceName),
                    color = colors.ink,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(stringResource(StringRes.reader_voices_missing_apple_sub), color = colors.ink2, fontSize = 14.sp)
                EmberButton(
                    text = stringResource(StringRes.reader_voices_missing_get_in_settings),
                    onClick = onGetIt,
                    style = EmberButtonStyle.Text,
                )
            }
        }
    }
}

@Composable
private fun SoftTile(size: Dp, isEink: Boolean, shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(10.dp), content: @Composable () -> Unit) {
    val colors = Ember.colors
    Box(
        Modifier
            .size(size)
            .clipFill(if (isEink) colors.surface else colors.navActive, shape)
            .then(if (isEink) Modifier.border(2.dp, colors.ink, shape) else Modifier),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** `surface-selected` with a hairline: a note, not an error. */
@Composable
private fun NoteBox(isEink: Boolean, content: @Composable () -> Unit) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .clipFill(colors.surfaceSelected, shape)
            .border(if (isEink) 2.dp else 1.dp, if (isEink) colors.ink else colors.line, shape)
            .padding(16.dp),
    ) { content() }
}
