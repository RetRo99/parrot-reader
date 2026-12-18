package com.retro99.base.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The design system's message box, shown under the thing it belongs to. An error box
 * ([isError]) sits on `errorContainer` with `destructive` text: [title] says what happened,
 * [message] adds detail, and [content] below them is the fix as an [EmberButton] (or more
 * detail). A note box (not an error) sits on `surface` in `ink`. E-ink draws both white with
 * a 2dp outline.
 */
@Composable
fun EmberMessageBox(
    message: String,
    modifier: Modifier = Modifier,
    title: String? = null,
    isError: Boolean = false,
    content: (@Composable () -> Unit)? = null,
) {
    val colors = Ember.colors
    val isEink = Ember.style.isEink
    val shape = RoundedCornerShape(16.dp)
    val ink = if (isError) colors.destructive else colors.ink
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clipFill(if (isError) colors.errorContainer else colors.surface, shape)
            .then(if (isEink) Modifier.border(2.dp, colors.line, shape) else Modifier)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            // An error box appears without a screen change: TalkBack reads it when it shows.
            .then(if (isError) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier),
    ) {
        if (title != null) {
            Text(
                text = title,
                style = Ember.type.label.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
                color = ink,
            )
            Spacer(Modifier.height(2.dp))
        }
        Text(
            text = message,
            style = Ember.type.meta.copy(
                fontSize = 15.sp,
                lineHeight = 21.sp,
                // E-ink has no red: an error is told apart by weight.
                fontWeight = if (isError && isEink) FontWeight.Bold else FontWeight.Normal,
            ),
            color = ink,
        )
        content?.invoke()
    }
}
