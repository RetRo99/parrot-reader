package com.retro99.reader.ui.reader

import com.retro99.books.domain.CloudRoom

/**
 * What the backup of one prepared chapter is doing, and nothing else. Pure, so
 * the row, the queue and the tests all read the same decision.
 */
enum class PreparedChapterBackupState {
    /** Nothing to say: no account, or no finished chapter to back up. */
    NotApplicable,

    /** The account is not allowed to upload. One message, no retrying. */
    NotAllowed,

    /** The account may upload, but the user has not given (or must give again) upload consent. */
    ConsentMissing,

    /** "Add new books automatically" is off, and with it the backup of chapter audio. */
    BackupOff,

    /** Books are uploaded before audio, so this waits its turn. */
    WaitingForBooks,

    /** Audio is never uploaded for a book that has no backup in the cloud. */
    WaitingForBookBackup,

    /** On Wi-Fi only. */
    WaitingForWifi,

    /** Every condition is met and it has not gone up yet. */
    Queued,

    Uploading,

    BackedUp,

    /**
     * The allowance is full. Permanent until something changes: there is no
     * retry loop behind this, only the one message and "Manage storage".
     */
    StorageFull,

    FailedWillRetry,

    /** Out of attempts, or refused for a reason retrying cannot fix. */
    Failed,
}

/** The transfer the engine persisted for this chapter, if there is one. */
data class PreparedChapterTransfer(
    val state: String,
    val willRetry: Boolean = false,
    val lastError: String? = null,
    /** The archive's size when it was tried; what a retry needs room for. */
    val sizeBytes: Long = 0,
)

data class PreparedChapterBackupInputs(
    val signedIn: Boolean = false,
    /** The account itself can upload to Parrot Cloud. */
    val uploadsAllowed: Boolean = false,
    /** The upload consent (rights attestation) is given and current. */
    val hasUploadConsent: Boolean = true,
    val autoBackupEnabled: Boolean = false,
    val onUnmeteredNetwork: Boolean = false,
    /** The book's own file is available in the cloud. */
    val bookBackedUp: Boolean = false,
    /** Books of this account still waiting to upload. Audio goes after them. */
    val booksWaitingToUpload: Int = 0,
    /** A partly prepared chapter is never packed or uploaded. */
    val chapterComplete: Boolean = false,
    /** The chapter's archive is already available in the cloud. */
    val alreadyBackedUp: Boolean = false,
    val transfer: PreparedChapterTransfer? = null,
)

/** Reasons the server gives that no amount of retrying will fix. */
private val PERMANENT_REJECTIONS = setOf(
    "uploads_not_enabled",
    "book_backup_unavailable",
    "invalid_upload_metadata",
    "file_too_large",
    "content_blocked",
    "cloud_book_not_owned",
)

private const val QUOTA_EXCEEDED = "quota_exceeded"

/**
 * Order matters, and it is the order of what the user needs to know first.
 *
 * What has already happened beats what might: a chapter that is up is backed up
 * whatever the switches now say, and a full allowance is reported even when the
 * device has since left Wi-Fi, because the user has to act on it. Only then do
 * the gates speak, outermost first -- no account, not allowed, switched off --
 * and only then the things that will resolve on their own.
 */
fun preparedChapterBackupState(
    inputs: PreparedChapterBackupInputs,
): PreparedChapterBackupState {
    val transfer = inputs.transfer
    if (inputs.alreadyBackedUp || transfer?.state == "completed") {
        return PreparedChapterBackupState.BackedUp
    }
    if (transfer?.lastError == QUOTA_EXCEEDED) return PreparedChapterBackupState.StorageFull

    if (!inputs.signedIn) return PreparedChapterBackupState.NotApplicable
    // Nothing to upload yet is not a backup problem, and the gates below are only news
    // about a chapter that could go up.
    if (!inputs.chapterComplete) return PreparedChapterBackupState.NotApplicable
    // The backup queue's gates, in its order. Consent would not help an account that
    // cannot upload, so that one is asked first.
    if (!inputs.uploadsAllowed) return PreparedChapterBackupState.NotAllowed
    if (!inputs.hasUploadConsent) return PreparedChapterBackupState.ConsentMissing
    if (!inputs.autoBackupEnabled) return PreparedChapterBackupState.BackupOff

    if (transfer != null && transfer.lastError in PERMANENT_REJECTIONS) {
        // The server refusing for want of a book backup is the same fact the
        // gate below reports, and the gate says it better.
        return if (transfer.lastError == "book_backup_unavailable") {
            PreparedChapterBackupState.WaitingForBookBackup
        } else {
            PreparedChapterBackupState.Failed
        }
    }

    if (!inputs.bookBackedUp) return PreparedChapterBackupState.WaitingForBookBackup
    if (inputs.booksWaitingToUpload > 0) return PreparedChapterBackupState.WaitingForBooks
    if (!inputs.onUnmeteredNetwork) return PreparedChapterBackupState.WaitingForWifi

    return when {
        transfer == null -> PreparedChapterBackupState.Queued
        transfer.state == "transferring" || transfer.state == "finalizing" ->
            PreparedChapterBackupState.Uploading
        transfer.state == "failed" -> PreparedChapterBackupState.Failed
        transfer.willRetry -> PreparedChapterBackupState.FailedWillRetry
        else -> PreparedChapterBackupState.Queued
    }
}

/**
 * Whether to hand this chapter to the transfer engine now. Queued means yes;
 * everything else is either already handled, waiting on something, or a thing
 * the user has to resolve. One exception: a chapter whose slot was taken
 * (`file_exists`) is asked again, still showing Failed, because the server now
 * frees a slot whose upload failed (20261016140000). So is one whose uploaded bytes
 * did not match (`verify_failed`): it is packed afresh. At most once per sweep.
 *
 * [room] is news of free room in Parrot Cloud; with it, a chapter refused for a
 * full allowance is asked again (see [shouldRetryForRoom]).
 */
fun shouldQueuePreparedChapterUpload(
    inputs: PreparedChapterBackupInputs,
    room: CloudRoom? = null,
): Boolean =
    when (preparedChapterBackupState(inputs)) {
        PreparedChapterBackupState.Queued -> true
        PreparedChapterBackupState.Failed ->
            inputs.transfer?.state == "failed" && inputs.transfer.lastError in RETRIED_ONCE_PER_SWEEP
        PreparedChapterBackupState.StorageFull -> room != null && shouldRetryForRoom(inputs, room)
        else -> false
    }

/**
 * A chapter refused for a full allowance (and only that) is asked again when a
 * storage read shows room for it, or right after a delete from Parrot Cloud
 * succeeded here. Every other gate still has to say Queued. It shows Storage full
 * until the retry starts; if that fails for room again, it waits for the next news.
 */
fun shouldRetryForRoom(inputs: PreparedChapterBackupInputs, room: CloudRoom): Boolean {
    val transfer = inputs.transfer ?: return false
    if (transfer.state != "failed" || transfer.lastError != QUOTA_EXCEEDED) return false
    if (preparedChapterBackupState(inputs.copy(transfer = null)) != PreparedChapterBackupState.Queued) return false
    return when (room) {
        CloudRoom.Freed -> true
        is CloudRoom.Available -> room.bytes >= transfer.sizeBytes && room.bytes > 0
    }
}

private val RETRIED_ONCE_PER_SWEEP = setOf("file_exists", "verify_failed")
