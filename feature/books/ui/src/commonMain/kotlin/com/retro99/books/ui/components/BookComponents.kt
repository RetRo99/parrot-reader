package com.retro99.books.ui.components

import com.retro99.base.ui.replay.noSessionReplay
import androidx.compose.foundation.combinedClickable
import com.retro99.base.ui.compose.onRightClick
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import com.retro99.base.ui.compose.EmberCheckboxBox
import resources.translations.books_select_action
import com.retro99.books.domain.model.BookKind
import com.retro99.base.ui.compose.siteLink
import com.retro99.books.ui.list.catalogueShelfBook
import com.retro99.books.ui.list.CatalogueEditionSubtitle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material.icons.filled.Check
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.delete
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.progressPercentOf
import com.retro99.base.server.ServerType
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.LocalCloudBookStorageEnabled
import com.retro99.base.ui.compose.LocalListPaneSelection
import com.retro99.base.ui.compose.EmberCover
import com.retro99.base.ui.compose.EmberProgress
import com.retro99.base.ui.compose.EmberTooltip
import com.retro99.books.domain.model.BookHome
import com.retro99.books.domain.BookFileTransfer
import com.retro99.books.ui.model.BookProgressInfoUiModel
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.isOnThisDevice
import com.retro99.books.ui.model.showDownloadedIcon
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.books.ui.list.libraryCoverElevation
import com.retro99.translations.StringRes
import resources.translations.books_row_not_selected
import resources.translations.books_row_selected
import org.jetbrains.compose.resources.StringResource
import resources.translations.web_library_open_audiobook
import resources.translations.web_library_open_book
import resources.translations.web_library_open_comic
import resources.translations.web_library_open_pdf
import org.jetbrains.compose.resources.stringResource
import resources.translations.book_detail_progress_announcement
import resources.translations.shelves_smart_state_finished
import resources.translations.book_detail_read_along
import resources.translations.books_action_favorite
import resources.translations.books_action_unfavorite
import resources.translations.books_cached_indicator
import resources.translations.books_media_audio
import resources.translations.books_media_comic
import resources.translations.books_media_ebook
import resources.translations.books_media_pdf
import resources.translations.books_file_missing
import resources.translations.books_on_this_phone
import resources.translations.books_on_this_phone_web
import resources.translations.books_progress_local
import resources.translations.books_progress_remote
import resources.translations.books_search_clear
import resources.translations.books_search_placeholder
import resources.translations.cloud_backup_finishing
import resources.translations.cloud_backup_progress
import resources.translations.cloud_backup_queued
import resources.translations.library_home_this_device
import com.retro99.base.ui.compose.clipFill

/**
 * A book row in the Ember list style: cover, title, author and formats, progress and favorite.
 *
 * @param book The book data to display
 * @param isFavorite Whether the book is marked as favorite
 * @param onClick Callback when the row is clicked
 * @param onFavoriteClick Callback when the favorite button is clicked
 * @param modifier Modifier for the row
 * @param progressInfo Optional progress and cache info for the book
 * @param showServerBadge Whether to show the server the book comes from
 * @param sourceLabel The entry the book comes from, when the user has two of its server type
 * @param showDivider Whether to draw a divider above the row (all but the first row of a list)
 * @param showFavorite Whether the favorite button is shown (not when picking a book)
 * @param headerContent Optional composable content to display above the title
 * @param subtitleContent Optional composable content to display below the author (e.g., series info)
 */
