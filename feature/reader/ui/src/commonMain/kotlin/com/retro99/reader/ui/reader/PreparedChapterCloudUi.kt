package com.retro99.reader.ui.reader

import resources.translations.reader_tts_voice_missing_prepared_sub_sync_only
import resources.translations.reader_tts_voice_missing_prepared_sub
import com.retro99.base.formatByteSize
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.StringResource
import resources.translations.reader_tts_prepared_dropbox_card_offline
import resources.translations.reader_tts_prepared_dropbox_chapter_different_version
import resources.translations.reader_tts_prepared_dropbox_chapter_full
import resources.translations.reader_tts_prepared_dropbox_chapter_getting
import resources.translations.reader_tts_prepared_dropbox_chapter_in_dropbox
import resources.translations.reader_tts_prepared_dropbox_chapter_rejected
import resources.translations.reader_tts_prepared_dropbox_chapter_sending
import resources.translations.reader_tts_prepared_dropbox_chapter_sent
import resources.translations.reader_tts_prepared_dropbox_chapter_waits_wifi
import resources.translations.reader_tts_prepared_cloud_available
import resources.translations.reader_tts_prepared_cloud_available_other
import resources.translations.reader_tts_prepared_cloud_available_other_voice
import resources.translations.reader_tts_prepared_cloud_auto_books_off
import resources.translations.reader_tts_prepared_cloud_backed_up
import resources.translations.reader_tts_prepared_cloud_uploads_off
import resources.translations.reader_tts_prepared_cloud_download_failed_gone
import resources.translations.reader_tts_prepared_cloud_download_failed_network
import resources.translations.reader_tts_prepared_cloud_download_failed_rejected
import resources.translations.reader_tts_prepared_cloud_download_failed_space
import resources.translations.reader_tts_prepared_cloud_downloading
import resources.translations.reader_tts_prepared_cloud_failed
import resources.translations.reader_tts_prepared_cloud_installing
import resources.translations.reader_tts_prepared_cloud_not_allowed
import resources.translations.reader_tts_prepared_cloud_queued
import resources.translations.reader_tts_prepared_cloud_retrying
import resources.translations.reader_tts_prepared_cloud_storage_full
import resources.translations.reader_tts_prepared_cloud_uploading
import resources.translations.reader_tts_prepared_cloud_waiting_book
import resources.translations.reader_tts_prepared_cloud_waiting_books
import resources.translations.reader_tts_prepared_cloud_waiting_wifi
import resources.translations.reader_tts_prepared_cloud_getting
import resources.translations.reader_tts_prepared_cloud_getting_body
import resources.translations.reader_tts_prepared_cloud_progress
import resources.translations.general_cancel
import resources.translations.reader_tts_prepared_chapter_a11y_cancel

/**
 * What Parrot Cloud adds to the prepared-chapter row: **one line of status**
 * under the existing content, and at most one button. Never a second card.
 *
 * Pure, and decided here rather than in the composable, because this project
 * has no Compose render-test harness.
 */
internal data class PreparedChapterCloudUi(
    val status: StringResource,
    val statusArgs: List<Any> = emptyList(),
    val action: PreparedChapterAction? = null,
    /**
     * Whether this line is the user's problem to solve, and so the one the owner put in
     * the error colour. A full allowance is; everything else on this line either resolves
     * itself or is plain news.
     */
    val isError: Boolean = false,
)

/** Everything the cloud line needs. Defaults mean "no cloud at all here". */
data class PreparedChapterCloudInputs(
    val backup: PreparedChapterBackupState = PreparedChapterBackupState.NotApplicable,
    val download: PreparedChapterDownloadState = PreparedChapterDownloadState.NotInCloud,
    val cloudAudio: PreparedChapterCloudAudio? = null,
    val automaticDownload: PreparedChapterCloudDownloadProgress? = null,
    /** What the user's own Dropbox says about this chapter, apart from Parrot Cloud. */
    val dropbox: DropboxChapterInputs? = null,
)

