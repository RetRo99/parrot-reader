package com.retro99.books.ui.detail

import com.retro99.base.ui.compose.LocalCloudBookStorageEnabled
import com.retro99.base.formatByteSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.books.domain.model.BookType
import com.retro99.books.ui.model.BookUiModel
import com.retro99.reader.domain.model.DownloadState
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.book_detail_download_read
import resources.translations.book_detail_missing_on_server
import resources.translations.book_detail_download_listen
import resources.translations.book_detail_download_readalong
import resources.translations.book_detail_download_ebook
import resources.translations.book_detail_download_audiobook
import resources.translations.book_detail_download_unavailable
import resources.translations.positions_try_again
import resources.translations.book_detail_ebook_only
import resources.translations.book_detail_action_size
import resources.translations.book_detail_upload_wait
import resources.translations.book_detail_downloading
import resources.translations.book_detail_downloading_unknown
import resources.translations.book_detail_download_caption
import resources.translations.book_detail_download_readalong_caption
import resources.translations.book_detail_download_audio_caption
import resources.translations.book_detail_download_continues
import resources.translations.book_detail_preparing_format
import resources.translations.books_bulk_mark_finished
import resources.translations.queue_add
import resources.translations.queue_play_next
import resources.translations.books_bulk_mark_unread
import resources.translations.books_detail_action_listen
import resources.translations.books_detail_action_download_failed

