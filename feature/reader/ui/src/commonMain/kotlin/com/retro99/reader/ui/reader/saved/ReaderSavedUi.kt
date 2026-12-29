package com.retro99.reader.ui.reader.saved

import com.retro99.base.ui.translate.languageDisplayName
import com.retro99.dictionary.DefinitionState
import com.retro99.reader.ui.reader.SelectionBackHandler
import com.retro99.saved.ui.selection.QuickLookupActions
import com.retro99.saved.ui.selection.SelectionResultContent
import com.retro99.saved.ui.selection.selectionResultSurface
import com.retro99.saved.ui.selection.SelectionMenuConfig
import com.retro99.saved.ui.selection.SelectionMenuPreview
import com.retro99.saved.ui.selection.SelectionOpening
import com.retro99.saved.ui.selection.SelectionShortcut
import com.retro99.saved.ui.selection.SelectionMenuRow
import resources.translations.dictionary_downloading
import resources.translations.dictionary_english_only
import resources.translations.dictionary_no_definition
import resources.translations.dictionary_not_downloaded
import resources.translations.langmode_downloading
import resources.translations.langmode_download_title
import resources.translations.langmode_no_book_language
import resources.translations.langmode_same_language
import resources.translations.langmode_translating
import resources.translations.selection_menu_full_entry
import resources.translations.selection_menu_show_menu
import resources.translations.selection_menu_translation
import com.retro99.base.ui.replay.noSessionReplay
import androidx.compose.foundation.background
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.foundation.layout.Spacer
import resources.translations.general_back
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.round
import androidx.compose.ui.zIndex
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberRowDivider
import com.retro99.saved.ui.dictionary.LookupPlatform
import org.koin.compose.koinInject
import com.retro99.base.ui.compose.EmberDialogSize
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberSheetTitle
import com.retro99.base.ui.compose.emberSheetPadding
import com.retro99.base.ui.compose.emberFocusRing
import com.retro99.reader.ui.navigator.PageRect
import com.retro99.saved.domain.model.HighlightColor
import com.retro99.saved.domain.SavedItemsExport
import com.retro99.saved.domain.model.SavedItemType
import com.retro99.saved.ui.HighlightColorDots
import com.retro99.saved.ui.HighlightExportSheet
import com.retro99.saved.ui.SavedItemDetailSheet
import com.retro99.saved.ui.SavedNoteEditorSheet
import com.retro99.base.ui.compose.EmberUndoBar
import com.retro99.saved.ui.QuoteCardSheet
import com.retro99.saved.ui.QuoteClipRequest
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.ui.of
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.lookup_notice_trimmed
import resources.translations.lookup_loading
import resources.translations.lookup_look_up_in
import resources.translations.xray_title
import resources.translations.xray_first_description
import resources.translations.xray_first_label
import resources.translations.xray_mentions_partial
import resources.translations.xray_mentions_read
import resources.translations.xray_neighbours
import resources.translations.xray_show_all_mentions
import resources.translations.xray_show_all_quotes
import resources.translations.xray_show_fewer
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.ui.text.style.TextDecoration
import com.retro99.translations.PluralRes
import org.jetbrains.compose.resources.pluralStringResource
import resources.translations.lookup_notice_no_app
import resources.translations.lookup_notice_blocked
import resources.translations.lookup_notice_failed
import resources.translations.lookup_translate
import resources.translations.lookup_notice_title
import resources.translations.lookup_notice_body_web
import resources.translations.lookup_notice_empty
import resources.translations.lookup_notice_no_definition
import resources.translations.lookup_notice_body
import resources.translations.lookup_notice_cancel
import resources.translations.lookup_notice_continue
import resources.translations.lookup_notice_turn_off
import resources.translations.saved_bar_add_note
import resources.translations.saved_bar_bookmark_removed
import resources.translations.saved_bar_bookmarked
import resources.translations.saved_bar_highlight_removed
import resources.translations.saved_bar_word_removed
import resources.translations.saved_bar_highlighted
import resources.translations.dictionary_save_word
import resources.translations.dictionary_saved
import resources.translations.general_cancel
import resources.translations.selection_menu_word_save_failed
import resources.translations.selection_menu_word_no_entry
import resources.translations.selection_menu_word_saved
import resources.translations.selection_menu_word_already_saved
import resources.translations.saved_bar_undo
import resources.translations.saved_ribbon_a11y
import resources.translations.saved_select_note
import resources.translations.saved_too_long
import kotlin.math.roundToInt
import com.retro99.base.ui.compose.clipFill

/** Page highlight fills, independent of the profile/chrome theme. */
private val ReaderDayHighlights = com.retro99.base.ui.compose.EmberDayHighlights.let { palette ->
    palette.copy(
        amber = palette.amber.copy(fill = Color(0xFFFBE3A6), bar = Color.Black.copy(alpha = 0.12f)),
        rose = palette.rose.copy(fill = Color(0xFFF8CFCB), bar = Color.Black.copy(alpha = 0.12f)),
        sage = palette.sage.copy(fill = Color(0xFFD3E6C4), bar = Color.Black.copy(alpha = 0.12f)),
        sky = palette.sky.copy(fill = Color(0xFFCCE0F2), bar = Color.Black.copy(alpha = 0.12f)),
    )
}

private val ReaderNightHighlights = com.retro99.base.ui.compose.EmberHighlights(
    amber = com.retro99.base.ui.compose.EmberHighlightColor(Color(0xFF6B4E16), Color.Transparent),
    rose = com.retro99.base.ui.compose.EmberHighlightColor(Color(0xFF6A2F2B), Color.Transparent),
    sage = com.retro99.base.ui.compose.EmberHighlightColor(Color(0xFF34502A), Color.Transparent),
    sky = com.retro99.base.ui.compose.EmberHighlightColor(Color(0xFF27465F), Color.Transparent),
)

