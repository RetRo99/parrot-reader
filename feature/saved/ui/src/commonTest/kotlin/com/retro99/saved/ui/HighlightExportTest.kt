package com.retro99.saved.ui

import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.saved.domain.HighlightExportFormat
import kotlin.test.Test
import kotlin.test.assertEquals

class HighlightExportTest {

    @Test
    fun `the export format starts at Markdown and then is the one last chosen`() {
        val preferences = InMemoryPreferences()
        assertEquals(HighlightExportFormat.Markdown, preferences.lastExportFormat())

        preferences.rememberExportFormat(HighlightExportFormat.ReadwiseCsv)
        assertEquals(HighlightExportFormat.ReadwiseCsv, preferences.lastExportFormat())

        // A name from a later or older build falls back to Markdown.
        preferences.putString(PreferencesKey.HighlightExportFormat, "Html")
        assertEquals(HighlightExportFormat.Markdown, preferences.lastExportFormat())
    }

    @Test
    fun `file names drop characters file systems refuse and keep the extension`() {
        assertEquals("AC DC Live highlights.csv", exportFileName("AC/DC: Live? highlights", HighlightExportFormat.ReadwiseCsv))
        assertEquals("Pride and Prejudice highlights.md", exportFileName("Pride and Prejudice highlights", HighlightExportFormat.Markdown))
        assertEquals("highlights.txt", exportFileName(" / ", HighlightExportFormat.PlainText))
        assertEquals("Moby Dick words.txt", exportFileName("Moby Dick words", HighlightExportFormat.AnkiTsv))
        assertEquals("Moby Dick words.apkg", exportFileName("Moby Dick words", HighlightExportFormat.AnkiDeck))
    }

    @Test
    fun `size is rounded up to whole kilobytes`() {
        assertEquals(1, exportSizeKb("a"))
        assertEquals(1, exportSizeKb("a".repeat(1024)))
        assertEquals(2, exportSizeKb("a".repeat(1025)))
    }
}
