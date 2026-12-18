package com.retro99.books.ui.detail

import resources.translations.reader_overflow_more
import com.retro99.base.ui.compose.EmberMenuItem
import com.retro99.base.ui.compose.EmberAnchoredMenu
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import com.retro99.base.ui.compose.LocalCloudBookStorageEnabled
import com.retro99.base.formatByteSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import com.retro99.analytics.api.UsageFeature
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import com.retro99.base.ui.compose.EmberScrollbar
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.books.ui.links.label
import com.retro99.reader.domain.model.DownloadState
import com.retro99.base.ui.platform.isWebPlatform
import com.retro99.books.domain.model.BookType
import com.retro99.books.ui.model.BookUiModel
import org.koin.compose.koinInject
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.book_detail_manage_title
import resources.translations.m4b_row
import resources.translations.narrated_not_in_cloud
import resources.translations.narrated_save_file
import resources.translations.narrated_save_file_label
import resources.translations.narrated_share_file
import resources.translations.narrated_share_file_label
import resources.translations.pair_row_audiobook
import resources.translations.pair_row_ebook
import resources.translations.pair_row_open_narrated
import resources.translations.pair_row_unpair
import resources.translations.pair_unavailable
import resources.translations.book_detail_phone
import resources.translations.book_detail_phone_web
import resources.translations.book_detail_cloud
import resources.translations.book_detail_elsewhere
import resources.translations.book_detail_downloaded
import resources.translations.book_detail_not_downloaded
import resources.translations.book_detail_open
import resources.translations.book_detail_remove
import resources.translations.book_detail_cloud_delete_caption
import resources.translations.book_detail_device_delete_caption
import resources.translations.books_media_download
import resources.translations.general_cancel
import resources.translations.positions_action
import resources.translations.link_not_same_book
import resources.translations.link_unlink
import resources.translations.library_remove_from_parrot_button
import resources.translations.books_delete_local_button
import resources.translations.book_detail_remove_format_label
import resources.translations.book_detail_remove_format_label_web

/** "Share file" / "Save file…" for a narrated edition: its EPUB (with the audio inside) leaves Parrot through the platform's share sheet or save dialog. */
@Composable
private fun NarratedFileButtons(book: BookUiModel.LibraryBook) {
    val path = book.mediaResource(BookType.READALOUD)?.localPath ?: return
    val exporter = koinInject<NarratedFileExporter>()
    DetailButton(
        stringResource(StringRes.narrated_share_file),
        onClick = { exporter.share(path, book.title) },
        actionDescription = stringResource(StringRes.narrated_share_file_label, book.title),
    )
    DetailButton(
        stringResource(StringRes.narrated_save_file),
        onClick = { exporter.save(path, book.title) },
        actionDescription = stringResource(StringRes.narrated_save_file_label, book.title),
    )
}

