package com.retro99.onboarding.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.emberFocusRing
import com.retro99.onboarding.domain.ListenStatus
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.Res
import resources.translations.onboarding_listen_pause
import resources.translations.onboarding_listen_play_again
import resources.translations.onboarding_listen_sample_play

// The Listen controls shared by the places that play a voice sample: one outlined pill with the voice and the action, and a small speed chip.
// Both draw their outline in the page's ink (a shape, never colour alone, so E-ink reads them).

@Composable
private fun outlineStroke() = if (Ember.style.isEink) 2.dp else 1.dp

/**
 * The play control of a voice sample, one button 48 dp tall: a filled round play or pause icon, then the voice name over what a press does
 * ("Play sample", "Pause", "Play again"). At large text the second line goes and the name stays.
 */
@Composable
fun ListenPlayPill(voiceName: String, status: ListenStatus?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val ink = Ember.colors.welcomePageInk
    val playing = status is ListenStatus.Playing
    val pill = RoundedCornerShape(percent = 50)
    val action = playActionText(status)
    // The spoken name holds the visible label (what the screen says), then the voice.
    val description = "$action, $voiceName"
    Row(
        modifier.testTag("listen-play").heightIn(min = 48.dp).clip(pill).emberFocusRing(pill)
            .clickable(interactionSource = null, indication = emberIndication(), role = Role.Button, onClick = onClick)
            .border(outlineStroke(), ink, pill)
            .semantics { contentDescription = description }
            .padding(start = 8.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(32.dp).background(ink, CircleShape), contentAlignment = Alignment.Center) {
            Icon(if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, contentDescription = null, tint = Ember.colors.welcomePage, modifier = Modifier.size(22.dp))
        }
        Column {
            Text(voiceName, color = ink, style = Ember.type.meta.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold), maxLines = 1)
            if (!isLargeText()) Text(action, color = ink, style = Ember.type.meta.copy(fontSize = 13.sp), maxLines = 1)
        }
    }
}

@Composable
internal fun playActionText(status: ListenStatus?): String =
    stringResource(when (status) { is ListenStatus.Playing -> StringRes.onboarding_listen_pause; ListenStatus.Finished -> StringRes.onboarding_listen_play_again; else -> StringRes.onboarding_listen_sample_play })

/**
 * The compact form of the play control, for a mini player: only the round play or pause icon, in the page's own colours, with the same
 * test tag and spoken name ("Play sample, Heart") as [ListenPlayPill]. 48 dp, the touch target.
 */
@Composable
internal fun ListenPlayCircle(voiceName: String, status: ListenStatus?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Ember.colors
    val eink = Ember.style.isEink
    val playing = status is ListenStatus.Playing
    val description = "${playActionText(status)}, $voiceName"
    Box(
        modifier.testTag("listen-play").size(48.dp).clip(CircleShape).emberFocusRing(CircleShape)
            .clickable(interactionSource = null, indication = emberIndication(), role = Role.Button, onClick = onClick)
            .background(if (eink) colors.surface else colors.navActive, CircleShape)
            .then(if (eink) Modifier.border(2.dp, colors.ink, CircleShape) else Modifier)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { Icon(if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, contentDescription = null, tint = if (eink) colors.ink else colors.accent, modifier = Modifier.size(24.dp)) }
}

/** The speed chip ("1x") of a voice sample: a small outlined pill inside a 48 dp touch target. */
@Composable
fun ListenSpeedChip(label: String, description: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val ink = Ember.colors.welcomePageInk
    val pill = RoundedCornerShape(percent = 50)
    Box(
        modifier.testTag("voice-speed").heightIn(min = 48.dp).padding(horizontal = 4.dp).clip(RoundedCornerShape(12.dp)).emberFocusRing(RoundedCornerShape(12.dp))
            .clickable(interactionSource = null, indication = emberIndication(), role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { Text(label, color = ink, style = Ember.type.meta.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold), modifier = Modifier.border(outlineStroke(), ink, pill).padding(horizontal = 12.dp, vertical = 6.dp)) }
}
