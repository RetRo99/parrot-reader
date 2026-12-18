package com.retro99.books.ui.list

import com.retro99.books.domain.AudiobookImportOutcome
import com.retro99.translations.StringRes
import resources.translations.books_audio_import_failed
import resources.translations.books_audio_import_no_space
import kotlin.test.Test
import kotlin.test.assertEquals

class AudiobookImportUiTest {

    @Test
    fun `sizes read as whole megabytes under a gigabyte and gigabytes with one decimal above`() {
        assertEquals("1 MB", audioSizeLabel(10))
        assertEquals("49 MB", audioSizeLabel(49L * 1024 * 1024 + 1000))
        assertEquals("1.0 GB", audioSizeLabel(1024L * 1024 * 1024))
        assertEquals("1.5 GB", audioSizeLabel(1536L * 1024 * 1024))
        assertEquals("3.0 GB", audioSizeLabel(3L * 1024 * 1024 * 1024))
    }

    @Test
    fun `the summary counts what was added and what was already here and names why one failed`() {
        val summary = audiobookImportSummary(
            listOf(
                AudiobookImportOutcome.Added("A", "1"),
                AudiobookImportOutcome.AlreadyOnShelf("B", "2"),
                AudiobookImportOutcome.Failed("C", noSpace = true),
                AudiobookImportOutcome.Failed("D"),
            ),
        )

        assertEquals(1, summary.added)
        assertEquals(1, summary.alreadyOnShelf)
        assertEquals(listOf("C" to StringRes.books_audio_import_no_space, "D" to StringRes.books_audio_import_failed), summary.failed)
    }
}