data class PreparedChapterCloudDownloadProgress(
    val receivedBytes: Long,
    val totalBytes: Long,
    val installing: Boolean = false,
)

/**
 * One line, and the order is what the user can act on first.
 *
 * Audio this device does not have but the cloud does is the most useful thing
 * the row can say, so it comes first; `Installed` means the download half has
 * nothing to add and the backup half speaks instead. A backup state the user
 * has to resolve -- a full allowance, a refusal -- beats one that resolves
 * itself. Only `NotApplicable` (no account, or nothing finished to back up) says
 * nothing; each gate of the backup queue names itself (the designer's answer 9).
 */
internal fun preparedChapterCloudUi(
    inputs: PreparedChapterCloudInputs,
    bookStorageEnabled: Boolean = true,
): PreparedChapterCloudUi? {
    // The user's own Dropbox is not Parrot Cloud: its lines show whether or not Parrot Cloud holds audio.
    inputs.dropbox?.let(::dropboxLine)?.let { line -> return line }
    // Sync only: Parrot Cloud holds no prepared audio, so the row says nothing about it, whatever an older
    // version left behind (a backed-up chapter, a copy to download).
    if (!bookStorageEnabled) return null
    downloadLine(inputs)?.let { line -> return line }
    return backupLine(inputs.backup, bookStorageEnabled)
}

/** The "Getting it from Parrot Cloud" row of an automatic download; none while Parrot Cloud holds no audio. */
internal fun preparedChapterCloudProgressRow(
    inputs: PreparedChapterCloudInputs,
    bookStorageEnabled: Boolean,
): PreparedChapterRowUi? =
    if (bookStorageEnabled) inputs.automaticDownload?.let(::preparedChapterCloudProgressRowUi) else null

/** The voice-missing note: it names Parrot Cloud as where the prepared audio came from only when it holds audio. */
internal fun preparedVoiceMissingSub(bookStorageEnabled: Boolean): StringResource =
    if (bookStorageEnabled) StringRes.reader_tts_voice_missing_prepared_sub else StringRes.reader_tts_voice_missing_prepared_sub_sync_only

internal fun preparedChapterCloudProgressRowUi(
    progress: PreparedChapterCloudDownloadProgress,
): PreparedChapterRowUi = PreparedChapterRowUi(
    icon = PreparedChapterIcon.DOWNLOAD,
    title = StringRes.reader_tts_prepared_cloud_getting,
    sub = StringRes.reader_tts_prepared_cloud_getting_body,
    progress = if (progress.totalBytes > 0) {
        (progress.receivedBytes.toFloat() / progress.totalBytes).coerceIn(0f, 1f)
    } else {
        0f
    },
    progressNote = StringRes.reader_tts_prepared_cloud_progress,
    progressNoteArgs = listOf(
        formatByteSize(progress.receivedBytes),
        formatByteSize(progress.totalBytes),
    ),
    buttons = listOf(
        PreparedChapterButton(
            action = PreparedChapterAction.CANCEL,
            label = StringRes.general_cancel,
            style = PreparedChapterButtonStyle.OUTLINED,
            description = StringRes.reader_tts_prepared_chapter_a11y_cancel,
        ),
    ),
)

