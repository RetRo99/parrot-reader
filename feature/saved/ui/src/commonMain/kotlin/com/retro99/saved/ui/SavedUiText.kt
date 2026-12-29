package com.retro99.saved.ui

import com.retro99.books.domain.BookFinish
import com.retro99.books.domain.BookLength
import com.retro99.base.text.indexOfChapterHref
import kotlin.math.ceil
import com.retro99.base.formatClockTime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import com.retro99.base.text.collapseWhitespace
import com.retro99.base.text.containsSearch
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.relativeTimeText
import com.retro99.base.ui.compose.EmberHighlightColor
import com.retro99.base.ui.compose.EmberHighlights
import com.retro99.saved.domain.SavedItemsExport
import com.retro99.saved.domain.model.HighlightColor
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.domain.model.SavedItemType
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.saved_color_amber
import resources.translations.saved_color_rose
import resources.translations.saved_color_sage
import resources.translations.saved_color_sky
import resources.translations.saved_kind_bookmark
import resources.translations.saved_kind_highlight
import resources.translations.saved_kind_word
import resources.translations.home_tab_saved
import resources.translations.saved_meta_listening
import resources.translations.saved_meta_percent
import resources.translations.saved_note_label
import resources.translations.saved_row_a11y
import resources.translations.saved_row_a11y_word
import resources.translations.saved_row_a11y_unavailable
import resources.translations.saved_row_a11y_listening
import resources.translations.saved_row_a11y_note
import resources.translations.saved_untitled_chapter
import resources.translations.saved_export_tags_label
import resources.translations.saved_tags_line_a11y
import kotlin.time.Clock
import kotlin.time.Instant

fun EmberHighlights.of(color: HighlightColor): EmberHighlightColor = when (color) {
    HighlightColor.Amber -> amber
    HighlightColor.Rose -> rose
    HighlightColor.Sage -> sage
    HighlightColor.Sky -> sky
}

/** The edge bar of a row: the accent for bookmarks, the highlight's own colour otherwise. */
@Composable
fun SavedItem.barColor(): Color = when {
    Ember.style.isEink -> Ember.colors.ink
    type != SavedItemType.Highlight -> Ember.colors.accent
    else -> Ember.colors.highlights.of(color ?: HighlightColor.Default).bar
}

@Composable
fun HighlightColor.label(): String = stringResource(
    when (this) {
        HighlightColor.Amber -> StringRes.saved_color_amber
        HighlightColor.Rose -> StringRes.saved_color_rose
        HighlightColor.Sage -> StringRes.saved_color_sage
        HighlightColor.Sky -> StringRes.saved_color_sky
    },
)

@Composable
fun SavedItem.kindLabel(): String = stringResource(
    when (type) { SavedItemType.Highlight -> StringRes.saved_kind_highlight; SavedItemType.Bookmark -> StringRes.saved_kind_bookmark; SavedItemType.Word -> StringRes.saved_kind_word },
)

@Composable
private fun SavedItem.shownProgression(entries: List<Pair<String, Long>>?): Double? {
    if (type != SavedItemType.Word) return displayProgression(entries)
    val window = LocalWindowInfo.current.containerSize
    savedPagePercentages.changes.collectAsState().value
    SideEffect { savedPagePercentages.window(window.width, window.height) }
    return if (savedPagePercentages.matchesWindow(window.width, window.height)) savedPagePercentages.get(this) else null
}

/** "41%" or "listening, 4:12:08". */
@Composable
fun SavedItem.whereText(length: BookLength? = null, entries: List<Pair<String, Long>>? = null): String? = audio?.let { position ->
    stringResource(StringRes.saved_meta_listening, formatClockTime(position.offsetMs))
} ?: shownProgression(entries)?.let { progression ->
    stringResource(StringRes.saved_meta_percent, savedPercent(progression, length))
}

/** "**Bookmark** · 41% · 2 weeks ago". */
@Composable
fun SavedItem.metaLine(now: Instant = Clock.System.now(), length: BookLength? = null, entries: List<Pair<String, Long>>? = null): AnnotatedString {
    val kind = kindLabel()
    val rest = listOfNotNull(whereText(length, entries), agoText(createdAt, now))
    return buildAnnotatedString {
        withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = Ember.colors.ink)) { append(kind) }
        rest.forEach { part ->
            append(" · ")
            append(part)
        }
    }
}

