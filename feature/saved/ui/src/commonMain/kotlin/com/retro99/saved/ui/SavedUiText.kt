package com.retro99.saved.ui

import com.retro99.base.progressPercentOf
import com.retro99.base.formatClockTime
import androidx.compose.runtime.Composable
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

/** "41%" or "listening, 4:12:08". */
@Composable
fun SavedItem.whereText(): String? = audio?.let { position ->
    stringResource(StringRes.saved_meta_listening, formatClockTime(position.offsetMs))
} ?: location.totalProgression?.let { progression ->
    stringResource(StringRes.saved_meta_percent, progressPercentOf(progression))
}

/** "**Bookmark** · 41% · 2 weeks ago". */
@Composable
fun SavedItem.metaLine(now: Instant = Clock.System.now()): AnnotatedString {
    val kind = kindLabel()
    val rest = listOfNotNull(whereText(), agoText(createdAt, now))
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
fun SavedItem.accessibilityText(): String {
    val chapter = location.chapterTitle?.takeIf { title -> title.isNotBlank() }
        ?: stringResource(StringRes.saved_untitled_chapter)
    val text = displayText()
    val base = audio?.let { position ->
        stringResource(StringRes.saved_row_a11y_listening, kindLabel(), chapter, formatClockTime(position.offsetMs), text)
    } ?: stringResource(
        StringRes.saved_row_a11y,
        kindLabel(),
        chapter,
        progressPercentOf(location.totalProgression),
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
