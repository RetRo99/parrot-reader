package com.retro99.cloudaccount.ui

import com.retro99.cloudaccount.domain.model.CloudAuthState
import com.retro99.cloudaccount.domain.model.CloudProfileLink
import com.retro99.cloudaccount.domain.CloudStorageUsage
import com.retro99.sync.domain.SyncResult
import com.retro99.sync.domain.SyncStatus
import com.retro99.cloudaccount.domain.CloudPendingChanges
import com.retro99.cloudaccount.domain.SignOutLibraryPreview

/** Changes waiting to upload are the card's one status line, in words ("3 changes waiting to sync"), not a second card; a running or failed sync says its own thing. */
internal fun showsWaitingTitle(status: SyncStatus, waiting: Int): Boolean =
    waiting > 0 && status !is SyncStatus.Running && status !is SyncStatus.Offline && status !is SyncStatus.Failed

internal fun isCloudAccountSynced(
    syncEnabled: Boolean,
    lastSuccessfulSyncAt: String?,
    status: SyncStatus,
    pendingChanges: CloudPendingChanges,
): Boolean = syncEnabled && lastSuccessfulSyncAt != null && pendingChanges.uploadableCount == 0 && pendingChanges.refusedForGoodCount == 0 && when (status) {
    is SyncStatus.Completed, is SyncStatus.Idle -> true
    else -> false
}

data class CloudAccountViewState(
    val authState: CloudAuthState = CloudAuthState.RestoringSession,
    val profileLink: CloudProfileLink? = null,
    val mode: CloudAccountMode = CloudAccountMode.SignIn,
    val isLoading: Boolean = true,
    val isSubmitEnabled: Boolean = false,
    val showEmailValidationError: Boolean = false,
    val tosAccepted: Boolean = false,
    val termsAcceptedAt: String? = null,
    val showVerificationMessage: Boolean = false,
    val showLinkConfirmation: Boolean = false,
    val showDeleteAccountConfirmation: Boolean = false,
    val showAutoBackupConfirmation: Boolean = false,
    val autoBackupRightsAttested: Boolean = false,
    val isUpdatingAutoBackup: Boolean = false,
    val error: CloudAccountError? = null,
    val syncStatus: SyncStatus = SyncStatus.Idle(),
    val storageUsage: CloudStorageUsage? = null,
    val isLoadingStorageUsage: Boolean = false,
    val storageUsageError: String? = null,
    val lastSuccessfulSyncAt: String? = null,
    val showSignOutConfirmation: Boolean = false,
    val pendingChanges: CloudPendingChanges = CloudPendingChanges(),
    val isSigningOut: Boolean = false,
    val signOutSyncFeedback: SignOutSyncFeedback? = null,
    val signOutLibrary: SignOutLibraryPreview = SignOutLibraryPreview(),
    // Off keeps the library on this device, as sign-out always did.
    val signOutRemoveCopies: Boolean = false,
    // "Forgot password?": null while its dialog is closed.
    val passwordReset: PasswordResetDialog? = null,
)

data class PasswordResetDialog(
    val isSending: Boolean = false,
    val outcome: PasswordResetOutcome? = null,
)

enum class SignOutSyncFeedback { Synced, Offline, Failed, Remaining, WillBeLost, WillBeLostUnsent, Conflicts }

internal fun signOutSyncFeedback(
    result: SyncResult,
    pending: CloudPendingChanges?,
): SignOutSyncFeedback = when {
    result is SyncResult.Offline -> SignOutSyncFeedback.Offline
    result !is SyncResult.Completed -> SignOutSyncFeedback.Failed
    pending == null || pending.uploadableCount > 0 -> SignOutSyncFeedback.Remaining
    pending.parkedCount > 0 -> SignOutSyncFeedback.WillBeLost
    pending.conflictCount > 0 -> SignOutSyncFeedback.Conflicts
    else -> SignOutSyncFeedback.Synced
}

internal fun minimumVisibleSyncDelayMillis(elapsedMillis: Long): Long =
    (500L - elapsedMillis).coerceAtLeast(0L)

enum class CloudAccountMode {
    SignIn,
    CreateAccount,
}

enum class CloudAccountError {
    InvalidCredentials,
    NetworkUnavailable,
    WeakPassword,
    EmailAlreadyRegistered,
    SignUpClosed,
    ProfileAlreadyLinked,
    NotConfigured,
    DeleteReauthenticationRequired,
    Generic,
}

/** The number each sign-out message prints: queued changes for "Still waiting" (also offline and failed), lost ones only for the lost message (QA-BUG-1171). */
internal fun signOutFeedbackCount(feedback: SignOutSyncFeedback, pending: CloudPendingChanges): Int = when (feedback) {
    SignOutSyncFeedback.Offline, SignOutSyncFeedback.Failed, SignOutSyncFeedback.Remaining -> pending.uploadableCount
    SignOutSyncFeedback.WillBeLost, SignOutSyncFeedback.WillBeLostUnsent -> pending.parkedCount
    SignOutSyncFeedback.Conflicts -> pending.conflictCount
    SignOutSyncFeedback.Synced -> 0
}

/** Offline or failed with nothing queued but changes that can never send: say they will not arrive, not "still waiting: 0". */
internal fun SignOutSyncFeedback.shownFor(pending: CloudPendingChanges): SignOutSyncFeedback =
    if ((this == SignOutSyncFeedback.Offline || this == SignOutSyncFeedback.Failed) && pending.uploadableCount == 0 && pending.parkedCount > 0) {
        SignOutSyncFeedback.WillBeLostUnsent
    } else {
        this
    }
