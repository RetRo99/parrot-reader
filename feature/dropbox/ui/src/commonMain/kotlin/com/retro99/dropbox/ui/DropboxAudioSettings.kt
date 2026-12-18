package com.retro99.dropbox.ui

import com.retro99.server.dropbox.DropboxPhase
import com.retro99.translations.StringRes
import resources.translations.dropbox_card_sub
import resources.translations.dropbox_card_sub_write
import resources.translations.dropbox_card_sub_unknown
import org.jetbrains.compose.resources.StringResource

/** Settings > Dropbox, the "Prepared audio" section: which rows show. */
data class DropboxAudioSettingsUi(val showAllowRow: Boolean, val showMobileSwitch: Boolean)

fun dropboxAudioSettingsUi(sharingOn: Boolean, needsWrite: Boolean): DropboxAudioSettingsUi =
    DropboxAudioSettingsUi(showAllowRow = needsWrite, showMobileSwitch = sharingOn)

/** QA-BUG-0138: the Libraries card's second line. */
fun dropboxCardSub(canWrite: Boolean, writeKnown: Boolean): StringResource = when {
    canWrite -> StringRes.dropbox_card_sub_write
    // QA-BUG-0138: "read only" only when the token really cannot write; one never checked says nothing about it.
    writeKnown -> StringRes.dropbox_card_sub
    else -> StringRes.dropbox_card_sub_unknown
}

/** The "Prepared audio" section: only where a sender exists (not iPhone or web), and not while the sign-in must be redone. */
fun dropboxAudioSectionShown(senderAvailable: Boolean, phase: DropboxPhase): Boolean = senderAvailable && phase != DropboxPhase.Reconnect
