package com.retro99.saved.ui.selection

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.*
import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.base.ui.translate.languageDisplayName
import com.retro99.saved.domain.model.HighlightColor
import com.retro99.saved.ui.NoteEditorField
import com.retro99.saved.ui.SheetTitleRow
import com.retro99.saved.ui.WholeWordRow
import com.retro99.saved.ui.dictionary.DictionaryPill
import com.retro99.saved.ui.of
import com.retro99.saved.ui.quoteStyle
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.*

@Composable
internal fun SelectionSample(
    menu: SelectionMenuConfig, capabilities: SelectionMenuCapabilities, showMenu: Boolean, onToggle: () -> Unit,
    onReplace: (SelectionShortcut) -> Unit, onMore: () -> Unit,
) {
    val colors = Ember.colors
    val selected = stringResource(StringRes.selection_menu_sample_word)
    val definition = stringResource(StringRes.selection_menu_sample_definition)
    // Locate the highlighted word after the translator places it in the sentence.
    val marker = "\uFFFC"
    val passage = stringResource(StringRes.selection_menu_sample_word_text, marker)
    val marked = buildAnnotatedString {
        append(passage.substringBefore(marker))
        withStyle(SpanStyle(background = colors.accent.copy(alpha = 0.32f))) { append(selected) }
        append(passage.substringAfter(marker))
    }
    val opening = menu.openingWithInlineTranslation(capabilities.inlineTranslation)
    val preview = menu.previewWithInlineTranslation(capabilities.inlineTranslation)
    val automatic = opening != SelectionOpening.Menu
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(StringRes.settings_reader_preview), style = Ember.type.label, color = colors.ink,
            modifier = Modifier.semantics { heading() })
        if (automatic && !showMenu) {
            when (opening) {
                SelectionOpening.LookUp -> SelectionPopupSample(marked, 320.dp, fill = true, Modifier.testTag("quick-lookup-preview")) {
                    SelectionResultContent(selected, definition, Modifier.fillMaxWidth().heightIn(min = 48.dp))
                    QuickLookupActions(onFullEntry = null, onShowMenu = onToggle)
                }
                SelectionOpening.Translate -> TranslationSheetPreview(marked, selected, onToggle)
                SelectionOpening.Note -> NoteSheetPreview(marked, selected, onToggle)
                SelectionOpening.SaveWord -> SaveWordSheetPreview(marked, selected, onToggle)
                SelectionOpening.Menu -> Unit
            }
            return@Column
        }
        val fullEntry = preview == SelectionMenuPreview.Definition
        val shortcuts = menu.shortcuts.filter { capabilities.offers(it, preview == SelectionMenuPreview.Translation) }
        SelectionPopupSample(marked, 480.dp, fill = shortcuts.size > 2 || preview != SelectionMenuPreview.None,
            modifier = Modifier.testTag("selection-menu-preview")) {
            val result = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            when (preview) {
                SelectionMenuPreview.Definition -> SelectionResultContent(selected, definition, result)
                SelectionMenuPreview.Translation -> SelectionResultContent(languageDisplayName("sl"),
                    stringResource(StringRes.selection_menu_sample_translation_word), result)
                SelectionMenuPreview.None -> Unit
            }
            SelectionMenuRow(shortcuts, fullEntry, onReplace, onMore)
        }
        if (automatic) EmberButton(stringResource(StringRes.selection_menu_show_result), onToggle, style = EmberButtonStyle.Text)
    }
}

@Composable
private fun SamplePassage(
    passage: AnnotatedString, modifier: Modifier = Modifier, onTextLayout: (TextLayoutResult) -> Unit = {},
) {
    Text(passage, modifier, style = Ember.type.bookTitle.copy(fontSize = 19.sp, lineHeight = 27.sp),
        color = Ember.colors.ink, onTextLayout = onTextLayout)
}

@Composable
private fun SelectionPopupSample(
    passage: AnnotatedString, maxWidth: Dp, fill: Boolean, modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(20.dp)
    val selection = passage.spanStyles.single()
    var textLayout by remember(passage) { mutableStateOf<TextLayoutResult?>(null) }
    Column(Modifier.fillMaxWidth().clipFill(colors.bg, shape)
        .border(Ember.style.border, colors.chipBorder, shape).padding(10.dp)) {
        SamplePassage(passage, Modifier.padding(horizontal = 4.dp).drawWithContent {
            drawContent()
            val layout = textLayout ?: return@drawWithContent
            val radius = 5.dp.toPx()
            fun handle(index: Int, atStart: Boolean) {
                val bounds = layout.getBoundingBox(index)
                val left = (layout.getBidiRunDirection(index) == ResolvedTextDirection.Ltr) == atStart
                val x = if (left) bounds.left - radius / 2 else bounds.right + radius / 2
                drawCircle(colors.accent, radius, Offset(x, bounds.bottom))
            }
            handle(selection.start, atStart = true)
            handle(selection.end - 1, atStart = false)
        }.padding(bottom = 6.dp)) { textLayout = it }
        Column(modifier.widthIn(max = maxWidth).then(if (fill) Modifier.fillMaxWidth() else Modifier)
            .selectionResultSurface().padding(8.dp), content = content)
    }
}

