package com.retro99.catalogue.ui.downloads

import com.retro99.catalogue.domain.*

enum class DownloadAction { Cancel, Retry, Dismiss, StartAgain, SignIn, Open }
/** [canDismiss]: a failure whose [action] is not Dismiss also offers Dismiss, so it can leave the list. */
data class DownloadRow(val acquisition: CatalogueAcquisition, val action: DownloadAction?, val filled: Boolean, val canDismiss: Boolean = false)

/** The three groups the page lists, in order: what needs the person, what is running, what is done. */
enum class DownloadGroup { NeedsYou, InProgress, Finished }

fun downloadGroup(state: AcquisitionState): DownloadGroup = when (state) {
    is AcquisitionState.Failed, AcquisitionState.Interrupted -> DownloadGroup.NeedsYou
    AcquisitionState.Done -> DownloadGroup.Finished
    else -> DownloadGroup.InProgress
}

/** The rows grouped as the page shows them; the queue's order is kept inside each group. */
fun downloadsRows(acquisitions: List<CatalogueAcquisition>): List<DownloadRow> {
    var firstFailure = true
    return acquisitions.sortedBy { downloadGroup(it.state) }.map { row ->
        val failure = row.state is AcquisitionState.Failed || row.state == AcquisitionState.Interrupted
        val filled = failure && firstFailure
        if (failure) firstFailure = false
        val action = when (val state = row.state) {
            AcquisitionState.Waiting, AcquisitionState.Downloading -> DownloadAction.Cancel
            AcquisitionState.Checking, AcquisitionState.Adding -> null
            AcquisitionState.Done -> DownloadAction.Open.takeIf { row.libraryBookId != null }
            AcquisitionState.Interrupted -> DownloadAction.StartAgain
            is AcquisitionState.Failed -> when (state.reason) {
                AcquisitionFailureReason.TooLarge, AcquisitionFailureReason.Invalid, AcquisitionFailureReason.Protected -> DownloadAction.Dismiss
                AcquisitionFailureReason.SignIn -> DownloadAction.SignIn
                else -> DownloadAction.Retry
            }
        }
        DownloadRow(row, action, filled, canDismiss = failure && action != DownloadAction.Dismiss)
    }
}

sealed interface ListDownloadState {
    data object DetailsOnly : ListDownloadState
    data object Available : ListDownloadState
    data object GettingReady : ListDownloadState
    data object Waiting : ListDownloadState
    data class Downloading(val bytes: Long, val total: Long?) : ListDownloadState
    data object Adding : ListDownloadState
    data object InLibrary : ListDownloadState
    /**
     * The request failed or was interrupted: the row says so instead of going back to Download. [action] is what the Downloads page
     * offers for it; only [DownloadAction.Retry] and [DownloadAction.StartAgain] put a button on the row, the others open the book page.
     */
    data class Failed(val action: DownloadAction?) : ListDownloadState {
        val rowButton: DownloadAction? get() = action?.takeIf { it == DownloadAction.Retry || it == DownloadAction.StartAgain }
    }
}