/** The toolbar dots follow the page mode, independently of the app's chrome palette. */
internal fun selectionToolbarHighlightPalette(isDarkPage: Boolean) =
    if (isDarkPage) ReaderNightHighlights else ReaderDayHighlights

/** "Bookmarked · Add note · Undo", "Bookmark removed · Undo", or a refusal. */
@Composable
internal fun SavedBarHost(
    bar: SavedBar?,
    onSaved: (SavedAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (bar == null) return
    val undo = stringResource(StringRes.saved_bar_undo)
    when (bar) {
        is SavedBar.BookmarkAdded -> EmberUndoBar(
            message = stringResource(StringRes.saved_bar_bookmarked),
            undoLabel = undo,
            onUndo = { onSaved(SavedAction.BarUndo) },
            showBookmarkIcon = true,
            actionLabel = stringResource(StringRes.saved_bar_add_note),
            onAction = { onSaved(SavedAction.BarAddNote) },
            modifier = modifier,
        )
        is SavedBar.WordSaved -> EmberUndoBar(
            message = stringResource(if (bar.alreadySaved) StringRes.selection_menu_word_already_saved else StringRes.selection_menu_word_saved, bar.word),
            undoLabel = undo.takeUnless { bar.alreadySaved },
            onUndo = { onSaved(SavedAction.BarUndo) },
            modifier = modifier,
        )
        is SavedBar.Removed -> EmberUndoBar(
            message = stringResource(
                when {
                    bar.items.all { item -> item.type == SavedItemType.Bookmark } -> StringRes.saved_bar_bookmark_removed
                    bar.items.all { item -> item.type == SavedItemType.Word } -> StringRes.saved_bar_word_removed
                    else -> StringRes.saved_bar_highlight_removed
                },
            ),
            undoLabel = undo,
            onUndo = { onSaved(SavedAction.BarUndo) },
            modifier = modifier,
        )
        is SavedBar.Highlighted -> EmberUndoBar(
            message = stringResource(StringRes.saved_bar_highlighted),
            undoLabel = undo,
            onUndo = { onSaved(SavedAction.BarUndo) },
            modifier = modifier,
        )
        is SavedBar.TooLong -> EmberUndoBar(
            message = stringResource(StringRes.saved_too_long),
            undoLabel = null,
            onUndo = { onSaved(SavedAction.BarDismiss) },
            modifier = modifier,
        )
        is SavedBar.Handoff -> EmberUndoBar(
            message = stringResource(
                when (bar.notice) {
                    HandoffNotice.Trimmed -> StringRes.lookup_notice_trimmed
                    HandoffNotice.NoApp -> StringRes.lookup_notice_no_app
                    HandoffNotice.NoDefinition -> StringRes.lookup_notice_no_definition
                    HandoffNotice.Failed -> StringRes.lookup_notice_failed
                    HandoffNotice.Blocked -> StringRes.lookup_notice_blocked
                    HandoffNotice.Empty -> StringRes.lookup_notice_empty
                },
            ),
            undoLabel = null,
            onUndo = { onSaved(SavedAction.BarDismiss) },
            modifier = modifier,
        )
    }
}

/** The ribbon at the top-right of a bookmarked page; tapping it opens the bookmark. */
@Composable
internal fun PageRibbon(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val color = if (Ember.style.isEink) Ember.colors.ink else Ember.colors.accent
    val description = stringResource(StringRes.saved_ribbon_a11y)
    Box(
        modifier
            .size(width = 44.dp, height = 44.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.TopEnd,
    ) {
        Box(Modifier.size(width = 18.dp, height = 32.dp).clipFill(color, RibbonShape))
    }
}

private val RibbonShape = GenericShape { size, _ ->
    moveTo(0f, 0f)
    lineTo(size.width, 0f)
    lineTo(size.width, size.height)
    lineTo(size.width / 2f, size.height * 0.78f)
    lineTo(0f, size.height)
    close()
}

/** Maps the reader's speak-word status onto the dictionary UI's small state. */
internal fun SpeakWordStatus.toSpeakUi(): com.retro99.saved.ui.dictionary.SpeakWordUi =
    com.retro99.saved.ui.dictionary.SpeakWordUi(
        visible = visible,
        phase = when (state) {
            com.retro99.reader.ui.tts.SpeakWordState.Idle -> com.retro99.saved.ui.dictionary.SpeakWordPhase.Idle
            is com.retro99.reader.ui.tts.SpeakWordState.Preparing -> com.retro99.saved.ui.dictionary.SpeakWordPhase.Preparing
            com.retro99.reader.ui.tts.SpeakWordState.Speaking -> com.retro99.saved.ui.dictionary.SpeakWordPhase.Speaking
        },
        voiceName = (state as? com.retro99.reader.ui.tts.SpeakWordState.Preparing)?.voiceName.orEmpty(),
        failure = failureSerial != null,
    )

/**
 * A reader selection's configured actions, quick preview and overflow. The card anchors beside the selection.
 *
 * @param pageTopDp where the page's top edge sits inside this box, in dp.
 */
@Composable
fun SelectionToolbar(
    selection: ReaderTextSelection,
    definition: com.retro99.dictionary.DefinitionState? = null,
    xray: XRayState? = null,
    speakWord: com.retro99.saved.ui.dictionary.SpeakWordUi = com.retro99.saved.ui.dictionary.SpeakWordUi(),
    pageTopDp: Float,
    bottomObstructionDp: Float,
    topObstructionDp: Float,
    isDarkPage: Boolean,
    onSaved: (SavedAction) -> Unit,
    modifier: Modifier = Modifier,
    readFromHere: Boolean = false,
    translate: Boolean = false,
    /** "Translate sentence" (language mode is on for this book). */
    sentence: Boolean = false,
    /** Cast is on for the book: the card offers "This is...". */
    thisIs: Boolean = false,
    /** The selection is a word or a short name that can be given its own pronunciation. */
    fixPronunciation: Boolean = false,
    /** "Ask this book" about the selected words. */
    askBook: Boolean = false,
    config: SelectionMenuConfig = SelectionMenuConfig(),
    automaticOpening: SelectionOpening? = null,
    previewTranslation: SentenceSheetState? = null,
    onCustomize: (() -> Unit)? = null,
) {
    val colors = Ember.colors
    val eink = Ember.style.isEink
    val rect = selection.text.rect ?: return
    val density = LocalDensity.current
    BoxWithConstraints(modifier.zIndex(1f)) {
        val scale = selection.text.viewport?.width?.takeIf { it > 0 }?.let { constraints.maxWidth / it }
            ?: density.density.toDouble()
        val pageTopPx = with(density) { pageTopDp.dp.roundToPx() }
        val topPx = pageTopPx + (rect.top * scale).roundToInt()
        val bottomPx = pageTopPx + (rect.bottom * scale).roundToInt()
        val availableTop = with(density) { topObstructionDp.dp.roundToPx() }
        val availableBottom = constraints.maxHeight - with(density) { bottomObstructionDp.dp.roundToPx() }
        val aboveGap = with(density) { 12.dp.roundToPx() }
        val belowGap = with(density) { 32.dp.roundToPx() }
        val viewport = selection.text.viewport
        // Android: the insets, containerSize, anchorBounds and the returned offset are all in the app window's
        // px (edge to edge); the positioner's windowSize is the visible display frame, so x never uses it.
        // iPhone: the root view's px, assumed the same space (only unit-tested there).
        val sideInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
        val safeLeft = sideInsets.getLeft(density, LayoutDirection.Ltr)
        val safeRight = LocalWindowInfo.current.containerSize.width - sideInsets.getRight(density, LayoutDirection.Ltr)
        // The one-row height, kept while More is open so the open toolbar stays on the row's side of the selection (QA-BUG-2450).
        var collapsedPx by remember(selection) { mutableStateOf(0) }
        var more by remember(selection) { mutableStateOf(false) }
        var colours by remember(selection) { mutableStateOf(false) }
        val quickLookUp = automaticOpening == SelectionOpening.LookUp
        val showDefinition = quickLookUp || (config.activePreview == SelectionMenuPreview.Definition && selection.isSingleWord)
        val showTranslation = !quickLookUp && config.activePreview == SelectionMenuPreview.Translation
        val available = selectionAvailableShortcuts(selection.isSingleWord, definition is DefinitionState.Found,
            readFromHere, translate || showTranslation, sentence, thisIs, askBook, fixPronunciation)
        val shortcuts = config.shortcuts.filter { it in available }
        val openDefinition = { onSaved(SavedAction.LookUpSelection) }
        val perform: (SelectionShortcut) -> Unit = { shortcut ->
            when (shortcut) {
                SelectionShortcut.Highlight -> if (eink) onSaved(SavedAction.Highlight(HighlightColor.Default)) else { more = false; colours = true }
                SelectionShortcut.Copy -> onSaved(SavedAction.CopySelection)
                SelectionShortcut.LookUp -> openDefinition()
                SelectionShortcut.Listen -> onSaved(SavedAction.ReadFromHere)
                SelectionShortcut.Note -> onSaved(SavedAction.NoteSelection)
                SelectionShortcut.Search -> onSaved(SavedAction.SearchSelection)
                SelectionShortcut.Share -> onSaved(SavedAction.ShareSelection)
                SelectionShortcut.QuoteCard -> onSaved(SavedAction.QuoteCardSelection)
                SelectionShortcut.Translate -> onSaved(if (showTranslation) SavedAction.PreviewTranslationDetails else SavedAction.TranslateSelection)
                SelectionShortcut.TranslateSentence -> onSaved(SavedAction.TranslateSentence)
                SelectionShortcut.ThisIs -> onSaved(SavedAction.ThisIs)
                SelectionShortcut.Ask -> onSaved(SavedAction.AskSelection)
                SelectionShortcut.FixPronunciation -> onSaved(SavedAction.FixPronunciation)
                SelectionShortcut.SaveWord -> onSaved(SavedAction.SaveSelectionWord)
            }
        }
        if (onCustomize != null) SelectionBackHandler {
            when {
                more -> more = false
                colours -> colours = false
                else -> onSaved(SavedAction.DismissSelection)
            }
        }
        fun bottomOfReader(anchor: IntRect, window: IntSize) = minOf(availableBottom, window.height - anchor.top)
        fun selectionInReader(anchor: IntRect, window: IntSize): IntRect {
            if (viewport != null && viewport.window && viewport.width > 0) {
                return selectionRectInWindow(rect, viewport.width, window).translate(-anchor.left, -anchor.top)
            }
            return IntRect((rect.left * scale).roundToInt(), topPx, (rect.right * scale).roundToInt(), bottomPx)
        }
        val overflowMinimum = with(density) { (if (onCustomize == null) 72.dp else 122.dp).roundToPx() }
        var shortcutHeight by remember(selection) { mutableStateOf(0) }
        val position = object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                val floor = bottomOfReader(anchorBounds, windowSize)
                if (viewport != null && viewport.window && viewport.width > 0) {
                    return selectionToolbarWindowOffset(rect, viewport.width, windowSize, anchorBounds, popupContentSize,
                        availableTop, floor, aboveGap, belowGap, collapsedPx, expanded = more)
                }
                val rectInReader = selectionInReader(anchorBounds, windowSize)
                val height = popupContentSize.height
                val y = if (more) {
                    selectionToolbarYOpen(rectInReader.top, rectInReader.bottom, height, collapsedPx, availableTop, floor, aboveGap, belowGap)
                } else {
                    selectionToolbarY(rectInReader.top, rectInReader.bottom, height, availableTop, floor, aboveGap, belowGap)
                }
                val centre = rectInReader.center.x
                return IntOffset(selectionToolbarBoxX(centre, popupContentSize.width, anchorBounds, safeLeft, safeRight), anchorBounds.top + y)
            }
        }
        InWindowCard(position, heightLimit = { anchor, window ->
            val floor = bottomOfReader(anchor, window)
            if (more) {
                val rectInReader = selectionInReader(anchor, window)
                selectionMoreCardHeight(rectInReader.top, rectInReader.bottom, shortcutHeight + overflowMinimum,
                    availableTop, floor, aboveGap, belowGap)
            } else (floor - availableTop).coerceAtLeast(0)
        }) {
            val cardWidth = minOf(maxWidth, if (quickLookUp) 320.dp else 480.dp)
            val compactCard = !more && !colours && !showDefinition && !showTranslation && shortcuts.size <= 2
            Box(
                Modifier
                    .onSizeChanged { if (!more) collapsedPx = it.height }
                    .padding(horizontal = 16.dp)
                    .then(if (compactCard) Modifier.widthIn(max = cardWidth) else Modifier.width(cardWidth))
                    .selectionResultSurface(eink),
            ) {
                val scroll = if (more) Modifier else Modifier.verticalScroll(rememberScrollState())
                Column(scroll.padding(8.dp)) {
                    if (colours && !eink) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            val back = stringResource(StringRes.general_back)
                            IconButton(onClick = { colours = false }, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, back, tint = colors.ink)
                            }
                            HighlightColorDots(
                                selected = null,
                                onSelect = { color -> onSaved(SavedAction.Highlight(color)) },
                                palette = selectionToolbarHighlightPalette(isDarkPage),
                                compact = true,
                            )
                            Spacer(Modifier.weight(1f))
                            ToolbarButton(stringResource(StringRes.saved_select_note), { onSaved(SavedAction.NoteSelection) }, Modifier.widthIn(min = 72.dp))
                        }
                    } else {
                        if (!more && (showDefinition || showTranslation)) {
                            SelectionPreview(showDefinition, selection.text.quote, definition, previewTranslation,
                                onDetails = { if (showDefinition) openDefinition() else onSaved(SavedAction.PreviewTranslationDetails) })
                        }
                        if (quickLookUp) {
                            QuickLookupActions(openDefinition) { onSaved(SavedAction.ShowSelectionMenu) }
                        } else {
                            SelectionMenuRow(shortcuts, fullEntry = showDefinition, onShortcut = perform, onMore = { more = !more },
                                modifier = Modifier.onSizeChanged { shortcutHeight = it.height })
                        }
                    }
                    if (more) {
                        EmberRowDivider(Modifier.padding(top = 4.dp))
                        Column(Modifier.weight(1f, fill = false).padding(top = 6.dp).verticalScroll(rememberScrollState())) {
                            xray?.let { XRayStrip(it, xrayStripMaxHeightDp(with(density) { (availableBottom - availableTop).toDp().value }), onJump = { onSaved(SavedAction.XRayJumpToFirst) }) }
                            SelectionOverflowActions(available.filterNot { it in shortcuts }, showDefinition, perform)
                        }
                        if (onCustomize != null) SelectionOverflowCustomize(onCustomize)
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectionPreview(
    definition: Boolean,
    word: String,
    result: DefinitionState?,
    translation: SentenceSheetState?,
    onDetails: () -> Unit,
) {
    val title = if (definition) (result as? DefinitionState.Found)?.entry?.headword ?: word
        else translation?.let { languageDisplayName(it.to) } ?: stringResource(StringRes.selection_menu_translation)
    val text = if (definition) when (result) {
        null -> stringResource(StringRes.lookup_loading)
        is DefinitionState.Found -> result.entry.firstSense.gloss
        is DefinitionState.NotFound -> stringResource(StringRes.dictionary_no_definition, word)
        DefinitionState.EnglishOnly -> stringResource(StringRes.dictionary_english_only)
        is DefinitionState.Pack -> if (result.state.downloading) stringResource(StringRes.dictionary_downloading, result.state.percent)
            else stringResource(StringRes.dictionary_not_downloaded)
    } else when (val phase = translation?.phase) {
        null, SentencePhase.Translating -> stringResource(StringRes.langmode_translating)
        is SentencePhase.Ready -> phase.translation
        is SentencePhase.NeedsDownload -> stringResource(StringRes.langmode_download_title, phase.languages.joinToString(", ") { languageDisplayName(it) })
        is SentencePhase.Downloading -> stringResource(StringRes.langmode_downloading, languageDisplayName(phase.language))
        is SentencePhase.Failed -> stringResource(failureText(phase.reason))
        SentencePhase.NoBookLanguage -> stringResource(StringRes.langmode_no_book_language)
        SentencePhase.SameLanguage -> stringResource(StringRes.langmode_same_language, title)
    }
    SelectionResultContent(title, text,
        Modifier.noSessionReplay().fillMaxWidth().heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onDetails)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    )
}

/** The tallest the X-Ray strip may be, in dp, given the dp the popup may use in all. */
internal fun xrayStripMaxHeightDp(availableDp: Float): Float = (availableDp - XRAY_REST_DP).coerceIn(80f, 260f)

/** About what the rest of the popup (definition, highlight row, buttons) needs, in dp. */
private const val XRAY_REST_DP = 300f

/** Quotes shown side by side before "Show all". */
internal const val XRAY_PREVIEW_QUOTES = 2

/** How many of [quotes] quotes show: two previews, or all once expanded. */
internal fun xrayVisibleQuotes(quotes: Int, expanded: Boolean): Int = if (expanded) quotes else minOf(quotes, XRAY_PREVIEW_QUOTES)

/** More quotes than the two previews: the "Show all" link exists. */
internal fun xrayCanExpand(quotes: Int): Boolean = quotes > XRAY_PREVIEW_QUOTES

/** The quotes are every mention (not a sample of them), so the link may say "mentions". */
internal fun xrayQuotesAreAllMentions(count: Int, quotes: Int): Boolean = quotes >= count

/** X-Ray: the name's story so far, in the definition strip's own type; works for people, places, groups and things. */
@Composable
private fun XRayStrip(state: XRayState, maxHeightDp: Float, onJump: () -> Unit) {
    val colors = Ember.colors
    val eink = Ember.style.isEink
    val card = state.card
    var expanded by remember(card.name) { mutableStateOf(false) }
    Column(Modifier.noSessionReplay().fillMaxWidth()) {
        // Expanded, the card's own More column scrolls: a second, smaller scroller would hide "Show fewer".
        Column(Modifier.fillMaxWidth().then(if (expanded) Modifier else Modifier.heightIn(max = maxHeightDp.dp).verticalScroll(rememberScrollState())).padding(horizontal = 8.dp, vertical = 8.dp)) {
            Text(stringResource(StringRes.xray_title).uppercase(), style = Ember.type.eyebrow, color = colors.ink2)
            Text(card.name, style = Ember.type.screenTitle.copy(fontSize = 22.sp, lineHeight = 28.sp), color = colors.ink,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(pluralStringResource(if (card.partial) PluralRes.xray_mentions_partial else PluralRes.xray_mentions_read, card.count, card.count),
                color = colors.ink2, fontSize = 12.sp, lineHeight = 16.sp)
            XRayFirstRow(state.firstTitle, onJump)
            val shown = xrayVisibleQuotes(card.quotes.size, expanded)
            if (expanded) {
                card.quotes.forEachIndexed { index, quote ->
                    XRayQuoteView(quote.text, state.quoteTitles.getOrNull(index), Modifier.fillMaxWidth().padding(top = 8.dp), 12)
                }
            } else if (shown > 0) {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (index in 0 until XRAY_PREVIEW_QUOTES) {
                        val quote = card.quotes.getOrNull(index)
                        if (quote == null) Spacer(Modifier.weight(1f))
                        else XRayQuoteView(quote.text, state.quoteTitles.getOrNull(index), Modifier.weight(1f), 3)
                    }
                }
            }
            if (xrayCanExpand(card.quotes.size)) {
                val label = if (expanded) stringResource(StringRes.xray_show_fewer)
                else if (xrayQuotesAreAllMentions(card.count, card.quotes.size)) pluralStringResource(PluralRes.xray_show_all_mentions, card.quotes.size, card.quotes.size)
                else pluralStringResource(PluralRes.xray_show_all_quotes, card.quotes.size, card.quotes.size)
                Row(
                    Modifier.padding(top = 4.dp).heightIn(min = 48.dp).clickable(role = Role.Button) { expanded = !expanded },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, color = colors.accentText, fontSize = 13.sp, fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline)
                    Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null, Modifier.size(18.dp), tint = colors.accentText)
                }
            }
            if (card.neighbours.isNotEmpty()) {
                Text(stringResource(StringRes.xray_neighbours, card.neighbours.joinToString(", ")), color = colors.ink, fontSize = 13.sp,
                    lineHeight = 18.sp, modifier = Modifier.padding(top = 4.dp))
            }
        }
        Box(Modifier.fillMaxWidth().padding(vertical = 6.dp).height(1.dp).background(colors.line))
    }
}

