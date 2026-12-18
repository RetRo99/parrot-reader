package com.retro99.books.ui.components

import com.retro99.base.ui.compose.StatusKind
import com.retro99.base.ui.compose.StatusText
import com.retro99.translations.StringRes
import resources.translations.cloud_backup_button
import resources.translations.cloud_backup_note_add_count
import resources.translations.cloud_backup_note_add_count_one
import resources.translations.cloud_backup_note_add_count_one_web
import resources.translations.cloud_backup_note_add_count_web
import resources.translations.cloud_backup_note_dismiss
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BackupNoteStatusLineTest {
    @Test
    fun `the note offers to add the books on this phone and can be dismissed`() {
        val spec = backupNoteStatusLine(bookCount = 3, web = false)
        assertEquals(StatusKind.Note, spec.kind)
        assertEquals(StatusText(StringRes.cloud_backup_note_add_count, listOf(3)), spec.headline)
        assertEquals(StatusText(StringRes.cloud_backup_button), spec.fix?.label)
        assertEquals(BackupNoteAction.Add, spec.fix?.action)
        assertEquals(StatusText(StringRes.cloud_backup_note_dismiss), spec.second?.label)
        assertEquals(BackupNoteAction.Dismiss, spec.second?.action)
    }

    @Test
    fun `one book reads in the singular`() {
        assertEquals(StatusText(StringRes.cloud_backup_note_add_count_one), backupNoteStatusLine(1, web = false).headline)
    }

    @Test
    fun `the web says this browser`() {
        assertEquals(StatusText(StringRes.cloud_backup_note_add_count_web, listOf(2)), backupNoteStatusLine(2, web = true).headline)
        assertEquals(StatusText(StringRes.cloud_backup_note_add_count_one_web), backupNoteStatusLine(1, web = true).headline)
    }

    @Test
    fun `the note carries no progress bar`() {
        assertEquals(com.retro99.base.ui.compose.StatusBar.None, backupNoteStatusLine(2, false).bar)
        assertNull(backupNoteStatusLine(2, false).detail.firstOrNull())
    }
}
