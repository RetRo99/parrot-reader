package com.retro99.saved.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.readableOnNavActive
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberTextField
import com.retro99.base.ui.compose.emberFocusRing
import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.saved.domain.SavedItemsRepository
import com.retro99.saved.domain.model.SavedItem
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.Res
import resources.translations.saved_bar_undo
import resources.translations.saved_tags_add
import resources.translations.saved_tags_bar
import resources.translations.saved_tags_bar_web
import resources.translations.saved_tags_button
import resources.translations.saved_tags_button_on
import resources.translations.saved_tags_button_on_a11y
import resources.translations.saved_tags_clear
import resources.translations.saved_tags_clear_a11y
import resources.translations.saved_tags_eyebrow
import resources.translations.saved_tags_filter_sub
import resources.translations.saved_tags_filter_title
import resources.translations.saved_tags_items
import resources.translations.saved_tags_new
import resources.translations.saved_tags_remove_a11y
import resources.translations.saved_tags_removed
import resources.translations.saved_tags_yours
import resources.translations.shelves_new_helper
import resources.translations.shelves_new_helper_synced
import com.retro99.base.ui.compose.clipFill

/** Every highlight tag with how many items carry it, alphabetical; the first spelling wins. */
fun List<SavedItem>.savedTagCounts(): List<Pair<String, Int>> =
    flatMap { it.tags }
        .groupBy { it.lowercase() }
        .map { (_, all) -> all.first() to all.size }
        .sortedBy { it.first.lowercase() }

/** The vocabulary for suggestions: most used first, at most [max]. */
fun List<SavedItem>.savedTagSuggestions(max: Int = 8): List<String> =
    savedTagCounts().sortedByDescending { it.second }.take(max).map { it.first }

/** Whether [item] carries [tag] (ignoring case); a null tag lets everything through. */
fun hasSavedTag(item: SavedItem, tag: String?): Boolean =
    tag == null || item.tags.any { it.equals(tag, ignoreCase = true) }

/** What the tag block needs to change an item's tags; changes save at once. */
class SavedTagEditing(
    val suggestions: List<String>,
    val synced: Boolean,
    val onAdd: (String) -> Unit,
    val onRemove: (String) -> Unit,
)

/** "Tags" (or "Tags · 1") before the type tabs; opens the Filter by tag sheet. */
@Composable
fun SavedTagsButton(tag: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Ember.colors
    val on = tag != null
    val label = if (on) stringResource(StringRes.saved_tags_button_on, 1) else stringResource(StringRes.saved_tags_button)
    val spoken = if (on) stringResource(StringRes.saved_tags_button_on_a11y, 1) else label
    Row(
        modifier
            .heightIn(min = 44.dp)
            .emberFocusRing(CircleShape)
            .clipFill(if (on) colors.navActive else Color.Transparent, CircleShape)
            .border(if (Ember.style.isEink) 2.dp else 1.dp, if (on) colors.accent else colors.chipBorder, CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = spoken }
            .padding(start = 14.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Sell, contentDescription = null, modifier = Modifier.size(16.dp), tint = if (on) readableOnNavActive(colors, colors.accentText) else colors.accentText)
        Spacer(Modifier.width(6.dp))
        Text(label, color = if (on) colors.chipSelectedText else colors.ink, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
        Icon(Icons.Outlined.ExpandMore, contentDescription = null, modifier = Modifier.size(18.dp), tint = if (on) readableOnNavActive(colors, colors.ink2) else colors.ink2)
    }
}

/** "Tagged wit · 3 items" and Clear; the web adds "Export takes only these". */
@Composable
fun SavedTagBar(tag: String, count: Int, onClear: () -> Unit, modifier: Modifier = Modifier, web: Boolean = false) {
    val colors = Ember.colors
    val items = pluralStringResource(Res.plurals.saved_tags_items, count, count)
    val text = stringResource(if (web) StringRes.saved_tags_bar_web else StringRes.saved_tags_bar, tag, items)
    val start = text.indexOf(tag)
    val clearLabel = stringResource(StringRes.saved_tags_clear_a11y)
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clipFill(colors.surface, shape)
            .then(if (Ember.style.isEink) Modifier.border(2.dp, colors.line, shape) else Modifier)
            .padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Sell, contentDescription = null, modifier = Modifier.size(18.dp), tint = colors.accentText)
        Spacer(Modifier.width(10.dp))
        Text(
            buildAnnotatedString {
                append(text)
                if (start >= 0) addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, start + tag.length)
            },
            style = Ember.type.meta.copy(fontSize = 14.sp),
            color = colors.ink,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        )
        EmberButton(
            text = stringResource(StringRes.saved_tags_clear),
            onClick = onClear,
            style = EmberButtonStyle.Text,
            modifier = Modifier.semantics { contentDescription = clearLabel },
        )
    }
}

/** Under a row's note: tag icon and "wit · first lines". The row reads it out with its own label. */
@Composable
fun SavedTagLine(tags: List<String>, modifier: Modifier = Modifier) {
    if (tags.isEmpty()) return
    Row(modifier.noSessionReplay().clearAndSetSemantics { }, verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Sell, contentDescription = null, modifier = Modifier.size(14.dp), tint = Ember.colors.ink2)
        Spacer(Modifier.width(6.dp))
        Text(tags.joinToString(" · "), style = Ember.type.meta.copy(fontSize = 13.sp), color = Ember.colors.ink2)
    }
}

