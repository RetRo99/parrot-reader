package com.retro99.reader.ui.reader

import resources.translations.ask_tile
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import resources.translations.reader_book_details
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Edit
import resources.translations.reader_pen_open
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.emberFocusRing
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberTooltip
import com.retro99.base.ui.compose.tipAnchor
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.StringResource
import resources.translations.books_library_title
import resources.translations.general_back
import resources.translations.reader_back_to_book
import resources.translations.reader_back_to_book_description
import resources.translations.reader_full_screen
import resources.translations.reader_overlay_contents
import resources.translations.reader_overlay_display
import resources.translations.reader_overlay_listen
import resources.translations.reader_overlay_search
import resources.translations.saved_bookmark_this_page
import resources.translations.saved_remove_bookmark

/** Where the reader's Back goes: the screen it was opened from, which names the wide bar's back button. */
enum class ReaderBackPlace { LIBRARY, BOOK, OTHER }

/** Given by the app's navigation around the reader. */
val LocalReaderBackPlace = compositionLocalOf { ReaderBackPlace.OTHER }

/** Given by the app's navigation: opens this book's details page over the reader. Null (the default): the title is plain text. */
val LocalReaderOpenDetails = compositionLocalOf<(() -> Unit)?> { null }

internal fun readerBackLabel(place: ReaderBackPlace): StringResource = when (place) {
    ReaderBackPlace.LIBRARY -> StringRes.books_library_title
    ReaderBackPlace.BOOK -> StringRes.reader_back_to_book
    ReaderBackPlace.OTHER -> StringRes.general_back
}

/** What a screen reader says of the back button when its visible label ("Book") does not say what it does; null: the label does. */
internal fun readerBackDescription(place: ReaderBackPlace): StringResource? =
    if (place == ReaderBackPlace.BOOK) StringRes.reader_back_to_book_description else null

/** The wide top bar's height, its line under it included; the page keeps this band free. */
internal val WIDE_TOP_BAR_HEIGHT = 61.dp

/**
 * The reader's top bar on a wide web window (design/screens/web-ideas-2026-10-15/
 * 02-full-window-reader): back to where it was opened from, the book and its chapter, then the reader's buttons
 * as outlined pills, the bookmark and full screen. It stands in for the phone's toolbar and its
 * button card (wideReaderBars).
 */
@Composable
internal fun ReaderWideTopBar(
    bookTitle: String,
    chapterTitle: String,
    isBookmarked: Boolean,
    onBack: () -> Unit,
    onBookmark: () -> Unit,
    onContents: () -> Unit,
    onSearch: () -> Unit,
    onListen: () -> Unit,
    onDisplay: () -> Unit,
    onFullScreen: () -> Unit,
    modifier: Modifier = Modifier,
    recap: @Composable () -> Unit = {},
    /** False for PDF and comics: no search, listening or text settings (BookKind). */
    hasTextLayer: Boolean = true,
    /** Starts pen mode; null where the page cannot be drawn on. */
    onPen: (() -> Unit)? = null,
    /** "Ask this book"; null leaves the pill out. */
    onAsk: (() -> Unit)? = null,
    /** Opens the book's details page from the title; null leaves the title plain text. */
    onOpenDetails: (() -> Unit)? = null,
    firstJourney: Boolean = false,
    displayPopover: (@Composable () -> Unit)? = null,
) {
    val colors = Ember.colors
    // A docked Contents or Search panel leaves the page narrower: the pills keep only their icons.
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val labels = maxWidth >= if (firstJourney) 790.dp else PILL_LABELS_FROM
        Column(Modifier.fillMaxWidth().background(colors.nav)) {
            Row(
                Modifier.fillMaxWidth().height(WIDE_TOP_BAR_HEIGHT - 1.dp).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                EmberButton(
                    text = stringResource(readerBackLabel(LocalReaderBackPlace.current)),
                    onClick = onBack,
                    modifier = readerBackDescription(LocalReaderBackPlace.current)?.let { description ->
                        val spoken = stringResource(description)
                        Modifier.semantics { contentDescription = spoken }
                    } ?: Modifier,
                    style = EmberButtonStyle.Text,
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                )
                // One weighted group for both titles, so the trailing pills always end on the 16 line.
                Row(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        bookTitle,
                        style = Ember.type.bookTitle,
                        color = colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false).then(
                            if (onOpenDetails == null) Modifier else {
                                val label = stringResource(StringRes.reader_book_details)
                                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp))
                                    .clickable(onClickLabel = label, role = Role.Button, onClick = onOpenDetails)
                                    .wrapContentHeight(Alignment.CenterVertically)
                            },
                        ),
                    )
                    if (labels) Text(
                        chapterTitle,
                        style = Ember.type.meta,
                        color = colors.ink2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    recap()
                }
                Pill(stringResource(StringRes.reader_overlay_contents), Icons.AutoMirrored.Filled.List, labels, onContents)
                if (hasTextLayer) {
                    Pill(stringResource(StringRes.reader_overlay_search), Icons.Default.Search, labels, onSearch)
                    onAsk?.let { Pill(stringResource(StringRes.ask_tile), Icons.Default.AutoAwesome, labels, it) }
                    // The mockup's "Aa" is left off: a screen reader would read it out in the button's name.
                    if (!firstJourney) Pill(stringResource(StringRes.reader_overlay_listen), Icons.Default.Headphones, labels, onListen)
                    Box {
                        EmberButton(text = stringResource(StringRes.reader_overlay_display), onClick = onDisplay, style = EmberButtonStyle.Outline)
                        displayPopover?.invoke()
                    }
                    if (firstJourney) {
                        Pill(
                            stringResource(StringRes.reader_overlay_listen),
                            Icons.Default.Headphones,
                            labels,
                            onListen,
                            Modifier.tipAnchor("listen"),
                        )
                    }
                }
                if (onPen != null) {
                    val pen = stringResource(StringRes.reader_pen_open)
                    EmberTooltip(pen) {
                        IconButton(onClick = onPen, modifier = Modifier.size(48.dp).emberFocusRing(CircleShape)) {
                            Icon(Icons.Filled.Edit, contentDescription = pen, tint = colors.ink2)
                        }
                    }
                }
                val bookmark = stringResource(if (isBookmarked) StringRes.saved_remove_bookmark else StringRes.saved_bookmark_this_page)
                EmberTooltip(bookmark) {
                    IconButton(onClick = onBookmark, modifier = Modifier.size(48.dp).emberFocusRing(CircleShape)) {
                        Icon(
                            if (isBookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                            contentDescription = bookmark,
                            tint = if (isBookmarked) colors.accentText else colors.ink2,
                        )
                    }
                }
                val fullScreen = stringResource(StringRes.reader_full_screen)
                EmberTooltip("$fullScreen (F)") {
                    IconButton(onClick = onFullScreen, modifier = Modifier.size(48.dp).emberFocusRing(CircleShape)) {
                        Icon(Icons.Default.Fullscreen, contentDescription = fullScreen, tint = colors.ink2)
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
        }
    }
}

// The bar's pills show their names from this width of the page; below it, icons with a tooltip.
private val PILL_LABELS_FROM = 960.dp

@Composable
private fun Pill(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (label) EmberButton(text = text, onClick = onClick, modifier = modifier, style = EmberButtonStyle.Outline, icon = icon)
    else EmberTooltip(text) {
        IconButton(onClick = onClick, modifier = modifier.size(48.dp).emberFocusRing(CircleShape)) {
            Icon(icon, contentDescription = text, tint = Ember.colors.ink2)
        }
    }
}
