package com.retro99.base.ui.compose

import com.retro99.base.ui.replay.noSessionReplayInReader
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Material's [DropdownMenu]: a window of its own, so under the reader and the audiobook player it must be masked like
 * their sheets and dialogs are. Use this one wherever a menu can open from them.
 */
@Composable
fun EmberDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismissRequest, modifier = modifier.noSessionReplayInReader(), content = content)
}
