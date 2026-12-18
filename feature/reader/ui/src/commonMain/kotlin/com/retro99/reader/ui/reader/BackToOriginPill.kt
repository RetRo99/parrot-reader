package com.retro99.reader.ui.reader

import com.retro99.books.domain.BookLength
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.Ember
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.general_close
import resources.translations.reader_find_back
import resources.translations.reader_find_back_no_percent

/**
 * "↶ Back to where I was · 34%" — one shared pill for every temporary return origin:
 * in-book search results and chapter/bookmark jumps from the Contents sheet.
 * The percentage is the origin's [bookPercent] with the copy's [length]; without one the pill omits it.
 */
@Composable
internal fun BackToOriginPill(
    origin: PositionUiModel?,
    onClick: () -> Unit,
    onDismiss: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    length: BookLength? = null,
) {
    if (origin == null) return
    val colors = Ember.colors
    val eink = Ember.style.isEink
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .background(colors.surface, CircleShape)
            .clip(CircleShape)
            .border(BorderStroke(if (eink) 2.dp else 1.dp, colors.chipBorder), CircleShape),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(start = 16.dp, end = if (onDismiss != null) 4.dp else 16.dp),
        ) {
            BackToOriginContent(origin, length)
        }
        if (onDismiss != null) {
            IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.Close, stringResource(StringRes.general_close), tint = colors.ink, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
internal fun RowScope.BackToOriginContent(origin: PositionUiModel, length: BookLength?) {
    val colors = Ember.colors
    Icon(Icons.AutoMirrored.Filled.Undo, null, tint = colors.ink, modifier = Modifier.size(18.dp))
    Text(
        text = origin.totalProgression?.let { stringResource(StringRes.reader_find_back, bookPercent(it, length)) }
            ?: stringResource(StringRes.reader_find_back_no_percent),
        color = colors.ink,
        style = Ember.type.label,
        modifier = Modifier.padding(start = 8.dp),
    )
}
