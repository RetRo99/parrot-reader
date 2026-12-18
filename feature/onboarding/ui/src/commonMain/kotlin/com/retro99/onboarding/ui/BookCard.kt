package com.retro99.onboarding.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Stable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberCover
import com.retro99.base.ui.compose.clipFill
import com.retro99.onboarding.domain.OnboardingState
import com.retro99.onboarding.domain.OwnBook
import com.retro99.onboarding.domain.StarterBook
import com.retro99.onboarding.domain.StarterBooks
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.onboarding_book_preview_preparing
import resources.translations.onboarding_book_preview_preparing_detail
import resources.translations.onboarding_book_preview_unavailable
import resources.translations.onboarding_book_preview_unavailable_detail
import kotlin.math.ceil

/**
 * What the book card shows (own-book-r1): one model for step 2 and step 5, for Frankenstein and for a book the person added, so both steps
 * draw the same card. [sentences] are the book's first lines when [text] is [PreviewText.Lines].
 */
internal data class BookCardModel(
    val title: String,
    val byline: String?,
    val details: String?,
    val section: String?,
    val starter: StarterBook?,
    val coverUrl: String?,
    val text: PreviewText,
    val sentences: List<String> = emptyList(),
)

/** The card for the chosen book: the added file when there is one (or one still being added: [pending]), else the free classic. */
internal fun bookCardModel(state: OnboardingState, own: OwnBook?, preview: OwnBookPreview?, pending: OwnBook? = null): BookCardModel {
    val book = own ?: pending
    if (book == null) {
        val classic = StarterBooks.of(state.variant)
        return BookCardModel(classic.title, classic.author, null, classic.where, classic, null, PreviewText.Lines(classic.where, classic.text.joinToString(" ")), classic.text)
    }
    val text = if (own == null) PreviewText.Preparing else preview?.text ?: PreviewText.None
    return BookCardModel(
        book.title, preview?.author, ownBookMeta(book), (text as? PreviewText.Lines)?.section, null, preview?.coverUrl, text,
        (text as? PreviewText.Lines)?.let { listOf(it.text) }.orEmpty(),
    )
}

/**
 * The book as a page of the reader: cover (the book's own, or a tile with its first letter), the whole title wrapped over lines, who wrote
 * it, a quiet format line, then the book's first lines, a note that there are none to show, or that they are being read. With [fills] the
 * card takes the height it is given and the lines scroll inside it, always ending on a whole line; otherwise it is as tall as its content.
 * [footer] sits under a hairline (step 5's Listen).
 */
@Composable
internal fun BookCard(
    model: BookCardModel, modifier: Modifier = Modifier, fills: Boolean = false, sizeSp: Int = 17, highlighted: Int? = null, coverWidth: androidx.compose.ui.unit.Dp = 60.dp,
    chrome: CardChrome? = null, footer: (@Composable () -> Unit)? = null,
) {
    val colors = Ember.colors
    val eink = Ember.style.isEink
    val shape = RoundedCornerShape(20.dp)
    val ink = colors.welcomePageInk
    val small = isLargeText()
    // A short window gives way here first (QA-BUG-2923): the card's own paddings shrink so the step keeps three whole lines on one screen.
    val tight = isShortScreen()
    var cardHeight by remember { mutableIntStateOf(0) }
    var linesHeight by remember { mutableIntStateOf(0) }
    if (chrome != null && cardHeight > 0 && linesHeight > 0) SideEffect { chrome.px = cardHeight - linesHeight }
    Column(
        modifier.fillMaxWidth().onSizeChanged { cardHeight = it.height }.clip(shape).background(colors.welcomePage, shape)
            .border(if (eink) 2.dp else Ember.style.border, if (eink) colors.line else colors.chipBorder, shape).testTag("book-card"),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = if (tight) 8.dp else 12.dp, bottom = if (tight) 4.dp else 6.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            BookCardCover(model, if (small) minOf(48.dp, coverWidth) else coverWidth)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(model.title, color = ink, style = Ember.type.bookTitle, modifier = Modifier.testTag("book-card-title"))
                model.byline?.let { Text(it, color = ink, style = Ember.type.author.copy(fontSize = 14.sp), modifier = Modifier.testTag("book-card-byline")) }
                model.details?.let { Text(it, color = ink, style = Ember.type.meta.copy(fontSize = 13.sp, lineHeight = 17.sp), modifier = Modifier.testTag("book-card-details")) }
            }
        }
        when (val text = model.text) {
            PreviewText.None -> {}
            PreviewText.Preparing -> Note(StringRes.onboarding_book_preview_preparing, StringRes.onboarding_book_preview_preparing_detail)
            PreviewText.Unavailable -> Note(StringRes.onboarding_book_preview_unavailable, StringRes.onboarding_book_preview_unavailable_detail)
            is PreviewText.Lines -> {
                Hairline()
                model.section?.let { Text(it, color = ink, style = Ember.type.meta.copy(fontSize = 13.sp), modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = if (tight) 4.dp else 6.dp, bottom = if (tight) 0.dp else 2.dp).testTag("book-card-section")) }
                val sentences = model.sentences.ifEmpty { listOf(text.text) }
                // Filling: the box takes what the card has left, the lines end on a whole line inside it, and the footer stays at the card's bottom.
                if (fills) Box(Modifier.weight(1f).onSizeChanged { linesHeight = it.height }) { Excerpt(sentences, highlighted, sizeSp, true, Modifier, chrome) }
                else Excerpt(sentences, highlighted, sizeSp, false, Modifier)
                if (model.starter == null) Spacer(Modifier.height(OWN_BOOK_LINES_BOTTOM_GAP)) // an added book's last line never sits on the card's border or its hairline
            }
        }
        if (footer != null) {
            Hairline()
            footer()
        }
    }
}

