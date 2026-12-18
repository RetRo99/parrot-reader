package com.retro99.base.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One outlined pill with equal, borderless segments; no per-option chrome. */
@Composable
fun <T> EmberSegmented(
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /** 38dp by default; a bar of touch controls asks for 48dp. */
    segmentHeight: Dp = 38.dp,
) {
    val colors = Ember.colors
    Row(
        // 44dp tall (3 + 38 + 3); grows with large text instead of clipping it.
        modifier.fillMaxWidth().alpha(emberDisabledAlpha(enabled)).clip(CircleShape)
            .border(if (Ember.style.isEink) 2.dp else 1.5.dp, colors.chipBorder, CircleShape)
            .padding(3.dp).selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEach { option ->
            val active = selected == option
            Box(
                // Offset 0: the ring sits in the pill's 3dp padding, which clips anything wider.
                Modifier.weight(1f).heightIn(min = segmentHeight).emberFocusRing(CircleShape, enabled, offset = 0.dp).clip(CircleShape)
                    .then(if (active) Modifier.background(colors.accent) else Modifier)
                    .selectable(active, enabled = enabled, role = Role.RadioButton, onClick = { onSelect(option) }),
                contentAlignment = Alignment.Center,
            ) {
                Text(label(option), color = if (active) colors.onAccent else colors.ink,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp,
                        lineHeight = 18.sp, fontWeight = FontWeight.Bold), maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
