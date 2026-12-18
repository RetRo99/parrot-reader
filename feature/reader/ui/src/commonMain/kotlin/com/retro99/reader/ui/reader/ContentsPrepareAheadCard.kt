package com.retro99.reader.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.reader_contents_prepare_ahead
import resources.translations.reader_contents_prepare_next
import resources.translations.reader_contents_prepare_next_a11y
import com.retro99.base.ui.compose.clipFill

/**
 * The `prep-chaptersQueue` card at the top of Contents: "Get the next chapters ready ahead."
 * and a tonal "Prepare next 3".
 *
 * The design hides it "when none are left or the book uses recorded narration", and
 * [chooseNextChaptersToPrepare] is what decides that: [hrefs] is what pressing the button
 * would queue, and an empty list means there is nothing for the button to do, so the card
 * is not drawn at all. The label names that same count, so the button cannot promise three
 * chapters and queue two.
 */
@Composable
internal fun ContentsPrepareAheadCard(
    hrefs: List<String>,
    isEink: Boolean,
    onPrepare: (List<String>) -> Unit,
) {
    if (hrefs.isEmpty()) return
    val colors = Ember.colors
    val shape = RoundedCornerShape(16.dp)
    val label = stringResource(StringRes.reader_contents_prepare_next, hrefs.size)
    val description = stringResource(StringRes.reader_contents_prepare_next_a11y, hrefs.size)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .clipFill(colors.surface, shape)
            // The tonal button already sits on `navActive`, so the card keeps the plain
            // surface and takes an edge instead: on the board the card has one, and a
            // tinted card under a tinted button loses the button.
            .border(if (isEink) 2.dp else 1.dp, if (isEink) colors.ink else colors.line, shape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(
            stringResource(StringRes.reader_contents_prepare_ahead),
            color = colors.ink,
            fontSize = 15.sp,
        )
        Row(
            Modifier.fillMaxWidth().padding(top = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Tonal, as the design has it; EmberButton outlines it on e-ink instead of tinting.
            EmberButton(
                text = label,
                onClick = { onPrepare(hrefs) },
                modifier = Modifier.semantics { contentDescription = description },
                style = EmberButtonStyle.Soft,
                compact = true,
            )
        }
    }
}
