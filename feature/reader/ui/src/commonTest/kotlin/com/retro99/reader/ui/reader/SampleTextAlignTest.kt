package com.retro99.reader.ui.reader

import androidx.compose.ui.text.style.TextAlign
import com.retro99.reader.domain.model.ReaderTextAlign
import kotlin.test.Test
import kotlin.test.assertEquals

/** QA-BUG-0166 on iPhone: the Display sample drew every alignment as Start. */
class SampleTextAlignTest {
    @Test
    fun `the sample takes the alignment the reader chose`() {
        assertEquals(TextAlign.Center, sampleTextAlign(ReaderTextAlign.CENTER, publisherStyles = false))
        assertEquals(TextAlign.End, sampleTextAlign(ReaderTextAlign.END, publisherStyles = false))
        assertEquals(TextAlign.Justify, sampleTextAlign(ReaderTextAlign.JUSTIFY, publisherStyles = false))
        assertEquals(TextAlign.Start, sampleTextAlign(ReaderTextAlign.START, publisherStyles = false))
    }

    @Test
    fun `with the books formatting kept the sample stays at start`() {
        assertEquals(TextAlign.Start, sampleTextAlign(ReaderTextAlign.CENTER, publisherStyles = true))
    }
}
