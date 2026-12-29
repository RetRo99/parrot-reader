package com.retro99.saved.ui

import com.retro99.books.domain.BookLength

import com.retro99.base.ui.replay.noSessionReplayInReader
import com.retro99.base.ui.replay.noSessionReplay
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.EmberTooltip
import com.retro99.dictionary.DictionaryEntry
import com.retro99.dictionary.DictionaryGroup
import com.retro99.dictionary.DictionarySense
import com.retro99.saved.domain.model.HighlightColor
import com.retro99.saved.domain.model.SavedCounts
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.domain.model.SavedItemLimits
import com.retro99.saved.domain.model.SavedItemType
import com.retro99.saved.domain.model.SavedWord
import com.retro99.translations.PluralRes
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.reader_contents_saved_relative
import resources.translations.saved_close
import resources.translations.saved_copy
import resources.translations.saved_count_bookmarks
import resources.translations.saved_count_highlights
import resources.translations.saved_count_notes
import resources.translations.saved_count_words
import resources.translations.saved_detail_add_note
import resources.translations.saved_detail_remove
import resources.translations.saved_kind_bookmark
import resources.translations.saved_kind_highlight
import resources.translations.saved_note_discard
import resources.translations.saved_note_discard_title
import resources.translations.saved_note_hint
import resources.translations.saved_note_keep
import resources.translations.saved_note_label
import resources.translations.selection_menu_show_menu
import resources.translations.saved_note_save
import resources.translations.quote_card_title
import resources.translations.saved_share
import resources.translations.saved_untitled_chapter
import com.retro99.base.ui.compose.clipFill
import androidx.compose.material3.DropdownMenuItem
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberDropdownMenu
import com.retro99.base.ui.compose.EmberSectionLabel
import androidx.compose.foundation.layout.offset
import resources.translations.saved_detail_remove_ask
import resources.translations.saved_detail_remove_highlight_title
import resources.translations.saved_detail_remove_bookmark_title
import resources.translations.saved_detail_remove_body
import resources.translations.saved_detail_keep
import resources.translations.saved_detail_colour
import resources.translations.saved_detail_note_label
import resources.translations.saved_detail_share_text
import resources.translations.saved_detail_add_tag

/**
 * "Highlight" or "Bookmark": where it is, the quote with its colour bar, the colour
 * (highlights only), the note, and Copy · Share · Remove.
 */
