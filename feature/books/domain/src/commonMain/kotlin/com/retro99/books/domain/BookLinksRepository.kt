package com.retro99.books.domain

import co.touchlab.kermit.Logger
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.books.domain.model.links.BookLink
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.LinkDecision
import com.retro99.books.domain.model.links.LinkDecisionType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/**
 * Links between copies of the same book on different sources. Links are stored on this
 * device and queued for Parrot Cloud; they never change anything on another server.
 */
interface BookLinksRepository {
    fun observeLinks(): Flow<List<BookLink>>

    /** Decisions by pair key (see `pairKey`). */
    fun observeDecisions(): Flow<Map<String, LinkDecision>>

    /** Links the copies, merging existing links. Fails when a source would repeat. */
    suspend fun link(first: CopyKey, second: CopyKey): AppResult<BookLink>

    /**
     * Removes [copy] from its link. [blockSuggestions] ("Not the same book") also records
     * never-decisions for each pair it had; without it ("Unlink", Undo) they can be suggested again, but each pair is
     * remembered on this device as unlinked so a copy's file never links it again by itself.
     */
    suspend fun unlink(copy: CopyKey, blockSuggestions: Boolean = true): CompletableResult

    suspend fun decide(
        first: CopyKey,
        second: CopyKey,
        decision: LinkDecisionType,
    ): CompletableResult
}

/** Preference cleanup needs the saved identities even when a linked source is offline. */
suspend fun BookLinksRepository.linkedCopyIds(copy: CopyKey): List<String> = try {
    val link = observeLinks().first().firstOrNull { copy in it.members }
    (link?.members.orEmpty() - copy).map { it.id }
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    Logger.withTag("BookLinks").w(failure) { "Could not read linked identities for preference cleanup" }
    emptyList()
}
