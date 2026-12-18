package com.retro99.parrot.web.library

import com.retro99.books.ui.list.RevealCatalogueShelfRow
import com.retro99.base.ui.compose.siteLink
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.platform.LocalDensity
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberCover
import com.retro99.base.ui.compose.EmberScrollbar
import com.retro99.base.ui.compose.EmberTooltip
import com.retro99.base.ui.compose.LocalColumnAlignment
import com.retro99.base.ui.compose.wideContentMaxWidth
import com.retro99.books.ui.components.BookGridCard
import com.retro99.books.ui.components.bookProgressText
import com.retro99.books.ui.components.openBookLabel
import com.retro99.books.ui.components.libraryDockBottomPadding
import com.retro99.books.ui.detail.plainTextDescription
import com.retro99.books.ui.list.BooksListIntent
import com.retro99.books.ui.list.BooksListViewState
import com.retro99.books.ui.list.LocalShelfInsets
import com.retro99.books.ui.list.coverSizeSliderShown
import com.retro99.books.ui.list.isPickedIn
import com.retro99.books.ui.model.BookProgressInfoUiModel
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.lazyListKeys
import com.retro99.translations.StringRes
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import resources.translations.books_action_favorite
import resources.translations.books_action_unfavorite
import resources.translations.web_library_cover_size
import com.retro99.base.ui.compose.clipFill

/**
 * Idea 6 (design/screens/web-ideas-2026-10-15/09-cover-wall-hover.png): the shared grid's covers
 * across the whole 1200 dp column, as many to a row as the size slider allows. Resting the pointer
 * on a cover shows a card with its summary. The keyboard works in the browser's focus, not
 * Compose's (screen-reader.mjs): arrow keys move between covers there and Enter opens one.
 * While selecting, a click ticks a cover instead of opening it, and [toolbar] (then the "N selected"
 * bar) sticks to the top.
 */
@Composable
internal fun CoverWall(
    viewState: BooksListViewState,
    intentDispatcher: IntentDispatcher<BooksListIntent>,
    topContent: @Composable () -> Unit,
    toolbar: @Composable () -> Unit,
    wide: Boolean,
) = BoxWithConstraints(Modifier.fillMaxSize()) {
    // Its own key and a plain state: the web's kept state (SessionSavedState.kt) brings a float
    // state back as a plain one, and values on a shared position key can come back in another order.
    var coverWidth by rememberSaveable(key = "web-cover-width") { mutableStateOf(140f) }
    // Same padding as the shared grid, so the wall lines up with the list to the pixel; in the site
    // column (SiteFrame.kt) the list sits at the column's start, so the rest of the spare width goes to the end.
    val insets = LocalShelfInsets.current
    val inner = maxWidth - insets.start - insets.end
    // The site column is the content width plus the 24 dp padding on each side.
    val spare = if (wide) (inner - (wideContentMaxWidth + 48.dp)).coerceAtLeast(0.dp) else 0.dp
    val density = LocalDensity.current
    val alignment = LocalColumnAlignment.current
    val lead = with(density) {
        // Ltr: the offset from the start, which is where the padding goes in either direction.
        alignment.align((inner - spare).roundToPx(), inner.roundToPx(), LayoutDirection.Ltr).toDp()
    }
    val wallGridState = rememberLazyGridState()
    val leadingItems = 2 + if (coverSizeSliderShown(viewState.filteredBooks.size)) 1 else 0
    RevealCatalogueShelfRow(viewState, viewState.filteredBooks, leadingItems, { wallGridState.layoutInfo.viewportSize.height }, wallGridState::scrollToItem)
    Box(Modifier.fillMaxSize()) {
            LazyVerticalGrid(
                state = wallGridState,
                columns = GridCells.Adaptive(minSize = coverWidth.dp),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = insets.start + 24.dp + lead, end = insets.end + 24.dp + spare - lead, bottom = (if (wide) 24.dp else libraryDockBottomPadding(isSearchActive = false)) - RowGap),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                // No gap between the header and its toolbar row (separate items, so the row can stick): the rows below carry their own.
            ) {
                // The header sits inside the grid's padding, so it is pulled back out as in the shared grid.
                val outdent = Modifier.layout { measurable, constraints ->
                    val inset = 24.dp.roundToPx()
                    val placeable = measurable.measure(constraints.copy(minWidth = constraints.maxWidth + 2 * inset, maxWidth = constraints.maxWidth + 2 * inset))
                    layout(constraints.maxWidth, placeable.height) { placeable.place(-inset, 0) }
                }
                item(span = { GridItemSpan(maxLineSpan) }, key = "top") { Box(outdent) { topContent() } }
                if (viewState.isSelecting) {
                    stickyHeader(key = "toolbar") { Box(outdent) { toolbar() } }
                } else {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "toolbar") { Box(outdent) { toolbar() } }
                }
                if (coverSizeSliderShown(viewState.filteredBooks.size)) item(span = { GridItemSpan(maxLineSpan) }, key = "size") {
                    Box(Modifier.padding(vertical = RowGap)) { CoverSizeSlider(coverWidth) { coverWidth = it } }
                }
                if (viewState.isLoading) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = Ember.colors.accent)
                        }
                    }
                }
                val books = viewState.filteredBooks
                val keys = books.lazyListKeys()
                itemsIndexed(books, key = { index, _ -> keys[index] }) { _, book ->
                    Box(Modifier.padding(bottom = RowGap)) { WallCover(
                        book = book,
                        isFavorite = book.uuid in viewState.favoriteBookUuids,
                        progressInfo = viewState.bookProgressInfo[book.uuid],
                        viewState = viewState,
                        selected = if (viewState.isSelecting) book.isPickedIn(viewState.selectedBookUuids) else null,
                        onOpen = { intentDispatcher(viewState.openBook(book)) },
                        onToggle = { intentDispatcher(BooksListIntent.OnSelectionToggled(book.uuid)) },
                        onStartSelection = { intentDispatcher(BooksListIntent.OnSelectionStarted(book.uuid)) },
                        onFavorite = { intentDispatcher(BooksListIntent.OnFavoriteClicked(book.uuid)) },
                    ) }
                }
            }
        EmberScrollbar(wallGridState)
    }
}