private fun dropboxLine(dropbox: DropboxChapterInputs): PreparedChapterCloudUi? {
    when (dropbox.receive) {
        PreparedChapterDownloadState.AvailableInCloud -> return PreparedChapterCloudUi(
            status = StringRes.reader_tts_prepared_dropbox_chapter_in_dropbox,
            statusArgs = listOf(formatByteSize(dropbox.offeredBytes)),
            action = PreparedChapterAction.DOWNLOAD,
        )
        PreparedChapterDownloadState.Downloading, PreparedChapterDownloadState.Installing ->
            return PreparedChapterCloudUi(StringRes.reader_tts_prepared_dropbox_chapter_getting)
        PreparedChapterDownloadState.FailedDifferentVersion ->
            return PreparedChapterCloudUi(StringRes.reader_tts_prepared_dropbox_chapter_different_version)
        PreparedChapterDownloadState.FailedArchiveRejected ->
            return PreparedChapterCloudUi(StringRes.reader_tts_prepared_dropbox_chapter_rejected)
        PreparedChapterDownloadState.FailedNoNetwork -> return PreparedChapterCloudUi(
            status = StringRes.reader_tts_prepared_dropbox_card_offline,
            action = PreparedChapterAction.DOWNLOAD,
        )
        PreparedChapterDownloadState.FailedDeviceFull ->
            return PreparedChapterCloudUi(StringRes.reader_tts_prepared_cloud_download_failed_space)
        else -> Unit
    }
    return when (dropbox.send) {
        DropboxSendLine.Sending -> PreparedChapterCloudUi(StringRes.reader_tts_prepared_dropbox_chapter_sending)
        DropboxSendLine.Sent -> PreparedChapterCloudUi(StringRes.reader_tts_prepared_dropbox_chapter_sent)
        DropboxSendLine.WaitsForWifi -> PreparedChapterCloudUi(StringRes.reader_tts_prepared_dropbox_chapter_waits_wifi)
        DropboxSendLine.Full -> PreparedChapterCloudUi(StringRes.reader_tts_prepared_dropbox_chapter_full, isError = true)
        null -> null
    }
}

private fun downloadLine(inputs: PreparedChapterCloudInputs): PreparedChapterCloudUi? =
    when (inputs.download) {
        PreparedChapterDownloadState.AvailableInCloud -> {
            val audio = inputs.cloudAudio
            PreparedChapterCloudUi(
                status = if (audio?.forCurrentSettings == false) {
                    if (audio.voiceLabel == null) {
                        StringRes.reader_tts_prepared_cloud_available_other
                    } else {
                        StringRes.reader_tts_prepared_cloud_available_other_voice
                    }
                } else {
                    StringRes.reader_tts_prepared_cloud_available
                },
                statusArgs = if (audio?.forCurrentSettings == false && audio.voiceLabel != null) {
                    listOf(audio.voiceLabel, formatByteSize(audio.sizeBytes))
                } else {
                    listOf(formatByteSize(audio?.sizeBytes ?: 0L))
                },
                action = PreparedChapterAction.DOWNLOAD,
            )
        }

        PreparedChapterDownloadState.Downloading ->
            PreparedChapterCloudUi(StringRes.reader_tts_prepared_cloud_downloading)

        PreparedChapterDownloadState.Installing ->
            PreparedChapterCloudUi(StringRes.reader_tts_prepared_cloud_installing)

        PreparedChapterDownloadState.FailedNoNetwork -> PreparedChapterCloudUi(
            status = StringRes.reader_tts_prepared_cloud_download_failed_network,
            action = PreparedChapterAction.DOWNLOAD,
        )

        PreparedChapterDownloadState.FailedDeviceFull ->
            PreparedChapterCloudUi(StringRes.reader_tts_prepared_cloud_download_failed_space)

        PreparedChapterDownloadState.FailedArchiveRejected ->
            PreparedChapterCloudUi(StringRes.reader_tts_prepared_cloud_download_failed_rejected)

        // Run 5 gives the different-version case its own words; until then it reads as a refused archive.
        PreparedChapterDownloadState.FailedDifferentVersion ->
            PreparedChapterCloudUi(StringRes.reader_tts_prepared_cloud_download_failed_rejected)

        PreparedChapterDownloadState.FailedGoneFromCloud ->
            PreparedChapterCloudUi(StringRes.reader_tts_prepared_cloud_download_failed_gone)

        // Nothing there, or it is already here: the backup line speaks.
        PreparedChapterDownloadState.NotInCloud,
        PreparedChapterDownloadState.Installed,
        -> null
    }