/** "First appears" with its chapter: a quiet 56dp row that jumps there (the return pill comes with the jump). */
@Composable
private fun XRayFirstRow(chapter: String?, onJump: () -> Unit) {
    val colors = Ember.colors
    val shape = RoundedCornerShape(12.dp)
    val label = stringResource(StringRes.xray_first_label)
    val description = chapter?.let { stringResource(StringRes.xray_first_description, it) } ?: label
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 56.dp).clip(shape)
            .then(if (Ember.style.isEink) Modifier.border(2.dp, colors.ink, shape) else Modifier)
            .clickable(role = Role.Button, onClick = onJump)
            .semantics(mergeDescendants = true) { contentDescription = description }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Filled.Bookmark, null, Modifier.size(18.dp), tint = colors.accentText)
        Text(label, color = colors.accentText, fontSize = 14.sp, fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline)
        if (chapter != null) Text(chapter, color = colors.ink2, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        else Spacer(Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = colors.ink2)
    }
}

/** One quote in the book's own serif, with its chapter underneath. */
@Composable
private fun XRayQuoteView(text: String, chapter: String?, modifier: Modifier, maxLines: Int) {
    val colors = Ember.colors
    Column(modifier) {
        Text("“$text”", style = Ember.type.bookTitle.copy(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal),
            color = colors.ink, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
        if (chapter != null) Text(chapter, color = colors.ink2, fontSize = 11.sp, lineHeight = 15.sp, fontStyle = FontStyle.Italic,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
    }
}

/**
 * Lays [content] out where [position] says, as part of this window's own tree. A Popup is a second
 * window, which the app window's accessibility tree leaves out: TalkBack and uiautomator never saw
 * the selection card in it (QA-BUG-0170). Like a Popup it asks [position] for a spot in window
 * pixels, with this layout's bounds as the anchor, and the card takes no touches outside itself.
 */
@Composable
private fun InWindowCard(
    position: PopupPositionProvider,
    heightLimit: (IntRect, IntSize) -> Int,
    content: @Composable () -> Unit,
) {
    val window = LocalWindowInfo.current.containerSize
    val direction = LocalLayoutDirection.current
    var anchor by remember { mutableStateOf<IntRect?>(null) }
    Layout(
        content = content,
        modifier = Modifier.fillMaxSize().onGloballyPositioned { box ->
            anchor = IntRect(box.positionInWindow().round(), box.size)
        },
    ) { measurables, constraints ->
        val limit = anchor?.let { heightLimit(it, window) } ?: constraints.maxHeight
        val card = measurables.first().measure(constraints.copy(minWidth = 0, minHeight = 0,
            maxHeight = limit.coerceIn(0, constraints.maxHeight)))
        layout(constraints.maxWidth, constraints.maxHeight) {
            val bounds = anchor ?: return@layout // not placed before the first pass has said where it is
            val at = position.calculatePosition(bounds, window, direction, IntSize(card.width, card.height))
            card.place(at.x - bounds.left, at.y - bounds.top)
        }
    }
}

/**
 * Coordinates are relative to the page overlay; full-page selections fall back to its foot. A [height] taller than the
 * one-row [collapsedHeight] is More open: it stays on the side the row took (see [selectionToolbarYOpen]).
 */
internal fun selectionToolbarY(
    top: Int, bottom: Int, height: Int, availableTop: Int, availableBottom: Int, aboveGap: Int, belowGap: Int,
    collapsedHeight: Int = height,
): Int = if (height > collapsedHeight) {
    selectionToolbarYOpen(top, bottom, height, collapsedHeight, availableTop, availableBottom, aboveGap, belowGap)
} else when {
    bottom + belowGap >= availableTop && bottom + belowGap + height <= availableBottom -> bottom + belowGap
    top - aboveGap - height >= availableTop && top - aboveGap <= availableBottom -> top - aboveGap - height
    else -> (availableBottom - height).coerceAtLeast(availableTop)
}

/**
 * Web: the page sits in lanes and below bars, so [rect] is in the browser window's CSS pixels
 * ([viewportWidth] wide) and the panel is placed by the window, over the selection, kept inside
 * the [anchor] box (the reader area, both pages of a spread).
 */
internal fun selectionToolbarWindowOffset(
    rect: PageRect, viewportWidth: Double, windowSize: IntSize, anchor: IntRect, popup: IntSize,
    availableTop: Int, availableBottom: Int, aboveGap: Int, belowGap: Int, collapsedHeight: Int = popup.height,
    expanded: Boolean = popup.height > collapsedHeight,
): IntOffset {
    val relative = selectionRectInWindow(rect, viewportWidth, windowSize).translate(-anchor.left, -anchor.top)
    val y = if (expanded) {
        selectionToolbarYOpen(relative.top, relative.bottom, popup.height, collapsedHeight, availableTop, availableBottom, aboveGap, belowGap)
    } else selectionToolbarY(relative.top, relative.bottom, popup.height, availableTop, availableBottom, aboveGap, belowGap)
    val x = selectionToolbarX(relative.center.x, popup.width, anchor.width)
    return IntOffset(anchor.left + x, anchor.top + y)
}

private fun selectionRectInWindow(rect: PageRect, viewportWidth: Double, window: IntSize): IntRect {
    val scale = window.width / viewportWidth
    return IntRect((rect.left * scale).roundToInt(), (rect.top * scale).roundToInt(),
        (rect.right * scale).roundToInt(), (rect.bottom * scale).roundToInt())
}

/**
 * Android and iPhone: the panel's left edge in the window, centred on the selection ([centre],
 * px from the [anchor]'s left) and kept inside the anchor and between [safeLeft] and [safeRight]
 * (the window's px, the space of [anchor]: its bars and cutout left out). A panel wider than that
 * space is centred in it, as before.
 */
internal fun selectionToolbarBoxX(centre: Int, width: Int, anchor: IntRect, safeLeft: Int, safeRight: Int): Int {
    val left = maxOf(anchor.left, safeLeft)
    val space = minOf(anchor.right, safeRight) - left
    return left + if (width >= space) (space - width) / 2 else selectionToolbarX(centre + anchor.left - left, width, space)
}

/** The panel's left edge: centred on the selection, kept inside the box. */
internal fun selectionToolbarX(centre: Int, width: Int, boxWidth: Int): Int =
    (centre - width / 2).coerceIn(0, (boxWidth - width).coerceAtLeast(0))

@Composable
private fun ToolbarButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val eink = Ember.style.isEink
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier
            .height(48.dp)
            .emberFocusRing(shape)
            .clipFill(colors.bg, shape)
            .then(if (eink) Modifier.border(2.dp, colors.ink, shape) else Modifier)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = colors.ink, fontWeight = FontWeight.Bold, fontSize = 14.sp)
    }
}

