package com.retro99.base.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The design system's buttons: [Primary] is the one main action of a screen (filled `accent`),
 * [Soft] the secondary (tinted fill), [Outline] a 1.5dp `chipBorder` outline, [Text] a link in
 * `accentText`.
 */
enum class EmberButtonStyle { Primary, Soft, Outline, Text }

/**
 * One pill button for every screen. 52dp tall, 48dp when [compact] (inside cards, rows and
 * sheets); a [EmberButtonStyle.Text] button is always 48dp. With a mouse on web every style is 40dp.
 *
 * [destructive] colours the label `destructive` (and the fill of a primary, the outline of an
 * outline button); its label should end with "…" and the action should ask first.
 *
 * Disabled, every style looks the same way: filled styles turn to `track`, the label to `ink2`,
 * an outline keeps its border. E-ink has no grey, so there a disabled button is white with a 2dp
 * outline and diagonal hatching, its label on a white patch; a disabled link is plain text with
 * no underline (the owner's pick, 2026-10-15).
 *
 * [loading] keeps the enabled look, ignores clicks and shows a small spinner (plain text on
 * e-ink, which has no motion).
 */
@Composable
fun EmberButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: EmberButtonStyle = EmberButtonStyle.Primary,
    enabled: Boolean = true,
    destructive: Boolean = false,
    compact: Boolean = false,
    loading: Boolean = false,
    icon: ImageVector? = null,
    maxLines: Int = Int.MAX_VALUE,
    /** Replaces the label colour of an enabled button, for a fault action in `error`. */
    contentColor: Color? = null,
    /** Content after the label, such as a count badge. */
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = Ember.colors
    val isEink = Ember.style.isEink
    val active = enabled || loading
    val filled = style == EmberButtonStyle.Primary || style == EmberButtonStyle.Soft
    val fill = when {
        filled && !active -> colors.track
        style == EmberButtonStyle.Primary -> if (destructive) colors.destructive else colors.accent
        // E-ink's soft fill is black: the design draws a soft button white with an outline there.
        style == EmberButtonStyle.Soft && !isEink -> colors.navActive
        else -> Color.Transparent
    }
    val borderColor = when {
        style == EmberButtonStyle.Outline -> if (destructive && active) colors.destructive else colors.chipBorder
        isEink && filled && (style == EmberButtonStyle.Soft || !active) -> colors.line
        else -> null
    }
    val content = when {
        !active -> colors.ink2
        contentColor != null -> contentColor
        style == EmberButtonStyle.Primary -> colors.onAccent
        destructive -> colors.destructive
        style == EmberButtonStyle.Soft -> colors.softInk
        style == EmberButtonStyle.Outline -> colors.ink
        else -> colors.accentText
    }
    val minHeight = when {
        Ember.dense -> 40.dp
        compact || style == EmberButtonStyle.Text -> 48.dp
        else -> 52.dp
    }
    val hatched = isEink && !active && style != EmberButtonStyle.Text
    Row(
        modifier = modifier
            .heightIn(min = minHeight)
            .emberFocusRing(CircleShape, enabled = enabled && !loading)
            // Filled by shape, then clipped: on the web a clipped fill drew only its rim on a browser's
            // first visit (web-live-fixes bug 2); the same pixels everywhere else.
            .background(fill, CircleShape)
            .clip(CircleShape)
            .then(if (hatched) Modifier.hatching(colors.line) else Modifier)
            .then(
                if (borderColor != null) {
                    Modifier.border(if (isEink) 2.dp else 1.5.dp, borderColor, CircleShape)
                } else {
                    Modifier
                },
            )
            .clickable(enabled = enabled && !loading, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (style == EmberButtonStyle.Text) 12.dp else 20.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading && !isEink) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = content)
            Spacer(Modifier.width(10.dp))
        } else if (icon != null) {
            Icon(imageVector = icon, contentDescription = null, tint = content, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
        }
        Text(
            text = text,
            modifier = if (hatched) Modifier.background(colors.surface).padding(horizontal = 3.dp) else Modifier,
            style = Ember.type.label.copy(
                fontSize = 16.sp,
                fontWeight = if (isEink && !active && style == EmberButtonStyle.Text) FontWeight.Normal else FontWeight.Bold,
                // Colour alone cannot mark a link on e-ink (rule 7: highlight = underline).
                textDecoration = if (isEink && active && style == EmberButtonStyle.Text) TextDecoration.Underline else null,
            ),
            color = content,
            textAlign = TextAlign.Center,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

/** 1dp diagonal lines every 7dp, drawn under the content and clipped by the caller's shape. */
private fun Modifier.hatching(color: Color) = drawBehind {
    val step = 7.dp.toPx()
    var x = -size.height
    while (x < size.width) {
        drawLine(color, Offset(x, size.height), Offset(x + size.height, 0f), 1.dp.toPx())
        x += step
    }
}
