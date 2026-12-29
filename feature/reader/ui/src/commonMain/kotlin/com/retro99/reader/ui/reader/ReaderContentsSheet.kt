package com.retro99.reader.ui.reader

import com.retro99.base.ui.replay.noSessionReplay
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selectableGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.translations.PluralRes
import com.retro99.translations.StringRes
import resources.translations.reader_journey_book_panel
import com.retro99.reader.ui.reader.saved.SavedAction
import com.retro99.reader.ui.reader.saved.SavedBarHost
import com.retro99.saved.ui.SavedBookList
import resources.translations.saved_tab_count
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.general_close
import resources.translations.reader_contents_chapters
import resources.translations.reader_contents_chapter_quantity
import resources.translations.reader_find_clear
import resources.translations.reader_overlay_contents
import resources.translations.reader_comic_pages_tab
import com.retro99.base.ui.compose.clipFill
import resources.translations.book_search_field

/**
 * The reader's Contents sheet: one sheet with Chapters and Saved tabs, a header that
 * honestly says where you are in the book, and no jump-to-percentage card. Every jump
 * (chapter, group or bookmark) closes the sheet.
 */
@Composable
internal fun ReaderContentsSheet(
    state: ReaderViewState,
    onChapterClick: (href: String) -> Unit,
    onSaved: (SavedAction) -> Unit,
    onToggleGroup: (Int) -> Unit,
    onDismiss: () -> Unit,
    footer: (@Composable () -> Unit)? = null,
    /** The reader picked a tab; the sheet shows it at once and [ReaderViewState.contentsTab] follows. */
    onTabSelected: (ContentsTab) -> Unit = {},
    /** prep-chaptersQueue's "Prepare next 3". Nothing to queue means no card. */
    onPrepareNext: (List<String>) -> Unit = {},
    /** Beside the page on a wide web window (ReaderWindow), not over it. */
    docked: Boolean = false,
    /** A comic's Pages grid in place of Chapters (design/PDF_COMICS_DESIGN.md, ComicPages). */
    pagesTab: (@Composable (Modifier) -> Unit)? = null,
    /** False inside the Book panel (R3), which hosts the one sheet. */
    hostSheet: Boolean = true,
    /** The Book panel's tab bar, in place of this sheet's own Chapters and Saved tabs. */
    tabs: (@Composable () -> Unit)? = null,
    belowTabs: (@Composable () -> Unit)? = null,
    /** The Book panel's Chapters field: its "Search the book for" row calls this with the typed words; null leaves the field out (a comic's Pages, the docked sheet). */
    onSearchBook: ((String) -> Unit)? = null,
) {
    val colors = Ember.colors
    val eink = Ember.style.isEink
    val journeyBookPanel = tabs != null && state.hasTextLayer
    val chapterInfo = if (journeyBookPanel) state.journeyChapterInfo else state.chapterInfo
    val toc = state.tableOfContents
    val currentPosition = state.currentPosition
    val location = remember(toc, currentPosition?.href, currentPosition?.progression, state.bookSearchReadingOrder, state.tocAnchorStarts) {
        findTocLocation(toc, currentPosition?.href, currentPosition?.progression, state.bookSearchReadingOrder, state.tocAnchorStarts)
    }
    // Follows the state's tab (Bookmarks opened while Chapters shows) and the reader's own picks.
    var selectedTab by remember(state.contentsTab) { mutableStateOf(state.contentsTab) }
    val compact = LocalWindowWidthClass.current == WindowWidthClass.Compact
    val body: @Composable () -> Unit = {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val short = !docked && sheetIsShort(maxHeight.value)
            val maxSheetHeight = maxHeight * (if (short) 1f else if (tabs != null) bookPanelHeightFraction(compact, docked) else if (docked) 1f else 0.88f)
            CompositionLocalProvider(LocalShortSheet provides short) {
            Column(
                Modifier
                    // Chapter titles, the current chapter and the saved lists are the book's own words.
                    .noSessionReplay()
                    .fillMaxWidth()
                    // Fixed geometry: Chapters, Saved, search and empty states all share one
                    // sheet height, so switching tabs never resizes (jumps) the modal.
                    .height(maxSheetHeight)
                    .then(if (footer == null) Modifier.navigationBarsPadding() else Modifier)
                    .padding(bottom = 8.dp),
            ) {
                ContentsHeader(
                    // The tabs say Chapters and Saved, so the sheet's own title is read (QA-BUG-2297).
                    title = state.bookTitle.takeIf { pagesTab != null && it.isNotBlank() }
                        ?: stringResource(if (journeyBookPanel) StringRes.reader_journey_book_panel else StringRes.reader_overlay_contents),
                    chapterTitle = location?.item?.title ?: currentPosition?.title.orEmpty(),
                    bookPercent = state.progress.bookPercentLabel(),
                    bookTime = state.progress.bookTimeLabel().takeUnless { journeyBookPanel },
                    short = short,
                    onDismiss = onDismiss,
                )
                if (tabs != null) {
                    // The Book panel's tabs: its Chapters and Saved are this sheet's Chapters and Saved.
                    LaunchedEffect(state.contentsTab) { selectedTab = state.contentsTab }
                    tabs()
                } else ContentsTabs(
                    chaptersLabel = stringResource(if (pagesTab != null) StringRes.reader_comic_pages_tab else StringRes.reader_contents_chapters),
                    selectedTab = selectedTab,
                    savedCount = state.saved.items.size,
                    onSelect = {
                        selectedTab = it
                        onTabSelected(it)
                    },
                )
                belowTabs?.invoke()
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (selectedTab) {
                        ContentsTab.CHAPTERS -> if (pagesTab != null) {
                            pagesTab(Modifier.fillMaxSize())
                        } else {
                            val chapters: @Composable ColumnScope.() -> Unit = {
                                // prep-chaptersQueue: the card above the list. It draws
                                // itself only when there is something for it to queue.
                                ContentsPrepareAheadCard(
                                    hrefs = if (short) emptyList() else state.prepareNextHrefs,
                                    isEink = eink,
                                    onPrepare = onPrepareNext,
                                )
                                // Design decision 6: the legend only where there is an
                                // icon for it to explain.
                                if (!journeyBookPanel && !short && contentsShowsAudioLegend(state.preparedChapterStatuses)) {
                                    ContentsAudioLegend(eink)
                                }
                                if (state.contentsFoundByParrot) ContentsFoundNote()
                                ContentsChaptersTab(
                                    toc = toc,
                                    expandedGroups = state.contentsExpandedGroups,
                                    currentFlatIndex = location?.flatIndex,
                                    chapterInfo = chapterInfo,
                                    chapterReadingTimeInfo = state.chapterReadingTimeInfo.takeIf { !journeyBookPanel || chapterInfo != null },
                                    // A chapter over several files (pictures in their own) is measured whole (QA-BUG-NEW-user-email-4).
                                    resourceProgression = state.contentsChapterSpanProgress() ?: currentPosition?.progression,
                                    isEink = eink,
                                    onToggleGroup = onToggleGroup,
                                    onNavigateToHref = onChapterClick,
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                    audioStatuses = if (journeyBookPanel) emptyMap() else state.preparedChapterStatuses,
                                )
                            }
                            // Search is one field, here (QA-BUG-2297, 2397).
                            if (onSearchBook != null) {
                                ChaptersFind(toc, eink, onSearchBook, onChapterClick, Modifier.fillMaxSize(), chapters)
                            } else {
                                Column(Modifier.fillMaxSize()) { chapters() }
                            }
                        }

                        ContentsTab.SAVED -> SavedBookList(
                            items = state.saved.items,
                            length = state.bookLength,
                            entries = com.retro99.saved.ui.savedPositionEntries(state.bookSearchReadingOrder, state.chapterStartProgressions, state.bookLength?.positions),
                            filter = state.saved.filter,
                            onFilter = { onSaved(SavedAction.SetFilter(it)) },
                            isEditing = state.saved.isEditing,
                            syncState = state.saved.syncState,
                            onOpen = { item -> onSaved(SavedAction.GoTo(item.id)) },
                            onDetails = { item -> onSaved(SavedAction.OpenDetail(item.id)) },
                            onDelete = { item -> onSaved(SavedAction.Remove(item.id)) },
                            onToggleEdit = { onSaved(SavedAction.ToggleEditing) },
                            onExport = { onSaved(SavedAction.OpenExport) },
                            onSignIn = null,
                            onBookmarkThisPage = { onSaved(SavedAction.ToggleBookmark) },
                            chipsScroll = short,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    // Deletes from the list are immediate; their Undo shows inside the sheet.
                    SavedBarHost(
                        bar = state.saved.bar,
                        onSaved = onSaved,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
            }
        }
    }
    if (hostSheet) ReaderSheet(docked, onDismiss = onDismiss, footer = footer, dismissInContent = true) { body() } else body()
}

/** The Book panel's one header, the same on Chapters, Saved and the book search, so the tabs under it never move (QA-BUG-2297). */
@Composable
internal fun BookPanelHeader(state: ReaderViewState, onDismiss: () -> Unit) {
    val position = state.currentPosition
    val location = remember(state.tableOfContents, position?.href, position?.progression, state.bookSearchReadingOrder, state.tocAnchorStarts) {
        findTocLocation(state.tableOfContents, position?.href, position?.progression, state.bookSearchReadingOrder, state.tocAnchorStarts)
    }
    ContentsHeader(
        title = stringResource(if (state.hasTextLayer) StringRes.reader_journey_book_panel else StringRes.reader_overlay_contents),
        chapterTitle = location?.item?.title ?: position?.title.orEmpty(),
        bookPercent = state.progress.bookPercentLabel(),
        bookTime = state.progress.bookTimeLabel().takeUnless { state.hasTextLayer },
        onDismiss = onDismiss,
        short = LocalShortSheet.current,
    )
}

@Composable
internal fun ContentsHeader(
    title: String,
    titleSilent: Boolean = false,
    chapterTitle: String,
    bookPercent: String?,
    bookTime: String?,
    onDismiss: () -> Unit,
    /** Sideways: title and position share one line, so the list gets the height (QA-BUG-2446). */
    short: Boolean = false,
) {
    val colors = Ember.colors
    if (short) {
        ContentsHeaderShort(title, titleSilent, chapterTitle, bookPercent, bookTime, onDismiss)
        return
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 14.dp, top = 2.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = Ember.type.cardTitle.copy(fontSize = 24.sp, lineHeight = 30.sp),
                color = colors.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                // In the Book panel the selected tab already says the word (QA-BUG-0822).
                modifier = if (titleSilent) Modifier.noSessionReplay().clearAndSetSemantics {} else Modifier.semantics { heading() },
            )
            val chapter = chapterTitle.trim().takeIf { it.isNotEmpty() }
            if (chapter != null || bookPercent != null) {
                // The title gives way to the percent, which is never cut.
                Row(Modifier.padding(top = 2.dp, end = 8.dp)) {
                    if (chapter != null) {
                        Text(
                            text = chapter,
                            color = colors.ink2,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    if (bookPercent != null) {
                        Text(
                            text = if (chapter != null) " · $bookPercent" else bookPercent,
                            color = colors.ink2,
                            fontSize = 13.sp,
                            maxLines = 1,
                        )
                    }
                }
            }
            // A line of its own, so the chapter title above keeps its width.
            if (bookTime != null) {
                Text(text = bookTime, color = colors.ink2, fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(end = 8.dp))
            }
        }
        LocalReaderPanelPin.current?.invoke()
        IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Default.Close, stringResource(StringRes.general_close), tint = colors.ink)
        }
    }
}

@Composable
internal fun ContentsTabs(
    chaptersLabel: String,
    selectedTab: ContentsTab,
    savedCount: Int,
    onSelect: (ContentsTab) -> Unit,
) {
    val colors = Ember.colors
    val eink = Ember.style.isEink
    val shape = RoundedCornerShape(28.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 8.dp)
            .clipFill(colors.bg, shape)
            .border(1.dp, colors.chipBorder, shape)
            .padding(3.dp)
            .semantics { selectableGroup() },
    ) {
        TabSegment(
            text = chaptersLabel,
            selected = selectedTab == ContentsTab.CHAPTERS,
            isEink = eink,
            onClick = { onSelect(ContentsTab.CHAPTERS) },
            modifier = Modifier.weight(1f),
        )
        TabSegment(
            text = stringResource(StringRes.saved_tab_count, savedCount),
            selected = selectedTab == ContentsTab.SAVED,
            isEink = eink,
            onClick = { onSelect(ContentsTab.SAVED) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
internal fun TabSegment(
    text: String,
    selected: Boolean,
    isEink: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selectedSurface: Boolean = false,
) {
    val colors = Ember.colors
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clipFill(
                when {
                    selected && isEink -> colors.ink
                    selected && selectedSurface -> colors.surfaceSelected
                    selected -> colors.accent
                    else -> androidx.compose.ui.graphics.Color.Transparent
                },
                CircleShape,
            )
            .selectable(selected = selected, role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = when {
                selected && isEink -> colors.surface
                selected && selectedSurface -> colors.ink
                selected -> colors.onAccent
                else -> colors.ink2
            },
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontSize = 14.sp,
        )
    }
}

/** Under this the sheet is a sideways phone's: the header folds to one line and the sheet takes the whole height. */
internal const val SHORT_SHEET_DP = 500f

internal fun sheetIsShort(heightDp: Float): Boolean = heightDp < SHORT_SHEET_DP

/** Set by the Contents sheet when it is short, so its tabs can trim their own padding. */
internal val LocalShortSheet = compositionLocalOf { false }

/** The one-line header: title, then where you are, then Find and Close. */
@Composable
private fun ContentsHeaderShort(
    title: String,
    titleSilent: Boolean,
    chapterTitle: String,
    bookPercent: String?,
    bookTime: String?,
    onDismiss: () -> Unit,
) {
    val colors = Ember.colors
    val where = listOfNotNull(chapterTitle.trim().takeIf { it.isNotEmpty() }, bookPercent, bookTime).joinToString(" · ")
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = title,
            style = Ember.type.cardTitle.copy(fontSize = 20.sp, lineHeight = 26.sp),
            color = colors.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = if (titleSilent) Modifier.noSessionReplay().clearAndSetSemantics {} else Modifier.semantics { heading() },
        )
        Text(
            text = where,
            color = colors.ink2,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 12.dp, end = 8.dp),
        )
        LocalReaderPanelPin.current?.invoke()
        IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Default.Close, stringResource(StringRes.general_close), tint = colors.ink)
        }
    }
}
