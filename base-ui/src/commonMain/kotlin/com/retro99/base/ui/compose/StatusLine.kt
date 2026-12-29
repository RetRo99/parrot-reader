package com.retro99.base.ui.compose

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.replay.noSessionReplay
import org.jetbrains.compose.resources.stringResource

@Composable
fun StatusText.resolve(): String =
    stringResource(res, *args.map { arg -> if (arg is StatusText) arg.resolve() else arg }.toTypedArray())

/**
 * One status, in words, under the thing it belongs to (app rule 5): an icon, the words, a thin
 * bar when there is progress, and the fix as a button. Never orange: a status is not "you, now"
 * (rule 4), so the icon is ink, `destructive` for a problem and `success` for a result; E-ink
 * has no colour, so a problem is told apart by weight.
 *
 * TalkBack reads the words once, as one item, and the bar is left out of it (a share is in the
 * words); a problem or a result is a polite live region, a running job is not (it would read
 * every tick). Each button is its own item, at least 48dp. [boxed] draws the line as a card, for
 * a status that sits alone on a screen (Home, the Library); inside a card or a list leave it off.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <A> StatusLine(
    spec: StatusLineSpec<A>,
    onAction: (A) -> Unit,
    modifier: Modifier = Modifier,
    boxed: Boolean = false,
    /** False when the caller's own node already reads the headline (a source row), so it is not read twice. */
    readHeadline: Boolean = true,
    /** The fix button's look; Soft is a tinted fill, Text a quiet action (Home's sign-in note). */
    fixStyle: EmberButtonStyle = EmberButtonStyle.Soft,
    /** The buttons at the end of the row, not under the words: a strip as wide as a web column (Saved's sign-in note). */
    inline: Boolean = false,
) {
    val colors = Ember.colors
    val style = Ember.style
    val eink = style.isEink
    val problem = spec.kind == StatusKind.Problem
    val spoken = spec.kind == StatusKind.Problem || spec.kind == StatusKind.Done
    val headline = spec.headline.resolve()
    val detail = spec.detail.map { part -> part.resolve() }.joinToString(" · ")
    // Compose on the web draws to a canvas, whose bridge carries no live region.
    LaunchedEffect(spec.kind, headline) { if (spoken) announceOnWeb(headline) }
    val tint: Color = when {
        eink -> colors.ink
        problem -> colors.destructive
        spec.kind == StatusKind.Done -> colors.success
        else -> colors.ink2
    }
    val shape = RoundedCornerShape(16.dp)
    val frame = if (boxed) {
        Modifier.fillMaxWidth()
            .clipFill(if (problem && !eink) colors.errorContainer else colors.surface, shape)
            .border(if (eink) 2.dp else style.border, colors.line, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    } else {
        Modifier.fillMaxWidth()
    }
    val buttons: @Composable () -> Unit = {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            spec.fix?.let { button -> StatusLineButton(button, fixStyle, onAction) }
            spec.second?.let { button -> StatusLineButton(button, EmberButtonStyle.Outline, onAction) }
        }
    }
    Row(modifier.then(frame), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = if (inline) Alignment.CenterVertically else Alignment.Top) {
        Icon(spec.icon, contentDescription = null, tint = tint, modifier = Modifier.padding(top = 1.dp).size(20.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(
                if (readHeadline) Modifier.semantics(mergeDescendants = true) { if (spoken) liveRegion = LiveRegionMode.Polite }
                else Modifier.noSessionReplay().clearAndSetSemantics {},
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(headline, style = Ember.type.label.copy(fontSize = 15.sp), color = colors.ink)
                if (detail.isNotBlank()) {
                    Text(
                        detail,
                        style = Ember.type.meta.copy(fontWeight = if (problem && eink) FontWeight.Bold else FontWeight.Normal),
                        color = if (problem) colors.destructive.takeUnless { eink } ?: colors.ink else colors.ink2,
                    )
                }
                if (spec.bar != StatusBar.None) {
                    // The share is in the words; a second reading of the bar would be noise.
                    Box(Modifier.padding(top = 2.dp).noSessionReplay().clearAndSetSemantics {}) {
                        EmberProgress(
                            progress = (spec.bar as? StatusBar.Fraction)?.value ?: 0f,
                            height = style.progressHeightSmall,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            if (!inline && (spec.fix != null || spec.second != null)) buttons()
        }
        if (inline && (spec.fix != null || spec.second != null)) buttons()
    }
}

@Composable
private fun <A> StatusLineButton(button: StatusButton<A>, style: EmberButtonStyle, onAction: (A) -> Unit) {
    val description = button.description?.resolve()
    EmberButton(
        text = button.label.resolve(),
        onClick = { onAction(button.action) },
        style = style,
        destructive = button.destructive,
        compact = true,
        modifier = Modifier.heightIn(min = 48.dp)
            .then(if (description == null) Modifier else Modifier.semantics { contentDescription = description }),
    )
}
