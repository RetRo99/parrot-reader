package com.retro99.saved.ui.library

import com.retro99.books.domain.BookLength

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.ImeAction
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.emberFocusRing
import com.retro99.base.ui.compose.pageScrollsList
import com.retro99.saved.domain.SavedItemsRepository
import com.retro99.saved.ui.SavedTagBar
import com.retro99.saved.ui.SavedTagChip
import com.retro99.saved.ui.SavedTagFilterSheet
import com.retro99.saved.ui.SavedTagsButton
import com.retro99.saved.ui.hasSavedTag
import resources.translations.saved_tags_add
import resources.translations.saved_tags_add_chip
import resources.translations.saved_tags_chip_a11y
import resources.translations.saved_tags_inline_hint
import resources.translations.saved_tags_new
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberScrollbar
import com.retro99.base.ui.compose.EmberSectionHeader
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.base.ui.compose.wideContentMaxWidth
import com.retro99.saved.domain.model.SavedCounts
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.ui.SavedFilledButton
import com.retro99.saved.ui.SavedFilterChips
import com.retro99.saved.ui.SavedNoteBox
import com.retro99.saved.ui.barColor
import com.retro99.saved.ui.displayText
import com.retro99.saved.ui.metaLine
import com.retro99.saved.ui.quoteStyle
import com.retro99.saved.ui.savedCountsText
import com.retro99.saved.ui.savedExportLabels
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.book_detail_open
import resources.translations.saved_export
import resources.translations.saved_export_copy
import resources.translations.saved_library_by_book
import resources.translations.saved_a9_collection
import resources.translations.saved_a9_search
import resources.translations.saved_search
import resources.translations.saved_row_details_a11y
import com.retro99.base.ui.compose.clipFill
import com.retro99.base.ui.compose.readableOnNavActive
import com.retro99.base.ui.compose.selectedRowText

// The web's Notes & highlights on a wide window (docs/web-ideas-mockups.txt, idea 9): books on the
// left, the chosen book's items on the right with text that can be selected and copied, and its
// export at hand. The shared screen keeps its top bar, sheets and undo bar around this body.
internal actual val wideNotesLayout: NotesLayout? = { state, dispatch, onSignIn, canBrowseAll, modifier ->
    NotesWorkspace(state, dispatch, onSignIn, canBrowseAll, modifier)
}

