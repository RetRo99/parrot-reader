package com.retro99.base.ui.compose

import com.retro99.base.ui.replay.noSessionReplayInReader
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.delay

/**
 * Icon button that always shows a tooltip and carries an accessibility label.
 * Use this instead of bare [IconButton] so icon-only actions are self-explanatory.
 * Long-press, or resting the mouse on it, shows an `ink` bubble with `bg` text and 10dp
 * corners; the bubble appears without animation, as e-ink requires.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TooltipIconButton(
    tooltip: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onSurface,
) {
    var shown by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        EmberTooltip(tooltip) {
            Box(
                modifier = Modifier
                    .size(if (Ember.dense) 40.dp else 48.dp)
                    .emberFocusRing(CircleShape)
                    .combinedClickable(
                        role = Role.Button,
                        onClick = {
                            shown = false
                            onClick()
                        },
                        onLongClick = { shown = true },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = tooltip,
                    tint = tint,
                )
            }
        }
        if (shown) {
            Popup(
                popupPositionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
                onDismissRequest = { shown = false },
                properties = PopupProperties(focusable = true),
            ) {
                TooltipBubble(tooltip)
            }
        }
    }
}

/**
 * Shows [label] in a tooltip bubble while a mouse rests on [content] (web, or a mouse on a
 * tablet); touch never triggers it. Wrap icon-only buttons in it, with the same label the
 * button gives the screen reader.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmberTooltip(label: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    var hovered by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(hovered) {
        if (hovered) delay(500)
        shown = hovered
    }
    Box(
        modifier = modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    when (event.type) {
                        PointerEventType.Enter -> hovered = event.changes.any { it.type == PointerType.Mouse }
                        PointerEventType.Exit, PointerEventType.Press -> hovered = false
                    }
                }
            }
        },
        propagateMinConstraints = true,
    ) {
        content()
        if (shown) {
            Popup(
                popupPositionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
                onDismissRequest = { hovered = false },
            ) {
                TooltipBubble(label)
            }
        }
    }
}

@Composable
private fun TooltipBubble(tooltip: String) {
    Surface(
        modifier = Modifier.noSessionReplayInReader(),
        shape = RoundedCornerShape(10.dp),
        color = Ember.colors.ink,
    ) {
        Text(
            text = tooltip,
            style = Ember.type.meta,
            color = Ember.colors.bg,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}
