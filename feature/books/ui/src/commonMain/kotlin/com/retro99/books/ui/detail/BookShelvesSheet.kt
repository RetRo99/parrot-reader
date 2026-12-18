package com.retro99.books.ui.detail

import androidx.compose.foundation.background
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberCard
import com.retro99.base.ui.compose.EmberChip
import com.retro99.base.ui.compose.EmberSectionLabel
import com.retro99.base.ui.compose.EmberTextField
import com.retro99.base.ui.compose.emberFocusRing
import com.retro99.books.domain.ShelvesRepository
import com.retro99.books.domain.UserShelf
import com.retro99.books.ui.list.NewShelfSheet
import com.retro99.books.ui.list.SheetTitle
import com.retro99.translations.StringRes
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.Res
import resources.translations.shelves_add_none
import resources.translations.shelves_add_to
import resources.translations.shelves_books
import resources.translations.shelves_card_title
import resources.translations.shelves_done
import resources.translations.shelves_new
import resources.translations.shelves_no_tags
import resources.translations.shelves_not_on_shelf
import resources.translations.shelves_open_shelf
import resources.translations.shelves_tag_add
import resources.translations.shelves_tag_add_chip
import resources.translations.shelves_tag_new
import resources.translations.shelves_tag_open
import resources.translations.shelves_tag_remove
import resources.translations.shelves_tags
import resources.translations.shelves_title
import resources.translations.shelves_your_tags
import com.retro99.base.ui.compose.clipFill

/** Tags the reader already uses on other books that match [typed] and this book lacks. */
internal fun tagSuggestions(typed: String, bookTags: List<String>, allTags: Map<String, List<String>>): List<String> =
    allTags.values.flatten()
        .distinctBy { it.lowercase() }
        .filter { tag -> tag.contains(typed.trim(), ignoreCase = true) && bookTags.none { it.equals(tag, ignoreCase = true) } }
        .sortedBy { it.lowercase() }
        .take(8)

/**
 * Book details' "Shelves and tags" card: the book's shelves (tap opens one in the library),
 * "Add to shelf", and its tags (tap filters the library, × removes, "Add tag" adds inline).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BookShelvesCard(
    bookUuid: String,
    bookTitle: String,
    repository: ShelvesRepository,
    parrotActive: Boolean,
    onOpenShelf: (shelfId: String) -> Unit,
    onOpenTag: (tag: String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val shelves by remember(repository) { repository.observeShelves() }.collectAsState(emptyList())
    val allTags by remember(repository) { repository.observeBookTags() }.collectAsState(emptyMap())
    val tags = allTags[bookUuid].orEmpty()
    val onShelves = shelves.filter { bookUuid in it.bookUuids }
    var adding by remember { mutableStateOf(false) }
    var shelving by remember { mutableStateOf(false) }
    val colors = Ember.colors

    EmberCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(StringRes.shelves_card_title),
                style = Ember.type.section,
                color = colors.ink,
                modifier = Modifier.semantics { heading() },
            )
            EmberSectionLabel(stringResource(StringRes.shelves_title))
            if (onShelves.isEmpty()) {
                Text(stringResource(StringRes.shelves_not_on_shelf), style = Ember.type.meta, color = colors.ink2)
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    onShelves.forEach { shelf ->
                        val label = stringResource(StringRes.shelves_open_shelf, shelf.name)
                        EmberChip(
                            label = shelf.name,
                            selected = false,
                            onClick = { onOpenShelf(shelf.id) },
                            role = Role.Button,
                            modifier = Modifier.semantics { contentDescription = label },
                        )
                    }
                }
            }
            EmberButton(
                text = stringResource(StringRes.shelves_add_to),
                onClick = { shelving = true },
                style = EmberButtonStyle.Soft,
                compact = true,
                icon = Icons.Outlined.Add,
            )
            HorizontalDivider(thickness = Ember.style.border, color = colors.line)
            EmberSectionLabel(stringResource(StringRes.shelves_tags))
            if (tags.isEmpty() && !adding) {
                Text(stringResource(StringRes.shelves_no_tags), style = Ember.type.meta, color = colors.ink2)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                tags.forEach { tag ->
                    TagChip(
                        tag = tag,
                        onOpen = { onOpenTag(tag) },
                        onRemove = { scope.launch { repository.removeTag(bookUuid, tag) } },
                    )
                }
                if (!adding) AddTagChip(onClick = { adding = true })
            }
            if (adding) {
                var typed by remember { mutableStateOf("") }
                val add: (String) -> Unit = { tag ->
                    if (tag.isNotBlank()) scope.launch { repository.addTag(bookUuid, tag) }
                    typed = ""
                    adding = false
                }
                val tagFocus = remember { FocusRequester() }
                LaunchedEffect(Unit) { tagFocus.requestFocus() }
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EmberTextField(
                        value = typed,
                        onValueChange = { typed = it },
                        label = stringResource(StringRes.shelves_tag_new),
                        modifier = Modifier.weight(1f),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { add(typed) }),
                        focusRequester = tagFocus,
                    )
                    EmberButton(
                        text = stringResource(StringRes.shelves_tag_add),
                        onClick = { add(typed) },
                        style = EmberButtonStyle.Soft,
                        enabled = typed.isNotBlank(),
                        compact = true,
                    )
                }
                val suggestions = tagSuggestions(typed, tags, allTags)
                if (suggestions.isNotEmpty()) {
                    EmberSectionLabel(stringResource(StringRes.shelves_your_tags))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        suggestions.forEach { tag ->
                            EmberChip(label = tag, selected = false, onClick = { add(tag) }, role = Role.Button)
                        }
                    }
                }
            }
        }
    }
    if (shelving) {
        AddToShelfSheet(bookUuid, bookTitle, shelves, repository, parrotActive, onDismiss = { shelving = false })
    }
}

/** A tag: the label filters the library, the 48dp × takes the tag off (no confirm: cheap to undo). */
@Composable
private fun TagChip(tag: String, onOpen: () -> Unit, onRemove: () -> Unit) {
    val tagTarget = if (LocalWindowWidthClass.current == WindowWidthClass.Compact) 48.dp else 40.dp
    val colors = Ember.colors
    val openLabel = stringResource(StringRes.shelves_tag_open, tag)
    val removeLabel = stringResource(StringRes.shelves_tag_remove, tag)
    Row(
        modifier = Modifier
            .heightIn(min = tagTarget)
            .clip(CircleShape)
            .border(Ember.style.border, colors.chipBorder, CircleShape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .heightIn(min = tagTarget)
                .emberFocusRing(CircleShape)
                .clickable(role = Role.Button, onClick = onOpen)
                .semantics { contentDescription = openLabel }
                .padding(start = 14.dp, end = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(tag, style = Ember.type.meta.copy(fontSize = 15.sp), color = colors.ink, maxLines = 1)
        }
        Box(
            modifier = Modifier
                .size(tagTarget)
                .emberFocusRing(CircleShape)
                .clickable(role = Role.Button, onClick = onRemove)
                .semantics { contentDescription = removeLabel },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.ink2)
        }
    }
}