/** What a screen reader says for a row: "Highlight, chapter 8, 62 percent: <quote>. Note: <note>". */
@Composable
fun SavedItem.accessibilityText(length: BookLength? = null, entries: List<Pair<String, Long>>? = null): String {
    val chapter = location.chapterTitle?.takeIf { title -> title.isNotBlank() }
        ?: stringResource(StringRes.saved_untitled_chapter)
    val text = displayText()
    val progression = shownProgression(entries)
    val base = audio?.let { position ->
        stringResource(StringRes.saved_row_a11y_listening, kindLabel(), chapter, formatClockTime(position.offsetMs), text)
    } ?: if (type == SavedItemType.Word && progression == null) {
        stringResource(StringRes.saved_row_a11y_unavailable, kindLabel(), chapter, text)
    } else if (type == SavedItemType.Word) {
        stringResource(StringRes.saved_row_a11y_word, kindLabel(), chapter, savedPercent(progression, length), text)
    } else stringResource(
        StringRes.saved_row_a11y,
        kindLabel(),
        chapter,
        savedPercent(progression, length),
        text,
    )
    val withNote = if (hasNote) stringResource(StringRes.saved_row_a11y_note, base, note!!.trim()) else base
    return if (tags.isEmpty()) withNote else withNote + ". " + stringResource(StringRes.saved_tags_line_a11y, tags.joinToString(", "))
}

/** The sentence or quote; a migrated bookmark shows its chapter until its sentence is known. */
@Composable
fun SavedItem.displayText(): String = word?.let { "${it.headword} — ${it.gloss}" } ?: text?.collapseWhitespace()
    ?: location.chapterTitle?.takeIf { title -> title.isNotBlank() }
    ?: stringResource(StringRes.saved_untitled_chapter)

/** Whether the item's text, word, note or chapter holds [query]; a blank query matches every item. */
fun SavedItem.matchesQuery(query: String): Boolean = query.isBlank() ||
    text.containsSearch(query) || word?.headword.containsSearch(query) || word?.gloss.containsSearch(query) ||
    note.containsSearch(query) || location.chapterTitle.containsSearch(query)

/** "just now", "5 min ago", "yesterday", "3 days ago", "on Oct 14": the app's one rule. */
@Composable
fun agoText(then: Instant, now: Instant = Clock.System.now()): String =
    relativeTimeText(then.toEpochMilliseconds(), now.toEpochMilliseconds())

@Composable
fun savedExportLabels(): SavedItemsExport.Labels = SavedItemsExport.Labels(
    bookmark = stringResource(StringRes.saved_kind_bookmark),
    highlight = stringResource(StringRes.saved_kind_highlight),
    note = stringResource(StringRes.saved_note_label),
    listeningFormat = stringResource(StringRes.saved_meta_listening, "%s"),
    untitledChapter = stringResource(StringRes.saved_untitled_chapter),
    word = stringResource(StringRes.saved_kind_word),
    allBooks = stringResource(StringRes.home_tab_saved),
    tags = stringResource(StringRes.saved_export_tags_label),
)

internal fun savedPercent(progression: Double?, length: BookLength?): Int = BookFinish.shownPercent(progression, length)

internal fun savedReadiumProgression(href: String, progression: Double?, total: Double?, entries: List<Pair<String, Long>>?): Double? {
    if (total == null || entries == null || entries.size <= 1 || progression == null || !progression.isFinite() || progression !in 0.0..1.0) return total
    val index = entries.map { it.first }.indexOfChapterHref(href)
    if (index < 0 || entries.any { it.second < 0 }) return total
    val counts = entries.map { (_, size) -> (size / 1024 + if (size % 1024 == 0L) 0 else 1).coerceAtLeast(1) }
    val positions = counts.sum().takeIf { it > 0 } ?: return total
    val start = counts.take(index).sum()
    return (start + ceil(progression * (counts[index] - 1)).toLong()).toDouble() / positions
}

private fun SavedItem.displayProgression(entries: List<Pair<String, Long>>?): Double? =
    if (!usesReadiumPositionProgression() || location.position != null) location.totalProgression
    else savedReadiumProgression(location.href, location.progression, location.totalProgression, entries)

/** Reconstructs EPUB entry lengths from the navigator's position starts and count. */
fun savedPositionEntries(order: List<String>, starts: List<Double>, count: Int?): List<Pair<String, Long>>? {
    if (count == null || count <= 0 || order.size != starts.size || order.isEmpty() ||
        starts.any { !it.isFinite() || it !in 0.0..1.0 }) return null
    val offsets = starts.map { kotlin.math.round(it * count).toInt() } + count
    if (offsets.first() != 0 || offsets.zipWithNext().any { (a, b) -> b <= a }) return null
    return order.indices.map { index -> order[index] to (offsets[index + 1] - offsets[index]).toLong() * 1024 }
}
