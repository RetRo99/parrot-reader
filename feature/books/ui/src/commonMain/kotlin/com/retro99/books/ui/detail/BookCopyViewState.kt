package com.retro99.books.ui.detail

import com.retro99.books.domain.model.links.CopySource
import com.retro99.base.ui.BaseIntent
import com.retro99.books.domain.BookFileTransfer
import com.retro99.books.domain.copy.CopyJobFailure
import com.retro99.books.domain.copy.CopyRefusal
import com.retro99.books.domain.model.BookType
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.LinkedCopyUiModel
import com.retro99.server.api.ServerType

/** The Parrot Cloud row of "Copy to…" (board Target). */
sealed interface CopyTarget {
    /** Takes the book: [format] goes unless the user picks another; [audiobookLeftOut] gives N12. */
    data class Possible(val format: BookType, val sizeBytes: Long?, val audiobookLeftOut: Boolean) : CopyTarget

    /** Linked to a library copy already (N14 with Open). */
    data class AlreadyThere(val copy: LinkedCopyUiModel) : CopyTarget

    /** An audiobook-only source: Parrot Cloud doesn't hold audiobooks yet (N13). */
    data object AudiobookNotYet : CopyTarget
}

/** A Storyteller or Audiobookshelf row of "Copy to…" (board Target, views library and no-permission). */
data class CopyServerTarget(
    val serverId: String,
    val name: String,
    val sizeBytes: Long?,
    val status: ServerTargetStatus,
    val kind: CopySource = CopySource.Storyteller,
)

sealed interface ServerTargetStatus {
    data object Possible : ServerTargetStatus

    /** The account lacks `bookCreate` (N16): no button. */
    data object NoPermission : ServerTargetStatus

    /** Linked to a copy on this server already (N14 with Open). */
    data class AlreadyThere(val copy: LinkedCopyUiModel) : ServerTargetStatus

    /** Over the web connector's cap (N17): no button. */
    data object TooBigForWeb : ServerTargetStatus
}

/** [FolderExists]: Audiobookshelf has the book's folder already (N47/N48). */
enum class CopyStep { Closed, Targets, Formats, Duplicate, Rights, AlreadyThere, FolderExists }

/** One row of the Formats step; [keepable] false is the disabled audiobook row (N31). */
data class CopyFormatOption(val type: BookType, val sizeBytes: Long?, val keepable: Boolean)

/** A library book the link suggestions say may be this one (board Duplicate). */
data class CopyMatch(val key: String, val title: String, val authors: List<String>, val confident: Boolean)

enum class CopyStage {
    Waiting, Getting, UploadQueued, Uploading, Finishing, Failed,

    /** A copy to another server sends its file (N53, with N55 once [CopyProgress.resumed]). */
    Sending,

    /** Audiobookshelf has the file and has not shown the item yet (N54). */
    WaitingForTarget,

    /** Audiobookshelf didn't show the item in time (N63/N64, "Link another copy…"). */
    NotLinked,

    /** A copy to Audiobookshelf cancelled after its upload started (N60-N62). */
    Cancelled,
}

/**
 * The copy's row in the locations card. [transfer] is the backup engine's upload once the
 * job has handed the library book over; [failure] the job's own cause when it failed.
 */
data class CopyProgress(
    val jobId: String,
    val stage: CopyStage,
    val failure: CopyJobFailure? = null,
    val transfer: BookFileTransfer? = null,
    val sentBytes: Long? = null,
    val totalBytes: Long? = null,
    val resumed: Boolean = false,
    /** Audiobookshelf's upload started again from zero (N56). */
    val restarted: Boolean = false,
    /** The copy's target as the app names it, when it differs from [BookCopyViewState.targetKind]. */
    val targetKind: String? = null,
)

data class BookCopyViewState(
    val title: String = "",
    /** The source's kind as the app names it ("Storyteller"). */
    val sourceKind: String = "",
    val target: CopyTarget? = null,
    val step: CopyStep = CopyStep.Closed,
    val formats: List<CopyFormatOption> = emptyList(),
    val selectedFormat: BookType? = null,
    val match: CopyMatch? = null,
    val rightsAttested: Boolean = false,
    val refusal: CopyRefusal? = null,
    val progress: CopyProgress? = null,
    /** The library copy a copy made while this screen was open (N65 on its "Also on" row). */
    val copiedKey: String? = null,
    /** The library book's Storyteller rows (R2b); empty for server books. */
    val servers: List<CopyServerTarget> = emptyList(),
    /** The source is a library book: the subtitle is N5. */
    val fromLibrary: Boolean = false,
    /** The target's kind as the app names it, for the sheets' titles and the progress row. */
    val targetKind: String = ServerType.ParrotCloud.displayName,
    /** The linked copy the already-there sheet opens, when the job found one (library books). */
    val alreadyThereCopy: LinkedCopyUiModel? = null,
) {
    /** "Copy to…" shows in the Manage sheet (board Entry). */
    val hasTargets: Boolean get() = target != null || servers.isNotEmpty()

    val selectedSize: Long? get() = formats.firstOrNull { option -> option.type == selectedFormat }?.sizeBytes
}

sealed interface BookCopyIntent : BaseIntent {
    data class OnSourceChanged(
        val book: BookUiModel,
        val linkedCopies: List<LinkedCopyUiModel>,
        val parrotActive: Boolean,
    ) : BookCopyIntent
    data object OnCopyToClicked : BookCopyIntent
    data object OnCopyClicked : BookCopyIntent
    data class OnCopyToServerClicked(val serverId: String) : BookCopyIntent
    data class OnFormatSelected(val type: BookType) : BookCopyIntent
    data object OnFormatsConfirmed : BookCopyIntent
    data object OnLinkToMatchClicked : BookCopyIntent
    data object OnCopyAnywayClicked : BookCopyIntent
    data class OnRightsAttestationChanged(val attested: Boolean) : BookCopyIntent
    data object OnRightsConfirmed : BookCopyIntent
    data object OnDismissed : BookCopyIntent
    data class OnOpenCopyClicked(val copy: LinkedCopyUiModel) : BookCopyIntent
    data object OnCancelClicked : BookCopyIntent
    data object OnRetryClicked : BookCopyIntent

    /** The cancelled notice's OK (N62). */
    data object OnOkClicked : BookCopyIntent
}
