package com.retro99.reader.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.retro99.base.ui.compose.EmberEmptyState
import com.retro99.base.ui.compose.Ember
import com.retro99.books.domain.model.BookKind
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.books_media_comic
import resources.translations.books_media_pdf
import resources.translations.general_back
import resources.translations.reader_unsupported_comic
import resources.translations.reader_unsupported_pdf

/** A book of a kind this device cannot open yet. It stays on the shelf and keeps syncing. */
@Composable
internal fun UnsupportedKindView(
    kind: BookKind,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (title, message) = when (kind) {
        BookKind.PDF -> StringRes.books_media_pdf to StringRes.reader_unsupported_pdf
        BookKind.COMIC -> StringRes.books_media_comic to StringRes.reader_unsupported_comic
        BookKind.EPUB -> error("EPUB always opens")
    }
    Box(
        modifier = modifier.fillMaxSize().background(Ember.colors.surface).safeDrawingPadding(),
        contentAlignment = Alignment.Center,
    ) {
        EmberEmptyState(
            title = stringResource(title),
            message = stringResource(message),
            icon = Icons.Outlined.Info,
            actionLabel = stringResource(StringRes.general_back),
            onAction = onBack,
        )
    }
}
