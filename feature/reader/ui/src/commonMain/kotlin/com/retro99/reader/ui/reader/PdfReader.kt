package com.retro99.reader.ui.reader

import androidx.compose.runtime.Composable
import com.retro99.books.domain.model.BookKind

/** The Pdf reader. Its own run replaces this body; ReaderScreen only calls it. */
@Composable
internal fun PdfReader(onBack: () -> Unit) {
    UnsupportedKindView(kind = BookKind.PDF, onBack = onBack)
}
