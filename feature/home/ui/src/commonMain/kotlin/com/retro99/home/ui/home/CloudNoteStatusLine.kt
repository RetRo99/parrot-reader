package com.retro99.home.ui.home

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import com.retro99.base.ui.compose.StatusButton
import com.retro99.base.ui.compose.StatusKind
import com.retro99.base.ui.compose.StatusLineSpec
import com.retro99.base.ui.compose.StatusText
import com.retro99.translations.StringRes
import resources.translations.home_cloud_note_sign_in
import resources.translations.home_cloud_note_sign_in_again
import resources.translations.home_cloud_note_sign_in_again_description
import resources.translations.home_cloud_note_sign_in_description
import resources.translations.status_sign_in

/** What Home's cloud note does when its button is pressed. */
enum class CloudNoteAction { OpenCloud }

/** Home's cloud note as a status line: shown only when Parrot Cloud needs the user. */
fun cloudNoteStatusLine(note: HomeCloudNote): StatusLineSpec<CloudNoteAction> {
    val again = note == HomeCloudNote.SignInAgain
    return StatusLineSpec(
        kind = StatusKind.Note,
        icon = Icons.Outlined.CloudOff,
        headline = StatusText(if (again) StringRes.home_cloud_note_sign_in_again else StringRes.home_cloud_note_sign_in),
        fix = StatusButton(
            StatusText(StringRes.status_sign_in),
            CloudNoteAction.OpenCloud,
            description = StatusText(
                if (again) StringRes.home_cloud_note_sign_in_again_description else StringRes.home_cloud_note_sign_in_description,
            ),
        ),
    )
}
