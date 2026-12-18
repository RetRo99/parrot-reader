package com.retro99.books.ui.detail

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.buildAnnotatedString
import com.retro99.base.network.MobileDataAnswers
import com.retro99.base.ui.compose.EmberDialog
import com.retro99.base.ui.compose.EmberDialogAction
import com.retro99.base.ui.compose.EmberDialogActionStyle
import com.retro99.books.domain.model.BookType
import com.retro99.books.ui.model.BookUiModel
import com.retro99.reader.domain.model.DownloadState
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.books_download_mobile_data_message
import resources.translations.reader_voices_mobile_data_download_now
import resources.translations.reader_voices_mobile_data_not_now
import resources.translations.reader_voices_mobile_data_title

/** The kind a Download answer is remembered under (QA-BUG-0343): one per type of book file. */
internal fun BookType.mobileDataKind(): String = "book:$name"

/**
 * The type a tapped Download must ask about first, or null: a Parrot Cloud book file, not already downloading
 * (that tap cancels), that can be downloaded at all, on a connection that costs data (QA-BUG-0309).
 */
internal fun downloadAskingForMobileData(
    intent: BookDetailIntent,
    state: BookDetailViewState,
    onMobileData: Boolean,
    answers: MobileDataAnswers = MobileDataAnswers(),
): BookType? {
    if (!onMobileData || intent !is BookDetailIntent.OnDownloadClicked || state.book !is BookUiModel.LibraryBook) return null
    val type = intent.bookType
    val current = when (type) {
        BookType.EBOOK -> state.ebookDownloadState
        BookType.AUDIOBOOK -> state.audiobookDownloadState
        BookType.READALOUD -> state.readaloudDownloadState
    }
    if (answers.isAccepted(type.mobileDataKind())) return null
    return type.takeIf { current !is DownloadState.Downloading && state.libraryMediaActions[type]?.download == true }
}

@Composable
internal fun BookDownloadMobileDataDialog(onConfirm: () -> Unit, onDecline: () -> Unit) {
    EmberDialog(
        onDismissRequest = onDecline,
        title = stringResource(StringRes.reader_voices_mobile_data_title),
        actions = listOf(
            EmberDialogAction(
                label = stringResource(StringRes.reader_voices_mobile_data_download_now),
                style = EmberDialogActionStyle.Neutral,
                onClick = onConfirm,
            ),
            EmberDialogAction(
                label = stringResource(StringRes.reader_voices_mobile_data_not_now),
                style = EmberDialogActionStyle.Main,
                onClick = onDecline,
            ),
        ),
        body = buildAnnotatedString { append(stringResource(StringRes.books_download_mobile_data_message)) },
    )
}
