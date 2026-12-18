package com.retro99.books.ui.edit

import com.github.michaelbull.result.get
import com.retro99.books.domain.BookDetailsFields
import com.retro99.books.domain.BookOverridesRepository
import com.retro99.books.domain.CoverEdit
import com.retro99.books.domain.ServerBookDetailsRepository
import com.retro99.books.domain.bookDetailsOverride
import com.retro99.books.domain.model.normalisedSeriesName
import com.retro99.books.domain.savesDetailsToServer
import com.retro99.books.domain.usecase.GetBookByUuidUseCase
import com.retro99.books.ui.list.BulkNotice
import com.retro99.server.api.DetailsEditPermission
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

/** What saving one book that is not open in the form did. */
internal enum class DetailsSave { Saved, Failed, NotAllowed, HasDeviceEdit }

/**
 * Edit details' save for a book that is not open in the form. A server book gets [change] on top of
 * the server's details, written to its server; a library book keeps an edit of the details it shows now.
 */
internal suspend fun saveDetailsChange(
    getBook: GetBookByUuidUseCase,
    overrides: BookOverridesRepository,
    serverDetails: ServerBookDetailsRepository,
    serverId: String,
    bookUuid: String,
    cover: CoverEdit = CoverEdit.Keep,
    change: (BookDetailsFields) -> BookDetailsFields,
): DetailsSave = try {
    val original = getBook(serverId, bookUuid, original = true).first().get()
    when {
        original == null -> DetailsSave.Failed
        original.serverType.savesDetailsToServer() -> when {
            // As Edit details: a server that denies edits is read-only; an unknown answer still tries.
            runCatching { serverDetails.permission(serverId) }.getOrNull() == DetailsEditPermission.Missing -> DetailsSave.NotAllowed
            // The server save sends every field that differs from the server's and then drops this device's
            // edit, so a device edit would go out with the change or be lost: Edit details sends it first.
            overrides.get(serverId, bookUuid) != null -> DetailsSave.HasDeviceEdit
            serverDetails.save(serverId, bookUuid, original.detailsFields(), change(original.detailsFields()), cover) == null -> DetailsSave.Saved
            else -> DetailsSave.Failed
        }
        else -> {
            // Only a library book needs the shown details: its edit is made on top of them.
            val shown = getBook(serverId, bookUuid).first().get() ?: return DetailsSave.Failed
            overrides.save(serverId, bookUuid, bookDetailsOverride(original.detailsFields(), change(shown.detailsFields())), cover)
            DetailsSave.Saved
        }
    }
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    DetailsSave.Failed
}

/** The book in series [name]: it keeps its number only when it is in that series already. */
internal fun BookDetailsFields.inSeries(name: String): BookDetailsFields =
    if (normalisedSeriesName(seriesName) == normalisedSeriesName(name)) copy(seriesName = name.trim())
    else copy(seriesName = name.trim(), seriesNumber = "")

/** "Set series…" for one book. */
internal suspend fun setSeries(
    getBook: GetBookByUuidUseCase,
    overrides: BookOverridesRepository,
    serverDetails: ServerBookDetailsRepository,
    serverId: String,
    bookUuid: String,
    name: String,
): DetailsSave = saveDetailsChange(getBook, overrides, serverDetails, serverId, bookUuid) { it.inSeries(name) }

/** "Set series…" for [books], one after another; null when there is nothing to do. */
internal suspend fun <T> setSeriesFor(books: List<T>, name: String, set: suspend (T) -> DetailsSave): BulkNotice.SeriesSet? {
    if (books.isEmpty() || name.isBlank()) return null
    val outcomes = books.map { set(it) }
    fun count(outcome: DetailsSave) = outcomes.count { it == outcome }
    return BulkNotice.SeriesSet(count(DetailsSave.Saved), name.trim(), count(DetailsSave.Failed), count(DetailsSave.NotAllowed), count(DetailsSave.HasDeviceEdit))
}