@Composable
internal fun BookManageSheet(
    state: BookDetailViewState,
    media: List<DetailMedia>,
    dispatch: IntentDispatcher<BookDetailIntent>,
    onDismiss: () -> Unit,
    /** "Copy to…" shows for a book with at least one target (board Entry). */
    showCopyTo: Boolean = false,
    onCopyTo: () -> Unit = {},
    /** "Make an audiobook" shows where the platform has a maker and the book has an ebook. */
    onMakeAudiobook: (() -> Unit)? = null,
    /** What the sheet says about pairing an ebook with its audiobook, and what its buttons do. */
    pairRow: PairRow = PairRow.None,
    onPair: () -> Unit = {},
    onOpenNarrated: () -> Unit = {},
    onUnpair: () -> Unit = {},
) {
    LaunchedEffect(Unit) {
        dispatch(BookDetailIntent.OnFeatureVisible(UsageFeature.LinkedCopies, true))
    }
    LaunchedEffect(state.linkedCopies.isNotEmpty()) {
        dispatch(BookDetailIntent.OnFeatureVisible(UsageFeature.Positions, state.linkedCopies.isNotEmpty()))
    }
    val content: @Composable ColumnScope.() -> Unit = {
        // weight(fill = false): the list takes what it needs up to the sheet's height, then scrolls inside it
        // (QA-BUG-2428); the scroll bar shows when there is more below.
        val scroll = rememberScrollState()
        Box(Modifier.fillMaxWidth().weight(1f, fill = false)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(scroll).padding(horizontal = 24.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(StringRes.book_detail_manage_title), style = Ember.type.screenTitle,
                modifier = Modifier.semantics { heading() })
            Text(stringResource(if (isWebPlatform()) StringRes.book_detail_phone_web else StringRes.book_detail_phone),
                style = Ember.type.label, modifier = Modifier.semantics { heading() })
            media.forEach { item ->
                LocationRow(
                    title = mediaLabel(item.type),
                    subtitle = listOfNotNull(
                        stringResource(if (item.state is DownloadState.Cached)
                            StringRes.book_detail_downloaded else StringRes.book_detail_not_downloaded),
                        item.size?.let { size -> formatByteSize(size) },
                    ).joinToString(" · "),
                    icon = Icons.Outlined.PhoneAndroid,
                    action = {
                        if (item.canOpen) DetailButton(
                            stringResource(StringRes.book_detail_open), onClick = {
                                onDismiss()
                                dispatch(item.openIntent())
                            },
                        )
                        if (item.canRemove) DetailButton(
                            stringResource(StringRes.book_detail_remove) + "…", onClick = {
                                onDismiss()
                                dispatch(BookDetailIntent.OnDeleteCacheClicked(item.type))
                            },
                            actionDescription = stringResource(
                                (if (isWebPlatform()) StringRes.book_detail_remove_format_label_web else StringRes.book_detail_remove_format_label), mediaLabel(item.type),
                            ),
                        )
                        if (item.state is DownloadState.Downloading ||
                            (item.state !is DownloadState.Cached && item.canDownload)) {
                            DetailButton(stringResource(if (item.state is DownloadState.Downloading)
                                StringRes.general_cancel else StringRes.books_media_download),
                                onClick = { dispatch(BookDetailIntent.OnDownloadClicked(item.type)) })
                        }
                    },
                    showProgress = item.state is DownloadState.Downloading,
                    progress = (item.state as? DownloadState.Downloading)?.progress,
                )
                LocationDivider()
            }
            val narratedFile = (state.book as? BookUiModel.LibraryBook)?.takeIf { it.hasReadaloud }
            if (narratedFile != null && state.parrotActive && LocalCloudBookStorageEnabled.current) {
                Text(stringResource(StringRes.narrated_not_in_cloud), style = Ember.type.meta, color = Ember.colors.ink2)
            }
            if (showCloudLocations(state.parrotActive, LocalCloudBookStorageEnabled.current, narratedFile != null) && state.libraryBookActions != null) {
                Text(stringResource(StringRes.book_detail_cloud), style = Ember.type.label,
                    modifier = Modifier.semantics { heading() })
                CloudLocations(state, dispatch)
            }
            Text(stringResource(StringRes.book_detail_elsewhere), style = Ember.type.label,
                modifier = Modifier.semantics { heading() })
            state.linkedCopies.forEach { copy ->
                LocationRow(
                    title = copy.home.label(),
                    subtitle = copy.serverLabel.readableServerLabel().orEmpty(),
                    icon = Icons.Outlined.Storage,
                    action = {
                        DetailButton(stringResource(StringRes.book_detail_open), onClick = {
                            onDismiss()
                            dispatch(BookDetailIntent.OnOpenLinkedCopyClicked(copy))
                        })
                        // Open is the one action; the rare ones sit in a three-dot menu (QA-BUG-2284).
                        var menu by remember { mutableStateOf(false) }
                        Box {
                            val moreLabel = stringResource(StringRes.reader_overflow_more)
                            IconButton(onClick = { menu = true }, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Outlined.MoreVert, moreLabel, tint = Ember.colors.ink)
                            }
                            if (menu) EmberAnchoredMenu(onDismiss = { menu = false }, label = moreLabel) {
                                EmberMenuItem(stringResource(StringRes.link_unlink) + "…", onClick = {
                                    menu = false
                                    onDismiss()
                                    dispatch(BookDetailIntent.OnUnlinkClicked(copy))
                                })
                                EmberMenuItem(stringResource(StringRes.link_not_same_book) + "…", onClick = {
                                    menu = false
                                    onDismiss()
                                    dispatch(BookDetailIntent.OnNotSameBookClicked(copy))
                                })
                            }
                        }
                    },
                )
            }
            if (state.linkedCopies.isNotEmpty()) DetailButton(
                stringResource(StringRes.positions_action), onClick = {
                    onDismiss()
                    dispatch(BookDetailIntent.OnReadingPositionsClicked)
                },
            )
            CopyEntryButtons(
                showCopyTo = showCopyTo,
                onCopyTo = {
                    onDismiss()
                    onCopyTo()
                },
                onLinkCopy = {
                    onDismiss()
                    dispatch(BookDetailIntent.OnSameBookAsClicked)
                },
            )
            if (onMakeAudiobook != null) DetailButton(stringResource(StringRes.m4b_row), onClick = { onDismiss(); onMakeAudiobook() })
            when (pairRow) {
                PairRow.PairWithAudiobook -> DetailButton(stringResource(StringRes.pair_row_audiobook), onClick = { onDismiss(); onPair() })
                PairRow.PairWithEbook -> DetailButton(stringResource(StringRes.pair_row_ebook), onClick = { onDismiss(); onPair() })
                PairRow.Narrated -> {
                    DetailButton(stringResource(StringRes.pair_row_open_narrated), onClick = { onDismiss(); onOpenNarrated() })
                    DetailButton(stringResource(StringRes.pair_row_unpair), onClick = { onDismiss(); onUnpair() })
                }
                PairRow.Unavailable -> Text(stringResource(StringRes.pair_unavailable), style = Ember.type.meta, color = Ember.colors.ink2)
                PairRow.None -> {}
            }
            narratedFile?.let { NarratedFileButtons(it) }
            LocationDivider()
            if (state.libraryBookActions?.removeFromParrot == true) {
                DetailButton(stringResource(StringRes.library_remove_from_parrot_button) + "…",
                    onClick = {
                        onDismiss()
                        dispatch(BookDetailIntent.OnRemoveFromParrotClicked)
                    }, destructive = true, modifier = Modifier.fillMaxWidth())
                Text(stringResource(StringRes.book_detail_cloud_delete_caption),
                    color = Ember.colors.ink2, style = Ember.type.meta)
            }
            if (state.libraryBookActions?.deleteFromDevice == true) {
                DetailButton(stringResource(StringRes.books_delete_local_button) + "…",
                    onClick = {
                        onDismiss()
                        dispatch(BookDetailIntent.OnDeleteLocalBookClicked)
                    }, destructive = true, modifier = Modifier.fillMaxWidth())
                Text(stringResource(StringRes.book_detail_device_delete_caption),
                    color = Ember.colors.ink2, style = Ember.type.meta)
            }
        }
        EmberScrollbar(scroll)
        }
    }
    // The wrapper brings the E-ink popup (no animation), the Ember scrim and the 640 dp cap.
    EmberBottomSheet(onDismiss = onDismiss) { CompositionLocalProvider(LocalLocationRowInset provides 0.dp) { content() } }
}