@Composable
private fun BookCardCover(model: BookCardModel, width: androidx.compose.ui.unit.Dp) {
    val colors = Ember.colors
    val modifier = Modifier.testTag("book-card-cover")
    if (model.starter != null) {
        StarterCover(model.starter, width, modifier)
        return
    }
    EmberCover(
        data = model.coverUrl, cacheKey = model.coverUrl, contentDescription = null, modifier = modifier.size(width, width * 3 / 2),
        fallback = {
            Box(Modifier.matchParentSize().clipFill(colors.catalogueCovers.first(), RoundedCornerShape(4.dp)), contentAlignment = Alignment.Center) {
                Text(coverInitial(model.title), color = colors.catalogueCoverInk, style = Ember.type.cardTitle.copy(fontSize = (width.value * 0.45f).sp), modifier = Modifier.testTag("book-card-initial"))
            }
        },
    )
}

@Composable
private fun Hairline() {
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(Ember.style.border.coerceAtLeast(1.dp)).background(Ember.colors.welcomePageInk.copy(alpha = 0.22f)))
}

/**
 * What a card keeps besides its lines, in px: its height less that of the box its lines have (the head with a long title, the hairlines, the
 * footer). A step asks for [BOOK_CARD_MIN_LINES] whole lines on top of it, whatever the title is (QA-BUG-2920); -1 until the card is measured.
 */
@Stable
internal class CardChrome {
    var px by mutableIntStateOf(-1)

    /** The height of the first [BOOK_CARD_MIN_LINES] lines of the passage as the text laid them out; -1 until it was measured. */
    var linesPx by mutableIntStateOf(-1)
}

/** The fewest whole lines a book card shows: when the step has not the room, the step scrolls. */
internal const val BOOK_CARD_MIN_LINES = 3

/** The smallest height of a filling card: its [CardChrome] and [BOOK_CARD_MIN_LINES] whole lines; [estimate] until the card has been measured. */
@Composable
internal fun CardChrome.minHeight(estimate: androidx.compose.ui.unit.Dp): androidx.compose.ui.unit.Dp = with(LocalDensity.current) {
    if (px < 0 || linesPx < 0) estimate else (px + linesPx).toDp()
}

/** What an added book's card keeps free under its last line; the book step sizes its card's minimum with it. */
internal val OWN_BOOK_LINES_BOTTOM_GAP = 12.dp

/** The status of a text block that is not lines: a bold line and what to expect. */
@Composable
private fun Note(title: org.jetbrains.compose.resources.StringResource, detail: org.jetbrains.compose.resources.StringResource) {
    val ink = Ember.colors.welcomePageInk
    Column(
        Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 14.dp).semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(stringResource(title), color = ink, style = Ember.type.meta.copy(fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), modifier = Modifier.testTag("book-card-status"))
        Text(stringResource(detail), color = ink, style = Ember.type.meta.copy(fontSize = 13.sp, lineHeight = 17.sp))
    }
}

/**
 * The first lines in a viewport whose height is a whole number of lines: a card that is too short for all of them ends on a line, never
 * cuts one through (the owner's phone, 2026-11-30). The sentence being read ([highlighted]) is brought into view. The whole passage is
 * measured once here (see [planExcerpt]), keyed on its text, its style, the font scale and its width, before the first frame is laid out.
 */
