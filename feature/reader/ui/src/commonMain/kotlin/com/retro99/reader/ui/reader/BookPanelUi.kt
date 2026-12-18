package com.retro99.reader.ui.reader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selectableGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.clipFill
import com.retro99.books.domain.BookLength
import com.retro99.reader.ui.reader.saved.SavedAction
import com.retro99.translations.StringRes
import resources.translations.reader_overlay_search
import resources.translations.reader_journey_contents
import resources.translations.reader_journey_marks
import org.jetbrains.compose.resources.stringResource
import resources.translations.book_tab_contents
import resources.translations.book_tab_marks
import resources.translations.reader_return_back_page
import resources.translations.reader_return_back_percent
import resources.translations.reader_return_back_place
import resources.translations.reader_return_forward_page
import resources.translations.reader_return_forward_percent
import resources.translations.reader_return_forward_place

/**
 * The Book panel (R3): Contents, Marks and Search in one panel, one sheet. The tab changes the body, never the sheet, so a
 * tab switch does not close and reopen it. Full screen on a phone ([bookPanelHeightFraction]); the Listen panel closes it
 * (`openingListenPanel`), one panel at a time.
 */
@Composable
internal fun ReaderBookPanel(
    state: ReaderViewState,
    dispatch: (ReaderIntent) -> Unit,
    onSaved: (SavedAction) -> Unit,
    onChapterClick: (href: String) -> Unit,
    footer: (@Composable () -> Unit)?,
    docked: Boolean,
) {
    val tab = state.bookTab ?: return
    val dismiss = { dispatch(if (tab == BookTab.SEARCH) ReaderIntent.ToggleBookSearch else ReaderIntent.ToggleToc) }
    val tabs: @Composable (Dp) -> Unit = { inset ->
        BookPanelTabs(
            selected = tab,
            firstJourney = state.hasTextLayer,
            marksCount = state.saved.items.size,
            onSelect = { dispatch(ReaderIntent.SelectBookTab(it)) },
            horizontalInset = inset,
        )
        if (!state.hasTextLayer) ReturnChips(
            history = state.returnHistory,
            length = state.bookLength,
            onBack = { dispatch(ReaderIntent.ReturnBack) },
            onForward = { dispatch(ReaderIntent.ReturnForward) },
            horizontalInset = inset,
            iconsOnly = false,
        )
    }
    ReaderSheet(docked, onDismiss = dismiss, footer = footer, dismissInContent = true) {
        if (tab == BookTab.SEARCH) {
            ReaderSearchSheet(
                state = state, dispatch = dispatch, footer = footer, docked = docked, hostSheet = false,
                header = { BookPanelHeader(state, dismiss) }, tabs = { tabs(24.dp) },
            )
        } else {
            ReaderContentsSheet(
                state = state,
                onChapterClick = onChapterClick,
                onSaved = onSaved,
                onToggleGroup = { dispatch(ReaderIntent.ToggleContentsGroup(it)) },
                onDismiss = dismiss,
                footer = footer,
                onTabSelected = { dispatch(ReaderIntent.SelectContentsTab(it)) },
                onPrepareNext = { dispatch(ReaderIntent.PrepareNextChapters(it)) },
                docked = docked,
                hostSheet = false,
                tabs = { tabs(24.dp) },
                onSearchBook = if (state.hasTextLayer) null else { query -> bookSearchIntents(query).forEach(dispatch) },
            )
        }
    }
}

