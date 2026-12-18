package com.retro99.reader.ui.reader.saved

import com.retro99.reader.ui.model.PdfPosition
import com.retro99.reader.ui.model.PositionUiModel
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SavedTotalProgressionTest {
    private fun position(href: String, type: String, totalProgression: Double?) = PositionUiModel(
        createdAt = null, href = href, type = type, title = null, progression = 0.0,
        position = 10, totalProgression = totalProgression, chapterIndex = null, totalChapters = null,
    )

    @Test
    fun `a PDF bookmark keeps its page's share of the book`() = runTest {
        // Given: page 10 of 60; web's PDF has one chapter starting at 0, so the chapter sum says 0
        val page10 = position(PdfPosition.HREF, PdfPosition.TYPE, 9.0 / 60)

        // When
        val saved = savedTotalProgression(page10) { 0.0 }

        // Then
        assertEquals(0.15, saved)
    }

    @Test
    fun `a text bookmark is worked out from its chapter`() = runTest {
        val text = position("c3.xhtml", "application/xhtml+xml", 0.2)

        assertEquals(0.31, savedTotalProgression(text) { 0.31 })
        assertEquals(0.2, savedTotalProgression(text) { null })
    }
}
