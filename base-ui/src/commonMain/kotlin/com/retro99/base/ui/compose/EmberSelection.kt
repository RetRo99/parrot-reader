package com.retro99.base.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The 24dp checkbox, radius 6: accent fill with a tick when on, a dash when mixed (E-ink: black). Decorative: the row carries the state. */
@Composable
fun EmberCheckboxBox(state: ToggleableState, modifier: Modifier = Modifier) {
    val colors = Ember.colors
    val eink = Ember.style.isEink
    val shape = RoundedCornerShape(6.dp)
    val on = state != ToggleableState.Off
    val fill = if (eink) colors.ink else colors.accent
    val glyph = if (eink) colors.bg else colors.onAccent
    Box(
        modifier = modifier
            .size(24.dp)
            .clipFill(if (on) fill else Color.Transparent, shape)
            .border(if (on) 0.dp else 2.dp, if (on) Color.Transparent else if (eink) colors.ink else colors.chipBorder, shape),
        contentAlignment = Alignment.Center,
    ) {
        when (state) {
            ToggleableState.On -> Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(18.dp), tint = glyph)
            ToggleableState.Indeterminate -> Icon(Icons.Outlined.Remove, contentDescription = null, modifier = Modifier.size(18.dp), tint = glyph)
            ToggleableState.Off -> Unit
        }
    }
}

/**
 * A 64dp row (72 with [meta]) with the leading checkbox, tri-state. [locked] shows it on and
 * disabled; its [meta] says why.
 */
@Composable
fun EmberCheckboxRow(
    title: String,
    state: ToggleableState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    meta: String? = null,
    locked: Boolean = false,
) {
    val colors = Ember.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = if (meta == null) 64.dp else 72.dp)
            .emberFocusRing(RoundedCornerShape(12.dp))
            .triStateToggleable(
                state = if (locked) ToggleableState.On else state,
                enabled = !locked,
                role = Role.Checkbox,
                onClick = onClick,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        EmberCheckboxBox(if (locked) ToggleableState.On else state, Modifier.alpha(if (locked) 0.5f else 1f))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = Ember.type.meta.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold),
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (meta != null) Text(meta, style = Ember.type.meta, color = colors.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * The phone selection header: × (clears), "N selected" (a polite live region), then [selectAllLabel]
 * as a text button ("Select all" / "Deselect all"); the count keeps its place beside it.
 */
@Composable
fun EmberSelectionHeader(
    title: String,
    clearLabel: String,
    selectAllLabel: String,
    onClear: () -> Unit,
    onSelectAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    Row(
        modifier = modifier.fillMaxWidth().background(colors.bg).heightIn(min = 64.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EmberTooltip(clearLabel) {
            IconButton(onClick = onClear, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Outlined.Close, contentDescription = clearLabel, tint = colors.ink)
            }
        }
        Text(
            title,
            style = Ember.type.section,
            color = colors.ink,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )
        EmberButton(text = selectAllLabel, onClick = onSelectAll, style = EmberButtonStyle.Text, compact = true)
    }
}

/** One item of [EmberSelectionActions]. */
class EmberSelectionAction(val label: String, val icon: ImageVector, val onClick: () -> Unit)

/** The 80dp bottom action bar that stands in for the nav bar while books are selected: icon over label. */
@Composable
fun EmberSelectionActions(actions: List<EmberSelectionAction>, enabled: Boolean, modifier: Modifier = Modifier) {
    val colors = Ember.colors
    Column(modifier.fillMaxWidth().background(colors.nav).navigationBarsPadding()) {
        HorizontalDivider(thickness = Ember.style.border, color = colors.line)
        Row(Modifier.fillMaxWidth().height(80.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            actions.forEach { action ->
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 64.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .emberFocusRing(RoundedCornerShape(16.dp))
                        .clickable(enabled = enabled, role = Role.Button, onClick = action.onClick)
                        .semantics { contentDescription = action.label }
                        .alpha(if (enabled) 1f else 0.4f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(action.icon, contentDescription = null, tint = colors.ink, modifier = Modifier.size(24.dp))
                    // Two lines, so a long label ("Remove from shelf") wraps at phone width instead of being cut.
                    Text(action.label, style = Ember.type.meta.copy(fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold), color = colors.ink, maxLines = 2, textAlign = TextAlign.Center)
                }
            }
        }
    }
}
