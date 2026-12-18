package com.retro99.onboarding.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.clipFill
import com.retro99.onboarding.domain.StarterBook
import com.retro99.onboarding.domain.StepId
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.onboarding_step_book
import resources.translations.onboarding_step_done
import resources.translations.onboarding_step_look
import resources.translations.onboarding_step_plan
import resources.translations.onboarding_step_voice
import resources.translations.onboarding_step_welcome

@Composable
fun stepTitle(step: StepId): String = stringResource(
    when (step) {
        StepId.Welcome -> StringRes.onboarding_step_welcome
        StepId.Book -> StringRes.onboarding_step_book
        StepId.Voice -> StringRes.onboarding_step_voice
        StepId.Look -> StringRes.onboarding_step_look
        StepId.Plan -> StringRes.onboarding_step_plan
        else -> StringRes.onboarding_step_done
    },
)

/** The step's heading. Screen-reader focus moves here whenever the step changes (spec 12). */
@Composable
fun StepTitle(text: String, step: StepId, modifier: Modifier = Modifier, compact: Boolean = false) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(step) { runCatching { focus.requestFocus() } }
    Text(
        text,
        modifier = modifier.fillMaxWidth().focusRequester(focus).focusable().semantics { heading() },
        style = if (compact) Ember.type.screenTitle.copy(fontSize = 24.sp, lineHeight = 30.sp) else Ember.type.screenTitle,
        color = Ember.colors.ink,
    )
}

@Composable
fun BodyLine(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier, color = Ember.colors.ink2, style = Ember.type.meta.copy(fontSize = 15.sp, lineHeight = 22.sp))
}

/** Never smaller than 13sp, the e-ink floor. */
@Composable
fun SmallLabel(text: String, modifier: Modifier = Modifier, bold: Boolean = false) {
    Text(
        text, modifier = modifier, color = Ember.colors.ink2,
        style = Ember.type.meta.copy(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal),
    )
}

@Composable
fun Eyebrow(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), modifier = modifier, color = Ember.colors.accentText, style = Ember.type.eyebrow.copy(fontSize = 13.sp))
}

@Composable
fun OnboardingCard(modifier: Modifier = Modifier, padding: Dp = 16.dp, spacing: Dp = 8.dp, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier.fillMaxWidth().clip(shape).background(Ember.colors.surface, shape)
            .border(if (Ember.style.isEink) 2.dp else Ember.style.border, if (Ember.style.isEink) Ember.colors.line else Ember.colors.chipBorder, shape)
            .padding(padding),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) { content() }
}

/** A generated cover from the catalogue colours: the real art (`catalogue-cover-1..4`) is not in the repo. */
@Composable
fun StarterCover(book: StarterBook, width: Dp, modifier: Modifier = Modifier) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(4.dp)
    Box(
        modifier.size(width, width * 3 / 2).clipFill(colors.catalogueCovers[(book.coverIndex - 1).mod(colors.catalogueCovers.size)], shape)
            .border(if (Ember.style.isEink) 2.dp else 1.dp, colors.coverBorder, shape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            book.title.take(1), color = colors.catalogueCoverInk, textAlign = TextAlign.Center,
            style = Ember.type.cardTitle.copy(fontSize = (width.value * 0.45f).sp, lineHeight = (width.value * 0.55f).sp),
            modifier = Modifier.padding(2.dp),
        )
    }
}

/** The system font is larger than the default: steps drop their optional lines so each still fits one phone screen (G). */
@Composable
internal fun isLargeText(): Boolean = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.05f

/**
 * The smallest height of a card that shows a passage at large text: [fixedDp] of paddings and controls, [chromeDp] of text lines (at font
 * scale 1, grown with the font) and [lines] whole lines of the passage at [sizeSp] (line height 1.5). A screen too short for it scrolls
 * (QA-BUG-2874).
 */
@Composable
internal fun passageCardMin(fixedDp: Int, chromeDp: Int, sizeSp: Float, lines: Int = 3): androidx.compose.ui.unit.Dp = with(androidx.compose.ui.platform.LocalDensity.current) {
    fixedDp.dp + (chromeDp * fontScale).dp + (lines * sizeSp * 1.5f).sp.toDp()
}
