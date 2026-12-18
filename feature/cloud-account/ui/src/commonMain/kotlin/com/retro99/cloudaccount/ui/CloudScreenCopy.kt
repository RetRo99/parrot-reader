package com.retro99.cloudaccount.ui

import com.retro99.sync.domain.SyncPhase
import com.retro99.translations.PluralRes
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.PluralStringResource
import org.jetbrains.compose.resources.StringResource
import resources.translations.*

/**
 * What the Parrot Cloud screen says and shows. With book storage on it is the screen as it was; off
 * ("sync only") it names no uploading, backup or storage of books, and hides the rows about them.
 */
internal data class CloudScreenCopy(
    /** The "your books on every device" benefit; null leaves it out. */
    val booksBenefit: StringResource?,
    /** The "5 GB of storage included" benefit; null with book storage off. */
    val storageBenefit: StringResource?,
    val syncs: StringResource,
    val signOutBody: StringResource,
    val deleteMessage: StringResource,
    val termsCheckbox: StringResource,
    /** The storage card and the quota under the email. */
    val showStorage: Boolean,
    /** The "Add new books automatically" switch and its consent. */
    val showAutoBackup: Boolean,
    /** The "Prepared audio" line in the sign-out list of unsynced changes. */
    val showAudioPendingKind: Boolean,
    /** The "Books" line in the sign-out list of unsynced changes. */
    val showBookPendingKind: Boolean,
    /** "Books stay on this phone" beside Sign out. */
    val showBooksStay: Boolean,
    /** "1 book is only on this device, so it stays" in the sign-out dialog. */
    val showKeptCopies: Boolean,
    /** Sync progress in the file phases counts "changes", not "books". */
    val fileProgressCountsChanges: Boolean,
    /** What "Connect this profile?" says is added to the account. */
    val linkProfileDescription: StringResource,
    /** The line when sync was never turned on for this profile. */
    val syncNotEnabled: StringResource,
)

internal fun cloudScreenCopy(bookStorageEnabled: Boolean, web: Boolean): CloudScreenCopy =
    if (bookStorageEnabled) {
        CloudScreenCopy(
            booksBenefit = StringRes.parrot_cloud_benefit_books,
            storageBenefit = StringRes.parrot_cloud_benefit_storage,
            syncs = StringRes.parrot_cloud_syncs,
            signOutBody = if (web) StringRes.parrot_cloud_sign_out_body_web else StringRes.parrot_cloud_sign_out_body,
            deleteMessage = if (web) StringRes.parrot_cloud_delete_message_web else StringRes.parrot_cloud_delete_message,
            termsCheckbox = StringRes.cloud_account_tos_checkbox,
            showStorage = true,
            showAutoBackup = true,
            showAudioPendingKind = true,
            showBookPendingKind = true,
            showBooksStay = true,
            showKeptCopies = true,
            fileProgressCountsChanges = false,
            linkProfileDescription = StringRes.cloud_account_link_profile_description,
            syncNotEnabled = StringRes.cloud_account_sync_not_enabled,
        )
    } else {
        CloudScreenCopy(
            booksBenefit = null,
            storageBenefit = null,
            syncs = StringRes.parrot_cloud_syncs_sync_only,
            signOutBody = if (web) {
                StringRes.parrot_cloud_sign_out_body_sync_only_web
            } else {
                StringRes.parrot_cloud_sign_out_body_sync_only
            },
            deleteMessage = if (web) {
                StringRes.parrot_cloud_delete_message_sync_only_web
            } else {
                StringRes.parrot_cloud_delete_message_sync_only
            },
            termsCheckbox = StringRes.cloud_account_tos_checkbox_sync_only,
            showStorage = false,
            showAutoBackup = false,
            showAudioPendingKind = false,
            showBookPendingKind = false,
            showBooksStay = true,
            showKeptCopies = false,
            fileProgressCountsChanges = true,
            linkProfileDescription = StringRes.cloud_account_link_profile_description_sync_only,
            syncNotEnabled = StringRes.cloud_account_sync_not_enabled_sync_only,
        )
    }

/** "x of y books" while files move, "x of y changes" otherwise, and always "changes" while book storage is off. */
internal fun syncProgressPlural(phase: SyncPhase, bookStorageEnabled: Boolean): PluralStringResource =
    when {
        !bookStorageEnabled -> PluralRes.parrot_cloud_changes_progress
        phase == SyncPhase.UPLOADING_FILES || phase == SyncPhase.DOWNLOADING_FILES || phase == SyncPhase.TRANSFERRING_FILES ->
            PluralRes.parrot_cloud_books_progress
        else -> PluralRes.parrot_cloud_changes_progress
    }

/** The web's offline bar: Parrot Cloud books wait too, only when Parrot Cloud holds books. */
fun webOfflineText(bookStorageEnabled: Boolean): StringResource =
    if (bookStorageEnabled) StringRes.web_offline_text else StringRes.web_offline_text_sync_only
