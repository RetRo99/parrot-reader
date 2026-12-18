package com.retro99.books.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudUpload
import com.retro99.base.ui.compose.StatusButton
import com.retro99.base.ui.compose.StatusKind
import com.retro99.base.ui.compose.StatusLineSpec
import com.retro99.base.ui.compose.StatusText
import com.retro99.translations.StringRes
import resources.translations.cloud_backup_button
import resources.translations.cloud_backup_note_add_count
import resources.translations.cloud_backup_note_add_count_one
import resources.translations.cloud_backup_note_add_count_one_web
import resources.translations.cloud_backup_note_add_count_web
import resources.translations.cloud_backup_note_dismiss

/** What the library's cloud backup note does when its buttons are pressed. */
enum class BackupNoteAction { Add, Dismiss }

/** The note offering to add the books on this phone (in this browser, on the web) to Parrot Cloud. */
fun backupNoteStatusLine(bookCount: Int, web: Boolean): StatusLineSpec<BackupNoteAction> = StatusLineSpec(
    kind = StatusKind.Note,
    icon = Icons.Outlined.CloudUpload,
    headline = when {
        bookCount == 1 -> StatusText(if (web) StringRes.cloud_backup_note_add_count_one_web else StringRes.cloud_backup_note_add_count_one)
        else -> StatusText(if (web) StringRes.cloud_backup_note_add_count_web else StringRes.cloud_backup_note_add_count, listOf(bookCount))
    },
    fix = StatusButton(StatusText(StringRes.cloud_backup_button), BackupNoteAction.Add),
    second = StatusButton(StatusText(StringRes.cloud_backup_note_dismiss), BackupNoteAction.Dismiss),
)