@Composable
private fun AddTagChip(onClick: () -> Unit) {
    val tagTarget = if (LocalWindowWidthClass.current == WindowWidthClass.Compact) 48.dp else 40.dp
    val colors = Ember.colors
    val label = stringResource(StringRes.shelves_tag_add_chip)
    Row(
        modifier = Modifier
            .heightIn(min = tagTarget)
            .emberFocusRing(CircleShape)
            .clip(CircleShape)
            .border(if (Ember.style.isEink) 2.dp else 1.5.dp, colors.chipBorder, CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.accentText)
        Spacer(Modifier.width(6.dp))
        Text(label, style = Ember.type.meta.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold), color = colors.accentText)
    }
}

/** "Add to shelf": one checkbox row per shelf; a tap saves at once. A shelf made here comes back checked. */
@Composable
internal fun AddToShelfSheet(
    bookUuid: String,
    bookTitle: String,
    shelves: List<UserShelf>,
    repository: ShelvesRepository,
    parrotActive: Boolean,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var creating by remember { mutableStateOf(false) }
    if (creating) {
        NewShelfSheet(
            shelves = shelves,
            parrotActive = parrotActive,
            onCreate = { name ->
                scope.launch { repository.createShelf(name)?.let { id -> repository.addBookToShelf(id, bookUuid) } }
            },
            onDismiss = { creating = false },
        )
        return
    }
    val colors = Ember.colors
    EmberBottomSheet(
        onDismiss = onDismiss,
        footer = {
            EmberButton(
                text = stringResource(StringRes.shelves_done),
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp),
            )
        },
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SheetTitle(stringResource(StringRes.shelves_add_to))
            Text(bookTitle, style = Ember.type.author, color = colors.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp),
        ) {
            if (shelves.isEmpty()) {
                Text(
                    stringResource(StringRes.shelves_add_none),
                    style = Ember.type.meta.copy(fontSize = 15.sp, lineHeight = 22.sp),
                    color = colors.ink2,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            shelves.forEach { shelf ->
                val checked = bookUuid in shelf.bookUuids
                val count = shelf.bookUuids.size
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .emberFocusRing(RoundedCornerShape(12.dp))
                        .toggleable(value = checked, role = Role.Checkbox) {
                            scope.launch {
                                if (checked) repository.removeBookFromShelf(shelf.id, bookUuid)
                                else repository.addBookToShelf(shelf.id, bookUuid)
                            }
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    CheckBox(checked)
                    Text(
                        shelf.name,
                        style = Ember.type.meta.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold),
                        color = colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(pluralStringResource(Res.plurals.shelves_books, count, count), style = Ember.type.meta, color = colors.ink2)
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .emberFocusRing(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button) { creating = true },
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
}

/** The spec's 24dp box, radius 6: accent fill and a white check when checked. */
@Composable
private fun CheckBox(checked: Boolean) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = Modifier
            .size(24.dp)
            .clipFill(if (checked) colors.accent else Color.Transparent, shape)
            .border(if (checked) 0.dp else 2.dp, if (checked) Color.Transparent else colors.ink2, shape),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(18.dp), tint = colors.onAccent)
    }
}