/** The space under the size slider and under each row of covers. */
private val RowGap = 20.dp

@Composable
private fun CoverSizeSlider(value: Float, onChange: (Float) -> Unit) {
    val colors = Ember.colors
    val label = stringResource(StringRes.web_library_cover_size)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = Ember.type.meta, color = colors.ink2)
        Spacer(Modifier.width(12.dp))
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = 100f..220f,
            modifier = Modifier.width(160.dp).semantics { contentDescription = label },
            colors = SliderDefaults.colors(thumbColor = colors.accent, activeTrackColor = colors.accent, inactiveTrackColor = colors.track),
        )
    }
}

@Composable
private fun WallCover(
    book: BookUiModel,
    isFavorite: Boolean,
    progressInfo: BookProgressInfoUiModel?,
    viewState: BooksListViewState,
    selected: Boolean?,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onStartSelection: () -> Unit,
    onFavorite: () -> Unit,
) {
    val coverHover = remember { MutableInteractionSource() }
    val cardHover = remember { MutableInteractionSource() }
    val onCover by coverHover.collectIsHoveredAsState()
    val onCard by cardHover.collectIsHoveredAsState()
    // No summary card while selecting: the pointer is ticking covers, not reading about them.
    val wanted = (onCover || onCard) && selected == null
    var showCard by remember { mutableStateOf(false) }
    // Shows after a short rest, and stays while the pointer crosses from the cover to the card.
    LaunchedEffect(wanted) {
        delay(if (wanted) 400 else 150)
        showCard = wanted
    }
    Box(Modifier.hoverable(coverHover)) {
        BookGridCard(
            book = book,
            isFavorite = isFavorite,
            finished = viewState.isFinished(book),
            onClick = if (selected != null) onToggle else onOpen,
            onFavoriteClick = onFavorite,
            progressInfo = progressInfo,
            showServerBadge = viewState.showServerBadge,
            sourceLabel = viewState.entryLabels[book.serverId],
            activeCloudUploads = viewState.activeCloudUploads[book.uuid].orEmpty(),
            link = viewState.openBook(book).link.takeIf { selected == null },
            // Right-click (or a long press) starts selecting with this cover, as in the shared grid.
            onLongClick = onStartSelection.takeIf { selected == null },
            selected = selected,
        )
        if (showCard) {
            Popup(popupPositionProvider = CardBesideCover, properties = PopupProperties(focusable = false)) {
                HoverCard(book, isFavorite, progressInfo, viewState.isFinished(book), onOpen, onFavorite, viewState.openBook(book).link, Modifier.hoverable(cardHover))
            }
        }
    }
}

/** Over the cover's top, centred on it, kept inside the window. */
private object CardBesideCover : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val x = anchorBounds.center.x - popupContentSize.width / 2
        val y = anchorBounds.top - 12
        val margin = 16 // px off the window's edges, when the window has room for it
        val maxX = (windowSize.width - popupContentSize.width - margin).coerceAtLeast(0)
        return IntOffset(
            x.coerceIn(minOf(margin, maxX), maxX),
            y.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)),
        )
    }
}

@Composable
private fun HoverCard(
    book: BookUiModel,
    isFavorite: Boolean,
    progressInfo: BookProgressInfoUiModel?,
    finished: Boolean,
    onOpen: () -> Unit,
    onFavorite: () -> Unit,
    link: String,
    modifier: Modifier,
) {
    val colors = Ember.colors
    val type = Ember.type
    val shape = RoundedCornerShape(16.dp)
    val summary = remember(book.description) { plainTextDescription(book.description.orEmpty()) }
    Column(
        modifier
            .width(400.dp)
            .shadow(16.dp, shape)
            .clipFill(colors.surface, shape)
            .border(1.dp, colors.accent.copy(alpha = 0.5f), shape)
            .padding(20.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            EmberCover(
                data = book.coverUrl,
                cacheKey = book.uuid,
                contentDescription = null,
                fallbackLabel = book.title,
                modifier = Modifier.size(width = 96.dp, height = 144.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(book.title, style = type.bookTitle.copy(fontSize = 22.sp, lineHeight = 26.sp), color = colors.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (book.authors.isNotEmpty()) {
                    Text(book.authors.joinToString(", "), style = type.meta, color = colors.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                bookProgressText(finished, progressInfo?.shownProgression)?.let {
                    Text(
                        it,
                        style = type.meta,
                        color = colors.accentText,
                    )
                }
                if (summary.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(summary, style = type.meta.copy(fontSize = 14.sp, lineHeight = 21.sp), color = colors.ink, maxLines = 4, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EmberButton(
                text = stringResource(openBookLabel(book)), onClick = onOpen, compact = true,
                modifier = Modifier.siteLink(link),
            )
            val favoriteLabel = stringResource(if (isFavorite) StringRes.books_action_unfavorite else StringRes.books_action_favorite)
            EmberTooltip(favoriteLabel) {
                IconButton(onClick = onFavorite) {
                    Icon(
                        if (isFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                        contentDescription = favoriteLabel,
                        tint = if (isFavorite) colors.accentText else colors.ink,
                    )
                }
            }
        }
    }
}

