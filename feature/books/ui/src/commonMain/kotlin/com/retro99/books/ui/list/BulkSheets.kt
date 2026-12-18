package com.retro99.books.ui.list

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import com.retro99.base.ui.compose.EmberChip
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberCheckboxRow
import com.retro99.base.ui.compose.EmberSectionLabel
import com.retro99.base.ui.compose.EmberTextField
import com.retro99.base.ui.compose.emberFocusRing
import com.retro99.books.domain.UserShelf
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.Res
import resources.translations.books_bulk_add_to_shelf
import resources.translations.books_bulk_shelf_all_on
import resources.translations.books_bulk_shelf_apply_many
import resources.translations.books_bulk_shelf_apply_one
import resources.translations.books_bulk_shelf_some_on
import resources.translations.books_bulk_shelf_title
import resources.translations.books_bulk_tag_add
import resources.translations.books_bulk_tag_new
import resources.translations.books_bulk_tag_save
import resources.translations.books_bulk_tag_some
import resources.translations.books_bulk_tag_title
import resources.translations.books_bulk_tag_yours
import resources.translations.general_cancel
import resources.translations.shelves_new

/** How many of [books] are already on [shelf]. */
internal fun alreadyOn(shelf: UserShelf, books: Set<String>): Int = shelf.bookUuids.count { it in books }

/** A tag row's starting state: on when every selected book has it, mixed when some do. */
internal fun startingTagState(tag: String, books: Set<String>, bookTags: Map<String, List<String>>): ToggleableState {
    val having = books.count { book -> bookTags[book].orEmpty().any { it.equals(tag, ignoreCase = true) } }
    return when (having) {
        0 -> ToggleableState.Off
        books.size -> ToggleableState.On
        else -> ToggleableState.Indeterminate
    }
}

/** Mixed → on → off → on: mixed is only a starting state. */
internal fun ToggleableState.next(): ToggleableState = if (this == ToggleableState.On) ToggleableState.Off else ToggleableState.On

/** The tags to add and remove: only rows whose state changed from [start]. */
internal fun tagChanges(start: Map<String, ToggleableState>, now: Map<String, ToggleableState>): Pair<Set<String>, Set<String>> {
    val changed = now.filter { (tag, state) -> start[tag] != state }
    return changed.filterValues { it == ToggleableState.On }.keys to changed.filterValues { it == ToggleableState.Off }.keys
}

/**
 * "Add N books to a shelf": one row per shelf; a shelf with every book is on and locked. Only
 * adds. "New shelf" opens the usual sheet; the shelf made there comes back ticked.
 */
@Composable
internal fun BulkShelfSheet(
    books: Set<String>,
    shelves: List<UserShelf>,
    parrotActive: Boolean,
    onCreateShelf: (String) -> Unit,
    onApply: (shelfIds: Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var ticked by remember { mutableStateOf(emptySet<String>()) }
    var creating by remember { mutableStateOf(false) }
    var pendingName by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(shelves, pendingName) {
        val name = pendingName ?: return@LaunchedEffect
        shelves.lastOrNull { it.name == name }?.let { shelf ->
            ticked = ticked + shelf.id
            pendingName = null
        }
    }
    if (creating) {
        NewShelfSheet(
            shelves = shelves,
            parrotActive = parrotActive,
            onCreate = { name ->
                pendingName = name.trim()
                onCreateShelf(name)
            },
            onDismiss = { creating = false },
        )
        return
    }
    val colors = Ember.colors
    BulkSheetFrame(
        title = pluralStringResource(Res.plurals.books_bulk_shelf_title, books.size, books.size),
        applyLabel = when (ticked.size) {
            0 -> stringResource(StringRes.books_bulk_add_to_shelf)
            1 -> stringResource(StringRes.books_bulk_shelf_apply_one)
            else -> stringResource(StringRes.books_bulk_shelf_apply_many, ticked.size)
        },
        applyEnabled = ticked.isNotEmpty(),
        onApply = { onApply(ticked); onDismiss() },
        onDismiss = onDismiss,
    ) {
        shelves.forEach { shelf ->
            val on = alreadyOn(shelf, books)
            val all = on == books.size
            EmberCheckboxRow(
                title = shelf.name,
                state = if (shelf.id in ticked) ToggleableState.On else ToggleableState.Off,
                onClick = { ticked = if (shelf.id in ticked) ticked - shelf.id else ticked + shelf.id },
                meta = when {
                    all -> pluralStringResource(Res.plurals.books_bulk_shelf_all_on, on, on)
                    on > 0 -> stringResource(StringRes.books_bulk_shelf_some_on, on, books.size)
                    else -> null
                },
                locked = all,
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .emberFocusRing(RoundedCornerShape(12.dp))
                .clickable { creating = true },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Add, contentDescription = null, tint = colors.accentText)
            }
            Text(
                stringResource(StringRes.shelves_new),
                style = Ember.type.meta.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold),
                color = colors.accentText,
            )
        }
    }
}