@Composable
internal fun BookDetailActions(
    state: BookDetailViewState,
    media: List<DetailMedia>,
    dispatch: IntentDispatcher<BookDetailIntent>,
) {
    val actions = detailActionMedia(media)
    val primary = actions.firstOrNull() ?: return
    // Nothing on the phone opens and the server has no files: only the note below, not a dead Download (QA-BUG-0313).
    val missingOnServer = showsMissingOnServerNote(state.book, media)
    val unavailable = showsDownloadUnavailableNote(state.book, media)
    // A file a restore left out: the phone row's "Import again" is the way back, not a dead Download.
    if ((state.book as? BookUiModel.LibraryBook)?.isFileMissing == true && !primary.canOpen && !primary.canDownload) return
    val audioOnly = primary.type == BookType.AUDIOBOOK
    // An audiobook page has one main action: these three are in the top bar's More menu (QA-BUG-2285).
    val more = moreActionsFor(state.book, media)
    val downloading = primary.state as? DownloadState.Downloading
    val label = when {
        primary.preparing -> stringResource(StringRes.book_detail_preparing_format,
            mediaLabel(primary.type))
        downloading != null -> downloading.progress?.let { fraction ->
            stringResource(StringRes.book_detail_downloading, (fraction * 100).toInt())
        } ?: stringResource(StringRes.book_detail_downloading_unknown)
        primary.canOpen -> stringResource(detailOpenActionLabel(
            primary.type, state.isFinished, state.progressInfo?.progressPercent ?: 0,
        ))
        showUploadWait(primary.awaitingUpload, LocalCloudBookStorageEnabled.current) -> stringResource(StringRes.book_detail_upload_wait)
        primary.state is DownloadState.Failed ->
            stringResource(StringRes.books_detail_action_download_failed)
        else -> {
            val action = downloadLabel(primary, ebookOnly = false)
            primary.size?.let { size ->
                stringResource(StringRes.book_detail_action_size, action, formatByteSize(size))
            } ?: action
        }
    }
    // With a mouse the buttons fit their text; touch keeps full-width 56dp buttons.
    val compactPhone = LocalWindowWidthClass.current == WindowWidthClass.Compact
    val actionSize = if (Ember.dense) Modifier else Modifier.fillMaxWidth().heightIn(min = if (compactPhone) 52.dp else 56.dp)
    // Read is the one 52 dp filled button; the rest are 48 dp (QA-BUG-2396).
    val neutralSize = if (Ember.dense) Modifier else Modifier.fillMaxWidth().heightIn(min = if (compactPhone) 48.dp else 56.dp)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!missingOnServer) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DetailButton(
                label,
                onClick = {
                    dispatch(if (primary.canOpen) primary.openIntent()
                        else BookDetailIntent.OnDownloadClicked(primary.type))
                },
                primary = true,
                loading = downloading != null,
                enabled = downloading == null && (primary.canOpen || primary.canDownload),
                icon = when {
                    !primary.canOpen -> Icons.Outlined.Download
                    audioOnly -> Icons.Outlined.Headphones
                    else -> Icons.AutoMirrored.Outlined.MenuBook
                },
                modifier = actionSize,
            )
            val secondary = actions.getOrNull(1)
            if (secondary != null) {
                val transfer = secondary.state as? DownloadState.Downloading
                val action = when {
                    transfer != null -> transfer.progress?.let {
                        stringResource(StringRes.book_detail_downloading, (it * 100).toInt())
                    } ?: stringResource(StringRes.book_detail_downloading_unknown)
                    secondary.canOpen -> stringResource(StringRes.books_detail_action_listen)
                    primary.canOpen -> stringResource(if (audioOnly)
                        StringRes.book_detail_download_read else StringRes.book_detail_download_listen)
                    else -> downloadLabel(secondary, ebookOnly = primary.type == BookType.READALOUD)
                }
                val secondaryLabel = if (!secondary.canOpen && transfer == null) {
                    secondary.size?.let { stringResource(StringRes.book_detail_action_size,
                        action, formatByteSize(it)) } ?: action
                } else action
                DetailButton(
                    secondaryLabel,
                    onClick = { dispatch(if (secondary.canOpen)
                        BookDetailIntent.OnListenClicked(secondary.type)
                        else BookDetailIntent.OnDownloadClicked(secondary.type)) },
                    icon = if (secondary.canOpen) Icons.Outlined.Headphones else Icons.Outlined.Download,
                    enabled = transfer == null && (secondary.canOpen || secondary.canDownload),
                    loading = transfer != null,
                    modifier = neutralSize,
                )
            }
        }
        // The Library's Mark as finished / unread, on the page beside the book's own actions.
        if (!more.markFinished) DetailButton(
            stringResource(if (state.isFinished) StringRes.books_bulk_mark_unread else StringRes.books_bulk_mark_finished),
            onClick = { dispatch(BookDetailIntent.OnMarkFinishedClicked(finished = !state.isFinished)) },
            icon = if (state.isFinished) Icons.AutoMirrored.Outlined.Undo else Icons.Outlined.CheckCircle,
            neutral = true,
            modifier = neutralSize,
        )
        // Audiobook Up next, beside the book's own actions; only where the audio can play or be fetched.
        if (!more.playNext && !missingOnServer && media.any { it.type == BookType.AUDIOBOOK && (it.canOpen || it.canDownload) }) {
            DetailButton(
                stringResource(StringRes.queue_play_next),
                onClick = { dispatch(BookDetailIntent.OnPlayNextClicked) },
                icon = Icons.AutoMirrored.Outlined.PlaylistPlay,
                neutral = true,
                modifier = neutralSize,
            )
            DetailButton(
                stringResource(StringRes.queue_add),
                onClick = { dispatch(BookDetailIntent.OnAddToQueueClicked) },
                icon = Icons.AutoMirrored.Outlined.PlaylistAdd,
                neutral = true,
                modifier = neutralSize,
            )
        }
        val caption = when {
            missingOnServer -> StringRes.book_detail_missing_on_server
            unavailable -> StringRes.book_detail_download_unavailable
            actions.any { it.state is DownloadState.Downloading } -> StringRes.book_detail_download_continues
            media.any { it.type == BookType.READALOUD && it.canDownload } ->
                StringRes.book_detail_download_readalong_caption
            primary.canOpen || !primary.canDownload -> null
            primary.type == BookType.READALOUD -> StringRes.book_detail_download_readalong_caption
            audioOnly -> StringRes.book_detail_download_audio_caption
            else -> StringRes.book_detail_download_caption
        }
        if (caption != null) {
            Text(stringResource(caption), modifier = Modifier.fillMaxWidth(),
                style = Ember.type.meta, color = Ember.colors.ink2)
        }
        // Looks the book up again, which also asks the server again.
        if (unavailable) {
            DetailButton(
                stringResource(StringRes.positions_try_again),
                onClick = { dispatch(BookDetailIntent.OnRetryClicked) },
                icon = Icons.Outlined.Refresh,
                neutral = true,
                modifier = neutralSize,
            )
        }
    }
}

@Composable
private fun downloadLabel(media: DetailMedia, ebookOnly: Boolean): String = when (media.type) {
    BookType.READALOUD -> stringResource(StringRes.book_detail_download_readalong)
    BookType.EBOOK -> if (ebookOnly) stringResource(StringRes.book_detail_ebook_only)
        // "Download eBook", or "Download PDF" / "Download Comic" by the book's kind.
        else stringResource(StringRes.book_detail_download_ebook, mediaLabel(BookType.EBOOK))
    BookType.AUDIOBOOK -> stringResource(StringRes.book_detail_download_audiobook)
}