@Composable
fun SavedItemDetailSheet(
    item: SavedItem,
    onDismiss: () -> Unit,
    onColor: (HighlightColor) -> Unit,
    onEditNote: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onRemove: () -> Unit,
    quoteFont: FontFamily? = null,
    /** Highlights only: opens the quote card. Null hides it. */
    onShareImage: (() -> Unit)? = null,
    /** The tag block; null hides it (the reader's own panel). */
    tags: SavedTagEditing? = null,
    length: BookLength? = null,
    entries: List<Pair<String, Long>>? = null,
) {
    if (item.type == SavedItemType.Word && item.word != null) {
        SavedWordDetail(item, onDismiss, onCopy, onEditNote, onRemove)
        return
    }
    val colors = Ember.colors
    val eink = Ember.style.isEink
    EmberBottomSheet(onDismiss = onDismiss) {
        Column(
            Modifier
                .noSessionReplay()
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 12.dp, bottom = 20.dp),
        ) {
            SheetTitleRow(
                title = stringResource(
                    if (item.type == SavedItemType.Highlight) StringRes.saved_kind_highlight
                    else StringRes.saved_kind_bookmark,
                ),
                onClose = onDismiss,
            )
            val chapter = item.location.chapterTitle?.takeIf { title -> title.isNotBlank() }
                ?: stringResource(StringRes.saved_untitled_chapter)
            val where = item.whereText(length, entries)
            Text(
                text = listOfNotNull(
                    chapter,
                    where,
                    stringResource(StringRes.reader_contents_saved_relative, agoText(item.createdAt)),
                ).joinToString(" · "),
                style = Ember.type.meta.copy(fontSize = 14.sp),
                color = colors.ink2,
                modifier = Modifier.padding(end = 12.dp),
            )
            Row(
                Modifier.fillMaxWidth().padding(top = 16.dp, end = 12.dp).height(IntrinsicSize.Min),
            ) {
                Box(
                    Modifier.width(5.dp).fillMaxHeight().clipFill(item.barColor(), RoundedCornerShape(3.dp)),
                )
                Spacer(Modifier.width(16.dp))
                Text(
                    text = item.displayText(),
                    style = quoteStyle(quoteFont).copy(fontSize = 19.sp, lineHeight = 28.sp),
                    color = colors.ink,
                )
            }
            if (item.type == SavedItemType.Highlight && !eink) {
                // "Colour" beside the four swatches, as on the marks-detail board (QA-BUG-2322).
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(StringRes.saved_detail_colour), style = Ember.type.label, color = colors.ink, modifier = Modifier.weight(1f))
                    HighlightColorDots(selected = item.color ?: HighlightColor.Default, onSelect = onColor)
                }
            }
            EmberSectionLabel(stringResource(StringRes.saved_detail_note_label), Modifier.padding(top = 12.dp, bottom = 8.dp))
            NoteField(note = item.note, onClick = onEditNote, modifier = Modifier.padding(end = 12.dp))
            tags?.let { editing ->
                // Tags stay out of the way until asked for (QA-BUG-2352).
                var addingTag by remember(item.id) { mutableStateOf(false) }
                if (item.tags.isNotEmpty() || addingTag) {
                    SavedTagBlock(item.tags, editing, Modifier.padding(top = 18.dp, end = 12.dp))
                } else {
                    EmberButton(
                        stringResource(StringRes.saved_detail_add_tag),
                        onClick = { addingTag = true },
                        style = EmberButtonStyle.Text,
                        modifier = Modifier.padding(top = 4.dp).offset(x = (-12).dp),
                    )
                }
            }
            val copyLabel = stringResource(StringRes.saved_copy)
            val shareLabel = stringResource(StringRes.saved_share)
            val removeLabel = stringResource(StringRes.saved_detail_remove_ask)
            val canShareImage = onShareImage != null && item.type == SavedItemType.Highlight && item.text != null
            var shareMenu by remember { mutableStateOf(false) }
            var confirmRemove by remember { mutableStateOf(false) }
            // Three equal outline pills, Remove… last in coral; fewer per line when a label would wrap (Fold outer screen, large font).
            EqualWidthFlowRow(
                labels = listOf(copyLabel, shareLabel, removeLabel),
                labelStyle = SHEET_ACTION_LABEL,
                chrome = SHEET_ACTION_CHROME,
                modifier = Modifier.padding(top = 20.dp, end = 12.dp),
                spacing = 10.dp,
            ) {
                EmberButton(copyLabel, onCopy, Modifier.weight(1f), style = EmberButtonStyle.Outline, maxLines = 1)
                Box(Modifier.weight(1f)) {
                    EmberButton(
                        shareLabel,
                        onClick = { if (canShareImage) shareMenu = true else onShare() },
                        Modifier.fillMaxWidth(),
                        style = EmberButtonStyle.Outline,
                        maxLines = 1,
                    )
                    EmberDropdownMenu(expanded = shareMenu, onDismissRequest = { shareMenu = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(StringRes.saved_detail_share_text)) },
                            onClick = { shareMenu = false; onShare() },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(StringRes.quote_card_title)) },
                            onClick = { shareMenu = false; onShareImage?.invoke() },
                        )
                    }
                }
                EmberButton(removeLabel, { confirmRemove = true }, Modifier.weight(1f), style = EmberButtonStyle.Outline, destructive = true, maxLines = 1)
            }
            if (confirmRemove) {
                EmberDialog(
                    onDismissRequest = { confirmRemove = false },
                    modifier = Modifier.noSessionReplayInReader(),
                    title = stringResource(
                        if (item.type == SavedItemType.Highlight) StringRes.saved_detail_remove_highlight_title else StringRes.saved_detail_remove_bookmark_title,
                    ),
                    body = androidx.compose.ui.text.AnnotatedString(stringResource(StringRes.saved_detail_remove_body)),
                    actions = listOf(
                        EmberDialogAction(stringResource(StringRes.saved_detail_keep), onClick = { confirmRemove = false }),
                        EmberDialogAction(stringResource(StringRes.saved_detail_remove), EmberDialogActionStyle.Destructive, onClick = {
                            confirmRemove = false
                            onRemove()
                        }),
                    ),
                )
            }
        }
    }
}

/** The tappable note box: the note, or "Add a note…". */
@Composable
private fun NoteField(note: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Ember.colors
    val eink = Ember.style.isEink
    val shape = RoundedCornerShape(14.dp)
    val hasNote = !note.isNullOrBlank()
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clipFill(if (eink) Color.Transparent else colors.chip, shape)
            .border(if (eink) 2.dp else 1.dp, if (eink) colors.line else colors.chipBorder, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = if (hasNote) note!!.trim() else stringResource(StringRes.saved_detail_add_note),
            style = Ember.type.meta.copy(fontSize = 15.sp, lineHeight = 21.sp),
            color = if (hasNote) colors.ink else colors.ink2,
        )
    }
}

