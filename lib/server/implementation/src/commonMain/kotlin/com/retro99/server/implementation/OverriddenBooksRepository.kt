package com.retro99.server.implementation

import com.github.michaelbull.result.map
import com.github.michaelbull.result.onOk
import com.retro99.base.result.CompletableResult
import com.retro99.server.api.ServerBookDetailsEdit
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.update
import com.retro99.base.BookEditKey
import com.retro99.base.CoverOverrideUrl
import com.retro99.server.api.ServerType
import com.retro99.base.result.AppResult
import com.retro99.database.api.overrides.BookOverrideEntity
import com.retro99.database.api.overrides.BookOverridesDatabase
import com.retro99.server.api.ServerBook
import com.retro99.server.api.ServerBookSeries
import com.retro99.server.api.ServerBooksRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * A server's books with the reader's local edits (WP6) laid over them. Every reader of books gets
 * its repository from [AuthenticatedRepositoryProviderImpl], so the edits are applied here once.
 * The source's own data (and its cache) never holds an edit, so a refresh cannot overwrite one.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class OverriddenBooksRepository(
    private val source: ServerBooksRepository,
    private val overrides: BookOverridesDatabase,
    // Bumped after a details save to the server: the source flows are one-shot, so open screens read again.
    private val detailsSaved: MutableStateFlow<Int> = MutableStateFlow(0),
    // The source's type, for books that don't carry one: it picks the edit key (R6).
    private val serverType: ServerType? = null,
) : ServerBooksRepository by source {

    // No open profile (or a database that failed to open) means no edits, not no books.
    private fun overridesByBook(): Flow<Map<String, BookOverrideEntity>> =
        overrides.observeOverrides()
            .catch { emit(emptyList()) }
            .map { rows -> rows.associateBy { it.key } }

    // A device-only key is what migration 57 gave an edit whose source it could not tell.
    private fun Map<String, BookOverrideEntity>.forBook(book: ServerBook): BookOverrideEntity? =
        get(BookEditKey.of(book.serverType ?: serverType, book.serverId, book.uuid))
            ?: get(BookEditKey.device(book.serverId, book.uuid))

    override fun getBooks(): Flow<AppResult<List<ServerBook>>> =
        combine(detailsSaved.flatMapLatest { source.getBooks() }, overridesByBook()) { result, edits ->
            result.map { books -> books.map { book -> book.withOverride(edits.forBook(book)) } }
        }

    override fun getBook(uuid: String): Flow<AppResult<ServerBook>> =
        combine(detailsSaved.flatMapLatest { source.getBook(uuid) }, overridesByBook()) { result, edits ->
            result.map { book -> book.withOverride(edits.forBook(book)) }
        }

    override suspend fun saveDetails(uuid: String, edit: ServerBookDetailsEdit): CompletableResult =
        source.saveDetails(uuid, edit).onOk { detailsSaved.update { it + 1 } }

    override suspend fun searchBooks(query: String): AppResult<List<ServerBook>> {
        val result = source.searchBooks(query)
        val edits = overridesByBook().first()
        return result.map { books -> books.map { book -> book.withOverride(edits.forBook(book)) } }
    }
}

/** "Ann Lee, Bo Ray" as a list of names; empty entries are dropped. */
fun splitAuthors(authors: String): List<String> = authors.split(',').map { it.trim() }.filter { it.isNotEmpty() }

internal fun ServerBook.withOverride(edit: BookOverrideEntity?): ServerBook {
    if (edit == null) return this
    val editedSeries = edit.seriesName?.let { name ->
        if (name.isBlank()) emptyList() else listOf(
            ServerBookSeries(
                // Same series as the book's own: keep its id, so the series page still opens.
                id = series.firstOrNull { it.name.equals(name, ignoreCase = true) }?.id,
                name = name,
                sequence = edit.seriesNumber?.toFloatOrNull(),
            ),
        )
    }
    return copy(
        title = edit.title ?: title,
        authors = edit.authors?.let(::splitAuthors) ?: authors,
        series = editedSeries ?: series,
        description = edit.description.let { edited -> if (edited != null) edited.ifEmpty { null } else description },
        coverUrl = if (edit.hasCover) CoverOverrideUrl.of(edit.key, edit.updatedAt) else coverUrl,
    )
}