@Composable
private fun Excerpt(sentences: List<String>, highlighted: Int?, sizeSp: Int, scrolls: Boolean, modifier: Modifier, chrome: CardChrome? = null) {
    val scroll = rememberScrollState()
    LaunchedEffect(highlighted) {
        val h = highlighted ?: return@LaunchedEffect
        scroll.animateScrollTo(if (h == 0) 0 else scroll.maxValue)
    }
    val text = passageText(sentences, highlighted)
    // The style Text itself resolves for the passage, so the measurement is the layout the text will have.
    val style = passageStyle(sizeSp)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val limit = constraints.maxHeight.takeIf { constraints.hasBoundedHeight }
        val width = (constraints.maxWidth - with(density) { (EXCERPT_SIDE * 2).roundToPx() }).coerceAtLeast(0)
        val layout = remember(text, style, density, width) { measurer.measure(text, style, constraints = Constraints(maxWidth = width), density = density) }
        val plan = remember(layout, limit) { planExcerpt(layout, limit) }
        if (chrome != null) SideEffect { chrome.linesPx = ceil(layout.getLineBottom((minOf(BOOK_CARD_MIN_LINES, layout.lineCount) - 1).coerceAtLeast(0))).toInt() }
        // A passage that is being read is whole (it scrolls to the sentence); an idle one that is cut ends its last whole line, with an ellipsis when that stops inside a sentence.
        val cut = plan.lines.takeIf { highlighted == null }
        // One node carries the tag, the clipping and the scroll, so a test (and a screen reader) finds the viewport that scrolls.
        Box(
            Modifier.fillMaxWidth().layout { measurable, c ->
                val p = measurable.measure(c.copy(minHeight = 0, maxHeight = plan.height ?: c.maxHeight))
                layout(p.width, p.height) { p.place(0, 0) }
            }.testTag("book-card-viewport").clipToBounds().then(if (scrolls) Modifier.verticalScroll(scroll) else Modifier),
        ) {
            Box(Modifier.padding(horizontal = EXCERPT_SIDE)) {
                SamplePassage(
                    sentences, highlighted, sizeSp, ink = Ember.colors.welcomePageInk, textTag = "book-card-excerpt",
                    maxLines = cut ?: Int.MAX_VALUE, overflow = if (cut != null && plan.ellipsis) TextOverflow.Ellipsis else TextOverflow.Clip,
                )
            }
        }
    }
}

private val EXCERPT_SIDE = 16.dp

/** What the card does with a measured passage: [lines] it can show when that is fewer than all of them, the [height] of the whole lines it shows, and whether the last one ends with an ellipsis. */
internal class ExcerptPlan(val lines: Int?, val height: Int?, val ellipsis: Boolean)

/** The plan for [layout], the whole passage laid out, in [limit] px of height (null: no limit, so all of it). */
internal fun planExcerpt(layout: TextLayoutResult, limit: Int?): ExcerptPlan {
    if (limit == null) return ExcerptPlan(null, null, false)
    val lines = visibleLines(layout, limit)
    val ellipsis = lines != null && endsMidSentence(layout.layoutInput.text.text, layout.getLineEnd(lines - 1, visibleEnd = true))
    return ExcerptPlan(lines, wholeLinesHeight(layout, limit), ellipsis)
}

/** How many lines of [layout] end within [limit] when that is fewer than all of them, else null. */
internal fun visibleLines(layout: TextLayoutResult, limit: Int): Int? {
    val n = (0 until layout.lineCount).count { ceil(layout.getLineBottom(it)).toInt() <= limit }
    return n.takeIf { it in 1 until layout.lineCount }
}

/** The tallest height within [limit] that ends on a line of [layout]. */
internal fun wholeLinesHeight(layout: TextLayoutResult, limit: Int): Int {
    var best = -1
    for (line in 0 until layout.lineCount) {
        val bottom = ceil(layout.getLineBottom(line)).toInt()
        if (bottom <= limit) best = bottom else break
    }
    return if (best < 0) limit else best
}

/** Whether the text shown up to [end] stops inside a sentence: its last mark is not a full stop, ! or ? (with closing quotes after it). */
internal fun endsMidSentence(text: String, end: Int): Boolean {
    val shown = text.substring(0, end.coerceIn(0, text.length)).trimEnd()
    val last = shown.trimEnd('"', '\'', ')', '”', '’').lastOrNull() ?: return false
    return last !in ".!?…"
}