/** Amber, Rose, Sage, Sky: 44dp targets, named, the selected one ringed. */
@Composable
fun HighlightColorDots(
    selected: HighlightColor?,
    onSelect: (HighlightColor) -> Unit,
    modifier: Modifier = Modifier,
    palette: com.retro99.base.ui.compose.EmberHighlights = Ember.colors.highlights,
    compact: Boolean = false,
    pageBackground: Color? = null,
) {
    val colors = Ember.colors
    Row(modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        HighlightColor.entries.forEach { color ->
            val isSelected = color == selected
            val name = color.label()
            Box(
                Modifier
                    .size(if (compact) 44.dp else 48.dp)
                    .clip(CircleShape)
                    // selectable says "selected"/"not selected" itself; the name alone is the label.
                    .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onSelect(color) })
                    .semantics { contentDescription = name },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(if (compact) 28.dp else if (isSelected) 40.dp else 34.dp)
                        .border(if (isSelected) 2.dp else 0.dp, if (isSelected) colors.ink else Color.Transparent, CircleShape)
                        .padding(if (isSelected) 4.dp else 0.dp)
                        .clipFill(pageBackground?.let { palette.of(color).fill.compositeOver(it) } ?: palette.of(color).fill, CircleShape)
                        .border(1.dp, palette.of(color).bar, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isSelected) {
                        Icon(Icons.Default.Check, null, tint = colors.ink, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

/**
 * The note editor: the quote on top, a focused multi-line field, and one filled "Save
 * note". Leaving with unsaved text asks "Discard this note?".
 */
@Composable
fun SavedNoteEditorSheet(
    item: SavedItem,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
    quoteFont: FontFamily? = null,
    /** The tag block under the note; null hides it. */
    tags: SavedTagEditing? = null,
    draftText: String? = null,
    onDraftChange: ((String) -> Unit)? = null,
    onShowMenu: (() -> Unit)? = null,
    onDiscard: (() -> Unit)? = null,
) {
    val colors = Ember.colors
    val eink = Ember.style.isEink
    val original = item.note.orEmpty()
    var text by rememberSaveable(item.id) { mutableStateOf(draftText ?: original) }
    var confirmDiscard by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val dirty = noteChanged(original, text)
    val close = { if (dirty && onShowMenu == null) confirmDiscard = true else onDismiss() }

    if (confirmDiscard) {
        EmberDialog(
            onDismissRequest = { confirmDiscard = false },
            modifier = Modifier.noSessionReplayInReader(),
            body = item.text?.let { androidx.compose.ui.text.AnnotatedString(it) },
            scrollBody = true,
            title = stringResource(StringRes.saved_note_discard_title),
            actions = listOf(
                EmberDialogAction(stringResource(StringRes.saved_note_keep), onClick = { confirmDiscard = false }),
                EmberDialogAction(stringResource(StringRes.saved_note_discard), EmberDialogActionStyle.Destructive, onClick = {
                    confirmDiscard = false
                    (onDiscard ?: onDismiss)()
                }),
            ),
        )
        return
    }

    LaunchedEffect(Unit) { focus.requestFocus() }
    val noteLabel = stringResource(StringRes.saved_note_label)
    EmberBottomSheet(onDismiss = close, dismissOnClickOutside = false) {
        Column(Modifier.noSessionReplay().fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 12.dp, bottom = 16.dp)) {
            SheetTitleRow(title = stringResource(StringRes.saved_note_label), onClose = close)
            Row(Modifier.fillMaxWidth().padding(end = 12.dp).height(IntrinsicSize.Min)) {
                Box(Modifier.width(4.dp).fillMaxHeight().clipFill(item.barColor(), RoundedCornerShape(2.dp)))
                Spacer(Modifier.width(14.dp))
                Text(
                    item.displayText(),
                    style = quoteStyle(quoteFont),
                    color = colors.ink2,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = text,
                onValueChange = { value ->
                    text = value.take(SavedItemLimits.MAX_NOTE_CHARS)
                    onDraftChange?.invoke(text)
                },
                textStyle = Ember.type.meta.copy(fontSize = 17.sp, lineHeight = 24.sp, color = colors.ink),
                cursorBrush = SolidColor(if (eink) colors.ink else colors.accent),
                minLines = 4,
                // Wide web: the field grows to 8 lines, then scrolls.
                maxLines = if (LocalWebPointerLayout.current) 8 else Int.MAX_VALUE,
                modifier = Modifier.noSessionReplay()
                    .fillMaxWidth()
                    .padding(top = 16.dp, end = 12.dp)
                    .heightIn(min = 120.dp)
                    .focusRequester(focus)
                    .semantics { contentDescription = noteLabel },
                decorationBox = { inner -> NoteEditorField(text, content = inner) },
            )
            tags?.let { SavedTagBlock(item.tags, it, Modifier.padding(top = 16.dp, end = 12.dp)) }
            if (onShowMenu != null) {
                Row(Modifier.fillMaxWidth().padding(end = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EmberButton(stringResource(StringRes.selection_menu_show_menu), onShowMenu, Modifier.weight(1f), style = EmberButtonStyle.Text)
                    if (onDiscard != null && dirty) {
                        EmberButton(stringResource(StringRes.saved_note_discard), { confirmDiscard = true }, Modifier.weight(1f), style = EmberButtonStyle.Text)
                    }
                }
            }
            // Looks disabled until the note differs from what is saved (QA-BUG-2337).
            EmberButton(
                text = stringResource(StringRes.saved_note_save),
                onClick = { onSave(text.trim()) },
                enabled = dirty,
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp, end = 12.dp),
            )
        }
    }
}

@Composable
internal fun NoteEditorField(text: String, modifier: Modifier = Modifier, content: @Composable () -> Unit = {}) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(14.dp)
    Box(modifier.fillMaxWidth().clipFill(colors.bg, shape)
        .border(2.dp, if (Ember.style.isEink) colors.line else colors.accent, shape).padding(14.dp)) {
        if (text.isEmpty()) Text(stringResource(StringRes.saved_note_hint), color = colors.ink2, fontSize = 17.sp)
        content()
    }
}

/** True when the typed note differs from the saved one, ignoring outer spaces: the note editor's Save and its discard question. */
internal fun noteChanged(original: String, typed: String): Boolean = typed.trim() != original.trim()

/** "3 bookmarks · 12 highlights · 4 notes", leaving out zero counts. */
@Composable
fun savedCountsText(counts: SavedCounts): String = listOfNotNull(
    counts.bookmarks.takeIf { it > 0 }?.let { n -> pluralStringResource(PluralRes.saved_count_bookmarks, n, n) },
    counts.highlights.takeIf { it > 0 }?.let { n -> pluralStringResource(PluralRes.saved_count_highlights, n, n) },
    counts.words.takeIf { it > 0 }?.let { n -> pluralStringResource(PluralRes.saved_count_words, n, n) },
    counts.notes.takeIf { it > 0 }?.let { n -> pluralStringResource(PluralRes.saved_count_notes, n, n) },
).joinToString(" · ")

@Composable
internal fun SheetTitleRow(title: String, onClose: (() -> Unit)?) {
    val colors = Ember.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            style = Ember.type.cardTitle.copy(fontSize = 22.sp, lineHeight = 28.sp),
            color = colors.ink,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        // Wide web: the dialog frame draws its own × in this place.
        if (LocalWebPointerLayout.current) return@Row
        if (onClose == null) {
            Icon(Icons.Default.Close, null, modifier = Modifier.padding(12.dp).size(24.dp), tint = colors.ink)
            return@Row
        }
        val closeLabel = stringResource(StringRes.saved_close)
        EmberTooltip(closeLabel) {
            IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.Close, closeLabel, tint = colors.ink)
            }
        }
    }
}