/** Detail, note and export sheets, the clipboard, and the colours the page marks are drawn in. */
@Suppress("DEPRECATION")
@Composable
internal fun ReaderSavedHost(
    saved: ReaderSavedState,
    onSaved: (SavedAction) -> Unit,
    isDarkPage: Boolean,
    marginHorizontalDp: Int,
    scroll: Boolean,
    bookTitle: String = "",
    bookAuthor: String = "",
    bookCoverUrl: String? = null,
    /** The book's BCP 47 language, for the language an Anki deck's sentences are spoken in. */
    bookLanguage: String? = null,
    clipRequest: QuoteClipRequest? = null,
    bookLength: com.retro99.books.domain.BookLength? = null,
    positionEntries: List<Pair<String, Long>>? = null,
) {
    var quoteCard by remember { mutableStateOf<SavedItem?>(null) }
    val eink = Ember.style.isEink
    val palette = if (isDarkPage) com.retro99.base.ui.compose.EmberNightHighlights else ReaderDayHighlights
    // The rules take their tone from the page, so a dark page never gets a dark rule.
    val style = SavedMarkStyle(
        fills = HighlightColor.entries.associateWith { color ->
            (if (eink) Color.Transparent else palette.of(color).fill).toArgb()
        },
        rules = HighlightColor.entries.associateWith { color ->
            (if (eink) Color.Black else palette.of(color).line).toArgb()
        },
        eink = eink,
        darkPage = isDarkPage,
        // The bar is the accent, matching the ribbon; e-ink has only black.
        barColor = (if (eink) Color.Black else Ember.colors.accent).toArgb(),
        marginLeftDp = marginHorizontalDp,
        marginRightDp = marginHorizontalDp,
        scroll = scroll,
    )
    LaunchedEffect(style) {
        onSaved(SavedAction.UpdateDecorationStyle(style))
    }

    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    LaunchedEffect(saved.effect) {
        when (val effect = saved.effect) {
            is SavedEffect.Copy -> {
                clipboard.setText(AnnotatedString(effect.text))
                onSaved(SavedAction.EffectHandled(effect.serial))
            }
            null -> Unit
        }
    }

    saved.sentence?.let { SentenceSheet(it, selectedText = saved.selectionTranslationExpanded, offerOutside = saved.translateOffered, onSaved = onSaved) }
    if (saved.showsSaveWordSheet) SelectionWordSheet(saved, onSaved)
    if (saved.translateNotice) TranslateNoticeSheet(
        onContinue = { onSaved(SavedAction.TranslateNoticeContinue) },
        onTurnOff = { onSaved(SavedAction.TranslateNoticeTurnOff) },
        onCancel = { onSaved(SavedAction.TranslateNoticeCancel) },
    )
    saved.lookUp?.let { LookUpSheet(it, saved.definition, onSaved) }
    saved.dictionaryEntry?.let { entry ->
        val item = saved.detail?.takeIf { it.type == SavedItemType.Word }
        com.retro99.saved.ui.dictionary.DictionaryEntrySheet(entry,
            onDismiss = { onSaved(SavedAction.CloseDictionary); onSaved(SavedAction.CloseDetail) },
            onCopy = { onSaved(SavedAction.CopyDefinition) },
            onHighlight = if (saved.dictionarySelection != null) ({ onSaved(SavedAction.HighlightDictionaryWord) }) else null,
            onSave = if (saved.dictionarySelection != null) ({ onSaved(SavedAction.SaveWord) }) else null,
            saved = saved.dictionarySaved,
            error = if (saved.dictionarySaveFailed) stringResource(StringRes.selection_menu_word_save_failed) else null,
            onEdit = item?.let { ({ onSaved(SavedAction.CloseDictionary); onSaved(SavedAction.EditNote(it.id)) }) },
            onDelete = item?.let { ({ onSaved(SavedAction.CloseDictionary); onSaved(SavedAction.Remove(it.id)) }) },
            speak = saved.speakWord.toSpeakUi(),
            onSpeak = { onSaved(SavedAction.SpeakWord) },
        )
    }
    saved.detail?.takeIf { it.type != SavedItemType.Word }?.let { item ->
        SavedItemDetailSheet(
            item = item,
            length = bookLength,
            entries = positionEntries,
            onDismiss = { onSaved(SavedAction.CloseDetail) },
            onColor = { color -> onSaved(SavedAction.SetColor(item.id, color)) },
            onEditNote = { onSaved(SavedAction.EditNote(item.id)) },
            onCopy = { onSaved(SavedAction.Copy(item.id)) },
            onShare = { onSaved(SavedAction.Share(item.id)) },
            onRemove = { onSaved(SavedAction.Remove(item.id)) },
            onShareImage = {
                quoteCard = item
                onSaved(SavedAction.CloseDetail)
            },
        )
    }
    quoteCard?.let { item ->
        QuoteCardSheet(
            quote = item.text.orEmpty(),
            title = bookTitle.ifBlank { item.book.title.orEmpty() },
            author = bookAuthor.ifBlank { item.book.author },
            coverUrl = bookCoverUrl,
            coverKey = null,
            onDismiss = { quoteCard = null },
            clipRequest = clipRequest?.copy(text = item.text.orEmpty()),
        )
    }
    saved.quoteCardText?.let { text ->
        QuoteCardSheet(
            quote = text,
            title = bookTitle,
            author = bookAuthor.takeIf { it.isNotBlank() },
            coverUrl = bookCoverUrl,
            coverKey = null,
            onDismiss = { onSaved(SavedAction.CloseQuoteCard) },
            clipRequest = clipRequest?.copy(text = text),
        )
    }
    saved.noteEditorItem?.let { item ->
        SavedNoteEditorSheet(
            item = item,
            onSave = { text -> onSaved(SavedAction.SaveNote(item.id, text)) },
            onDismiss = { onSaved(SavedAction.CloseNoteEditor) },
            draftText = saved.selectionNoteDraft?.text,
            onDraftChange = saved.selectionNoteDraft?.let { { text -> onSaved(SavedAction.ChangeSelectionNote(text)) } },
            onShowMenu = saved.selectionNoteDraft?.let { { onSaved(SavedAction.ShowSelectionMenu) } },
            onDiscard = saved.selectionNoteDraft?.let { { onSaved(SavedAction.DiscardSelectionNote) } },
        )
    }
    if (saved.isExportVisible) {
        // Only this book here; all books are exported from Notes & highlights.
        HighlightExportSheet(
            thisBook = SavedItemsExport.BookNotes(bookTitle, bookAuthor.takeIf { it.isNotBlank() }, saved.items, language = bookLanguage),
            allBooks = null,
            onExport = { file, save -> onSaved(SavedAction.Export(file, save)) },
            onDismiss = { onSaved(SavedAction.CloseExport) },
        )
    }
}

