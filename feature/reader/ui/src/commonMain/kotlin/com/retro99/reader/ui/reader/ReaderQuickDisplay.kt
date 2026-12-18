package com.retro99.reader.ui.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberPopover
import com.retro99.base.ui.compose.EmberSegmented
import com.retro99.base.ui.compose.EmberSettingRow
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.model.ReaderThemeUi
import com.retro99.translations.StringRes
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.stringResource
import resources.translations.general_close
import resources.translations.reader_decrease
import resources.translations.reader_increase
import resources.translations.reader_journey_all_settings
import resources.translations.reader_journey_eink_mode
import resources.translations.reader_journey_eink_scope
import resources.translations.reader_overlay_display
import resources.translations.reader_text_size
import resources.translations.settings_theme
import resources.translations.settings_theme_dark
import resources.translations.settings_theme_light
import resources.translations.settings_theme_sepia
import resources.translations.settings_theme_system

val LocalReaderOpenAppearance = compositionLocalOf<(() -> Unit)?> { null }

@Composable
internal fun ReaderQuickDisplay(
    settings: ReaderSettingsUiModel,
    popover: Boolean,
    onSettings: (ReaderSettingsUiModel) -> Unit,
    onDismiss: () -> Unit,
    onOpenAppearance: (() -> Unit)?,
    onOpenAllSettings: () -> Unit,
) {
    val content: @Composable () -> Unit = {
        ReaderQuickDisplayContent(settings, onSettings, onDismiss, onOpenAppearance, onOpenAllSettings)
    }
    if (popover) {
        EmberPopover(onDismiss = onDismiss, width = 380.dp) { content() }
    } else {
        CompositionLocalProvider(LocalWebPointerLayout provides false) {
            EmberBottomSheet(onDismiss = onDismiss, dismissInContent = true) {
                Column(Modifier.padding(start = 20.dp, top = 8.dp, end = 20.dp, bottom = 16.dp)) { content() }
            }
        }
    }
}

@Composable
private fun ReaderQuickDisplayContent(
    settings: ReaderSettingsUiModel,
    onSettings: (ReaderSettingsUiModel) -> Unit,
    onDismiss: () -> Unit,
    onOpenAppearance: (() -> Unit)?,
    onOpenAllSettings: () -> Unit,
) {
    val colors = Ember.colors
    val sizeLabel = stringResource(StringRes.reader_text_size)
    val size = (settings.fontSize * 100).roundToInt()
    val textSize = { value: Int -> onSettings(settings.copy(fontSize = value.coerceIn(50, 300) / 100.0)) }
    val displayTitle = stringResource(StringRes.reader_overlay_display)
    Column(Modifier.fillMaxWidth().semantics { paneTitle = displayTitle }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                displayTitle, style = Ember.type.cardTitle,
                color = colors.ink, modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.Close, stringResource(StringRes.general_close), tint = colors.ink2)
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(sizeLabel, style = Ember.type.label, color = colors.ink, modifier = Modifier.weight(1f))
            IconButton(onClick = { textSize(size - 5) }, enabled = size > 50, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.Remove, stringResource(StringRes.reader_decrease, sizeLabel))
            }
            Text(
                "$size%", style = Ember.type.label, color = colors.ink,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            IconButton(onClick = { textSize(size + 5) }, enabled = size < 300, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.Add, stringResource(StringRes.reader_increase, sizeLabel))
            }
        }
        Text(stringResource(StringRes.settings_theme), style = Ember.type.label, color = colors.ink)
        val isEink = Ember.style.isEink
        EmberSegmented(
            options = listOf(ReaderThemeUi.SYSTEM, ReaderThemeUi.LIGHT, ReaderThemeUi.DARK, ReaderThemeUi.SEPIA),
            selected = if (isEink) ReaderThemeUi.LIGHT else settings.theme,
            label = { theme ->
                stringResource(
                    when (theme) {
                        ReaderThemeUi.SYSTEM -> StringRes.settings_theme_system
                        ReaderThemeUi.LIGHT -> StringRes.settings_theme_light
                        ReaderThemeUi.DARK -> StringRes.settings_theme_dark
                        ReaderThemeUi.SEPIA -> StringRes.settings_theme_sepia
                    },
                )
            },
            onSelect = { onSettings(settings.copy(theme = it)) },
            enabled = !isEink,
            segmentHeight = 48.dp,
        )
        if (onOpenAppearance != null) {
            EmberSettingRow(
                title = stringResource(StringRes.reader_journey_eink_mode),
                subtitle = stringResource(StringRes.reader_journey_eink_scope),
                onClick = onOpenAppearance,
            )
        }
        EmberSettingRow(
            title = stringResource(StringRes.reader_journey_all_settings),
            subtitle = null,
            onClick = onOpenAllSettings,
        )
    }
}
