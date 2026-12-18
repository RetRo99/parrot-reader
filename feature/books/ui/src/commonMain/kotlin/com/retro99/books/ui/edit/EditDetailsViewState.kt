package com.retro99.books.ui.edit

import com.retro99.base.ui.BaseIntent
import com.retro99.books.domain.BookDetailsError
import com.retro99.books.domain.BookDetailsField
import com.retro99.books.domain.BookDetailsFields
import com.retro99.books.domain.CoverEdit
import com.retro99.books.domain.PickedCover
import com.retro99.books.domain.ServerSaveFailure
import com.retro99.server.api.DetailsEditPermission

/** Edit details (WP6): the form, what it started from, and the open dialog. */
data class EditDetailsViewState(
    val isLoading: Boolean = true,
    val loadFailed: Boolean = false,
    /** The book's own details, without edits. Saving compares with these. */
    val original: BookDetailsFields = BookDetailsFields(),
    /** The details as shown when the form opened (with earlier edits). */
    val initial: BookDetailsFields = BookDetailsFields(),
    val fields: BookDetailsFields = BookDetailsFields(),
    val originalCoverUrl: String? = null,
    val initialCoverUrl: String? = null,
    val hadCoverEdit: Boolean = false,
    val cover: CoverEdit = CoverEdit.Keep,
    val coverError: Boolean = false,
    val errors: Map<BookDetailsField, BookDetailsError> = emptyMap(),
    /** The server's name for a server book ("Storyteller"); null for a book from a file. */
    val sourceName: String? = null,
    val hasEdits: Boolean = false,
    /** Storyteller or Audiobookshelf: Save writes to the server (R5) instead of this device. */
    val savesToServer: Boolean = false,
    /** A library book while Parrot Cloud is signed in: the edit reaches the other devices (N72). */
    val syncsToCloud: Boolean = false,
    val isStoryteller: Boolean = false,
    /** Null until the server answers. */
    val permission: DetailsEditPermission? = null,
    /** "Not saved to <server>", with Retry; the form stays as typed. */
    val notSaved: ServerSaveFailure? = null,
    /** Retry sends this device's old edits rather than the form. */
    val retrySends: Boolean = false,
    val dialog: EditDetailsDialog? = null,
    val isSaving: Boolean = false,
    val saveFailed: Boolean = false,
    /** Bumped with [focus] each time focus must move to the first field with an error. */
    val focusRequest: Int = 0,
    val focus: BookDetailsField? = null,
    /** Series names in the library, for the Series field's suggestions. */
    val knownSeries: List<String> = emptyList(),
) {
    val changed: Boolean get() = fields != initial || cover != CoverEdit.Keep

    /** What the cover shows now: a picked image, the book's own, or as it opened. */
    val coverModel: Any? get() = when (val edit = cover) {
        is CoverEdit.Picked -> edit.cover.bytes
        CoverEdit.Original -> originalCoverUrl
        CoverEdit.Keep -> initialCoverUrl
    }

    val showsUseOriginalCover: Boolean get() = cover is CoverEdit.Picked || (cover == CoverEdit.Keep && hadCoverEdit)

    val canReset: Boolean get() = sourceName != null && hasEdits

    /** The account can't change this server's book details: fields dimmed, Save off. */
    val readOnly: Boolean get() = savesToServer && permission == DetailsEditPermission.Missing

    val canSendEdits: Boolean get() = savesToServer && hasEdits && !readOnly
}

enum class EditDetailsDialog { Discard, Reset }

sealed interface EditDetailsIntent : BaseIntent {
    data class OnFieldsChanged(val fields: BookDetailsFields) : EditDetailsIntent
    data class OnFieldLeft(val field: BookDetailsField) : EditDetailsIntent
    data class OnCoverPicked(val cover: PickedCover?) : EditDetailsIntent
    data object OnUseOriginalCover : EditDetailsIntent
    data object OnSave : EditDetailsIntent
    data object OnCancel : EditDetailsIntent
    data object OnDiscard : EditDetailsIntent
    data object OnResetClicked : EditDetailsIntent
    data object OnResetConfirmed : EditDetailsIntent
    data object OnDialogDismissed : EditDetailsIntent
    data object OnSendEdits : EditDetailsIntent
    data object OnRetry : EditDetailsIntent
}
