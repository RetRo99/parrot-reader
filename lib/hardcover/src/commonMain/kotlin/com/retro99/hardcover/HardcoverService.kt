package com.retro99.hardcover

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Instant
import kotlin.time.Clock

/** Why Hardcover is not taking what Parrot sends, in the reader's words (the screen picks the text). */
enum class HardcoverProblem {
    Expired, MissingPermission, Offline, Unavailable, RateLimited, Unexpected;

    companion object
}

/** What one sync pass did. */
sealed interface HardcoverPass {
    /** Nothing to do: not connected, off, nothing changed. */
    data object Idle : HardcoverPass
    data class Sent(val books: Int, val pending: Int) : HardcoverPass
    data class Trouble(val problem: HardcoverProblem, val pending: Int) : HardcoverPass
}

/**
 * Connects, matches books, rates, and sends. One pass at a time. Only identifiers, status, progress and rating go to Hardcover;
 * never text. A failure backs off (1, 2, 4 ... 60 minutes, or the time Hardcover asked for) so a bad network or a full day's
 * allowance is not hammered; a 401 stops everything until a new token is pasted.
 */
@Single
class HardcoverService(
    @Provided private val api: HardcoverApi,
    @Provided private val store: HardcoverStore,
    @Provided private val reading: HardcoverReadingSource,
    /** Whose "today" a finished book is dated with (the phone's own). */
    private val zone: TimeZone = TimeZone.currentSystemDefault(),
    private val clockMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val local: StateFlow<HardcoverLocal> = store.local.stateIn(scope, SharingStarted.Eagerly, HardcoverLocal())

    private val problemState = MutableStateFlow<HardcoverProblem?>(null)

    /** Where every change of the problem is also told (the sync destination stores it as an issue code); null clears. */
    internal var problemSink: ((HardcoverProblem?) -> Unit)? = null

    private fun setProblem(problem: HardcoverProblem?) {
        problemState.value = problem
        problemSink?.invoke(problem)
    }

    /** The trouble of the last pass, for the settings screen; null when the last pass was fine. */
    val problem: StateFlow<HardcoverProblem?> = problemState.asStateFlow()

    private val passLock = Mutex()
    private var failures = 0
    private var nextTryAtMillis = 0L

    /** Books Hardcover refused for their own sake (not the account's): left out of the passes until this time. */
    private val skippedUntil = mutableMapOf<String, Long>()

    /** Checks the token with Hardcover (`me`) and saves it when it is good. */
    suspend fun connect(token: String): HardcoverResult<HardcoverAccount> {
        val trimmed = token.trim().removePrefix("Bearer ").trim()
        if (!Hardcover.isUsableToken(trimmed)) return HardcoverResult.Unauthorized
        val attempt = store.beginConnect()
        try {
            val result = api.me(trimmed)
            store.requireLatestConnect(attempt)
            if (result is HardcoverResult.Ok) {
                try {
                    // Serialize first use of the shared browser key and wait for any pass using the old token.
                    passLock.withLock {
                        store.requireLatestConnect(attempt)
                        val sealed = store.sealToken(trimmed)
                        // A newer attempt may have started while crypto was suspended.
                        store.saveToken(attempt, sealed, result.value)
                        failures = 0
                        nextTryAtMillis = 0
                        skippedUntil.clear()
                        setProblem(null)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) { // shortcut: WebCrypto can throw a JavaScript error
                    store.requireLatestConnect(attempt)
                    return HardcoverResult.Unexpected
                }
            }
            store.requireLatestConnect(attempt)
            return result
        } finally {
            store.endConnect(attempt)
        }
    }

    /** Forgets the token once a pass in progress is over, so its late answers cannot leave a "last sent" or an expired mark behind. */
    suspend fun disconnect() = disconnect(store.profile())

    private suspend fun disconnect(profileId: String) = passLock.withLock {
        store.forget(profileId)
        if (store.profile() != profileId) return@withLock
        skippedUntil.clear()
        setProblem(null)
    }

    /** [disconnect] from a screen: it outlives the screen, so leaving it while a pass finishes cannot drop the disconnect. */
    fun disconnectSoon() {
        val profileId = store.profile()
        scope.launch { disconnect(profileId) }
    }

    fun setEnabled(enabled: Boolean) = store.setEnabled(enabled)

    fun observeLink(bookUuid: String): Flow<HardcoverLink?> = store.observeLink(bookUuid)

    fun observePush(bookUuid: String): Flow<HardcoverPush?> = store.observePush(bookUuid)

    /**
     * Hardcover books that may be [title] by [author]: the ones with the book's [isbn] first (marked), then a title and author search.
     * The reader picks one: nothing is matched on its own.
     */
    suspend fun suggestions(title: String, author: String?, isbn: String?): HardcoverResult<List<HardcoverBookHit>> {
        val token = store.token() ?: return HardcoverResult.Unauthorized
        val byIsbn = Hardcover.normaliseIsbn(isbn)?.let { api.findByIsbn(token, listOf(it)) }
        if (byIsbn != null && byIsbn !is HardcoverResult.Ok) return byIsbn
        val first = (byIsbn as? HardcoverResult.Ok)?.value.orEmpty()
        val text = listOfNotNull(title.trim().takeIf { it.isNotEmpty() }, author?.trim()?.takeIf { it.isNotEmpty() }).joinToString(" ")
        if (text.isEmpty()) return HardcoverResult.Ok(first)
        return when (val found = api.search(token, text)) {
            is HardcoverResult.Ok -> HardcoverResult.Ok(first + found.value.filter { hit -> first.none { it.bookId == hit.bookId } })
            // The ISBN answer is worth showing even when the search failed.
            else -> if (first.isNotEmpty()) HardcoverResult.Ok(first) else found
        }
    }

    /** Remembers the reader's choice for [bookUuid] (and keeps a rating already given for the same Hardcover book). */
    fun link(bookUuid: String, hit: HardcoverBookHit) = store.match(bookUuid, hit)

    fun unlink(bookUuid: String) = store.removeLink(bookUuid)

    /** The reader's rating for a book with a match: half steps from 0.5 to 5, null removes it. Sent at the next pass. */
    fun rate(bookUuid: String, rating: Double?) = store.editRating(bookUuid, HardcoverPlan.cleanRating(rating))

    /** Runs a [pass] in the background: after the reader matched, finished or rated a book, so it need not wait for the book to close. */
    fun sendSoon() {
        scope.launch { pass() }
    }

    /** Sends what changed for every matched book (at most [Hardcover.MAX_BOOKS_PER_PASS] books; the rest wait for the next pass). */
    suspend fun pass(): HardcoverPass = passLock.withLock {
        val profile = store.profile()
        store.local.first().takeIf { it.connected && !it.expired && it.enabled } ?: return@withLock HardcoverPass.Idle
        val connection = store.connection(profile) ?: return@withLock HardcoverPass.Idle
        val token = store.token(connection) ?: return@withLock HardcoverPass.Idle
        val now = clockMillis()
        val due = store.linkedBooks().mapNotNull { uuid ->
            if ((skippedUntil[uuid] ?: 0L) > now) return@mapNotNull null
            val link = store.link(uuid) ?: return@mapNotNull null
            val read = reading.of(uuid) ?: return@mapNotNull null
            val push = store.push(uuid, profile).takeIf { it.bookId == link.bookId } ?: HardcoverPush(bookId = link.bookId)
            val edit = push.ratingEdit?.takeIf { it.owner == connection.owner && read.finished }
            if (HardcoverPlan.needed(link, push, read, ratingEdited = edit != null)) Due(uuid, link, push, read, edit) else null
        }
        if (due.isEmpty()) return@withLock HardcoverPass.Idle
        if (now < nextTryAtMillis) {
            return@withLock HardcoverPass.Trouble(problemState.value ?: HardcoverProblem.Unavailable, due.size)
        }
        var sent = 0
        var refused = 0
        for (item in due) {
            if (sent + refused >= Hardcover.MAX_BOOKS_PER_PASS) break
            if (!store.isCurrent(connection)) return@withLock HardcoverPass.Idle
            val result = send(token, item, connection)
            if (!store.isCurrent(connection)) return@withLock HardcoverPass.Idle
            when (result) {
                is HardcoverResult.Ok -> {
                    store.completePush(item.uuid, result.value.push, result.value.ratingEditId, connection)
                    sent++
                }
                // This book alone is the trouble (a Hardcover book that is gone, an entry it will not take): the others still go out.
                HardcoverResult.Unexpected -> {
                    skippedUntil[item.uuid] = clockMillis() + Hardcover.BOOK_RETRY_SECONDS * 1000
                    refused++
                }
                else -> return@withLock trouble(result, due.size - sent, connection)
            }
        }
        if (sent == 0 && refused > 0) {
            setProblem(HardcoverProblem.Unexpected)
            return@withLock HardcoverPass.Trouble(HardcoverProblem.Unexpected, due.size)
        }
        failures = 0
        setProblem(if (refused > 0) HardcoverProblem.Unexpected else null)
        store.setLastSent(connection, clockMillis())
        HardcoverPass.Sent(sent, pending = due.size - sent)
    }

    private fun trouble(result: HardcoverResult<*>, pending: Int, connection: HardcoverStore.Connection): HardcoverPass {
        val problem = when (result) {
            HardcoverResult.Unauthorized -> HardcoverProblem.Expired
            is HardcoverResult.MissingScope -> HardcoverProblem.MissingPermission
            HardcoverResult.Offline -> HardcoverProblem.Offline
            HardcoverResult.Unavailable -> HardcoverProblem.Unavailable
            is HardcoverResult.RetryAfter -> HardcoverProblem.RateLimited
            else -> HardcoverProblem.Unexpected
        }
        if (problem == HardcoverProblem.Expired) store.setExpired(connection)
        failures++
        val waitSeconds = (result as? HardcoverResult.RetryAfter)?.seconds ?: Hardcover.backoffSeconds(failures)
        nextTryAtMillis = clockMillis() + waitSeconds * 1000
        setProblem(problem)
        return HardcoverPass.Trouble(problem, pending)
    }

    private class Due(
        val uuid: String,
        val link: HardcoverLink,
        val push: HardcoverPush,
        val reading: HardcoverReading,
        val ratingEdit: HardcoverPush.RatingEdit?,
    )

    private class Delivered(val push: HardcoverPush, val ratingEditId: String?)

    /** Brings Hardcover's entry for one book in line, step by step; each step is safe to repeat. */
    private suspend fun send(token: String, due: Due, connection: HardcoverStore.Connection): HardcoverResult<Delivered> {
        val owner = connection.owner
        val link = due.link
        val target = HardcoverPlan.target(due.reading)
        var entry = when (val found = api.entry(token, link.bookId)) {
            is HardcoverResult.Ok -> found.value
            else -> return found.failure()
        }
        if (entry == null) {
            entry = when (val made = api.insertEntry(token, link.bookId, link.editionId, target)) {
                is HardcoverResult.Ok -> made.value
                else -> return made.failure()
            }
        } else if (HardcoverPlan.shouldSetStatus(entry.statusId, target)) {
            entry = when (val moved = api.setStatus(token, entry.userBookId, target)) {
                is HardcoverResult.Ok -> moved.value
                else -> return moved.failure()
            }
        }
        var page = due.push.page
        val pages = link.pages ?: entry.editionPages
        if (target == Hardcover.STATUS_READING && entry.statusId == Hardcover.STATUS_READING) {
            val wanted = Hardcover.pageFor(due.reading.progress ?: 0.0, pages)
            val known = maxOf(entry.readPages ?: 0, due.push.page ?: 0)
            if (wanted != null && pages != null && Hardcover.progressWorthSending(known, wanted, pages)) {
                val readId = entry.readId
                // Hardcover may answer "Currently reading" with no read row: the read is started at the page, so the progress is not lost.
                val moved: HardcoverResult<*> = if (readId != null) api.setProgress(token, readId, wanted) else api.startRead(token, entry.userBookId, link.editionId, wanted)
                if (moved !is HardcoverResult.Ok) return moved.failure()
                page = wanted
            }
        }
        // Setting the status to Read leaves the open read without a finish date: Hardcover would not record when the book was read.
        val readId = entry.readId
        if (target == Hardcover.STATUS_READ && entry.statusId == Hardcover.STATUS_READ && readId != null && (due.push.status ?: 0) < Hardcover.STATUS_READ) {
            val closed = api.finishRead(token, readId, dayOf(due.reading.finishedAtMillis ?: clockMillis()))
            if (closed !is HardcoverResult.Ok) return closed.failure()
        }
        // Match and rating can change while the earlier remote calls are suspended.
        val localRating = store.ratingState(due.uuid, link.bookId, connection)
        // Older installs recorded the entry id but no owner. Only this account's matching entry proves ownership.
        val previousOwner = localRating?.ratingOwner
            ?: owner?.takeIf { localRating?.rating != null && localRating.userBookId == entry.userBookId }
        var ratingOwner = previousOwner?.takeIf { it == owner }
        var rating = localRating?.rating.takeIf { ratingOwner != null }
        var deliveredEditId: String? = null
        if (due.reading.finished && owner != null && localRating != null) {
            val edit = due.ratingEdit?.takeIf { it.id == localRating.ratingEdit?.id }
            val wanted = when {
                edit != null -> edit.rating
                due.ratingEdit == null && localRating.ratingEdit == null -> HardcoverPlan.ratingForRecreatedEntry(localRating, owner, entry)
                else -> null
            }
            if (edit != null || wanted != null) {
                if (wanted != entry.rating) {
                    when (val rated = api.setRating(token, entry.userBookId, wanted)) {
                        is HardcoverResult.Ok -> Unit
                        else -> return rated.failure()
                    }
                }
                rating = wanted ?: HardcoverPlan.RATING_REMOVED
                ratingOwner = owner
                deliveredEditId = edit?.id
            }
        }
        val status = maxOf(target, due.push.status ?: 0)
        return HardcoverResult.Ok(Delivered(HardcoverPush(entry.userBookId, status, page, rating, link.bookId, ratingOwner), deliveredEditId))
    }

    /** The phone's date of [millis], "YYYY-MM-DD". */
    private fun dayOf(millis: Long): String = Instant.fromEpochMilliseconds(millis).toLocalDateTime(zone).date.toString()

    @Suppress("UNCHECKED_CAST")
    private fun HardcoverResult<*>.failure(): HardcoverResult<Nothing> = this as HardcoverResult<Nothing>
}