private val SHEET_ACTION_LABEL = TextStyle(fontWeight = FontWeight.Bold, fontSize = 16.sp)

/** An outline pill's padding and border beside the label, with 2dp to spare for rounding. */
private val SHEET_ACTION_CHROME = 20.dp + 20.dp + 3.dp + 2.dp

@Composable
private fun SavedWordDetail(item: SavedItem, onDismiss: () -> Unit, onCopy: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    val word = item.word ?: return
    val dictionary: com.retro99.dictionary.DictionaryService = org.koin.compose.koinInject()
    val entry by androidx.compose.runtime.produceState(
        initialValue = word.snapshotEntry(),
        key1 = item.id,
    ) {
        dictionary.acquire()
        try { value = word.lookupEntry(lookup = dictionary::lookup) }
        finally { kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { dictionary.release() } }
    }
    com.retro99.saved.ui.dictionary.DictionaryEntrySheet(entry, onDismiss, onCopy, onEdit = onEdit, onDelete = onDelete)
}

private fun SavedWord.snapshotEntry() = DictionaryEntry(headword, groups = listOf(
    DictionaryGroup(partOfSpeech.orEmpty(), listOf(DictionarySense(gloss, language = language))),
))

suspend fun SavedWord.lookupEntry(
    bookLanguage: String? = null,
    lookup: suspend (String, String?) -> DictionaryEntry?,
): DictionaryEntry = lookup(headword, bookLanguage?.takeIf { it.isNotBlank() } ?: language) ?: snapshotEntry()
