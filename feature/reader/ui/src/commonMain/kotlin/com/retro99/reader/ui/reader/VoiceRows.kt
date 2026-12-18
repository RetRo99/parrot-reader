package com.retro99.reader.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.reader_tts_stop_preview
import resources.translations.reader_voices_downloading_unknown
import resources.translations.reader_voices_finishing
import resources.translations.reader_voices_preview_after_download
import resources.translations.reader_voices_preview_voice
import resources.translations.reader_voices_row_not_downloaded

private const val UNAVAILABLE_ALPHA = 0.55f
private val ROW_MIN_HEIGHT = 56.dp
private val PREVIEW_TARGET = 48.dp
private val PREVIEW_VISUAL = 44.dp

/**
 * Pack availability is shown in the pack header and exposed to screen readers on each row.
 * An unavailable row dims its radio and preview icons and stays clickable to start the download.
 */
@Composable
internal fun VoiceRow(
    title: String,
    caption: String?,
    selected: Boolean,
    available: Boolean,
    unavailableLabel: UnavailableRowLabel = UnavailableRowLabel.NotDownloaded,
    isEink: Boolean,
    isPreviewing: Boolean,
    isPreviewPlaying: Boolean,
    onSelect: () -> Unit,
    onPreview: () -> Unit,
    onStopPreview: () -> Unit,
    modifier: Modifier = Modifier,
    captionIsAccent: Boolean = false,
    /** Shown right after the title (iPhone's Premium and Enhanced pills). */
    badge: (@Composable () -> Unit)? = null,
    /** False for a row with nothing to hear (Cast's "Automatic"). */
    hasPreview: Boolean = true,
) {
    val colors = Ember.colors
    val availability = if (available) null else stringResource(
        when (unavailableLabel) {
            UnavailableRowLabel.NotDownloaded -> StringRes.reader_voices_row_not_downloaded
            UnavailableRowLabel.Downloading -> StringRes.reader_voices_downloading_unknown
            UnavailableRowLabel.SettingUp -> StringRes.reader_voices_finishing
        },
    )
    Row(
        modifier
            .heightIn(min = ROW_MIN_HEIGHT)
            .background(if (selected && !isEink) colors.navActive.copy(alpha = 0.5f) else colors.surface)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .semantics { availability?.let { stateDescription = it } }
            .padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 6.dp), // radio and play glyphs 16 in, like the card
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(
                selected = selected,
                onClick = null,
                modifier = Modifier.alpha(if (available) 1f else UNAVAILABLE_ALPHA),
                colors = RadioButtonDefaults.colors(
                    selectedColor = if (isEink) colors.ink else colors.accent,
                    unselectedColor = colors.ink2,
                ),
            )
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                if (badge == null) {
                    VoiceRowTitle(title)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        VoiceRowTitle(title, Modifier.weight(1f, fill = false).padding(end = 8.dp))
                        badge()
                    }
                }
                if (caption != null) {
                    Text(
                        caption,
                        color = if (captionIsAccent) colors.accentText else colors.ink2,
                        fontSize = 13.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (hasPreview) PreviewButton(
            name = title,
            enabled = available,
            isPreviewing = isPreviewing,
            isPreviewPlaying = isPreviewPlaying,
            isEink = isEink,
            onPreview = onPreview,
            onStopPreview = onStopPreview,
        )
    }
}

@Composable
private fun VoiceRowTitle(title: String, modifier: Modifier = Modifier) {
    Text(
        title,
        modifier = modifier,
        color = Ember.colors.ink,
        fontSize = 17.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

/** 44dp circular preview button inside a 48dp touch target. */
@Composable
private fun PreviewButton(
    name: String,
    enabled: Boolean,
    isPreviewing: Boolean,
    isPreviewPlaying: Boolean,
    isEink: Boolean,
    onPreview: () -> Unit,
    onStopPreview: () -> Unit,
) {
    val colors = Ember.colors
    // The border already draws the circle. In a web sheet a separate circular layer can
    // make pointer hit testing touch a disposed Skia path when the sheet changes.
    val previewClip = if (isWebPlatform()) Modifier else Modifier.clip(CircleShape)
    val active = isPreviewing && isPreviewPlaying
    val loading = isPreviewing && !isPreviewPlaying
    // Dimmed by colour, not Modifier.alpha: on the web an alpha layer here, in the wide reader's
    // side panel, made Skia trap (divide by zero) and froze the page (web-voices, 2026-10-25).
    val dim = if (enabled) 1f else UNAVAILABLE_ALPHA / 2
    val description = when {
        !enabled -> stringResource(StringRes.reader_voices_preview_after_download)
        active || loading -> stringResource(StringRes.reader_tts_stop_preview)
        else -> stringResource(StringRes.reader_voices_preview_voice, name)
    }
    Box(
        Modifier
            .size(PREVIEW_TARGET)
            .then(previewClip)
            .clickable(enabled = enabled, role = Role.Button) {
                if (active || loading) onStopPreview() else onPreview()
            }
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(PREVIEW_VISUAL)
                .then(previewClip)
                .border(
                    if (isEink) 2.dp else 1.dp,
                    (if (isEink) colors.line else colors.chipBorder).dimmed(dim),
                    CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            when {
                loading -> CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    color = (if (isEink) colors.ink else colors.accent).dimmed(dim),
                    strokeWidth = 2.dp,
                )
                else -> Icon(
                    if (active) Icons.Default.Stop else Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = colors.ink.dimmed(dim),
                )
            }
        }
    }
}

private fun Color.dimmed(alpha: Float): Color = copy(alpha = this.alpha * alpha)