@Composable
fun BookItemCard(
    book: BookUiModel,
    isFavorite: Boolean,
    onClick: () -> Unit,
    onFavoriteClick: () -> Unit,
    modifier: Modifier = Modifier,
    progressInfo: BookProgressInfoUiModel? = null,
    showServerBadge: Boolean = true,
    sourceLabel: String? = null,
    showDivider: Boolean = false,
    highlightQuery: String = "",
    showFavorite: Boolean = true,
    activeCloudUploads: List<BookFileTransfer> = emptyList(),
    link: String? = null,
    /** Long-press starts selection (TalkBack: the "Select" action). */
    onLongClick: (() -> Unit)? = null,
    /** Non-null in selection mode: the row is a checkbox and [onClick] toggles it. */
    selected: Boolean? = null,
    finished: Boolean = false,
    headerContent: @Composable (() -> Unit)? = null,
    subtitleContent: @Composable (() -> Unit)? = null,
) {
    val colors = Ember.colors
    val style = Ember.style
    val type = Ember.type
    val open = LocalListPaneSelection.current == book.uuid

    Column(
        modifier = modifier
            .fillMaxWidth()
            // 12 each side: the selected fill and the ripple sit evenly; the row's content is 12 further in.
            .padding(horizontal = 12.dp),
    ) {
        if (showDivider) {
            HorizontalDivider(Modifier.padding(start = 12.dp, end = 12.dp), thickness = style.border, color = colors.line)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .catalogueShelfBook(book)
                .siteLink(link)
                .then(if (selected == true || open) Modifier.background(colors.surfaceSelected) else Modifier)
                .openBookSemantics(open)
                .bookClick(selected, onClick, onLongClick)
                .padding(start = 12.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (selected != null) {
                if (LocalWindowWidthClass.current == WindowWidthClass.Compact) SelectionCircle(selected) else EmberCheckboxBox(if (selected) ToggleableState.On else ToggleableState.Off)
            }
            // Decorative: the title next to it is what TalkBack reads.
            EmberCover(
                data = book.coverUrl,
                cacheKey = book.uuid,
                contentDescription = null,
                fallbackLabel = book.title,
                modifier = Modifier.size(width = 44.dp, height = 66.dp),
            )

            BookHoverTip(book, progressInfo?.shownProgression, Modifier.weight(1f), finished) { Column(
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                headerContent?.invoke()

                Text(
                    text = highlightedText(book.title, highlightQuery),
                    style = type.bookTitle,
                    color = colors.ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                if (book.authors.isNotEmpty()) {
                    Text(
                        text = highlightedText(book.authors.joinToString(", "), highlightQuery),
                        style = type.meta,
                        color = colors.ink2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                CatalogueEditionSubtitle(book)
                BookMetaLine(
                    book = book,
                    isOnThisPhone = book.isOnThisDevice(progressInfo),
                    showSource = showServerBadge,
                    sourceLabel = sourceLabel,
                )

                CloudBackupTransferLine(visibleCloudUploads(activeCloudUploads, LocalCloudBookStorageEnabled.current))

                subtitleContent?.invoke()

                BookProgressLines(
                    progressInfo = progressInfo,
                    finished = finished,
                    modifier = Modifier.padding(top = 4.dp),
                )
            } }

            if (showFavorite && !(selected != null && LocalWindowWidthClass.current == WindowWidthClass.Compact)) {
                val favoriteLabel = stringResource(if (isFavorite) StringRes.books_action_unfavorite else StringRes.books_action_favorite)
                EmberTooltip(favoriteLabel) {
                    IconButton(
                        onClick = onFavoriteClick,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = if (isFavorite) {
                                Icons.Filled.Favorite
                            } else {
                                Icons.Outlined.FavoriteBorder
                            },
                            contentDescription = favoriteLabel,
                            tint = if (isFavorite) colors.accent else colors.ink2,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * The quiet line under the title: "eBook · On this phone · Storyteller".
 * What the book is, whether it is downloaded, and — only when the user has more than one
 * source connected — where it comes from, as plain text.
 */
@Composable
private fun BookMetaLine(
    book: BookUiModel,
    isOnThisPhone: Boolean,
    showSource: Boolean,
    sourceLabel: String? = null,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val type = Ember.type

    val formats = BookFormat.entries
        .filter { format -> format.isAvailableFor(book) }
        .map { format -> stringResource(format.labelRes) }
    val downloaded = when {
        isOnThisPhone -> listOf(stringResource(if (isWebPlatform()) StringRes.books_on_this_phone_web else StringRes.books_on_this_phone))
        (book as? BookUiModel.LibraryBook)?.isFileMissing == true -> listOf(stringResource(StringRes.books_file_missing))
        else -> emptyList()
    }
    // "This device" is never a source here: "On this phone" says it for a book that is, and it is untrue for one that is not.
    val sources = if (showSource) {
        metaLineSources(book.homes, LocalCloudBookStorageEnabled.current)
            .map { home -> sourceLabel?.takeIf { home == book.home } ?: homeLabel(home) }
    } else {
        emptyList()
    }
    val line = (formats + downloaded + sources).joinToString(" · ")
    if (line.isEmpty()) return

    Text(
        text = line,
        style = type.meta.copy(fontSize = 13.sp),
        color = colors.ink2,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.fillMaxWidth(),
    )
}

/**
 * Progress bar and percentage. When the local and remote positions disagree both are
 * shown, labelled, so the conflict is visible before the book is opened.
 */
@Composable
private fun BookProgressLines(
    progressInfo: BookProgressInfoUiModel?,
    finished: Boolean,
    modifier: Modifier = Modifier,
) {
    val style = Ember.style
    if (finished) {
        // In place of the percent, as on the book page: the book is done wherever its last place was.
        Text(stringResource(StringRes.shelves_smart_state_finished), style = Ember.type.meta.copy(fontWeight = FontWeight.Bold),
            color = Ember.colors.success, modifier = modifier)
        return
    }
    if (progressInfo == null) return

    if (progressInfo.hasConflict) {
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            progressInfo.shownLocalProgression?.let { local ->
                ProgressLine(
                    progress = local.toFloat(),
                    percent = progressInfo.localProgressPercent ?: 0,
                    label = stringResource(StringRes.books_progress_local),
                    height = style.progressHeightSmall,
                )
            }
            progressInfo.shownRemoteProgression?.let { remote ->
                ProgressLine(
                    progress = remote.toFloat(),
                    percent = progressInfo.remoteProgressPercent ?: 0,
                    label = stringResource(StringRes.books_progress_remote),
                    height = style.progressHeightSmall,
                )
            }
        }
    } else {
        val progress = progressInfo.shownProgression ?: 0.0
        if (progress > 0.0) {
            ProgressLine(
                progress = progress.toFloat(),
                percent = progressInfo.progressPercent,
                label = null,
                height = style.progressHeightSmall,
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun ProgressLine(
    progress: Float,
    percent: Int,
    label: String?,
    height: Dp,
    modifier: Modifier = Modifier,
) {
    val colors = Ember.colors
    val type = Ember.type

    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        if (label != null) {
            Text(
                text = label,
                style = type.meta.copy(fontSize = 11.sp),
                color = colors.ink2,
                // At least the column it lines up in; wider rather than broken at large font sizes.
                modifier = Modifier.widthIn(min = 48.dp),
            )
        }
        // The percentage beside it is read; the bar would be an extra TalkBack stop saying it again.
        EmberProgress(progress = progress, height = height, modifier = Modifier.weight(1f).noSessionReplay().clearAndSetSemantics {})
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = "$percent%",
            style = type.label.copy(fontSize = type.meta.fontSize),
            color = colors.accentText,
            modifier = Modifier.widthIn(min = 30.dp),
        )
    }
}

private enum class BookFormat(
    val labelRes: StringResource,
) {
    Ebook(StringRes.books_media_ebook),
    Audio(StringRes.books_media_audio),
    // The same words book details uses for this format.
    Readaloud(StringRes.book_detail_read_along),
    Pdf(StringRes.books_media_pdf),
    Comic(StringRes.books_media_comic),
    ;

    fun isAvailableFor(book: BookUiModel): Boolean = when (this) {
        Ebook -> book.hasEbook && book.kind == BookKind.EPUB
        Pdf -> book.hasEbook && book.kind == BookKind.PDF
        Comic -> book.hasEbook && book.kind == BookKind.COMIC
        Audio -> book.hasAudiobook
        Readaloud -> book.hasReadaloud
    }
}

/** A book in the cover grid: cover with favorite overlay, title, author and progress. */
@Composable
fun BookGridCard(
    book: BookUiModel,
    isFavorite: Boolean,
    onClick: () -> Unit,
    onFavoriteClick: () -> Unit,
    modifier: Modifier = Modifier,
    progressInfo: BookProgressInfoUiModel? = null,
    showServerBadge: Boolean = true,
    sourceLabel: String? = null,
    activeCloudUploads: List<BookFileTransfer> = emptyList(),
    link: String? = null,
    onLongClick: (() -> Unit)? = null,
    selected: Boolean? = null,
    finished: Boolean = false,
) {
    val colors = Ember.colors
    val style = Ember.style
    val type = Ember.type
    // PDFs and comics carry their kind on the cover; EPUBs show none (design/PDF_COMICS_DESIGN.md 3).
    val kindLabel = when (book.kind) {
        BookKind.PDF -> stringResource(StringRes.books_media_pdf)
        BookKind.COMIC -> stringResource(StringRes.books_media_comic)
        BookKind.EPUB -> null
    }
    val open = LocalListPaneSelection.current == book.uuid

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .catalogueShelfBook(book)
            .siteLink(link)
            .then(if (selected == true || open) Modifier.background(colors.surfaceSelected) else Modifier)
            .openBookSemantics(open)
            .bookClick(selected, onClick, onLongClick),
    ) {
        // Decorative: the title under it is what TalkBack reads.
        EmberCover(
            data = book.coverUrl,
            cacheKey = book.uuid,
            contentDescription = null,
            fallbackLabel = book.title,
            elevation = libraryCoverElevation(style, isWebPlatform()),
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f),
        ) {
            val favoriteLabel = stringResource(if (isFavorite) StringRes.books_action_unfavorite else StringRes.books_action_favorite)
            if (!(selected != null && LocalWindowWidthClass.current == WindowWidthClass.Compact)) EmberTooltip(favoriteLabel, Modifier.align(Alignment.TopEnd)) {
                IconButton(
                    onClick = onFavoriteClick,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = if (isFavorite) {
                            Icons.Filled.Favorite
                        } else {
                            Icons.Outlined.FavoriteBorder
                        },
                        contentDescription = favoriteLabel,
                        tint = if (isFavorite) colors.accentText else colors.ink,
                        modifier = Modifier
                            .background(colors.bg.copy(alpha = 0.8f), CircleShape)
                            .padding(6.dp)
                            .size(18.dp),
                    )
                }
            }
            if (book.showDownloadedIcon(progressInfo)) {
                Icon(
                    imageVector = Icons.Outlined.DownloadDone,
                    contentDescription = stringResource(StringRes.books_cached_indicator),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .background(colors.bg.copy(alpha = 0.85f), RoundedCornerShape(topStart = 8.dp))
                        .padding(6.dp)
                        .size(16.dp),
                    tint = colors.ink,
                )
            }
            kindLabel?.let { label ->
                // Decorative: the title below says it to TalkBack.
                Text(
                    text = label,
                    style = type.label.copy(fontSize = if (style.isEink) 13.sp else 12.sp, fontWeight = FontWeight.Bold),
                    color = colors.ink,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .background(colors.bg.copy(alpha = if (style.isEink) 1f else 0.92f), RoundedCornerShape(topEnd = 8.dp))
                        .then(if (style.isEink) Modifier.border(2.dp, colors.ink, RoundedCornerShape(topEnd = 8.dp)) else Modifier)
                        .height(24.dp)
                        .padding(horizontal = 8.dp)
                        .wrapContentHeight(Alignment.CenterVertically)
                        .noSessionReplay().clearAndSetSemantics {},
                )
            }
            // Phone upright: the cover carries the heart only; the source is said in words on the book page (QA-BUG-2286).
            if (showServerBadge && LocalWindowWidthClass.current != WindowWidthClass.Compact) {
                // A linked book shows one badge per home it has a copy in; while selecting they move
                // below the checkbox, which would otherwise sit hidden under them.
                Column(
                    modifier = Modifier.align(Alignment.TopStart).padding(4.dp).padding(top = if (selected != null) 32.dp else 0.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    book.homes.forEach { home ->
                        HomeBadge(home = home, label = sourceLabel?.takeIf { home == book.home } ?: homeLabel(home))
                    }
                }
            }
            if (selected != null && LocalWindowWidthClass.current != WindowWidthClass.Compact) {
                EmberCheckboxBox(
                    if (selected) ToggleableState.On else ToggleableState.Off,
                    Modifier.align(Alignment.TopStart).padding(6.dp).background(colors.bg, RoundedCornerShape(6.dp)),
                )
            }
            if (selected != null && LocalWindowWidthClass.current == WindowWidthClass.Compact) {
                // Selected: accent ring and a filled check; not selected: an empty circle (QA-BUG-2263).
                if (selected) Box(Modifier.matchParentSize().border(3.dp, colors.accent, RoundedCornerShape(4.dp)))
                SelectionCircle(selected, Modifier.align(Alignment.TopEnd).padding(8.dp))
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = book.title,
            style = type.bookTitle.copy(
                fontSize = 15.sp,
                lineHeight = 19.sp,
                fontWeight = if (style.isEink) type.bookTitle.fontWeight else FontWeight.Medium,
            ),
            color = colors.ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = kindLabel?.let { label -> Modifier.clearAndSetSemantics { text = AnnotatedString("${book.title}, $label") } }
                ?: Modifier,
        )
        CloudBackupTransferLine(visibleCloudUploads(activeCloudUploads, LocalCloudBookStorageEnabled.current))
        CatalogueEditionSubtitle(book)
        if (book.authors.isNotEmpty()) {
            Text(
                text = book.authors.joinToString(", "),
                style = type.meta,
                color = colors.ink2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // A finished book's bar is full and says Finished, whatever its saved place.
        (if (finished) 1.0 else progressInfo?.shownProgression)?.let { progress ->
            if (progress > 0.0) {
                Spacer(modifier = Modifier.height(6.dp))
                // EmberProgress would be a TalkBack stop of its own inside the card; the card
                // shows no percentage, so it says it here, read with the title. Text, not a
                // content description: a description replaces the card's title as its name.
                val percent = bookProgressText(finished, progress).orEmpty()
                EmberProgress(
                    progress = progress.toFloat(),
                    height = style.progressHeightSmall,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clearAndSetSemantics { text = AnnotatedString(percent) },
                )
            }
        }
    }
}

@Composable
private fun CloudBackupTransferLine(transfers: List<BookFileTransfer>) {
    if (transfers.isEmpty()) return
    val colors = Ember.colors
    val type = Ember.type
    val transferred = transfers.sumOf(BookFileTransfer::bytesTransferred)
    val total = transfers.sumOf(BookFileTransfer::totalBytes)
    val text = when {
        transfers.any { transfer -> transfer.state == "transferring" } -> {
            val percent = if (total > 0) (transferred * 100 / total).toInt().coerceIn(0, 100) else 0
            stringResource(StringRes.cloud_backup_progress, percent)
        }
        transfers.any { transfer -> transfer.state == "pending" } ->
            stringResource(StringRes.cloud_backup_queued)
        else -> stringResource(StringRes.cloud_backup_finishing)
    }
    Text(
        text = text,
        style = type.meta.copy(fontSize = 13.sp),
        color = colors.accentText,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Sync-only: nothing lives in Parrot Cloud, so a book synced there is shown as on this device. */
/** A book card's "Uploading to Parrot Cloud" line: none while Parrot Cloud takes no books. */
internal fun visibleCloudUploads(uploads: List<BookFileTransfer>, bookStorageEnabled: Boolean): List<BookFileTransfer> =
    if (bookStorageEnabled) uploads else emptyList()

internal fun homeShown(home: BookHome, bookStorageEnabled: Boolean): BookHome =
    if (home == BookHome.ParrotCloud && !bookStorageEnabled) BookHome.ThisDevice else home

/** The sources the quiet meta line names: whatever is not shown as this device. */
internal fun metaLineSources(homes: List<BookHome>, bookStorageEnabled: Boolean): List<BookHome> =
    homes.filter { home -> homeShown(home, bookStorageEnabled) != BookHome.ThisDevice }

/** The plain-text name of where a book lives: "Storyteller", "Parrot Cloud", "This device". */
@Composable
fun homeLabel(home: BookHome): String = when (val shown = homeShown(home, LocalCloudBookStorageEnabled.current)) {
    BookHome.ThisDevice -> stringResource(StringRes.library_home_this_device)
    else -> shown.serverType.displayName
}

private val BookHome.serverType: ServerType
    get() = when (this) {
        BookHome.ThisDevice -> ServerType.Local
        BookHome.ParrotCloud -> ServerType.ParrotCloud
        BookHome.Storyteller -> ServerType.Storyteller
        BookHome.Audiobookshelf -> ServerType.Audiobookshelf
        BookHome.Dropbox -> ServerType.Dropbox
    }

/** Where a book lives: an Ember pill with a home-tinted dot and a bold label. */
@Composable
fun HomeBadge(
    home: BookHome,
    modifier: Modifier = Modifier,
    label: String = homeLabel(home),
) {
    val colors = Ember.colors
    val serverType = homeShown(home, LocalCloudBookStorageEnabled.current).serverType
    val dotColor = when (serverType) {
        ServerType.Storyteller -> colors.accentText
        ServerType.Audiobookshelf -> colors.success
        ServerType.ParrotCloud -> colors.accent
        ServerType.Local -> colors.ink2
        ServerType.Opds, ServerType.Webdav -> colors.ink2
        ServerType.Dropbox -> colors.ink2
        ServerType.Kosync -> colors.ink2
    }
    val shape = CircleShape
    Row(
        modifier = modifier
            .clipFill(colors.chip, shape)
            .border(
                if (Ember.style.isEink) 2.dp else 1.dp,
                colors.chipBorder,
                shape,
            )
            .padding(horizontal = 8.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clipFill(dotColor, CircleShape),
        )
        Text(
            text = label,
            style = Ember.type.meta.copy(
                fontSize = if (Ember.style.isEink) 13.sp else 12.sp,
                fontWeight = FontWeight.Bold,
            ),
            color = colors.ink,
            maxLines = 1,
        )
    }
}

/**
 * A reusable search bar component for filtering books.
 *
 * @param searchFieldState The text field state for the search input
 * @param isVisible Whether the search bar is currently visible (used for focus management)
 * @param placeholderRes Placeholder string shown while the field is empty
 * @param modifier Modifier for the search bar
 */
@Composable
fun BookSearchBar(
    searchFieldState: TextFieldState,
    isVisible: Boolean,
    modifier: Modifier = Modifier,
    placeholderRes: StringResource = StringRes.books_search_placeholder,
) {
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(isVisible) {
        if (isVisible) {
            focusRequester.requestFocus()
        }
    }

    OutlinedTextField(
        state = searchFieldState,
        modifier = modifier.noSessionReplay().focusRequester(focusRequester),
        placeholder = { Text(stringResource(placeholderRes)) },
        leadingIcon = {
            Icon(
                imageVector = Icons.Filled.Search,
                contentDescription = null,
            )
        },
        trailingIcon = {
            if (searchFieldState.text.isNotEmpty()) {
                val clearLabel = stringResource(StringRes.books_search_clear)
                EmberTooltip(clearLabel) {
                    IconButton(
                        onClick = {
                            searchFieldState.edit { delete(0, length) }
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Clear,
                            contentDescription = clearLabel,
                        )
                    }
                }
            }
        },
        lineLimits = TextFieldLineLimits.SingleLine,
        shape = RoundedCornerShape(12.dp),
    )
}

/** The book open in the side panel beside the Library list is announced as selected (A10); other rows say nothing. */
private fun Modifier.openBookSemantics(open: Boolean): Modifier = if (open) semantics { selected = true } else this

/** A book's tap: opens it, or toggles it in selection mode; long-press (and TalkBack's "Select") starts selection. */
@Composable
private fun Modifier.bookClick(selected: Boolean?, onClick: () -> Unit, onLongClick: (() -> Unit)?): Modifier {
    val selectLabel = stringResource(StringRes.books_select_action)
    return when {
        selected != null -> toggleable(value = selected, role = Role.Checkbox, onValueChange = { onClick() })
        onLongClick != null -> onRightClick(onLongClick).combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = selectLabel)
            .semantics { customActions = listOf(CustomAccessibilityAction(selectLabel) { onLongClick(); true }) }
        else -> clickable(onClick = onClick)
    }
}

/** What a library row, card or hover says of a book's progress: Finished, the [shown] percent, or nothing before it starts. */
@Composable
fun bookProgressText(finished: Boolean, shown: Double?): String? = when {
    finished -> stringResource(StringRes.shelves_smart_state_finished)
    shown != null && shown > 0.0 -> stringResource(StringRes.book_detail_progress_announcement, progressPercentOf(shown))
    else -> null
}

/** The web hover card's open button names what the book is: "Open PDF", "Open comic"; an audiobook with no ebook "Open audiobook". */
fun openBookLabel(book: BookUiModel): StringResource = when {
    !book.hasEbook && book.hasAudiobook -> StringRes.web_library_open_audiobook
    book.kind == BookKind.PDF -> StringRes.web_library_open_pdf
    book.kind == BookKind.COMIC -> StringRes.web_library_open_comic
    else -> StringRes.web_library_open_book
}

/**
 * On the web, a mouse resting on [content] shows the book's full title, authors and progress: the
 * list and table rows' answer to the cover wall's hover card. Elsewhere [content] as it is.
 */
@Composable
fun BookHoverTip(book: BookUiModel, progress: Double?, modifier: Modifier = Modifier, finished: Boolean = false, content: @Composable () -> Unit) {
    if (!isWebPlatform()) {
        Box(modifier, propagateMinConstraints = true) { content() }
        return
    }
    val percent = bookProgressText(finished, progress)
    val label = listOfNotNull(book.title, book.authors.joinToString(", ").ifEmpty { null }, percent).joinToString("\n")
    EmberTooltip(label, modifier, content)
}

/** The select-mode mark: a filled accent circle with a check, or an empty ring. */
@Composable
internal fun SelectionCircle(selected: Boolean, modifier: Modifier = Modifier) {
    val colors = Ember.colors
    val state = stringResource(if (selected) StringRes.books_row_selected else StringRes.books_row_not_selected)
    Box(
        modifier.size(24.dp)
            .semantics { stateDescription = state }
            .background(if (selected) colors.accent else colors.bg.copy(alpha = 0.8f), CircleShape)
            .then(if (selected) Modifier else Modifier.border(2.dp, colors.ink, CircleShape)),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Icon(Icons.Filled.Check, contentDescription = null, tint = colors.onAccent, modifier = Modifier.size(16.dp))
    }
}
