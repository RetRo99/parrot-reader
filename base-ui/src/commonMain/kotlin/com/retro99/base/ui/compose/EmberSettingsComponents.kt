package com.retro99.base.ui.compose

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val SWITCH_WIDTH = 52.dp
private val SWITCH_HEIGHT = 32.dp
private const val DISABLED_ALPHA = 0.45f

/** How strongly an Ember control is drawn: full when enabled, dimmed when not. */
internal fun emberDisabledAlpha(enabled: Boolean): Float = if (enabled) 1f else DISABLED_ALPHA

// Rows sit in a card that clips them, so their focus ring is drawn inside, 2dp in from the edge.
private val RowFocusShape = RoundedCornerShape(16.dp)
private val RowFocusOffset = (-4).dp

/** Section label that sits above a settings card. */
@Composable
fun EmberSectionHeader(
    text: String,
    modifier: Modifier = Modifier,
    topPadding: Dp = 22.dp,
) {
    Text(
        text = text,
        style = Ember.type.label.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
        color = Ember.colors.accentText,
        modifier = modifier
            .fillMaxWidth()
            // 20: on the edge of the cards under it (EmberGroupCard).
            .padding(start = 20.dp, end = 20.dp, top = topPadding, bottom = 8.dp)
            .semantics { heading() },
    )
}

/** Card that groups settings rows. Add rows with [EmberSettingRow]. */
@Composable
fun EmberGroupCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    EmberCard(
        modifier = modifier.padding(horizontal = 20.dp),
        contentPadding = 0.dp,
        content = content,
    )
}

/** Divider between rows, inset 16dp inside an [EmberGroupCard] by default. */
@Composable
fun EmberRowDivider(modifier: Modifier = Modifier.padding(horizontal = 16.dp)) {
    HorizontalDivider(
        modifier = modifier,
        thickness = Ember.style.border,
        color = Ember.colors.line,
    )
}

/**
 * Settings row: icon tile, title and subtitle, and a trailing slot. Pass [onClick] for
 * navigation rows. For switches use [EmberSwitchRow].
 */
@Composable
fun EmberSettingRow(
    title: String,
    subtitle: String?,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    onClick: (() -> Unit)? = null,
    isDestructive: Boolean = false,
    enabled: Boolean = true,
    /** The page this row opened is showing beside the list (A10): drawn selected. */
    selected: Boolean = false,
    trailing: @Composable () -> Unit = {},
) {
    val click = if (onClick != null) {
        Modifier
            .emberFocusRing(RowFocusShape, enabled, offset = RowFocusOffset)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    } else {
        // A row without a click still reads as one item: title, subtitle and value together.
        Modifier.semantics(mergeDescendants = true) {}
    }

    SettingRowLayout(
        title = title,
        subtitle = subtitle,
        icon = icon,
        isDestructive = isDestructive,
        indent = false,
        enabled = enabled,
        modifier = modifier
            .then(if (selected) Modifier.background(Ember.colors.surfaceSelected).semantics { this.selected = true } else Modifier)
            .then(click),
        trailing = trailing,
    )
}

/** Row with an [EmberSwitch]; the whole row toggles. */
@Composable
fun EmberSwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    indent: Boolean = false,
    enabled: Boolean = true,
) {
    SettingRowLayout(
        title = title,
        subtitle = subtitle,
        icon = icon,
        isDestructive = false,
        indent = indent,
        enabled = enabled,
        modifier = modifier.emberFocusRing(RowFocusShape, enabled, offset = RowFocusOffset).toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = onCheckedChange,
        ),
        trailing = { EmberSwitch(checked = checked) },
    )
}