@Composable
private fun SelectionSheetSample(
    passage: AnnotatedString, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit,
) {
    val colors = Ember.colors
    val scrim = if (Ember.style.isEink) Color.Transparent else emberSheetScrim(colors)
    val frameShape = RoundedCornerShape(20.dp)
    val sheetShape = RoundedCornerShape(topStart = SHEET_TOP_RADIUS, topEnd = SHEET_TOP_RADIUS)
    Column(Modifier.fillMaxWidth().border(Ember.style.border, colors.chipBorder, frameShape).clipFill(colors.bg, frameShape)) {
        Box(Modifier.fillMaxWidth()) {
            SamplePassage(passage, Modifier.padding(12.dp))
            Box(Modifier.matchParentSize().background(scrim))
        }
        Box(Modifier.fillMaxWidth().background(scrim)) {
            Column(
                modifier.fillMaxWidth()
                    .border(Ember.style.border, colors.chipBorder, sheetShape).clipFill(colors.surface, sheetShape)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(Modifier.align(Alignment.CenterHorizontally).size(40.dp, 4.dp).background(colors.ink2, CircleShape))
                content()
            }
        }
    }
}

@Composable
private fun SaveWordSheetPreview(passage: AnnotatedString, selected: String, onShowMenu: () -> Unit) {
    val colors = Ember.colors
    val title = stringResource(StringRes.dictionary_save_word)
    val pane = stringResource(StringRes.selection_menu_save_word_sheet_preview)
    SelectionSheetSample(passage, Modifier.testTag("save-word-sheet-preview").semantics { paneTitle = pane }) {
        EmberSheetTitle(title)
        Text(selected, style = Ember.type.label, color = colors.ink)
        Text(stringResource(StringRes.selection_menu_sample_definition), style = Ember.type.meta, color = colors.ink2)
        // The confirmation controls illustrate the reader. Show menu switches the sample.
        Box(Modifier.fillMaxWidth().clipFill(colors.accent, CircleShape)
            .noSessionReplay().clearAndSetSemantics { hideFromAccessibility() }
            .padding(horizontal = 12.dp, vertical = 7.dp), contentAlignment = Alignment.Center) {
            Text(title, style = Ember.type.label, color = colors.onAccent)
        }
        WholeWordRow(Modifier.fillMaxWidth(), start = {
            Text(stringResource(StringRes.general_cancel), Modifier.border(Ember.style.border, colors.chipBorder, CircleShape)
                .noSessionReplay().clearAndSetSemantics { hideFromAccessibility() }
                .padding(horizontal = 12.dp, vertical = 7.dp), style = Ember.type.label, color = colors.ink)
        }, end = {
            EmberButton(stringResource(StringRes.selection_menu_show_menu), onShowMenu, style = EmberButtonStyle.Text)
        })
    }
}

@Composable
private fun TranslationSheetPreview(passage: AnnotatedString, selected: String, onShowMenu: () -> Unit) {
    SelectionSheetSample(passage, Modifier.testTag("translation-sheet-preview")) {
        Text(stringResource(StringRes.lookup_translate), style = Ember.type.screenTitle, color = Ember.colors.ink,
            modifier = Modifier.semantics { heading() })
        TranslationResultBlock(stringResource(StringRes.langmode_original), selected,
            stringResource(StringRes.langmode_play_original), canPlay = false, modifier = Modifier) {}
        DictionaryPill(stringResource(StringRes.selection_menu_show_menu), onShowMenu, Modifier.fillMaxWidth())
        TranslationResultBlock(stringResource(StringRes.langmode_translation, languageDisplayName("sl")),
            stringResource(StringRes.selection_menu_sample_translation_word),
            stringResource(StringRes.langmode_play_translation), canPlay = false, modifier = Modifier) {}
        DictionaryPill(stringResource(StringRes.langmode_close), {}, Modifier.fillMaxWidth(), enabled = false)
    }
}

