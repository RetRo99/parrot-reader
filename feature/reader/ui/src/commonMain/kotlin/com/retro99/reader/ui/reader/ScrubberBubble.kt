package com.retro99.reader.ui.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.clipFill
import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.reader_scrub_audio_line
import resources.translations.reader_scrub_cancel
import resources.translations.reader_scrub_destination
import resources.translations.reader_scrub_go
import resources.translations.reader_scrub_hours_minutes
import resources.translations.reader_scrub_minutes
import resources.translations.reader_scrub_next_chapter
import resources.translations.reader_scrub_prev_chapter

/** What the scrubber needs to name a drag destination: the chapter index, and the audio length while read-aloud is on. */
internal data class ScrubDragInfo(val index: ScrubIndex, val audioTotalMs: Long? = null)

/** The words of the bubble: the destination and, with read-aloud, the "in / left" line. */
internal data class ScrubBubbleText(val destination: ScrubDestination, val audioLine: String?)

@Composable
private fun clockWords(ms: Long): String {
    val (h, m) = hoursAndMinutes(ms)
    return if (h > 0) stringResource(StringRes.reader_scrub_hours_minutes, h, m) else stringResource(StringRes.reader_scrub_minutes, m)
}

/** The text a held thumb at [progress] shows; the slider's state description reads it too. */
@Composable
internal fun scrubBubbleText(progress: Float, info: ScrubDragInfo): ScrubBubbleText {
    val destination = scrubDestination(progress, info.index)
    val times = audioTimes(progress, info.audioTotalMs)
    val line = times?.let { (elapsed, left) ->
        stringResource(StringRes.reader_scrub_audio_line, clockWords(elapsed), clockWords(left))
    }
    return ScrubBubbleText(destination, line)
}

/** "Chapter · part · N%": chapter and percent bold as the book and the app give them, the [caption] (the part, maybe cut) plain. */
internal fun ScrubDestination.annotated(captionColor: Color = Color.Unspecified, caption: String? = part): AnnotatedString = buildAnnotatedString {
    chapter?.let { withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(it) }; append(" · ") }
    caption?.let { withStyle(SpanStyle(color = captionColor)) { append(it) }; append(" · ") }
    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("$percent%") }
}

/** The plain words of the bubble, for a screen reader. */
internal fun ScrubBubbleText.spoken(): String = listOfNotNull(destination.annotated().text, audioLine).joinToString(". ")

/**
 * The bubble itself: a light card with the destination, an optional audio line and a caret [caretPx] from its left edge.
 * The chapter and the percent always show in full; only the part between them is cut, measured against the room left.
 */
@Composable
internal fun ScrubBubble(text: ScrubBubbleText, caretPx: Float, modifier: Modifier = Modifier) {
    val colors = Ember.colors
    val density = LocalDensity.current
    val shape = RoundedCornerShape(12.dp)
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontSize = 15.sp, color = colors.ink)
    BoxWithConstraints(modifier) {
        val inner = with(density) { (minOf(360.dp, maxWidth - 24.dp) - 24.dp).roundToPx() }
        val label = remember(text.destination, inner, labelStyle, colors.ink2, density) {
            val d = text.destination
            fun width(a: AnnotatedString) = measurer.measure(a, labelStyle, softWrap = false).size.width
            val fixed = width(d.annotated(caption = null))
            val separator = width(AnnotatedString(" · "))
            val caption = fitCaption(d.part, inner - fixed - separator) { width(AnnotatedString(it)) }
            d.annotated(colors.ink2, caption)
        }
        Column(Modifier.width(IntrinsicSize.Max).widthIn(max = minOf(360.dp, maxWidth - 24.dp)).noSessionReplay().testTag("scrub-bubble")) {
            Column(
                Modifier.fillMaxWidth().clipFill(colors.surface, shape).border(1.dp, colors.ink, shape).padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text(label, style = labelStyle, modifier = Modifier.testTag("scrub-bubble-label"))
                text.audioLine?.let {
                    Text(it, color = colors.ink, fontSize = 13.sp, maxLines = 1, modifier = Modifier.testTag("scrub-bubble-audio"))
                }
            }
            val half = with(density) { 7.dp.toPx() }
            Canvas(Modifier.size(14.dp, 9.dp).offset { IntOffset((caretPx - half).toInt(), -1) }) {
                val caret = Path().apply { moveTo(0f, 0f); lineTo(size.width / 2, size.height); lineTo(size.width, 0f) }
                drawPath(Path().apply { addPath(caret); close() }, colors.surface)
                drawPath(caret, colors.ink, style = Stroke(1.dp.toPx()))
            }
        }
    }
}

/**
 * The bubble above a held thumb, as a popup: the reading panel clips its children, so only a window-level layer can sit above it.
 * [thumbFraction] is the thumb's place on the slider (the thumb is 20dp and inset 10dp). The window clamp keeps it 12dp from either edge.
 */
@Composable
internal fun ScrubBubblePopup(text: ScrubBubbleText, thumbFraction: Float, alpha: Float, playerTop: () -> Float? = { null }) {
    var caretPx by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val playerTopNow by rememberUpdatedState(playerTop)
    val provider = remember(thumbFraction, density) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                val inset = with(density) { 10.dp.toPx() }
                val thumbX = anchorBounds.left + inset + thumbFraction * (anchorBounds.width - 2 * inset)
                val spot = bubbleSpot(thumbX, popupContentSize.width.toFloat(), windowSize.width.toFloat(), with(density) { 12.dp.toPx() })
                caretPx = spot.caret
                // The column is body plus an 8dp caret: its bottom (the tip) is 8dp above the player's card, the body 16dp.
                val y = bubbleTop(anchorBounds.top.toFloat(), playerTopNow(), popupContentSize.height.toFloat(), with(density) { 28.dp.toPx() }, with(density) { 8.dp.toPx() })
                return IntOffset(spot.left.toInt(), y.toInt())
            }
        }
    }
    Popup(popupPositionProvider = provider, properties = PopupProperties(focusable = false, clippingEnabled = false)) {
        ScrubBubble(text, caretPx, Modifier.alpha(alpha))
    }
}

/** The E-ink destination card: a still card with the place, one chapter back or on, and Go or Cancel. */
@Composable
internal fun EinkDestinationCard(
    text: ScrubBubbleText,
    canStepBack: Boolean,
    canStepOn: Boolean,
    onStep: (Int) -> Unit,
    onGo: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier.fillMaxWidth().testTag("scrub-destination-card").border(2.dp, colors.ink, shape).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(StringRes.reader_scrub_destination), color = colors.ink2, fontSize = 13.sp)
        Text(text.destination.annotated(), color = colors.ink, fontSize = 16.sp)
        text.audioLine?.let { Text(it, color = colors.ink, fontSize = 13.sp) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val prev = stringResource(StringRes.reader_scrub_prev_chapter)
            val next = stringResource(StringRes.reader_scrub_next_chapter)
            EmberButton("−", { onStep(-1) }, Modifier.testTag("scrub-minus").semantics { contentDescription = prev }, EmberButtonStyle.Outline, enabled = canStepBack, compact = true)
            EmberButton("+", { onStep(1) }, Modifier.testTag("scrub-plus").semantics { contentDescription = next }, EmberButtonStyle.Outline, enabled = canStepOn, compact = true)
            Box(Modifier.weight(1f))
            EmberButton(stringResource(StringRes.reader_scrub_cancel), onCancel, style = EmberButtonStyle.Text, compact = true)
            EmberButton(stringResource(StringRes.reader_scrub_go), onGo, Modifier.testTag("scrub-go"), compact = true)
        }
    }
}
