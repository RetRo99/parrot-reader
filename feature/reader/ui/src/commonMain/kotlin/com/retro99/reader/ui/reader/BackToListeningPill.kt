package com.retro99.reader.ui.reader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import com.retro99.base.ui.compose.Ember
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.reader_back_to_listening
import resources.translations.reader_overlay_back_to_voice_label

/**
 * "Back to listening": one tap to the sentence being read aloud, following it again. The pill of
 * [BackToOriginPill], shown by [ReaderViewState.showsBackToListening] and drawn by the caller only then.
 */
@Composable
internal fun BackToListeningPill(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Ember.colors
    val hint = stringResource(StringRes.reader_overlay_back_to_voice_label)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .background(colors.surface, CircleShape)
            .clip(CircleShape)
            .border(BorderStroke(if (Ember.style.isEink) 2.dp else 1.dp, colors.chipBorder), CircleShape)
            .heightIn(min = 48.dp)
            // TalkBack: "Back to listening, button", then the click label as the hint.
            .clickable(onClickLabel = hint, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
    ) {
        Icon(Icons.Default.GraphicEq, null, tint = colors.ink, modifier = Modifier.size(18.dp))
        Text(
            text = stringResource(StringRes.reader_back_to_listening),
            color = colors.ink,
            style = Ember.type.label,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

/** How long the reader must be away from the voice before the pill shows: page changes the follower makes pass in less. */
internal const val BACK_TO_LISTENING_SETTLE_MS = 700L

/** Whether the pill shows for [away]: after [delayMs] of being away without a break (cancelled when [away] changes); false at once. */
internal suspend fun settledAway(away: Boolean, delayMs: Long): Boolean {
    if (away) delay(delayMs)
    return away
}

/** How far the bottom controls (the Listen dock) reach up into the page, in px: the pills sit above that. Zero when unmeasured or below the page. */
internal fun controlsLiftPx(pageBottomPx: Float?, controlsTopPx: Float?): Float =
    if (pageBottomPx == null || controlsTopPx == null) 0f else (pageBottomPx - controlsTopPx).coerceAtLeast(0f)