@Composable
private fun NoteSheetPreview(passage: AnnotatedString, selected: String, onShowMenu: () -> Unit) {
    val colors = Ember.colors
    val quoteBar = if (Ember.style.isEink) colors.ink else colors.highlights.of(HighlightColor.Default).bar
    SelectionSheetSample(passage, Modifier.testTag("note-sheet-preview")) {
        SheetTitleRow(stringResource(StringRes.saved_note_label), onClose = null)
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.width(4.dp).fillMaxHeight().clipFill(quoteBar, RoundedCornerShape(2.dp)))
            Text(selected, style = quoteStyle(), color = colors.ink2)
        }
        NoteEditorField("", Modifier.heightIn(min = 76.dp))
        EmberButton(stringResource(StringRes.selection_menu_show_menu), onShowMenu, Modifier.fillMaxWidth(),
            style = EmberButtonStyle.Text)
        EmberButton(stringResource(StringRes.saved_note_save), {}, Modifier.fillMaxWidth(), enabled = false)
    }
}

@Composable
internal fun SelectionShortcutList(
    shortcuts: List<SelectionShortcut>, capabilities: SelectionMenuCapabilities, translationPreview: Boolean, syncedShortcut: SelectionShortcut?,
    onReplace: (SelectionShortcut) -> Unit, onChange: (List<SelectionShortcut>) -> Unit, onAdd: () -> Unit,
) {
    val syncRow = remember { BringIntoViewRequester() }
    val syncFocus = remember { FocusRequester() }
    LaunchedEffect(syncedShortcut) {
        if (syncedShortcut != null && syncedShortcut in shortcuts) {
            withFrameNanos { }
            syncRow.bringIntoView()
            syncFocus.requestFocus()
        }
    }
    fun move(index: Int, offset: Int) = onChange(shortcuts.toMutableList().apply { add(index + offset, removeAt(index)) })
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(StringRes.selection_menu_shortcuts), color = Ember.colors.ink, style = Ember.type.label,
                modifier = Modifier.weight(1f).semantics { heading() })
            EditorHint(stringResource(StringRes.selection_menu_count, shortcuts.size, SelectionMenuConfig.MAX_SHORTCUTS))
        }
        EditorHint(stringResource(if (shortcuts.isEmpty()) StringRes.selection_menu_empty_hint else StringRes.selection_menu_replace_hint))
        if (syncedShortcut != null && syncedShortcut in shortcuts) {
            Text(stringResource(StringRes.selection_menu_shortcut_already_pinned, selectionShortcutLabel(syncedShortcut)),
                style = Ember.type.meta, color = Ember.colors.ink2,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        if (shortcuts.isNotEmpty()) EmberCard(contentPadding = 0.dp) {
            shortcuts.forEachIndexed { index, shortcut ->
                if (index > 0) EmberRowDivider()
                val label = selectionShortcutLabel(shortcut)
                val replace = stringResource(StringRes.selection_menu_replace_a11y, label, index + 1)
                val name: @Composable (Modifier) -> Unit = { modifier ->
                    val synced = if (shortcut == syncedShortcut) Modifier.bringIntoViewRequester(syncRow).focusRequester(syncFocus) else Modifier
                    Row(modifier.then(synced).heightIn(min = 48.dp).emberFocusRing(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button) { onReplace(shortcut) }.semantics { contentDescription = replace }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text((index + 1).toString(), style = Ember.type.meta, color = Ember.colors.ink2)
                        Column(Modifier.weight(1f)) {
                            Text(label, style = Ember.type.label, color = Ember.colors.ink)
                            selectionShortcutHint(shortcut, capabilities, translationPreview)?.let { EditorHint(it) }
                        }
                        EmberChevron()
                    }
                }
                val controls: @Composable () -> Unit = {
                    Row {
                        IconButton({ move(index, -1) }, Modifier.size(48.dp), enabled = index > 0) {
                            Icon(Icons.Outlined.KeyboardArrowUp, stringResource(StringRes.audiobook_move_up, label))
                        }
                        IconButton({ move(index, 1) }, Modifier.size(48.dp), enabled = index < shortcuts.lastIndex) {
                            Icon(Icons.Outlined.KeyboardArrowDown, stringResource(StringRes.audiobook_move_down, label))
                        }
                        IconButton({ onChange(shortcuts - shortcut) }, Modifier.size(48.dp)) {
                            Icon(Icons.Outlined.Remove, stringResource(StringRes.selection_menu_remove, label))
                        }
                    }
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    if (maxWidth < 280.dp || LocalDensity.current.fontScale > 1.3f && maxWidth < 360.dp) {
                        Column { name(Modifier.fillMaxWidth()); Box(Modifier.align(Alignment.End)) { controls() } }
                    } else Row(verticalAlignment = Alignment.CenterVertically) { name(Modifier.weight(1f)); controls() }
                }
            }
        }
        if (shortcuts.size < SelectionMenuConfig.MAX_SHORTCUTS) EmberButton(stringResource(StringRes.selection_menu_add), onAdd,
            modifier = Modifier.fillMaxWidth(), style = EmberButtonStyle.Outline)
    }
}