private fun backupLine(backup: PreparedChapterBackupState, bookStorageEnabled: Boolean): PreparedChapterCloudUi? = when (backup) {
    PreparedChapterBackupState.BackedUp ->
        PreparedChapterCloudUi(StringRes.reader_tts_prepared_cloud_backed_up)

    PreparedChapterBackupState.StorageFull -> PreparedChapterCloudUi(
        status = StringRes.reader_tts_prepared_cloud_storage_full,
        action = PreparedChapterAction.MANAGE_STORAGE,
        isError = true,
    )

    PreparedChapterBackupState.Uploading ->
        PreparedChapterCloudUi(StringRes.reader_tts_prepared_cloud_uploading)

    PreparedChapterBackupState.Queued ->
        PreparedChapterCloudUi(StringRes.reader_tts_prepared_cloud_queued)

    PreparedChapterBackupState.WaitingForWifi ->
        PreparedChapterCloudUi(StringRes.reader_tts_prepared_cloud_waiting_wifi)

    PreparedChapterBackupState.WaitingForBookBackup ->
        PreparedChapterCloudUi(StringRes.reader_tts_prepared_cloud_waiting_book)

    PreparedChapterBackupState.WaitingForBooks ->
        PreparedChapterCloudUi(StringRes.reader_tts_prepared_cloud_waiting_books)

    PreparedChapterBackupState.FailedWillRetry ->
        PreparedChapterCloudUi(StringRes.reader_tts_prepared_cloud_retrying)

    PreparedChapterBackupState.Failed ->
        PreparedChapterCloudUi(StringRes.reader_tts_prepared_cloud_failed)

    // With book storage off (sync-only) the account is not "unable to upload": say nothing.
    PreparedChapterBackupState.NotAllowed ->
        if (bookStorageEnabled) PreparedChapterCloudUi(StringRes.reader_tts_prepared_cloud_not_allowed) else null

    PreparedChapterBackupState.ConsentMissing -> PreparedChapterCloudUi(
        status = StringRes.reader_tts_prepared_cloud_uploads_off,
        action = PreparedChapterAction.TURN_ON_UPLOADS,
    )

    PreparedChapterBackupState.BackupOff -> PreparedChapterCloudUi(
        status = StringRes.reader_tts_prepared_cloud_auto_books_off,
        action = PreparedChapterAction.OPEN_CLOUD_SETTINGS,
    )

    // No account: not news about a chapter.
    PreparedChapterBackupState.NotApplicable -> null
}

/** Which confirmation Delete opens (the designer's answer 8). */
internal enum class PreparedChapterDeleteDialog {
    /** Today's dialog: one destructive button, and the cloud copy goes too if there is one. */
    SINGLE,

    /** Parrot Cloud has a copy: delete it from this phone only, or everywhere. */
    THIS_PHONE_OR_EVERYWHERE,
}

/**
 * Only a copy that is really in Parrot Cloud is worth keeping for other devices; one still
 * waiting or uploading keeps today's dialog, which stops that upload.
 */
internal fun preparedChapterDeleteDialog(
    inputs: PreparedChapterCloudInputs,
    bookStorageEnabled: Boolean = true,
): PreparedChapterDeleteDialog =
    if (bookStorageEnabled && inputs.backup == PreparedChapterBackupState.BackedUp) {
        PreparedChapterDeleteDialog.THIS_PHONE_OR_EVERYWHERE
    } else {
        PreparedChapterDeleteDialog.SINGLE
    }

/**
 * Whether deleting this chapter also removes it from Parrot Cloud, which is
 * what the confirmation has to say.
 */
internal fun preparedChapterDeleteRemovesCloudCopy(
    inputs: PreparedChapterCloudInputs,
    bookStorageEnabled: Boolean = true,
): Boolean = bookStorageEnabled && inputs.backup in CLOUD_COPY_EXISTS_OR_SOON

/** Whether the user's Dropbox already holds this chapter, so the confirmation can say Delete leaves that copy. */
internal fun preparedChapterDeleteLeavesDropboxCopy(inputs: PreparedChapterCloudInputs): Boolean =
    inputs.dropbox?.send == DropboxSendLine.Sent

private val CLOUD_COPY_EXISTS_OR_SOON = setOf(
    PreparedChapterBackupState.BackedUp,
    PreparedChapterBackupState.Uploading,
    PreparedChapterBackupState.Queued,
)
