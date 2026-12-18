package com.retro99.reader.ui.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The designer's answer 8: deleting one chapter's audio asks "this phone or everywhere"
 * only when Parrot Cloud has a copy; otherwise today's one-button dialog stays.
 */
class PreparedChapterDeleteDialogTest {

    @Test fun `a chapter backed up to Parrot Cloud asks where to delete it`() {
        assertEquals(
            PreparedChapterDeleteDialog.THIS_PHONE_OR_EVERYWHERE,
            preparedChapterDeleteDialog(PreparedChapterCloudInputs(backup = PreparedChapterBackupState.BackedUp)),
        )
    }

    @Test fun `every other backup state keeps the single dialog`() {
        PreparedChapterBackupState.entries
            .filterNot { state -> state == PreparedChapterBackupState.BackedUp }
            .forEach { state ->
                assertEquals(
                    PreparedChapterDeleteDialog.SINGLE,
                    preparedChapterDeleteDialog(PreparedChapterCloudInputs(backup = state)),
                    state.name,
                )
            }
    }

    @Test fun `a chapter sent to Dropbox says deleting here leaves the Dropbox copy`() {
        assertTrue(preparedChapterDeleteLeavesDropboxCopy(PreparedChapterCloudInputs(dropbox = DropboxChapterInputs(send = DropboxSendLine.Sent))))
    }

    @Test fun `a chapter not in Dropbox says nothing about it`() {
        assertFalse(preparedChapterDeleteLeavesDropboxCopy(PreparedChapterCloudInputs()))
        assertFalse(preparedChapterDeleteLeavesDropboxCopy(PreparedChapterCloudInputs(dropbox = DropboxChapterInputs(send = DropboxSendLine.Sending))))
        assertFalse(preparedChapterDeleteLeavesDropboxCopy(PreparedChapterCloudInputs(dropbox = DropboxChapterInputs(send = DropboxSendLine.Full))))
    }
}