/** Chapters · Saved as one segmented control, as on the marks-list board; the search lives in Chapters. */
@Composable
internal fun BookPanelTabs(
    selected: BookTab,
    marksCount: Int,
    onSelect: (BookTab) -> Unit,
    horizontalInset: Dp = 24.dp,
    modifier: Modifier = Modifier,
    firstJourney: Boolean = false,
) {
    val colors = Ember.colors
    val eink = Ember.style.isEink
    val shape = RoundedCornerShape(28.dp)
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalInset, vertical = if (LocalShortSheet.current) 2.dp else 8.dp)
            .clipFill(colors.bg, shape)
            .border(1.dp, colors.chipBorder, shape)
            .padding(3.dp)
            .semantics { selectableGroup() },
    ) {
        val tabs = if (firstJourney) BookTab.entries else listOf(BookTab.CONTENTS, BookTab.MARKS)
        tabs.forEach { tab ->
            TabSegment(
                text = when (tab) {
                    BookTab.MARKS -> stringResource(if (firstJourney) StringRes.reader_journey_marks else StringRes.book_tab_marks, marksCount)
                    BookTab.CONTENTS -> stringResource(if (firstJourney) StringRes.reader_journey_contents else StringRes.book_tab_contents)
                    BookTab.SEARCH -> stringResource(StringRes.reader_overlay_search)
                },
                selected = selected == tab || !firstJourney && selected == BookTab.SEARCH && tab == BookTab.CONTENTS,
                isEink = eink,
                selectedSurface = firstJourney,
                onClick = { onSelect(tab) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** "Back to page 83" / "Forward to page 91": the words of a return point's button. */
@Composable
internal fun returnLabel(point: ReturnPoint, forward: Boolean, length: BookLength?): String = when (val where = returnWhere(point.place, length)) {
    is ReturnWhere.Page ->
        if (forward) stringResource(StringRes.reader_return_forward_page, where.number) else stringResource(StringRes.reader_return_back_page, where.number)
    is ReturnWhere.Percent ->
        if (forward) stringResource(StringRes.reader_return_forward_percent, where.percent) else stringResource(StringRes.reader_return_back_percent, where.percent)
    ReturnWhere.Unknown ->
        if (forward) stringResource(StringRes.reader_return_forward_place) else stringResource(StringRes.reader_return_back_place)
}

/**
 * The return dot's buttons: "Back to page N" and, after a Back, "Forward to page M". Nothing while the history is empty.
 * [iconsOnly]: the arrow alone with its words as the screen reader name (not used by the scrubber, which has room).
 */
@Composable
internal fun ReturnChips(
    history: ReturnHistory,
    length: BookLength?,
    onBack: () -> Unit,
    onForward: () -> Unit,
    modifier: Modifier = Modifier,
    horizontalInset: Dp = 0.dp,
    iconsOnly: Boolean = false,
    onInteraction: () -> Unit = {},
) {
    val back = history.backTarget
    val forward = history.forwardTarget
    if (back == null && forward == null) return
    // At a big text size two chips do not fit side by side: they stack, each with the full width.
    val stacked = LocalDensity.current.fontScale > STACK_CHIPS_FROM_FONT_SCALE
    val chips: @Composable (Modifier) -> Unit = { chipModifier ->
        if (back != null) ReturnChip(returnLabel(back, forward = false, length), false, iconsOnly, { onInteraction(); onBack() }, chipModifier)
        if (forward != null) ReturnChip(returnLabel(forward, forward = true, length), true, iconsOnly, { onInteraction(); onForward() }, chipModifier)
    }
    val box = modifier.fillMaxWidth().padding(horizontal = horizontalInset)
    if (stacked) Column(box, verticalArrangement = Arrangement.spacedBy(8.dp)) { chips(Modifier.fillMaxWidth()) }
    else Row(box, horizontalArrangement = Arrangement.spacedBy(8.dp)) { chips(Modifier.weight(1f, fill = false)) }
}

private const val STACK_CHIPS_FROM_FONT_SCALE = 1.3f

@Composable
private fun ReturnChip(label: String, forward: Boolean, iconsOnly: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Ember.colors
    val eink = Ember.style.isEink
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(colors.surface, CircleShape)
            .border(BorderStroke(if (eink) 2.dp else 1.dp, colors.chipBorder), CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp),
    ) {
        if (!forward) Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = colors.ink, modifier = Modifier.size(18.dp))
        if (!iconsOnly) {
            Text(
                text = label,
                color = colors.ink,
                style = Ember.type.label,
                // Two lines: at a big text size the label wraps inside its half of the row instead of being cut.
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).padding(horizontal = 8.dp),
            )
        }
        if (forward) Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = colors.ink, modifier = Modifier.size(18.dp))
    }
}