@Composable
private fun SelectionWordSheet(saved: ReaderSavedState, onSaved: (SavedAction) -> Unit) {
    val word = saved.selection?.text?.quote ?: return
    val definition = saved.definition
    val entry = (definition as? DefinitionState.Found)?.entry
    val confirming = saved.automaticOpening == SelectionOpening.SaveWord
    val alreadySaved = confirming && entry?.let { saved.savedWordItem(it.headword) } != null
    val close = { onSaved(SavedAction.CloseSelectionWord) }
    val showMenu = { onSaved(SavedAction.ShowSelectionMenu) }
    EmberBottomSheet(close, dialogSize = EmberDialogSize.S) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).emberSheetPadding().padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            EmberSheetTitle(stringResource(StringRes.dictionary_save_word))
            if (confirming) Text(word, style = Ember.type.label, color = Ember.colors.ink)
            if (confirming && entry != null) {
                Text(entry.firstSense.gloss, style = Ember.type.meta, color = Ember.colors.ink2,
                    maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
            val status = when {
                alreadySaved -> stringResource(StringRes.selection_menu_word_already_saved, word)
                saved.dictionarySaveFailed -> stringResource(StringRes.selection_menu_word_save_failed)
                definition == null && confirming && !saved.selectionWordUnavailable -> stringResource(StringRes.lookup_loading)
                entry == null -> stringResource(StringRes.selection_menu_word_no_entry)
                else -> null
            }
            status?.let {
                Text(it, color = Ember.colors.ink, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            if (definition is DefinitionState.Pack) {
                com.retro99.saved.ui.dictionary.DefinitionStrip(definition, onMore = {}, onDownload = { onSaved(SavedAction.DownloadDictionary) })
            }
            if (entry != null) {
                EmberButton(
                    stringResource(if (alreadySaved) StringRes.dictionary_saved else StringRes.dictionary_save_word),
                    { onSaved(SavedAction.SaveSelectionWord) }, Modifier.fillMaxWidth(), enabled = !alreadySaved,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = if (confirming) Arrangement.SpaceBetween else Arrangement.Center) {
                if (confirming) EmberButton(stringResource(StringRes.general_cancel), close, style = EmberButtonStyle.Outline)
                EmberButton(stringResource(StringRes.selection_menu_show_menu), showMenu, style = EmberButtonStyle.Text)
            }
        }
    }
}

/** Small ticks on the progress strip at bookmark positions (not highlights). */
@Composable
internal fun BookmarkTicks(ticks: List<Double>, modifier: Modifier = Modifier) {
    if (ticks.isEmpty()) return
    val color = Ember.colors.ink
    BoxWithConstraints(modifier.fillMaxWidth().heightIn(min = 12.dp)) {
        val width = constraints.maxWidth
        val density = LocalDensity.current
        ticks.forEach { tick ->
            val x = (tick.coerceIn(0.0, 1.0) * width).roundToInt() - with(density) { 1.dp.roundToPx() }
            Box(
                Modifier
                    .offset { IntOffset(x, 0) }
                    .size(width = 2.dp, height = 12.dp)
                    .background(color),
            )
        }
        Spacer(Modifier.size(0.dp))
    }
}

/** Look up: waiting while the definition comes, then what the built-in dictionary cannot give, with the way out to the chosen app. */
@Composable
private fun LookUpSheet(sheet: LookUpSheetState, definition: com.retro99.dictionary.DefinitionState?, onSaved: (SavedAction) -> Unit) {
    EmberBottomSheet({ onSaved(SavedAction.CloseLookUp) }, dialogSize = EmberDialogSize.S) {
        Column(Modifier.emberSheetPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            EmberSheetTitle(sheet.word)
            when (val body = lookUpBody(sheet.loading, definition, sheet.word)) {
                LookUpBody.Loading -> Text(stringResource(StringRes.lookup_loading), color = Ember.colors.ink2, fontSize = 15.sp,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                is LookUpBody.Message -> com.retro99.saved.ui.dictionary.DefinitionStrip(body.state, onMore = {}, onDownload = { onSaved(SavedAction.DownloadDictionary) })
                is LookUpBody.Entry -> Unit // the entry has its own sheet, which opens in this one's place
            }
            EmberButton(stringResource(StringRes.lookup_look_up_in), { onSaved(SavedAction.LookUpOutside) }, Modifier.fillMaxWidth(), style = EmberButtonStyle.Outline)
        }
    }
}

/** The first Translate: the selected text is about to leave the device, so say so and let the person stop or turn it off. */
@Composable
private fun TranslateNoticeSheet(onContinue: () -> Unit, onTurnOff: () -> Unit, onCancel: () -> Unit) {
    EmberBottomSheet(onCancel, dialogSize = EmberDialogSize.S) {
        Column(Modifier.emberSheetPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            EmberSheetTitle(stringResource(StringRes.lookup_notice_title))
            Text(
                stringResource(if (koinInject<LookupPlatform>().handoff.opensWebsite) StringRes.lookup_notice_body_web else StringRes.lookup_notice_body),
                color = Ember.colors.ink2, fontSize = 15.sp, lineHeight = 21.sp,
            )
            // One filled main action; Cancel and Turn off are plain text (QA-BUG-2327, 2422).
            EmberButton(stringResource(StringRes.lookup_notice_continue), onContinue, Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EmberButton(stringResource(StringRes.lookup_notice_cancel), onCancel, Modifier.weight(1f), style = EmberButtonStyle.Text, contentColor = Ember.colors.ink2)
                EmberButton(stringResource(StringRes.lookup_notice_turn_off), onTurnOff, Modifier.weight(1f), style = EmberButtonStyle.Text, contentColor = Ember.colors.ink2)
            }
        }
    }
}