@Composable
private fun SettingRowLayout(
    title: String,
    subtitle: String?,
    icon: ImageVector?,
    isDestructive: Boolean,
    indent: Boolean,
    enabled: Boolean,
    modifier: Modifier,
    trailing: @Composable () -> Unit,
) {
    val colors = Ember.colors
    val style = Ember.style
    val rowMinHeight = if (Ember.dense) 52.dp else 64.dp
    val verticalPadding = if (Ember.dense) 8.dp else 12.dp
    // Center against the full row height so nested layouts do not round the offset twice.
    val minContentHeight = rowMinHeight - verticalPadding * 2
    val titleColor = if (isDestructive) colors.destructive else colors.ink
    val iconColor = when {
        isDestructive -> colors.destructive
        style.isEink -> colors.ink
        else -> colors.accentText
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = rowMinHeight)
            .alpha(emberDisabledAlpha(enabled))
            .padding(start = if (indent) 32.dp else 16.dp, end = 16.dp, top = verticalPadding, bottom = verticalPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clipFill(if (style.isEink) Color.Transparent else colors.navActive, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = iconColor,
                )
            }
            Spacer(modifier = Modifier.width(14.dp))
        }
        Layout(
            modifier = Modifier.weight(1f),
            content = {
                Column {
                    Text(
                        text = title,
                        style = Ember.type.meta.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                        color = titleColor,
                    )
                    if (subtitle != null) {
                        Text(
                            text = subtitle,
                            style = Ember.type.meta,
                            color = colors.ink2,
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) { trailing() }
            },
        ) { measurables, constraints ->
            val gap = 12.dp.roundToPx().coerceAtMost(constraints.maxWidth)
            val available = constraints.maxWidth - gap
            val status = measurables[1].measure(constraints.copy(minWidth = 0, minHeight = 0, maxWidth = available))
            // Reserve at least 60% for the title; a wide status gets its own line instead.
            val stacked = status.width > available * 0.4f
            val textWidth = if (stacked) constraints.maxWidth else available - status.width
            val text = measurables[0].measure(constraints.copy(minWidth = textWidth, maxWidth = textWidth, minHeight = 0))
            val verticalGap = if (stacked) 8.dp.roundToPx() else 0
            val height = if (stacked) text.height + verticalGap + status.height else maxOf(text.height, status.height, minContentHeight.roundToPx())
            layout(constraints.maxWidth, height) {
                text.placeRelative(0, if (stacked) 0 else Alignment.CenterVertically.align(text.height, height))
                status.placeRelative(
                    if (stacked) 0 else text.width + gap,
                    if (stacked) text.height + verticalGap else Alignment.CenterVertically.align(status.height, height),
                )
            }
        }
    }
}

/**
 * Trailing chevron for navigation rows. It still takes 24dp, but the arrow is drawn 8dp
 * toward the end, so its visible end sits on the line where switches and steppers end.
 */
@Composable
fun EmberChevron() {
    Icon(
        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
        contentDescription = null,
        tint = Ember.colors.ink2,
        // The glyph's path ends at x = 16 of its 24dp box. offset() follows the layout direction.
        modifier = Modifier.offset(x = 8.dp),
    )
}

/**
 * Switch drawn as a 52×32dp pill. It has no click handling of its own: put it in a row
 * that toggles (see [EmberSwitchRow]). The knob does not animate in E-ink mode.
 */
@Composable
fun EmberSwitch(
    checked: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val style = Ember.style
    val knobSize = if (checked || style.isEink) 26.dp else 18.dp
    val padding = if (checked) 3.dp else 7.dp
    val target = if (checked) SWITCH_WIDTH - knobSize - 3.dp else padding
    val knobX: State<Dp> = if (style.animations) {
        animateDpAsState(targetValue = target, label = "emberSwitchKnob")
    } else {
        rememberUpdatedState(target)
    }
    val trackColor = when {
        checked -> colors.accent
        style.isEink -> colors.surface
        else -> colors.bg
    }
    val outline = if (checked) {
        Modifier
    } else {
        Modifier.border(if (style.isEink) 2.dp else 1.5.dp, colors.chipBorder, CircleShape)
    }
    val knobColor = when {
        checked -> colors.onAccent
        style.isEink -> colors.ink
        else -> colors.ink2
    }

    Box(
        modifier = modifier
            .size(width = SWITCH_WIDTH, height = SWITCH_HEIGHT)
            .clipFill(trackColor, CircleShape)
            .then(outline),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .offset(x = knobX.value)
                .size(knobSize)
                .background(knobColor, CircleShape),
        )
    }
}

/** A setting row's subtitle with its status first, in words: "Not connected · Share your reading status". */
fun settingStatusSubtitle(status: String, subtitle: String): String = "$status · $subtitle"
