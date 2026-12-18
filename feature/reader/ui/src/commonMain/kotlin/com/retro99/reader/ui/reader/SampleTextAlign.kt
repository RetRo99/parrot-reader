package com.retro99.reader.ui.reader

import androidx.compose.ui.text.style.TextAlign
import com.retro99.reader.domain.model.ReaderTextAlign

/** How the Display sample aligns its text: as the page does, which keeps the book's own alignment while its formatting is kept. */
fun sampleTextAlign(align: ReaderTextAlign, publisherStyles: Boolean): TextAlign = when {
    publisherStyles -> TextAlign.Start
    else -> when (align) {
        ReaderTextAlign.CENTER -> TextAlign.Center
        ReaderTextAlign.END -> TextAlign.End
        ReaderTextAlign.JUSTIFY -> TextAlign.Justify
        ReaderTextAlign.START -> TextAlign.Start
    }
}
