package com.retro99.base.ui.compose

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.reader_audio_decrease
import resources.translations.reader_audio_increase

/**
 * The design system's stepper: [label] and [value] over a − and a + button. It replaces a
 * slider everywhere a slider would not work on e-ink.
 */
@Composable
fun EmberStepper(
    label: String?,
    value: String,
    canDecrease: Boolean,
    canIncrease: Boolean,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    modifier: Modifier = Modifier,
    decreaseLabel: String = stringResource(StringRes.reader_audio_decrease),
    increaseLabel: String = stringResource(StringRes.reader_audio_increase),
    /** One row (label, minus, value, plus) for screens that must fit a phone; the default is the two-line stepper. */
    inline: Boolean = false,
) {
    val colors = Ember.colors
    val isEink = Ember.style.isEink
    val shape = RoundedCornerShape(20.dp)
    if (inline && label != null) {
        val seen = remember { object { val opening = value; var changed = false } }
        if (value != seen.opening) seen.changed = true
        val live = seen.changed
        Row(
            modifier.clip(shape).border(if (isEink) 2.dp else 1.dp, if (isEink) colors.line else colors.chipBorder, shape)
                .padding(start = 16.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, Modifier.weight(1f), color = colors.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            StepButton("−", decreaseLabel, canDecrease, onDecrease, Modifier.size(48.dp))
            Text(
                value, Modifier.widthIn(min = 56.dp).semantics { if (live) liveRegion = LiveRegionMode.Polite },
                color = colors.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 1,
            )
            StepButton("+", increaseLabel, canIncrease, onIncrease, Modifier.size(48.dp))
        }
        return
    }
    Column(
        modifier
            .clip(shape)
            .border(if (isEink) 2.dp else 1.dp, if (isEink) colors.line else colors.chipBorder, shape)
            .padding(12.dp),
    ) {
        // Label and value read as one item, and the value is read again when a button changes it.
        // Live only after the value changed: TalkBack reads a live region when its window opens.
        // Not state: read and set while composing, so the change and the live region land together.
        val seen = remember { object { val opening = value; var changed = false } }
        if (value != seen.opening) seen.changed = true
        val live = seen.changed
        Row(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) { if (live) liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (label != null) {
                Text(
                    label,
                    modifier = Modifier.weight(1f),
                    color = colors.ink,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(value, color = colors.ink2, fontSize = 14.sp, maxLines = 1)
            } else {
                // The heading above already names it (a switch row): the value alone, in the label's weight.
                Text(value, color = colors.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StepButton("−", decreaseLabel, canDecrease, onDecrease, Modifier.weight(1f))
            StepButton("+", increaseLabel, canIncrease, onIncrease, Modifier.weight(1f))
        }
    }
}

@Composable
private fun StepButton(
    symbol: String,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val isEink = Ember.style.isEink
    Box(
        modifier
            .heightIn(min = 48.dp)
            .emberFocusRing(CircleShape, enabled)
            .clip(CircleShape)
            .border(if (isEink) 2.dp else 1.dp, if (isEink) colors.line else colors.chipBorder, CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            symbol,
            // Disabled as EmberButton is: `ink2`.
            color = if (enabled) colors.ink else colors.ink2,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            // The button is named by its description; "−" alone is read as "minus" or not at all.
            modifier = Modifier.noSessionReplay().clearAndSetSemantics {},
        )
    }
}