@Composable
private fun NotesWorkspace(
    state: NotesHighlightsViewState,
    dispatch: IntentDispatcher<NotesHighlightsIntent>,
    onSignIn: () -> Unit,
    canBrowseAll: Boolean,
    modifier: Modifier,
) {
    val searchLabel = stringResource(StringRes.saved_a9_search)
    var tagSheet by remember { mutableStateOf(false) }
    val itemsListState = rememberLazyListState()
    Row(modifier.pageScrollsList(itemsListState).centredMaxWidth(wideContentMaxWidth).padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
        Column(Modifier.width(300.dp).fillMaxHeight()) {
            OutlinedTextField(
                value = state.query,
                onValueChange = { dispatch(NotesHighlightsIntent.Search(it)) },
                placeholder = { Text(stringResource(StringRes.saved_search), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics { contentDescription = searchLabel },
            )
            LazyColumn(Modifier.weight(1f)) {
                if (canBrowseAll) item {
                    BookRow(stringResource(StringRes.saved_a9_collection), null, selected = state.bookKey == null) {
                        if (state.bookKey != null) dispatch(NotesHighlightsIntent.Back)
                    }
                }
                if (state.byBook.isNotEmpty()) item { EmberSectionHeader(stringResource(StringRes.saved_library_by_book)) }
                items(state.byBook, key = { it.key }) { book ->
                    BookRow(book.title, savedCountsText(book.counts), selected = book.key == state.bookKey) {
                        dispatch(NotesHighlightsIntent.OpenBook(book.key))
                    }
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            // The export on a row of its own, so the filters never scroll out of sight: the open book's, or every book's.
            val exportItems = (if (state.bookKey != null) state.bookItems else state.items).filter { hasSavedTag(it, state.tag) }
            if (exportItems.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val labels = savedExportLabels()
                    Text(
                        text = savedCountsText(SavedCounts.of(exportItems)),
                        style = Ember.type.meta,
                        color = Ember.colors.ink2,
                        modifier = Modifier.weight(1f),
                    )
                    EmberButton(stringResource(StringRes.saved_export_copy), { dispatch(NotesHighlightsIntent.CopyAll(labels)) }, style = EmberButtonStyle.Outline, compact = true)
                    // Markdown, CSV and HTML are in the export sheet.
                    SavedFilledButton(
                        text = stringResource(StringRes.saved_export),
                        onClick = { dispatch(NotesHighlightsIntent.OpenExport) },
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
            val tagsButton: (@Composable () -> Unit)? = if (state.tagCounts.isEmpty() && state.tag == null) null else {
                { SavedTagsButton(state.tag, onClick = { tagSheet = true }) }
            }
            SavedFilterChips(state.filter, { dispatch(NotesHighlightsIntent.SetFilter(it)) }, Modifier.padding(vertical = 8.dp), tagsButton)
            state.tag?.let { tag ->
                SavedTagBar(tag, state.taggedCount, onClear = { dispatch(NotesHighlightsIntent.SetTag(null)) }, web = true)
            }
            val shown = if (state.bookKey != null) state.bookItems.filter(state::matches) else state.latest
            when {
                state.isLoading || shown.isEmpty() -> SavedCollectionNotice(
                    state.isLoading, state.items.isEmpty(), onSignIn,
                    { dispatch(NotesHighlightsIntent.ClearFilters) }, Modifier.weight(1f))
                else -> Box(Modifier.weight(1f)) {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        state = itemsListState,
                        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(shown, key = { it.id }) { item ->
                            ItemCard(
                                item = item,
                                length = state.lengths[item.book.uuid],
                                entries = state.positionEntries[item.book.key],
                                // Latest mixes books, so each item names its own.
                                bookTitle = if (state.bookKey == null) state.books[item.book.key]?.title ?: item.book.title else null,
                                onOpen = { dispatch(NotesHighlightsIntent.OpenItem(item)) },
                                onDetails = { dispatch(NotesHighlightsIntent.ShowDetail(item.id)) },
                                onTagClick = { tag -> dispatch(NotesHighlightsIntent.SetTag(tag)) },
                                onAddTag = { tag -> dispatch(NotesHighlightsIntent.AddTag(item.id, tag)) },
                                onRemoveTag = { tag -> dispatch(NotesHighlightsIntent.RemoveTag(item.id, tag)) },
                            )
                        }
                    }
                    EmberScrollbar(itemsListState)
                }
            }
        }
    }
    if (tagSheet) SavedTagFilterSheet(
        counts = state.tagCounts,
        selected = state.tag,
        onSelect = { dispatch(NotesHighlightsIntent.SetTag(it)) },
        onDismiss = { tagSheet = false },
    )
}

@Composable
private fun BookRow(title: String, counts: String?, selected: Boolean, onClick: () -> Unit) {
    val colors = Ember.colors
    Column(
        Modifier
            .fillMaxWidth()
            .clipFill(if (selected) colors.navActive else Color.Transparent, RoundedCornerShape(10.dp))
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            text = title,
            style = Ember.type.meta.copy(fontSize = 15.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal),
            color = if (selected) selectedRowText(colors) else colors.ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        counts?.let { Text(it, style = Ember.type.meta.copy(fontSize = 13.sp), color = if (selected) readableOnNavActive(colors, colors.ink2) else colors.ink2) }
    }
}

/** One item as a card: the colour bar, its words (selectable), the note, and where it is. */
@Composable
private fun ItemCard(
    item: SavedItem,
    length: BookLength?,
    entries: List<Pair<String, Long>>?,
    bookTitle: String?,
    onOpen: () -> Unit,
    onDetails: () -> Unit,
    onTagClick: (String) -> Unit,
    onAddTag: (String) -> Unit,
    onRemoveTag: (String) -> Unit,
) {
    val colors = Ember.colors
    Row(
        Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clipFill(colors.surface, RoundedCornerShape(12.dp)),
    ) {
        Box(Modifier.width(4.dp).fillMaxHeight().background(item.barColor()))
        Column(Modifier.weight(1f).padding(start = 20.dp, top = 16.dp, end = 8.dp, bottom = 4.dp)) {
            SelectionContainer {
                Column {
                    Text(
                        text = item.word?.let { listOfNotNull(it.headword, it.partOfSpeech).joinToString(" · ") } ?: item.displayText(),
                        style = if (item.word != null) Ember.type.cardTitle else quoteStyle(),
                        color = colors.ink,
                    )
                    item.word?.let { Text(it.gloss, color = colors.ink, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 4.dp)) }
                    item.note?.takeIf { it.isNotBlank() }?.let { SavedNoteBox(it, Modifier.padding(top = 10.dp)) }
                }
            }
            CardTags(item.tags, onTagClick, onAddTag, onRemoveTag, Modifier.padding(top = 10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = buildAnnotatedString {
                        listOfNotNull(bookTitle, item.location.chapterTitle?.takeIf { it.isNotBlank() }).forEach { append(it); append(" · ") }
                        append(item.metaLine(length = length, entries = entries))
                    },
                    style = Ember.type.meta.copy(fontSize = 14.sp),
                    color = colors.ink2,
                    modifier = Modifier.weight(1f),
                )
                EmberButton(stringResource(StringRes.book_detail_open), onOpen, style = EmberButtonStyle.Text)
                IconButton(onClick = onDetails) {
                    Icon(Icons.Filled.MoreVert, contentDescription = stringResource(StringRes.saved_row_details_a11y), tint = colors.ink2)
                }
            }
        }
    }
}

/** A card's tags: a chip's name filters by it, its × removes it; "+ Add tag" opens a 180 field. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CardTags(
    tags: List<String>,
    onTagClick: (String) -> Unit,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    var adding by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val add = {
        draft.trim().take(SavedItemsRepository.MAX_TAG_LENGTH).takeIf { it.isNotEmpty() }?.let(onAdd)
        draft = ""
        adding = false
    }
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tags.forEach { tag ->
            SavedTagChip(
                tag,
                onClick = { onTagClick(tag) },
                clickLabel = stringResource(StringRes.saved_tags_chip_a11y, tag),
                onRemove = { onRemove(tag) },
            )
        }
        if (!adding) {
            Text(
                stringResource(StringRes.saved_tags_add_chip),
                style = Ember.type.meta.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
                color = colors.accentText,
                modifier = Modifier
                    .heightIn(min = 40.dp)
                    .emberFocusRing(CircleShape)
                    .clip(CircleShape)
                    .border(1.dp, colors.chipBorder, CircleShape)
                    .clickable(role = Role.Button) { adding = true }
                    .padding(horizontal = 14.dp, vertical = 9.dp),
            )
        } else {
            val label = stringResource(StringRes.saved_tags_new)
            LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it.take(SavedItemsRepository.MAX_TAG_LENGTH) },
                    singleLine = true,
                    textStyle = Ember.type.meta.copy(fontSize = 14.sp, color = colors.ink),
                    cursorBrush = SolidColor(colors.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { add() }),
                    modifier = Modifier
                        .width(180.dp)
                        .heightIn(min = 40.dp)
                        .focusRequester(focus)
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                                draft = ""
                                adding = false
                                true
                            } else {
                                false
                            }
                        }
                        .semantics { contentDescription = label }
                        .border(2.dp, colors.accent, CircleShape)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                )
                EmberButton(
                    text = stringResource(StringRes.saved_tags_add),
                    onClick = add,
                    style = EmberButtonStyle.Soft,
                    compact = true,
                    enabled = draft.isNotBlank(),
                )
                Text(stringResource(StringRes.saved_tags_inline_hint), style = Ember.type.meta.copy(fontSize = 13.sp), color = colors.ink2)
            }
        }
    }
}