/**
 * "Tag N books": a New tag field, then one tri-state row per tag in use. "Save tags" applies
 * the tag in the field and only the rows that changed.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BulkTagSheet(
    books: Set<String>,
    bookTags: Map<String, List<String>>,
    onApply: (add: Set<String>, remove: Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val start = remember(books) {
        bookTags.values.flatten().distinctBy { it.lowercase() }.sortedBy { it.lowercase() }
            .associateWith { startingTagState(it, books, bookTags) }
    }
    val states = remember(start) { mutableStateMapOf<String, ToggleableState>().apply { putAll(start) } }
    var typed by remember { mutableStateOf("") }
    val addTyped = {
        val tag = typed.trim()
        if (tag.isNotEmpty()) {
            val existing = states.keys.firstOrNull { it.equals(tag, ignoreCase = true) } ?: tag
            states[existing] = ToggleableState.On
        }
        typed = ""
    }
    BulkSheetFrame(
        title = pluralStringResource(Res.plurals.books_bulk_tag_title, books.size, books.size),
        applyLabel = stringResource(StringRes.books_bulk_tag_save),
        applyEnabled = true,
        onApply = {
            addTyped()
            val (add, remove) = tagChanges(start, states.toMap())
            if (add.isNotEmpty() || remove.isNotEmpty()) onApply(add, remove)
            onDismiss()
        },
        onDismiss = onDismiss,
    ) {
        // The tags that exist come first, as chips to tap; then the new-tag field (QA-BUG-2416).
        if (states.isNotEmpty()) {
            EmberSectionLabel(stringResource(StringRes.books_bulk_tag_yours))
            FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // New tags first, then the ones in use, in name order.
                ((states.keys - start.keys) + start.keys).forEach { tag ->
                    val state = states[tag] ?: return@forEach
                    val having = books.count { book -> bookTags[book].orEmpty().any { it.equals(tag, ignoreCase = true) } }
                    EmberChip(
                        label = if (state == ToggleableState.Indeterminate) "$tag · $having/${books.size}" else tag,
                        selected = state == ToggleableState.On,
                        onClick = { states[tag] = state.next() },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EmberTextField(
                value = typed,
                onValueChange = { typed = it },
                label = stringResource(StringRes.books_bulk_tag_new),
                modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { addTyped() }),
            )
            if (typed.isNotBlank()) {
                EmberButton(
                    text = stringResource(StringRes.books_bulk_tag_add),
                    onClick = addTyped,
                    style = EmberButtonStyle.Soft,
                    compact = true,
                )
            }
        }
    }
}

/** Title, a scrolling list, and Cancel with the primary in the footer. */
@Composable
private fun BulkSheetFrame(
    title: String,
    applyLabel: String,
    applyEnabled: Boolean,
    onApply: () -> Unit,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    EmberBottomSheet(
        onDismiss = onDismiss,
        // One filled 52dp action, Cancel as a text button under it (QA-BUG-2265, 2415).
        footer = {
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 16.dp)) {
                EmberButton(text = applyLabel, onClick = onApply, enabled = applyEnabled, modifier = Modifier.fillMaxWidth())
                EmberButton(
                    text = stringResource(StringRes.general_cancel),
                    onClick = onDismiss,
                    style = EmberButtonStyle.Text,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    contentColor = Ember.colors.ink2,
                )
            }
        },
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) { SheetTitle(title) }
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp),
        ) { content() }
    }
}
