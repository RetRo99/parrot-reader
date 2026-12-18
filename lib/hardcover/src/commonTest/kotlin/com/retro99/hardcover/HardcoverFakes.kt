package com.retro99.hardcover

import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.flow.flowOf

class OneProfile(private val id: String = "p1") : UserRegistry {
    private val profile = UserProfile(id, "Test", createdAt = 0)
    override fun observeAllProfiles() = flowOf(listOf(profile))
    override suspend fun getAllProfiles() = listOf(profile)
    override suspend fun createProfile(id: String?, name: String, avatarId: Int?) = profile
    override suspend fun updateProfile(profile: UserProfile) = Unit
    override suspend fun deleteProfile(profileId: String) = Unit
    override suspend fun getProfile(profileId: String) = profile
    override fun observeActiveProfile() = flowOf(profile)
    override suspend fun getActiveProfile() = profile
    override fun getActiveProfileId() = id
    override suspend fun setActiveProfile(profileId: String) = Unit
    override suspend fun clearActiveProfile() = Unit
    override suspend fun hasProfiles() = true
    override fun isProfileActive() = true
}

/** A Hardcover account in memory that answers like the real one (library entries, reads, statuses) and counts its requests. */
class FakeHardcover : HardcoverApi {
    val calls = mutableListOf<String>()
    var account = HardcoverAccount(42, "reader")
    val entries = mutableMapOf<Long, HardcoverEntry>()
    var editionPages: Int? = 300
    /** The next calls fail with these, in order (consumed one per call). */
    val failures = ArrayDeque<HardcoverResult<Nothing>>()
    var isbnHits: List<HardcoverBookHit> = emptyList()
    var searchHits: List<HardcoverBookHit> = emptyList()
    var searchFailure: HardcoverResult<Nothing>? = null
    var tokensSeen = mutableSetOf<String>()
    val ratingTokens = mutableListOf<String>()
    private var next = 100L

    /** Fails the next call whose name starts with the key, once. */
    val failOnce = mutableMapOf<String, HardcoverResult<Nothing>>()

    /** Fails every call whose name starts with the key, until removed (a book Hardcover will never accept). */
    val failAlways = mutableMapOf<String, HardcoverResult<Nothing>>()

    /** When set, [entry] waits for it: a pass held in the middle of its requests. */
    var gate: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    var ratingResponseGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    private fun enter(call: String, token: String): HardcoverResult<Nothing>? {
        calls += call
        tokensSeen += token
        failOnce.keys.firstOrNull { call.startsWith(it) }?.let { return failOnce.remove(it) }
        failAlways.entries.firstOrNull { call.startsWith(it.key) }?.let { return it.value }
        return failures.removeFirstOrNull()
    }

    override suspend fun me(token: String): HardcoverResult<HardcoverAccount> = enter("me", token) ?: HardcoverResult.Ok(account)

    override suspend fun findByIsbn(token: String, isbns: List<String>): HardcoverResult<List<HardcoverBookHit>> =
        enter("isbn ${isbns.joinToString()}", token) ?: HardcoverResult.Ok(isbnHits)

    override suspend fun search(token: String, query: String): HardcoverResult<List<HardcoverBookHit>> =
        enter("search $query", token) ?: searchFailure ?: HardcoverResult.Ok(searchHits)

    override suspend fun entry(token: String, bookId: Long): HardcoverResult<HardcoverEntry?> {
        gate?.await()
        return enter("entry $bookId", token) ?: HardcoverResult.Ok(entries[bookId])
    }

    override suspend fun insertEntry(token: String, bookId: Long, editionId: Long?, statusId: Int): HardcoverResult<HardcoverEntry> {
        enter("insert $bookId status=$statusId edition=$editionId", token)?.let { return it }
        val entry = HardcoverEntry(next++, statusId, null, next++, 0, editionPages) // Hardcover makes the read itself (live check)
        entries[bookId] = entry
        return HardcoverResult.Ok(entry)
    }

    private fun idOf(userBookId: Long) = entries.entries.first { it.value.userBookId == userBookId }.key

    override suspend fun setStatus(token: String, userBookId: Long, statusId: Int): HardcoverResult<HardcoverEntry> {
        enter("status $userBookId=$statusId", token)?.let { return it }
        val book = idOf(userBookId)
        val old = entries.getValue(book)
        val entry = old.copy(statusId = statusId, readId = old.readId ?: if (statusId == 2) next++ else null, readPages = old.readPages ?: if (statusId == 2) 0 else null) // a read stays open when the status becomes Read
        entries[book] = entry
        return HardcoverResult.Ok(entry)
    }

    override suspend fun setRating(token: String, userBookId: Long, rating: Double?): HardcoverResult<HardcoverEntry> {
        enter("rating $userBookId=$rating", token)?.let { return it }
        ratingTokens += token
        val book = idOf(userBookId)
        val updated = entries.getValue(book).copy(rating = rating)
        entries[book] = updated
        ratingResponseGate?.await()
        return HardcoverResult.Ok(updated)
    }

    override suspend fun setProgress(token: String, readId: Long, page: Int): HardcoverResult<Unit> {
        enter("progress $readId=$page", token)?.let { return it }
        val book = entries.entries.first { it.value.readId == readId }.key
        entries[book] = entries.getValue(book).copy(readPages = page)
        return HardcoverResult.Ok(Unit)
    }

    /** The finish dates by read id. */
    val finished = mutableMapOf<Long, String>()

    override suspend fun finishRead(token: String, readId: Long, date: String): HardcoverResult<Unit> {
        enter("finished $readId on $date", token)?.let { return it }
        val book = entries.entries.first { it.value.readId == readId }.key
        finished[readId] = date
        entries[book] = entries.getValue(book).copy(readId = null) // a finished read is no longer the open one
        return HardcoverResult.Ok(Unit)
    }

    override suspend fun startRead(token: String, userBookId: Long, editionId: Long?, page: Int): HardcoverResult<Long> {
        enter("read $userBookId page=$page", token)?.let { return it }
        val book = idOf(userBookId)
        val readId = next++
        entries[book] = entries.getValue(book).copy(readId = readId, readPages = page)
        return HardcoverResult.Ok(readId)
    }
}

class FakeReading : HardcoverReadingSource {
    val books = mutableMapOf<String, HardcoverReading>()
    override suspend fun of(bookUuid: String): HardcoverReading? = books[bookUuid]
}

val preferencesOf = { InMemoryPreferences() }
