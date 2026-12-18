package com.retro99.books.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.StatusLine
import com.retro99.base.ui.platform.isWebPlatform

/**
 * The note above the library list offering to add the books on this phone to Parrot Cloud: a
 * boxed [StatusLine] (words, "Add to Parrot Cloud", and Dismiss, which hides the note for good;
 * the action stays available on the Parrot Cloud screen).
 */
@Composable
fun CloudBackupNoteCard(
    bookCount: Int,
    onClick: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    StatusLine(
        spec = backupNoteStatusLine(bookCount, isWebPlatform()),
        onAction = { action ->
            when (action) {
                BackupNoteAction.Add -> onClick()
                BackupNoteAction.Dismiss -> onDismiss()
            }
        },
        modifier = modifier.padding(horizontal = 24.dp, vertical = 4.dp),
        boxed = true,
    )
}
