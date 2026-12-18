package com.retro99.saved.ui.selection

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.clipFill
import com.retro99.base.ui.compose.emberFocusRing
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.*

@Composable
fun selectionShortcutLabel(action: SelectionShortcut): String = stringResource(when (action) {
    SelectionShortcut.Highlight -> StringRes.saved_select_highlight
    SelectionShortcut.Copy -> StringRes.saved_copy
    SelectionShortcut.LookUp -> StringRes.saved_select_look_up
    SelectionShortcut.Listen -> StringRes.reader_overlay_listen
    SelectionShortcut.Note -> StringRes.saved_select_note
    SelectionShortcut.Search -> StringRes.saved_search
    SelectionShortcut.Share -> StringRes.saved_share
    SelectionShortcut.QuoteCard -> StringRes.saved_quote_card
    SelectionShortcut.Translate -> StringRes.lookup_translate
    SelectionShortcut.TranslateSentence -> StringRes.langmode_sentence_button
    SelectionShortcut.ThisIs -> StringRes.cast_this_is
    SelectionShortcut.Ask -> StringRes.ask_selection_button
    SelectionShortcut.FixPronunciation -> StringRes.pronunciation_fix
    SelectionShortcut.SaveWord -> StringRes.dictionary_save_word
})

@Composable
internal fun selectionShortcutHint(action: SelectionShortcut, capabilities: SelectionMenuCapabilities, translationPreview: Boolean): String? = when {
    action == SelectionShortcut.ThisIs && !capabilities.offers(action) -> stringResource(StringRes.selection_menu_cast_unavailable)
    !capabilities.offers(action, translationPreview) -> stringResource(StringRes.selection_menu_shortcut_unavailable)
    action == SelectionShortcut.Translate && !translationPreview -> stringResource(StringRes.selection_menu_external_translation)
    action == SelectionShortcut.LookUp -> stringResource(StringRes.selection_menu_lookup_matches)
    action == SelectionShortcut.SaveWord -> stringResource(StringRes.selection_menu_words_only)
    else -> null
}

/** The live reader and its editing sample lay out exactly the same shortcuts, including More. */
@Composable
fun SelectionMenuRow(
    actions: List<SelectionShortcut>,
    fullEntry: Boolean,
    onShortcut: (SelectionShortcut) -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val labels = actions.map {
        if (fullEntry && it == SelectionShortcut.LookUp) stringResource(StringRes.selection_menu_full_entry)
        else selectionShortcutLabel(it)
    } + stringResource(StringRes.reader_overflow_more)
    val colors = Ember.colors
    val style = LocalTextStyle.current.copy(fontWeight = FontWeight.Bold, fontSize = 14.sp, textAlign = TextAlign.Center)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val shape = RoundedCornerShape(14.dp)
    val compact = actions.size <= 2
    val horizontalPadding = if (compact) 8.dp else 2.dp
    BoxWithConstraints(if (compact) modifier else modifier.fillMaxWidth()) {
        val widthPx = constraints.maxWidth
        val widths = remember(labels, style, measurer, density, horizontalPadding) {
            val padding = with(density) { (horizontalPadding * 2).roundToPx() }
            val minTarget = with(density) { 48.dp.roundToPx() }
            labels.map { label ->
                (measurer.measure(AnnotatedString(label), style, softWrap = false).size.width + padding).coerceAtLeast(minTarget)
            }
        }
        val rows = remember(widthPx, widths, density, compact) {
            val gap = with(density) { 4.dp.roundToPx() }
            // Equal buttons on each line. A long translated label can take its own line without
            // forcing the short labels after it into a column.
            buildList<IntRange> {
                var first = 0
                while (first < widths.size) {
                    var last = first
                    var widest = widths[first]
                    var sum = widest
                    while (last + 1 < widths.size) {
                        val count = last + 2 - first
                        val nextWidth = maxOf(widest, widths[last + 1])
                        val nextSum = sum + widths[last + 1]
                        val rowWidth = if (compact) nextSum else nextWidth * count
                        if (rowWidth + gap * (count - 1) > widthPx) break
                        widest = nextWidth
                        sum = nextSum
                        last++
                    }
                    add(first..last)
                    first = last + 1
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            rows.forEach { buttons ->
                Row(if (compact) Modifier else Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    buttons.forEach { index ->
                        val more = index == actions.size
                        val width = if (compact) {
                            Modifier.width(with(density) { widths[index].coerceAtMost(widthPx).toDp() })
                        } else Modifier.weight(1f)
                        Box(
                            width.heightIn(min = 48.dp).emberFocusRing(shape)
                                .clipFill(if (more) colors.navActive else colors.bg, shape)
                                .then(if (Ember.style.isEink) Modifier.border(2.dp, colors.ink, shape) else Modifier)
                                .clickable(role = Role.Button) { if (more) onMore() else onShortcut(actions[index]) }
                                .padding(horizontal = horizontalPadding, vertical = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(labels[index], modifier = Modifier.fillMaxWidth(), style = style,
                                color = if (more) colors.navActiveContent else colors.ink)
                        }
                    }
                }
            }
        }
    }
}