/** Filter by tag: one radio row per tag with its count; a tap applies and closes. */
@Composable
fun SavedTagFilterSheet(
    counts: List<Pair<String, Int>>,
    selected: String?,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = Ember.colors
    EmberBottomSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 20.dp)) {
            SheetTitleRow(title = stringResource(StringRes.saved_tags_filter_title), onClose = onDismiss)
            Text(stringResource(StringRes.saved_tags_filter_sub), style = Ember.type.meta, color = colors.ink2)
            Column(Modifier.padding(top = 12.dp).heightIn(max = 420.dp).verticalScroll(rememberScrollState()).selectableGroup()) {
                counts.forEach { (tag, count) ->
                    val on = tag.equals(selected, ignoreCase = true)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .selectable(selected = on, role = Role.RadioButton) { onSelect(tag); onDismiss() },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = on,
                            onClick = null,
                            colors = RadioButtonDefaults.colors(selectedColor = colors.accent, unselectedColor = colors.ink2),
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(tag, style = Ember.type.meta.copy(fontSize = 16.sp), color = colors.ink, modifier = Modifier.weight(1f))
                        Text(pluralStringResource(Res.plurals.saved_tags_items, count, count), style = Ember.type.meta, color = colors.ink2)
                    }
                }
            }
            if (selected != null) {
                EmberButton(
                    text = stringResource(StringRes.saved_tags_clear_a11y),
                    onClick = { onSelect(null); onDismiss() },
                    style = EmberButtonStyle.Text,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

/** A soft tag chip; [onClick] filters by it (web), [onRemove] shows a 40dp ×. */
@Composable
fun SavedTagChip(
    tag: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    clickLabel: String? = null,
    onRemove: (() -> Unit)? = null,
) {
    val colors = Ember.colors
    val shape = CircleShape
    Row(
        modifier
            .heightIn(min = 40.dp)
            .clipFill(if (Ember.style.isEink) Color.Transparent else colors.chip, shape)
            .border(1.dp, colors.chipBorder, shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            tag,
            style = Ember.type.meta.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
            color = colors.ink,
            modifier = Modifier
                .then(
                    if (onClick == null) Modifier else Modifier
                        .emberFocusRing(shape)
                        .clickable(role = Role.Button, onClick = onClick)
                        .semantics { clickLabel?.let { contentDescription = it } },
                )
                .padding(start = 14.dp, end = if (onRemove == null) 14.dp else 2.dp, top = 9.dp, bottom = 9.dp),
        )
        if (onRemove != null) {
            val removeLabel = stringResource(StringRes.saved_tags_remove_a11y, tag)
            Box(
                Modifier
                    .size(40.dp)
                    .emberFocusRing(CircleShape)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onRemove)
                    .semantics { contentDescription = removeLabel },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.ink2)
            }
        }
    }
}

/**
 * The detail sheet's and note editor's tag block: the item's tags with ×, a "New tag" field with
 * Add, and the most-used tags to add with a tap. Removing one offers Undo.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SavedTagBlock(tags: List<String>, editing: SavedTagEditing, modifier: Modifier = Modifier) {
    val colors = Ember.colors
    var draft by remember { mutableStateOf("") }
    var removed by remember { mutableStateOf<String?>(null) }
    val add = {
        val tag = draft.trim().take(SavedItemsRepository.MAX_TAG_LENGTH)
        if (tag.isNotEmpty()) editing.onAdd(tag)
        draft = ""
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(StringRes.saved_tags_eyebrow), style = Ember.type.label, color = colors.ink2)
        if (tags.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                tags.forEach { tag ->
                    SavedTagChip(tag, onRemove = { editing.onRemove(tag); removed = tag })
                }
            }
        }
        removed?.let { tag ->
            // In the sheet, under the tags, not a floating card over them (QA-BUG-2354).
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(StringRes.saved_tags_removed, tag),
                    style = Ember.type.meta,
                    color = colors.ink2,
                    modifier = Modifier.weight(1f),
                )
                EmberButton(
                    text = stringResource(StringRes.saved_bar_undo),
                    onClick = { editing.onAdd(tag); removed = null },
                    style = EmberButtonStyle.Text,
                    compact = true,
                )
            }
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EmberTextField(
                value = draft,
                onValueChange = { draft = it.take(SavedItemsRepository.MAX_TAG_LENGTH) },
                label = stringResource(StringRes.saved_tags_new),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { add() }),
                modifier = Modifier.weight(1f),
            )
            EmberButton(
                text = stringResource(StringRes.saved_tags_add),
                onClick = add,
                style = EmberButtonStyle.Soft,
                enabled = draft.isNotBlank(),
            )
        }
        val needle = draft.trim()
        val suggestions = editing.suggestions.filter { suggestion ->
            tags.none { it.equals(suggestion, ignoreCase = true) } && (needle.isEmpty() || suggestion.contains(needle, ignoreCase = true))
        }
        if (suggestions.isNotEmpty()) {
            Text(stringResource(StringRes.saved_tags_yours), style = Ember.type.meta, color = colors.ink2)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                suggestions.forEach { suggestion ->
                    Text(
                        "+ $suggestion",
                        style = Ember.type.meta.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
                        color = colors.accentText,
                        modifier = Modifier
                            .heightIn(min = 40.dp)
                            .emberFocusRing(CircleShape)
                            .clip(CircleShape)
                            .border(1.dp, colors.chipBorder, CircleShape)
                            .clickable(role = Role.Button) { editing.onAdd(suggestion); draft = "" }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                    )
                }
            }
        }
        Text(
            stringResource(if (editing.synced) StringRes.shelves_new_helper_synced else StringRes.shelves_new_helper),
            style = Ember.type.meta,
            color = colors.ink2,
        )
    }
}
